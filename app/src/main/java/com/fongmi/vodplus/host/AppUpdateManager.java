package com.fongmi.vodplus.host;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 基于 GitHub Releases 的应用内更新器（纯 JDK，无 androidx 依赖）。
 * 与 .github/workflows/android-build.yml 使用同一发布源 qfwc258/cwktv，
 * 按设备 ABI 精准选择 arm64 / armv7a 安装包，下载走 gh-proxy.com 镜像，
 * 支持断点续传与失败重试，安装前校验包名与 versionCode，防止错装或降级。
 */
public final class AppUpdateManager {
    private static final String TAG = "AppUpdate";
    private static final String LATEST_API = "https://api.github.com/repos/qfwc258/cwktv/releases/latest";
    private static final String GH_PROXY = "https://gh-proxy.com/";
    private static final String PREF = "app_update";
    private static final String KEY_LAST_AUTO_CHECK = "last_auto_check_ms";
    private static final long AUTO_CHECK_INTERVAL_MS = 6L * 60 * 60 * 1000L;
    private static final int DOWNLOAD_RETRIES = 3;
    private static final AtomicBoolean CANCELED = new AtomicBoolean(false);

    public static void cancelDownload() { CANCELED.set(true); }

    public static final class Release {
        public final String version;
        public final String title;
        public final String notes;
        public final String apkUrl;
        public final String fallbackUrl;
        public final String apkName;
        public final long sizeBytes;

        Release(String version, String title, String notes, String apkUrl,
                String fallbackUrl, String apkName, long sizeBytes) {
            this.version = version;
            this.title = title;
            this.notes = notes;
            this.apkUrl = apkUrl;
            this.fallbackUrl = fallbackUrl;
            this.apkName = apkName;
            this.sizeBytes = sizeBytes;
        }
    }

    public interface Callback<T> {
        void onResult(T value, Throwable error);
    }

    private AppUpdateManager() {}

    public static boolean shouldAutoCheck(Context ctx) {
        try {
            long last = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                .getLong(KEY_LAST_AUTO_CHECK, 0L);
            return System.currentTimeMillis() - last >= AUTO_CHECK_INTERVAL_MS;
        } catch (Throwable t) { return false; }
    }

    public static void markAutoChecked(Context ctx) {
        try {
            ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
                .putLong(KEY_LAST_AUTO_CHECK, System.currentTimeMillis()).apply();
        } catch (Throwable ignored) {}
    }

    private static String mirror(String url) {
        return url != null && url.toLowerCase().startsWith("https://github.com/")
            ? GH_PROXY + url : url;
    }

    public static void check(final String currentVersion, final Callback<Release> cb) {
        new Thread(() -> {
            try {
                String payload;
                try { payload = getText(LATEST_API); }
                catch (Throwable first) { payload = getText(GH_PROXY + LATEST_API); }
                JSONObject root = new JSONObject(payload);
                String version = root.optString("tag_name").trim();
                if (version.startsWith("v")) version = version.substring(1);
                int[] picked = selectApk(root.optJSONArray("assets"));
                if (version.isEmpty() || picked == null || compareVersions(version, currentVersion) <= 0) {
                    deliver(cb, null, null);
                } else {
                    JSONArray assets = root.optJSONArray("assets");
                    JSONObject a = assets.optJSONObject(picked[0]);
                    String name = a.optString("name");
                    String url = a.optString("browser_download_url");
                    deliver(cb, new Release(version,
                        root.optString("name"),
                        root.optString("body"),
                        mirror(url), url, name, a.optLong("size", 0L)), null);
                }
            } catch (Throwable e) {
                deliver(cb, null, e);
            }
        }, "update-check").start();
    }

