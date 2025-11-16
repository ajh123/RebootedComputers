package me.ajh123.rebooted_computers.simulation;

import li.cil.sedna.api.Sizes;
import li.cil.sedna.api.device.PhysicalMemory;
import li.cil.sedna.api.memory.MemoryAccessException;
import li.cil.sedna.device.block.ByteBufferBlockDevice;
import li.cil.sedna.device.memory.Memory;
import li.cil.sedna.device.rtc.GoldfishRTC;
import li.cil.sedna.device.rtc.SystemTimeRealTimeCounter;
import li.cil.sedna.device.serial.UART16550A;
import li.cil.sedna.device.virtio.VirtIOBlockDevice;
import li.cil.sedna.riscv.R5Board;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;

public final class VirtualMachine {
    private static final int DEFAULT_MEMORY_BYTES = 32 * 1024 * 1024;
    private static final int KERNEL_LOAD_ADDRESS = 0x200000;
    private static final int CPU_STEP_CYCLES = 1_000; // cycles per small step
    private static final long NANOS_PER_MS = 1_000_000L;

    private final R5Board board;
    private final PhysicalMemory memory;
    private final UART16550A uart;
    private final GoldfishRTC rtc;
    private final UARTViewer viewer;

    private final VirtIOBlockDevice hdd; // created from cached rootfs bytes

    // cached images (immutable after construction)
    private final byte[] firmwareBytes;
    private final byte[] kernelBytes;
    private final byte[] rootfsBytes;

    // lifecycle state
    private volatile boolean running = false;
    private volatile boolean initialized = false;

    public VirtualMachine(final InputStream firmware,
                          final InputStream kernel,
                          final InputStream rootfs,
                          final UARTViewer viewer) {
        Objects.requireNonNull(firmware, "firmware");
        Objects.requireNonNull(kernel, "kernel");
        Objects.requireNonNull(rootfs, "rootfs");
        this.viewer = Objects.requireNonNull(viewer, "viewer");

        try {
            this.firmwareBytes = readAllAndClose(firmware);
            this.kernelBytes = readAllAndClose(kernel);
            this.rootfsBytes = readAllAndClose(rootfs);
        } catch (IOException e) {
            throw new IllegalStateException("Failed to read VM images", e);
        }

        this.board = new R5Board();
        this.memory = Memory.create(DEFAULT_MEMORY_BYTES);
        this.uart = new UART16550A();
        this.rtc = new GoldfishRTC(SystemTimeRealTimeCounter.get());

        // defer wiring and adding devices to initialize() to avoid duplicate registration
        this.hdd = createHddFromRootfs(); // create once; stateful devices may be reused
    }

    // ---------- Lifecycle API ----------

    /**
     * Prepare the board and load images into RAM. Safe to call before start().
     * Will throw IOException on load failures (including MemoryAccessException).
     */
    public synchronized void initialize() throws IOException {
        if (initialized) return;

        // Wire interrupts and devices
        uart.getInterrupt().set(0xA, board.getInterruptController());
        rtc.getInterrupt().set(0xB, board.getInterruptController());
        hdd.getInterrupt().set(0x1, board.getInterruptController());

        // Map devices (device-local memory offset 0 corresponds to RAM start)
        board.addDevice(0x80000000L, memory);
        board.addDevice(uart);
        board.addDevice(rtc);
        board.addDevice(hdd);

        board.setBootArguments("root=/dev/vda ro");
        board.setStandardOutputDevice(uart);

        board.reset();

        // load firmware and kernel into RAM (device-local offsets)
        loadProgramBytes(memory, firmwareBytes, 0);
        loadProgramBytes(memory, kernelBytes, KERNEL_LOAD_ADDRESS);

        initialized = true;
    }

    /**
     * Start VM execution. board.initialize() is invoked here.
     * Call initialize() before start() if not already done.
     */
    public synchronized void start() throws IOException {
        if (!initialized) {
            initialize();
        }
        if (running) return;

        board.initialize();
        board.setRunning(true);
        running = true;
    }

    /**
     * Stop VM execution gracefully.
     */
    public synchronized void stop() {
        running = false;
        board.setRunning(false);
    }

    /**
     * Soft reset the VM: reload images into memory and re-initialize the CPU state.
     * This mirrors the original behaviour where on `board.restart` the images are reloaded.
     */
    public synchronized void reset() throws IOException {
        // stop execution if running
        stop();

        // reload images
        loadProgramBytes(memory, firmwareBytes, 0);
        loadProgramBytes(memory, kernelBytes, KERNEL_LOAD_ADDRESS);

        // re-initialize CPU/board state
        board.initialize();
        board.setRunning(false);
    }

