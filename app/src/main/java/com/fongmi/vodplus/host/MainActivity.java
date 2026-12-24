package com.fongmi.vodplus.host;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import com.fongmi.vodplus.module.ModuleEntry;
import com.fongmi.vodplus.module.ModulePage;
import org.jmwpower.duojuktv.KtvModule;

/** 独立 App 宿主：只承载「多聚K歌」一个 KtvPage。 */
public final class MainActivity extends Activity {
    private HostView host;
    private ModuleEntry module;
    private ModulePage page;
    private boolean created;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        host = new HostView(this);
        setContentView(host, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        HostEnvironment env = new HostEnvironment(this);
        module = new KtvModule();
        module.attach(env);
        if (module.pages() != null) {
            page = module.pages().create("home", "main");
            if (page != null) {
                View v = page.createView(host, null);
                if (v != null) {
                    ViewGroup parent = (ViewGroup) v.getParent();
                    if (parent != null) parent.removeView(v);
                    host.addView(v, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                    created = true;
                }
            }
        }
        maybeAskAllFiles();
    }

    private void maybeAskAllFiles() {
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                if (!Environment.isExternalStorageManager()) {
                    boolean asked = getSharedPreferences("duojuktv_host", MODE_PRIVATE)
                        .getBoolean("allFilesAsked", false);
                    if (!asked) {
                        getSharedPreferences("duojuktv_host", MODE_PRIVATE).edit()
                            .putBoolean("allFilesAsked", true).apply();
                        Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
                        i.setData(Uri.parse("package:" + getPackageName()));
                        startActivity(i);
                    }
                }
            }
        } catch (Throwable ignored) {}
    }

    @Override protected void onResume() {
        super.onResume();
        if (created && page != null) {
            try { page.onVisible(); } catch (Throwable ignored) {}
        }
    }

    @Override protected void onPause() {
        if (created && page != null) {
            try { page.onHidden(); } catch (Throwable ignored) {}
        }
        super.onPause();
    }

    @Override public void onBackPressed() {
        if (created && page != null) {
            boolean handled = false;
            try { handled = page.onBack(); } catch (Throwable ignored) {}
            if (handled) return;
        }
        super.onBackPressed();
    }

    @Override protected void onDestroy() {
        if (created && page != null) {
            try { page.destroy(); } catch (Throwable ignored) {}
        }
        if (module != null) {
            try { module.close(); } catch (Throwable ignored) {}
        }
        super.onDestroy();
    }
}
