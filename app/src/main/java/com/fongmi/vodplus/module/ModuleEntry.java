package com.fongmi.vodplus.module;

public interface ModuleEntry {
    void attach(ModuleEnvironment environment);
    PageProvider pages();
    String settingsRoute();
    java.util.List<ModuleTab> tabs();
    void close();
}