    /** 按设备 ABI 选择 APK：64 位优先 arm64，32 位优先 armv7a，返回 assets 下标。 */
    private static int[] selectApk(JSONArray assets) {
        if (assets == null || assets.length() == 0) return null;
        boolean preferArm64 = false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            for (String abi : Build.SUPPORTED_ABIS) {
                if ("arm64-v8a".equalsIgnoreCase(abi)) { preferArm64 = true; break; }
            }
        }
        String primary = preferArm64 ? "-arm64.apk" : "-armv7a.apk";
        String fallback = preferArm64 ? "-armv7a.apk" : "-arm64.apk";
        int first = -1, second = -1, any = -1;
        for (int i = 0; i < assets.length(); i++) {
            JSONObject a = assets.optJSONObject(i);
            if (a == null) continue;
            String name = a.optString("name");
            String url = a.optString("browser_download_url");
            if (!name.toLowerCase().endsWith(".apk") && !url.toLowerCase().contains(".apk")) continue;
            if (any < 0) any = i;
            if (name.toLowerCase().endsWith(primary)) return new int[]{i};
            if (name.toLowerCase().endsWith(fallback)) second = i;
            else if (first < 0) first = i;
        }
        if (first >= 0) return new int[]{first};
        if (second >= 0) return new int[]{second};
        if (any >= 0) return new int[]{any};
        return null;
    }

    public static void download(final Activity activity, final Release release,
                                final Callback<File> cb) {
        download(activity, release, null, cb);
    }

    public static void download(final Activity activity, final Release release,
                                final Callback<Integer> progress, final Callback<File> cb) {
        CANCELED.set(false);
        new Thread(() -> {
            try {
                File dir = new File(activity.getExternalCacheDir() != null
                    ? activity.getExternalCacheDir() : activity.getCacheDir(), "updates");
                if (!dir.mkdirs() && !dir.isDirectory()) throw new IOException("无法创建下载目录");
                final File target = new File(dir, "duojuktv-v" + release.version + ".apk");
                final File partial = new File(dir, target.getName() + ".download");
                List<String> urls = new ArrayList<>();
                urls.add(release.apkUrl);
                if (release.fallbackUrl != null && !release.fallbackUrl.isEmpty()
                    && !release.fallbackUrl.equals(release.apkUrl)) urls.add(release.fallbackUrl);
                Throwable last = null;
                for (int attempt = 1; attempt <= DOWNLOAD_RETRIES; attempt++) {
                    String url = urls.get((attempt - 1) % urls.size());
                    try {
                        downloadOnce(url, release.sizeBytes, partial, progress);
                        last = null;
                        break;
                    } catch (Throwable e) {
                        if (CANCELED.get()) throw new IOException("已取消下载");
                        last = e;
                        Log.w(TAG, "下载第 " + attempt + " 次失败 " + url, e);
                        if (attempt < DOWNLOAD_RETRIES) Thread.sleep(600L * attempt);
                    }
                }
                if (CANCELED.get()) throw new IOException("已取消下载");
                if (last != null) throw last;
                if (partial.length() < 1_000_000L) throw new IOException("下载的安装包不完整");
                // 校验 APK 头
                try (InputStream in = new java.io.FileInputStream(partial)) {
                    if (in.read() != 'P' || in.read() != 'K') throw new IOException("下载内容不是 APK");
                }
                PackageInfo info = activity.getPackageManager()
                    .getPackageArchiveInfo(partial.getAbsolutePath(), 0);
                if (info == null || !info.packageName.equals(activity.getPackageName())) {
                    throw new IOException("安装包应用标识不匹配");
                }
                PackageInfo installed = activity.getPackageManager()
                    .getPackageInfo(activity.getPackageName(), 0);
                if (info.versionCode <= installed.versionCode) {
                    throw new IOException("安装包版本低于当前版本（" + info.versionCode
                        + " <= " + installed.versionCode + "）");
                }
                if (target.exists()) target.delete();
                if (!partial.renameTo(target)) throw new IOException("无法保存安装包");
                deliver(cb, target, null);
            } catch (Throwable e) {
                deliver(cb, null, e);
            }
        }, "update-download").start();
    }

    private static void downloadOnce(String url, long expectedSize, File partial,
                                     final Callback<Integer> progress) throws IOException {
        long existing = partial.isFile() ? partial.length() : 0L;
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(15_000);
        conn.setReadTimeout(60_000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "DuoJuKTV");
        if (existing > 0L && (expectedSize <= 0L || existing < expectedSize)) {
            conn.setRequestProperty("Range", "bytes=" + existing + "-");
        }
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) throw new IOException("下载失败：HTTP " + code);
            boolean append = code == HttpURLConnection.HTTP_PARTIAL && existing > 0L;
            long total = append ? existing + headerLen(conn) : headerLen(conn);
            if (!append) partial.delete();
            try (InputStream in = conn.getInputStream();
                 FileOutputStream out = new FileOutputStream(partial, append)) {
                byte[] buf = new byte[128 * 1024];
                int n;
                long done = append ? existing : 0L;
                int lastPct = -1;
                while ((n = in.read(buf)) > 0) {
                    if (CANCELED.get()) throw new IOException("已取消下载");
                    out.write(buf, 0, n);
                    done += n;
                    if (progress != null && total > 0L) {
                        int pct = (int) Math.min(100L, done * 100L / total);
                        if (pct != lastPct) { lastPct = pct; progress.onResult(pct, null); }
                    }
                }
                out.getFD().sync();
            }
        } finally {
            conn.disconnect();
        }
    }

    private static long headerLen(HttpURLConnection conn) {
        try { return Long.parseLong(conn.getHeaderField("Content-Length")); }
        catch (Throwable t) { return -1L; }
    }

    public static void install(Activity activity, File apk) {
        try {
            Uri uri = new Uri.Builder()
                .scheme("content")
                .authority(UpdateFileProvider.AUTHORITY)
                .path("/update/" + apk.getName())
                .build();
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            }
            activity.startActivity(intent);
        } catch (Throwable e) {
            Log.e(TAG, "安装更新失败", e);
        }
    }

    public static String friendlyMessage(Throwable e) {
        if (e instanceof SocketTimeoutException) return "连接更新服务器超时，请检查网络后重试";
        if (e instanceof UnknownHostException) return "无法连接更新服务器，请检查网络";
        if (e instanceof IOException) return "网络异常：" + (e.getMessage() == null ? "请稍后重试" : e.getMessage());
        return e.getMessage() == null ? "检查更新失败" : e.getMessage();
    }

    public static int compareVersions(String left, String right) {
        String[] a = left.replaceFirst("^v", "").split("[^0-9]+");
        String[] b = right.replaceFirst("^v", "").split("[^0-9]+");
        for (int i = 0; i < Math.max(a.length, b.length); i++) {
            int x = i < a.length && !a[i].isEmpty() ? parseInt(a[i]) : 0;
            int y = i < b.length && !b[i].isEmpty() ? parseInt(b[i]) : 0;
            if (x != y) return Integer.compare(x, y);
        }
        return 0;
    }

    private static int parseInt(String s) {
        try { return Integer.parseInt(s); } catch (Throwable t) { return 0; }
    }

    private static String getText(String url) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(10_000);
        conn.setReadTimeout(20_000);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("Accept", "application/vnd.github+json");
        conn.setRequestProperty("User-Agent", "DuoJuKTV");
        try {
            int code = conn.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException(code == 403
                    ? "更新服务访问频次已达上限，请稍后重试" : "检查更新失败：HTTP " + code);
            }
            try (InputStream in = conn.getInputStream()) {
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                return new String(bos.toByteArray(), "UTF-8");
            }
        } finally {
            conn.disconnect();
        }
    }

    private static <T> void deliver(final Callback<T> cb, final T value, final Throwable error) {
        if (cb != null) cb.onResult(value, error);
    }
}
