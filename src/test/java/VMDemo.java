import li.cil.sedna.Sedna;
import me.ajh123.rebooted_computers.simulation.JavaIOViewer;
import me.ajh123.rebooted_computers.simulation.VirtualMachine;

import li.cil.sedna.buildroot.Buildroot;

public class VMDemo {
    public static void main(String[] args) {
        Sedna.initialize();
        VirtualMachine vm = new VirtualMachine(
                Buildroot.getFirmware(),
                Buildroot.getLinuxImage(),
                Buildroot.getRootFilesystem(),
                new JavaIOViewer()
        );
        try {
            vm.initialize();
            vm.start();
            vm.run();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }
}
