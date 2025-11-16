package me.ajh123.rebooted_computers.simulation;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;

public class JavaIOViewer implements UARTViewer {
    private final BufferedReader br;

    public JavaIOViewer() {
        InputStreamReader isr = new InputStreamReader(System.in);
        this.br = new BufferedReader(isr);
    }

    @Override
    public boolean hasInput() throws IOException {
        return br.ready();
    }

    @Override
    public byte dequeueInput() throws IOException {
        return (byte) br.read();
    }

    @Override
    public void putChar(char c) {
        System.out.print(c);
    }
}
