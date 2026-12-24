package com.fongmi.vodplus.module;

import android.os.Bundle;
import android.view.View;

public interface ModulePage {
    String title();
    View createView(PageHost host, Bundle state);
    void onVisible();
    void onHidden();
    void destroy();
    boolean onBack();
}
