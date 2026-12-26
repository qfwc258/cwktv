package com.fongmi.vodplus.module;

public final class NativeLibraries {
    private NativeLibraries() {}

    public static void loadLibrary(String name) {
        System.loadLibrary(name);
    }
}
