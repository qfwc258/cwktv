package org.jmwpower.duojuktv;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

final class KtvLog {
    private static final File LOG = new File("/sdcard/Download/DSH-Go/ktv-audio.log");
    private static final int MAX_LINES = 600;
    private static int writeCount;

    private KtvLog() {}

    /** 读取最近日志（用于界面诊断展示与导出），最多保留末尾 maxLines 行。 */
    static String tail(int maxLines) {
        java.util.List<String> lines = new java.util.ArrayList<>();
        try {
            if (!LOG.isFile()) return "";
            java.io.BufferedReader r = new java.io.BufferedReader(new java.io.FileReader(LOG));
            String line;
            while ((line = r.readLine()) != null) lines.add(line);
            r.close();
        } catch (Throwable ignored) {}
        int from = Math.max(0, lines.size() - maxLines);
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < lines.size(); i++) sb.append(lines.get(i)).append('\n');
        return sb.toString();
    }

    /** 导出诊断日志到 Download 目录，返回导出文件路径，失败返回空串。 */
    static String export() {
        try {
            String content = "多聚K歌 诊断日志\n时间：" + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(new Date())
                + "\n设备：" + android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL
                + " / Android " + android.os.Build.VERSION.RELEASE + " (API " + android.os.Build.VERSION.SDK_INT + ")\n"
                + "========================================\n" + tail(MAX_LINES);
            File out = new File("/sdcard/Download/DSH-Go/多聚K歌-诊断日志.txt");
            File parent = out.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            java.io.FileWriter w = new java.io.FileWriter(out, false);
            try { w.write(content); } finally { w.close(); }
            return out.getAbsolutePath();
        } catch (Throwable t) { return ""; }
    }

    static synchronized void d(String msg) {
        String line;
        try {
            line = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT).format(new Date()) + " " + msg;
        } catch (Throwable t) {
            line = String.valueOf(msg);
        }
        try {
            android.util.Log.d("DuoJuKtv", line);
        } catch (Throwable ignored) {
        }
        try {
            File parent = LOG.getParentFile();
            if (parent != null && !parent.exists()) parent.mkdirs();
            FileWriter w = new FileWriter(LOG, true);
            try {
                w.write(line);
                w.write('\n');
            } finally {
                w.close();
            }
            // 控制在 600 行内，避免长期运行日志无限膨胀
            if (++writeCount >= 60) {
                writeCount = 0;
                if (LOG.length() > 128 * 1024) {
                    String kept = tail(MAX_LINES);
                    FileWriter tw = new FileWriter(LOG, false);
                    try { tw.write(kept); } finally { tw.close(); }
                }
            }
        } catch (Throwable ignored) {
        }
    }

    static String clear() {
        try {
            FileWriter w = new FileWriter(LOG, false);
            w.close();
            return "已清空诊断日志";
        } catch (Throwable t) { return "清空失败：" + t.getMessage(); }
    }
}
