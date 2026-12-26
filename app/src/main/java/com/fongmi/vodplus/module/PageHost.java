package com.fongmi.vodplus.module;

import android.content.Context;
import android.view.ViewGroup;

public interface PageHost {
    Context context();
    ViewGroup.LayoutParams getLayoutParams();
    void setLayoutParams(ViewGroup.LayoutParams lp);
    void systemBars(int statusColor, int navColor, boolean lightIcons);
}