    /**
     * Shutdown VM and release any resources if necessary.
     * Note: Sedna devices may not expose a unified close; extend here if you need explicit cleanup.
     */
    public synchronized void shutdown() {
        stop();
        // if hdd or other devices expose close/release, do so here (not assumed in this generic wrapper).
    }

    // ---------- Main run loop ----------

    /**
     * Run the VM; this method returns when the VM stops or the thread is interrupted.
     * Caller responsibility: call start() before run() to ensure board initialized and running flag set.
     */
    public void run() throws Exception {

        final int cpuFrequency = board.getCpu().getFrequency(); // cycles/sec
        final int cyclesPerMs = Math.max(1, cpuFrequency / 1000);
        long nextTick = System.nanoTime();

        while (board.isRunning() && running && !Thread.currentThread().isInterrupted()) {
            final long stepStart = System.nanoTime();

            // Run ~1 ms worth of CPU cycles, stepping in CPU_STEP_CYCLES increments
            int cyclesRemaining = cyclesPerMs;
            while (cyclesRemaining > 0 && !Thread.currentThread().isInterrupted() && running) {
                board.step(CPU_STEP_CYCLES);
                cyclesRemaining -= CPU_STEP_CYCLES;

                // Drain UART output
                int value;
                while ((value = uart.read()) != -1) {
                    viewer.putChar((char) (value & 0xFF));
                }

                // Feed input into UART
                try {
                    while (viewer.hasInput() && uart.canPutByte()) {
                        uart.putByte(viewer.dequeueInput());
                    }
                } catch (IOException ioe) {
                    // If terminal input fails, stop the VM with a clear error
                    stop();
                    throw new IOException("UART input failed", ioe);
                }
            }

            // If guest requested a restart, reload images and reinitialize CPU
            if (board.isRestarting() && !Thread.currentThread().isInterrupted()) {
                try {
                    loadProgramBytes(memory, firmwareBytes, 0);
                    loadProgramBytes(memory, kernelBytes, KERNEL_LOAD_ADDRESS);
                    board.initialize();
                } catch (IOException ioe) {
                    stop();
                    throw ioe;
                }
            }

            // Use precise sleep to approximate 1ms pacing
            nextTick += NANOS_PER_MS;
            long nanosToSleep = nextTick - System.nanoTime();
            if (nanosToSleep > 0) {
                try {
                    Thread.sleep(nanosToSleep / NANOS_PER_MS, (int) (nanosToSleep % NANOS_PER_MS));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            } else {
                // We're behind schedule; advance nextTick to now to avoid accumulating large negative sleep
                nextTick = System.nanoTime();
            }
        }
    }

    // ---------- Helpers ----------

    private static byte[] readAllAndClose(final InputStream stream) throws IOException {
        try (BufferedInputStream bis = new BufferedInputStream(stream)) {
            return bis.readAllBytes();
        }
    }

    private VirtIOBlockDevice createHddFromRootfs() {
        try {
            final ByteArrayInputStream bais = new ByteArrayInputStream(rootfsBytes);
            return new VirtIOBlockDevice(board.getMemoryMap(), ByteBufferBlockDevice.createFromStream(bais, true));
        } catch (IOException e) {
            throw new IllegalStateException("Failed to create rootfs block device", e);
        }
    }

    /**
     * Load a byte array into the provided PhysicalMemory at the given device-local offset.
     * Performs bounds checks and converts bytes to unsigned longs before calling memory.store.
     *
     * @param memory the PhysicalMemory device
     * @param source the bytes to load
     * @param offset device-local offset (0..memory.getLength()-1)
     * @throws IOException if the image does not fit or a memory access error occurs
     */
    private static void loadProgramBytes(final PhysicalMemory memory,
                                         final byte[] source,
                                         final int offset) throws IOException {
        final int memLen = memory.getLength();
        if (offset < 0) {
            throw new IOException("Negative memory offset: " + offset);
        }
        if ((long) offset + source.length > memLen) {
            throw new IOException(String.format("Image (length=%d) does not fit at offset 0x%X (memory size=%d)",
                    source.length, offset, memLen));
        }

        try {
            for (int i = 0; i < source.length; i++) {
                final long unsigned = source[i] & 0xFFL;
                memory.store(offset + i, unsigned, Sizes.SIZE_8_LOG2);
            }
        } catch (MemoryAccessException mae) {
            throw new IOException("Failed to write to physical memory", mae);
        }
    }
}
