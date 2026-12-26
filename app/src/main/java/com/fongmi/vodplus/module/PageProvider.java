package com.fongmi.vodplus.module;

public interface PageProvider {
    ModulePage create(String route, String instanceId);
}
