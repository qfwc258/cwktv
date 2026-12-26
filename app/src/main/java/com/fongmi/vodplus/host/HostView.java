package com.fongmi.vodplus.host;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.view.View;
import android.view.Window;
import android.widget.FrameLayout;
import com.fongmi.vodplus.module.PageHost;

final class HostView extends FrameLayout implements PageHost {
    HostView(Context context) {
        super(context);
        setBackgroundColor(Color.BLACK);
    }

    @Override public Context context() { return getContext(); }

    @Override public void systemBars(int statusColor, int navColor, boolean lightIcons) {
        Context c = getContext();
        if (!(c instanceof Activity)) return;
        Activity act = (Activity) c;
        try {
            Window win = act.getWindow();
            win.setStatusBarColor(statusColor);
            win.setNavigationBarColor(navColor);
            View decor = win.getDecorView();
            int flags = decor.getSystemUiVisibility();
            int mask = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
            if (lightIcons) flags |= mask; else flags &= ~mask;
            decor.setSystemUiVisibility(flags);
        } catch (Throwable ignored) {}
    }
}
