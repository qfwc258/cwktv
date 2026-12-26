package org.jmwpower.duojuktv;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

final class KtvLog {
    private static final File LOG = new File("/sdcard/Download/DSH-Go/ktv-audio.log");

    private KtvLog() {}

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
        } catch (Throwable ignored) {
        }
    }
}
