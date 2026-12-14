package com.p2p.chat;

/**
 * Non-Application launcher wrapper so the app can run directly from IDEs or classpath without module-path issues.
 */
public final class Launcher {

    private Launcher() {
    }

    public static void main(String[] args) {
        App.main(args);
    }
}
