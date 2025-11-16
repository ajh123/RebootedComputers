package me.ajh123.rebooted_computers.simulation;

import java.io.IOException;

public interface UARTViewer {
    boolean hasInput() throws IOException;
    byte dequeueInput() throws IOException;
    void putChar(char c);
}
