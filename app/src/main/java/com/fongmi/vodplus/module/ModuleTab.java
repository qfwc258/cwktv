package com.fongmi.vodplus.module;

public final class ModuleTab {
    public final String route;
    public final String title;
    public final String desktopRoute;
    public final String icon;

    public ModuleTab(String route, String title, String desktopRoute, String icon) {
        this.route = route;
        this.title = title;
        this.desktopRoute = desktopRoute;
        this.icon = icon;
    }
}
