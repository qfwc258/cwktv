package org.jmwpower.duojuktv;

import com.fongmi.vodplus.module.*;
import java.util.Collections;
import java.util.List;

public final class KtvModule implements ModuleEntry, PageProvider {
    public void attach(ModuleEnvironment environment) { Core.env = environment; }
    public PageProvider pages() { return this; }
    public ModulePage create(String route, String instanceId) { return new KtvPage(); }
    public String settingsRoute() { return "home"; }
    public List<ModuleTab> tabs() {
        return Collections.singletonList(new ModuleTab("home", "多聚K歌", "home",
            "M9,18 L9,6 L20,4 L20,16 M9,18 a3,3 0 1,1 -6,0 a3,3 0 1,1 6,0 M20,16 a3,3 0 1,1 -6,0 a3,3 0 1,1 6,0"));
    }
    public void close() { Core.stopServer(); }
}
