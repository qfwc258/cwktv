package com.fongmi.vodplus.host;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.app.AlertDialog;
import android.content.DialogInterface;
import java.io.File;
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
        scheduleAutoUpdateCheck();
    }

    // ── 应用内更新（GitHub Releases + gh-proxy 镜像）──
    private AlertDialog updateProgressDialog;
    private boolean updateDialogShowing;

    private String currentVersionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) { return "0.0.0"; }
    }

    private void scheduleAutoUpdateCheck() {
        if (!AppUpdateManager.shouldAutoCheck(this)) return;
        AppUpdateManager.markAutoChecked(this);
        getWindow().getDecorView().postDelayed(() -> checkUpdate(false), 2500L);
    }

    /** 手动检查更新（遥控菜单键触发）或启动自动检查。 */
    private void checkUpdate(final boolean manual) {
        if (updateDialogShowing || isFinishing() || isDestroyed()) return;
        AppUpdateManager.check(currentVersionName(), (release, error) -> {
            if (isFinishing() || isDestroyed()) return;
            runOnUiThread(() -> {
                if (error != null) {
                    if (manual) toast("检查更新失败：" + AppUpdateManager.friendlyMessage(error));
                    return;
                }
                if (release == null) {
                    if (manual) toast("已是最新版本");
                    return;
                }
                showUpdateDialog(release);
            });
        });
    }

    private void showUpdateDialog(final AppUpdateManager.Release release) {
        updateDialogShowing = true;
        String notes = release.notes == null ? "" : release.notes.trim();
        if (notes.length() > 420) notes = notes.substring(0, 420) + "\n…";
        String msg = "发现新版本 v" + release.version + "\n\n" + notes;
        AlertDialog dialog = new AlertDialog.Builder(this)
            .setTitle("检查更新")
            .setMessage(msg)
            .setPositiveButton("立即更新", (d, w) -> startUpdateDownload(release))
            .setNegativeButton("稍后", null)
            .setOnDismissListener(d -> updateDialogShowing = false)
            .create();
        dialog.setOnShowListener(d -> {
            AlertDialog ad = (AlertDialog) d;
            android.widget.Button ok = ad.getButton(DialogInterface.BUTTON_POSITIVE);
            if (ok != null) ok.requestFocus();
        });
        try { dialog.show(); } catch (Throwable t) { updateDialogShowing = false; }
    }

    private void startUpdateDownload(final AppUpdateManager.Release release) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        box.setPadding(pad, pad, pad, pad);
        TextView label = new TextView(this);
        label.setText("正在下载 v" + release.version + " …");
        label.setTextColor(0xFFF5E9FF);
        label.setTextSize(16f);
        box.addView(label, new LinearLayout.LayoutParams(-1, -2));
        final ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, -2);
        bp.topMargin = pad / 2;
        box.addView(bar, bp);
        updateProgressDialog = new AlertDialog.Builder(this)
            .setTitle("应用内更新")
            .setView(box)
            .setNegativeButton("取消", (d, w) -> { AppUpdateManager.cancelDownload(); })
            .setCancelable(false)
            .create();
        try { updateProgressDialog.show(); } catch (Throwable ignored) {}

        AppUpdateManager.download(this, release, (pct, err) -> runOnUiThread(() -> {
            if (updateProgressDialog != null && updateProgressDialog.isShowing()) bar.setProgress(pct);
        }), (apk, error) -> runOnUiThread(() -> {
            dismissUpdateProgress();
            if (error != null) {
                toast("下载失败：" + AppUpdateManager.friendlyMessage(error));
                return;
            }
            toast("下载完成，开始安装");
            AppUpdateManager.install(this, apk);
        }));
    }

    private void dismissUpdateProgress() {
        try { if (updateProgressDialog != null && updateProgressDialog.isShowing()) updateProgressDialog.dismiss(); }
        catch (Throwable ignored) {}
        updateProgressDialog = null;
    }

    private void toast(String text) {
        try { android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_LONG).show(); }
        catch (Throwable ignored) {}
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_MENU) {
            checkUpdate(true);
            return true;
        }
        return super.onKeyDown(keyCode, event);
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
