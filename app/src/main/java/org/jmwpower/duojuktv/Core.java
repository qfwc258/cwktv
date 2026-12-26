package org.jmwpower.duojuktv;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.util.Base64;
import com.fongmi.vodplus.module.ModuleEnvironment;
import com.google.zxing.BarcodeFormat;
import com.google.zxing.common.BitMatrix;
import com.google.zxing.qrcode.QRCodeWriter;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.json.*;

final class Core {
    static ModuleEnvironment env;
    static final int PORT = 6889;
    static final List<Runnable> listeners = new CopyOnWriteArrayList<>();
    static final List<Song> queue = new ArrayList<>();
    static Song current;
    static long lastPosMs;
    static long resumePosMs;
    static volatile boolean publicBroadcast;
    private static final LinkedHashSet<String> publicRecent = new LinkedHashSet<>();
    static String status = "未播放";
    static boolean playing;
    static boolean vocalOriginal = true;
    static int volume = 80;
    static boolean muted;
    static int tone;
    static String command = "";
    static long commandAt;
    private static ServerSocket server;
    private static SQLiteDatabase db;
    private static String dbPath = "";
    private static String songTable = "song";
    private static Map<String, String> cols = new HashMap<>();
    private static boolean singerLoaded;
    private static String singerKey = "";
    private static final List<SingerEntry> singerEntries = new ArrayList<>();
    private static final Map<String, SingerEntry> singerIndex = new HashMap<>();
    private static boolean metaLoaded;
    private static String metaKey = "";
    private static final Map<String, String> langNameById = new HashMap<>();
    private static final Map<String, List<String>> langIdsByName = new HashMap<>();
    private static final Map<String, String> typeNameById = new HashMap<>();
    private static final Map<String, String> typeIdByName = new HashMap<>();
    private static final Map<String, List<String>> categoryTypeIds = new HashMap<>();
    private static final Map<String, String> categoryNameById = new HashMap<>();
    private static final List<String> categoryListCache = new ArrayList<>();
    private static final String[] STD_LANGS = {"国语", "粤语", "闽南语", "英语", "日语", "韩语"};
    static final String[] URL_COLS = {"url", "play_url", "playurl", "song_url", "mv_url", "video_url",
        "media_url", "ktv_url", "download_url", "link", "href", "address", "src", "source",
        "file_url", "file_path", "filepath", "local_path", "file", "filename", "path"};
    private static final String PLAY_URL = "http://song.mysoto.cc/lycoosong/client/v5/song/query/url";
    private static final String[] DB_BASES = {"http://song.mysoto.cc/lycoosong/", "http://song.mysoto.net/lycoosong/"};
    private static final String DB_API = "client/v5/app_db_version/latest";
    private static final String AES_KEY = "K2q3kuCJEJex1RvkrmGUX4SnTWNeLprp";
    private static final String UA = "okhttp/3.8.0";
    private static final String VAL_MAC = "0A0ADB298C24";
    private static final String VAL_SN = "n70LMjY7fCa8OBCO8Y";
    private static final String VAL_SALT = "-1469574415";
    private static final String VAL_SECRET = "MYSOTO_BOOMING";
    private static final String VAL_KEY = "wojiubugaosunimenglalisadeyauoei";
    private static final String VAL_IV = "nglalisadeyanlei";
    private static final Object VAL_LOCK = new Object();
    private static final Map<Long, String> URL_CACHE = new HashMap<>();
    private static final Map<Long, Long> URL_CACHE_EXP = new HashMap<>();
    private static final Pattern JSON_DATA = Pattern.compile("\"data\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static String valCache = "";
    private static long valExp;

    static final class Song {
        String number = "", name = "", singer = "", lang = "", type = "", url = "";
        String path = "", diskId = "", prefix = "";
        int hot;
        JSONObject json() {
            JSONObject o = new JSONObject();
            try {
                o.put("number", number); o.put("name", name); o.put("singer", singer);
                o.put("lang", lang); o.put("type", type); o.put("hot", hot); o.put("url", url);
            } catch (Exception ignored) {}
            return o;
        }
    }

    static Context ctx() { return env.context(); }
    static SharedPreferences prefs() { return ctx().getSharedPreferences("duojuktv", Context.MODE_PRIVATE); }
    static void notifyChange() { for (Runnable r : listeners) { try { r.run(); } catch (Exception ignored) {} } }
    static void sendCommand(String c) { command = c; commandAt = System.currentTimeMillis(); notifyChange(); }

    static String currentTable() { return songTable; }
    static List<String> urlFields() {
        List<String> out = new ArrayList<>();
        for (String n : URL_COLS) if (cols.containsKey(n)) out.add(cols.get(n));
        return out;
    }
    private static String detectTable(SQLiteDatabase d) {
        List<String> tables = new ArrayList<>();
        try {
            Cursor c = d.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null);
            while (c.moveToNext()) tables.add(c.getString(0));
            c.close();
        } catch (Exception ignored) {}
        String[] pref = {"song", "songs", "ktv_song", "song_list", "music", "ktv", "media"};
        for (String p : pref) for (String t : tables) if (t.equalsIgnoreCase(p)) return t;
        for (String t : tables) {
            if (t.startsWith("sqlite_") || t.equalsIgnoreCase("singer") || t.equalsIgnoreCase("song_type")) continue;
            try {
                Cursor c = d.rawQuery("PRAGMA table_info(\"" + t.replace("\"", "") + "\")", null);
                boolean hasName = false;
                while (c.moveToNext()) {
                    String n = c.getString(1).toLowerCase(Locale.ROOT);
                    if (n.equals("name") || n.equals("title") || n.equals("song_name")) hasName = true;
                }
                c.close();
                if (hasName) return t;
            } catch (Exception ignored) {}
        }
        return "";
    }
    static long validateDb(File f) {
        if (f == null || !f.isFile() || f.length() < 1024) return -1;
        SQLiteDatabase d = null;
        try {
            d = SQLiteDatabase.openDatabase(f.getAbsolutePath(), null,
                SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
            String table = detectTable(d);
            if (table.isEmpty()) return -1;
            Cursor c = d.rawQuery("SELECT COUNT(*) FROM \"" + table.replace("\"", "") + "\"", null);
            long n = c.moveToFirst() ? c.getLong(0) : 0;
            c.close();
            return n;
        } catch (Exception e) { return -1; }
        finally { if (d != null) try { d.close(); } catch (Exception ignored) {} }
    }
    private static boolean tryOpen(File f) {
        if (f == null || !f.isFile() || f.length() < 1024) return false;
        try {
            SQLiteDatabase d = SQLiteDatabase.openDatabase(f.getAbsolutePath(), null,
                SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
            String table = detectTable(d);
            if (table.isEmpty()) { d.close(); return false; }
            Cursor c = d.rawQuery("SELECT COUNT(*) FROM \"" + table.replace("\"", "") + "\"", null);
            long n = c.moveToFirst() ? c.getLong(0) : 0;
            c.close();
            if (n <= 0) { d.close(); return false; }
            if (db != null) try { db.close(); } catch (Exception ignored) {}
            db = d; dbPath = f.getAbsolutePath(); songTable = table; loadCols();
            resetCaches();
            logCatalogDiag();
            prefs().edit().putString("dbPath", dbPath).putBoolean("dbReset", false).apply();
            return true;
        } catch (Exception e) { return false; }
    }
    static synchronized String useDbPath(String path) throws Exception {
        File f = new File(path == null ? "" : path.trim());
        if (!f.isFile()) throw new Exception("文件不存在：" + f.getAbsolutePath());
        long n = validateDb(f);
        if (n < 0) throw new Exception("不是可识别的歌曲库（无 song 等歌曲表）： " + f.getName());
        if (db != null && f.getAbsolutePath().equals(dbPath)) return dbPath + "（" + n + " 首）";
        if (db != null) { try { db.close(); } catch (Exception ignored) {} db = null; }
        if (!tryOpen(f)) throw new Exception("打开歌曲库失败（权限或文件损坏）：" + f.getAbsolutePath());
        notifyChange();
        return dbPath + "（表 " + songTable + "，" + n + " 首）";
    }
    static synchronized String importDb(String path, java.util.function.Consumer<String> progress) throws Exception {
        File src = new File(path == null ? "" : path.trim());
        if (!src.isFile()) throw new Exception("文件不存在：" + src.getAbsolutePath());
        long n = validateDb(src);
        if (n <= 0) throw new Exception("不是可识别的歌曲库（无 song 等歌曲表）： " + src.getName());
        File dir = new File(ctx().getFilesDir(), "ktv"); dir.mkdirs();
        File dest = new File(dir, "song.db");
        if (src.getAbsolutePath().equals(dest.getAbsolutePath())) return useDbPath(dest.getAbsolutePath());
        File part = new File(dir, "song.db.importing");
        long total = src.length(), done = 0;
        try (InputStream in = new FileInputStream(src); OutputStream out = new FileOutputStream(part)) {
            byte[] buf = new byte[262144]; int r;
            while ((r = in.read(buf)) > 0) {
                out.write(buf, 0, r); done += r;
                if (progress != null) progress.accept("读取曲库 " + (done / 1048576) + "MB / " + (total / 1048576) + "MB");
            }
        }
        if (validateDb(part) <= 0) { part.delete(); throw new Exception("导入校验失败，源文件可能不完整"); }
        if (db != null) { try { db.close(); } catch (Exception ignored) {} db = null; }
        if (dest.exists()) dest.delete();
        if (!part.renameTo(dest)) { part.delete(); throw new Exception("曲库落盘失败"); }
        String r = useDbPath(dest.getAbsolutePath());
        return "曲库就绪：" + r;
    }
    static List<File> scanCandidates() {
        LinkedHashMap<String, File> found = new LinkedHashMap<>();
        String[] dirs = {"/storage/emulated/0/Download", "/storage/emulated/0/Downloads",
            "/storage/emulated/0/Documents", "/storage/emulated/0/ktv", "/storage/emulated/0/KTV",
            "/storage/emulated/0/KTV/database", "/storage/emulated/0", "/sdcard/Download", "/sdcard"};
        for (String p : dirs) scanDir(new File(p), 0, found);
        File files = ctx().getFilesDir();
        scanDir(files, 0, found);
        if (files.getParentFile() != null) scanDir(new File(files.getParentFile(), "files"), 0, found);
        List<File> out = new ArrayList<>();
        for (File f : found.values()) if (validateDb(f) > 0) out.add(f);
        out.sort((a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        return out;
    }
    private static void scanDir(File dir, int depth, Map<String, File> found) {
        if (dir == null || depth > 2 || found.size() > 200) return;
        File[] list = null;
        try { list = dir.listFiles(); } catch (Exception ignored) {}
        if (list == null) return;
        for (File f : list) {
            String n = f.getName().toLowerCase(Locale.ROOT);
            if (f.isDirectory()) {
                if (!n.startsWith(".") && !n.equals("android")) scanDir(f, depth + 1, found);
            } else if (n.endsWith(".db") || n.endsWith(".sqlite") || n.endsWith(".sqlite3")) {
                found.put(f.getAbsolutePath(), f);
            }
        }
    }
    static synchronized String openDb() {
        if (db != null && db.isOpen()) return dbPath;
        if (prefs().getBoolean("dbReset", false)) return "";
        List<File> cand = new ArrayList<>();
        String saved = prefs().getString("dbPath", "");
        if (!saved.isEmpty()) cand.add(new File(saved));
        File files = ctx().getFilesDir();
        cand.add(new File(files, "ktv/song.db"));
        cand.add(new File(files, "song.db"));
        if (files.getParentFile() != null) cand.add(new File(files.getParentFile(), "files/song.db"));
        String[] ext = {"/storage/emulated/0/Download/song.db", "/storage/emulated/0/Downloads/song.db",
            "/storage/emulated/0/Documents/song.db", "/storage/emulated/0/ktv/song.db",
            "/storage/emulated/0/KTV/song.db", "/sdcard/Download/song.db"};
        for (String p : ext) cand.add(new File(p));
        for (File f : cand) if (tryOpen(f)) return dbPath;
        return "";
    }

    private static void resetCaches() {
        publicRecent.clear();
        singerLoaded = false; singerKey = ""; singerEntries.clear(); singerIndex.clear();
        metaLoaded = false; metaKey = "";
        langNameById.clear(); langIdsByName.clear();
        typeNameById.clear(); typeIdByName.clear();
        categoryTypeIds.clear(); categoryNameById.clear(); categoryListCache.clear();
    }
    private static void loadCols() {
        cols.clear();
        Cursor c = db.rawQuery("PRAGMA table_info(\"" + songTable.replace("\"", "") + "\")", null);
        while (c.moveToNext()) cols.put(c.getString(1).toLowerCase(Locale.ROOT), c.getString(1));
        c.close();
    }
    private static String col(String... names) {
        for (String n : names) if (cols.containsKey(n)) return "\"" + cols.get(n) + "\"";
        return null;
    }

    /** 打开曲库时记录真实表结构与编号样本到诊断日志，便于定位「编号不是数字」类问题。 */
    private static void logCatalogDiag() {
        try {
            StringBuilder sb = new StringBuilder("曲库自检: 表=").append(songTable)
                .append(" 列=[").append(String.join(",", cols.keySet())).append("]");
            String cNum = col("number", "id", "song_id", "code");
            String cName = col("name", "title", "song_name");
            sb.append(" 编号列=").append(cNum == null ? "无" : cNum.replace("\"", ""))
              .append(" 歌名列=").append(cName == null ? "无" : cName.replace("\"", ""));
            String cPath = col("path"), cDisk = col("disk_id"), cPrefix = col("filename_prefix");
            String cFn = col("filename");
            String sel = (cNum == null ? "rowid" : cNum) + " AS n," + (cName == null ? "''" : cName) + " AS t"
                + "," + (cPath == null ? "''" : cPath) + " AS pa"
                + "," + (cDisk == null ? "''" : cDisk) + " AS di"
                + "," + (cPrefix == null ? "''" : cPrefix) + " AS pr"
                + "," + (cFn == null ? "''" : cFn) + " AS fn";
            Cursor c = db.rawQuery("SELECT " + sel + " FROM \"" + songTable.replace("\"", "") + "\" LIMIT 5", null);
            sb.append(" 样本=[");
            while (c.moveToNext()) {
                String n = str(c, 0), t = str(c, 1);
                sb.append("{编号=").append(n).append(",歌名=").append(t)
                  .append(",可解析=").append(builtinNumberOf(n) >= 0)
                  .append(",path=").append(str(c, 2))
                  .append(",disk=").append(str(c, 3))
                  .append(",prefix=").append(str(c, 4))
                  .append(",filename=").append(str(c, 5)).append("}");
            }
            c.close();
            sb.append("]");
            KtvLog.d(sb.toString());
            // 列出候选媒体目录中是否存在 .ts/.ls 文件，帮助定位本地曲库文件位置
            for (File base : localDirs()) {
                File[] top = base.listFiles();
                if (top == null) continue;
                int media = 0; String sample = "";
                for (File f : top) {
                    if (f.isFile()) {
                        String nm = f.getName().toLowerCase(Locale.ROOT);
                        if (nm.endsWith(".ts") || nm.endsWith(".ls") || nm.endsWith(".mkv") || nm.endsWith(".mp4")) {
                            media++; if (sample.isEmpty()) sample = f.getName();
                        }
                    }
                }
                if (media > 0) KtvLog.d("媒体目录探测: " + base.getAbsolutePath() + " 根层媒体文件=" + media + " 例=" + sample);
            }
        } catch (Throwable t) {
            KtvLog.d("曲库自检异常: " + t);
        }
    }

    /** 供诊断面板显示当前曲库编号识别情况的一行摘要。 */
    static String catalogDiagLine() {
        try {
            String cNum = col("number", "id", "song_id", "code");
            String sample = "";
            Cursor c = db == null ? null : db.rawQuery(
                "SELECT " + (cNum == null ? "rowid" : cNum) + " FROM \"" + songTable.replace("\"", "") + "\" LIMIT 3", null);
            if (c != null) {
                StringBuilder sb = new StringBuilder();
                while (c.moveToNext()) { if (sb.length() > 0) sb.append("/"); sb.append(str(c, 0)); }
                c.close();
                sample = sb.toString();
            }
            String first = sample.split("/").length > 0 ? sample.split("/")[0] : "";
            return "曲库=" + songTable + "｜编号列=" + (cNum == null ? "无" : cNum.replace("\"", ""))
                + "｜样本=" + sample + "｜可解析=" + (builtinNumberOf(first) >= 0);
        } catch (Throwable t) { return "曲库自检异常：" + t.getMessage(); }
    }
    static synchronized String rescanDb() {
        if (db != null) { try { db.close(); } catch (Exception ignored) {} db = null; }
        prefs().edit().putBoolean("dbReset", false).apply();
        dbPath = ""; songTable = "song"; cols.clear();
        resetCaches();
        try {
            for (File f : scanCandidates()) {
                if (tryOpen(f)) { notifyChange(); return dbPath; }
            }
        } catch (Exception ignored) {}
        String p = openDb();
        notifyChange();
        return p;
    }
    static boolean hasDb() { return !openDb().isEmpty(); }
    static long songCount() {
        if (!hasDb()) return 0;
        try { Cursor c = db.rawQuery("SELECT COUNT(*) FROM \"" + songTable.replace("\"", "") + "\"", null);
            long n = c.moveToFirst() ? c.getLong(0) : 0; c.close(); return n;
        } catch (Exception e) { return 0; }
    }

    static List<Song> query(String where, String[] args, String order, int limit, int offset) {
        List<Song> out = new ArrayList<>();
        if (!hasDb()) return out;
        String cNum = col("number", "id", "song_id", "code");
        String cName = col("name", "title", "song_name");
        String cSinger = col("singer_names", "singer", "singer_name", "artist");
        String cLang = col("language_id", "language", "lang");
        String cType = col("type_id", "type", "category");
        String cHot = col("temperature", "hot", "play_count", "count");
        List<String> urlCols = new ArrayList<>();
        for (String n : URL_COLS) { String c = col(n); if (c != null) urlCols.add(c); }
        String cPath = col("path"), cDisk = col("disk_id"), cPrefix = col("filename_prefix");
        String sel = (cNum == null ? "rowid" : cNum) + " AS n," + (cName == null ? "''" : cName) + " AS t,"
            + (cSinger == null ? "''" : cSinger) + " AS s," + (cLang == null ? "''" : cLang) + " AS l,"
            + (cType == null ? "''" : cType) + " AS y," + (cHot == null ? "0" : cHot) + " AS h";
        for (int i = 0; i < urlCols.size(); i++) sel += "," + urlCols.get(i) + " AS u" + i;
        if (urlCols.isEmpty()) sel += ",'' AS u0";
        int urlBase = 6, extra = urlCols.isEmpty() ? 1 : urlCols.size();
        int idxPath = cPath == null ? -1 : urlBase + extra;
        int idxDisk = cDisk == null ? -1 : idxPath + (cPath == null ? 0 : 1);
        int idxPrefix = cPrefix == null ? -1 : idxDisk + (cDisk == null ? 0 : 1);
        if (cPath != null) sel += "," + cPath + " AS p";
        if (cDisk != null) sel += "," + cDisk + " AS d";
        if (cPrefix != null) sel += "," + cPrefix + " AS f";
        String w = andBase(where);
        String sql = "SELECT " + sel + " FROM \"" + songTable.replace("\"", "") + "\""
            + (w.isEmpty() ? "" : " WHERE " + w)
            + (order == null || order.isEmpty() ? "" : " ORDER BY " + order)
            + " LIMIT " + limit + " OFFSET " + offset;
        try {
            Cursor c = db.rawQuery(sql, args);
            while (c.moveToNext()) {
                Song s = new Song();
                s.number = str(c, 0); s.name = str(c, 1); s.singer = str(c, 2);
                s.lang = langName(str(c, 3)); s.type = str(c, 4);
                try { s.hot = c.getInt(5); } catch (Exception ignored) {}
                s.url = "";
                for (int i = 6; i < urlBase + extra; i++) {
                    String v = str(c, i);
                    if (!v.isEmpty()) { s.url = v; break; }
                }
                if (idxPath >= 0) s.path = str(c, idxPath);
                if (idxDisk >= 0) s.diskId = str(c, idxDisk);
                if (idxPrefix >= 0) s.prefix = str(c, idxPrefix);
                if (!s.name.isEmpty()) out.add(s);
            }
            c.close();
        } catch (Exception ignored) {}
        return out;
    }
    private static String str(Cursor c, int i) {
        try { String v = c.getString(i); return v == null ? "" : v.trim(); }
        catch (Exception e) { return ""; }
    }
    static String langName(String v) {
        String key = v == null ? "" : v.trim();
        synchronized (Core.class) {
            if (!metaLoaded) ensureMetaLocked();
            String n = langNameById.get(key);
            return n == null || n.isEmpty() ? "其他" : n;
        }
    }
    private static boolean isStdLang(String name) {
        for (String s : STD_LANGS) if (s.equals(name)) return true;
        return false;
    }
    private static void ensureMetaLocked() {
        String key = dbPath + "|" + songTable;
        if (metaLoaded && key.equals(metaKey)) return;
        metaKey = key; metaLoaded = true;
        langNameById.clear(); langIdsByName.clear();
        typeNameById.clear(); typeIdByName.clear();
        categoryTypeIds.clear(); categoryNameById.clear(); categoryListCache.clear();
        if (!hasDb()) return;
        try {
            if (hasTable("song_language")) {
                Cursor c = db.rawQuery("SELECT id, name FROM song_language", null);
                while (c.moveToNext()) {
                    String id = str(c, 0), nm = str(c, 1);
                    if (id.isEmpty() || nm.isEmpty()) continue;
                    langNameById.put(id, nm);
                    List<String> ids = langIdsByName.get(nm);
                    if (ids == null) { ids = new ArrayList<>(); langIdsByName.put(nm, ids); }
                    ids.add(id);
                }
                c.close();
            }
        } catch (Exception ignored) {}
        if (langIdsByName.isEmpty()) {
            String[][] fb = {{"国语", "1"}, {"粤语", "2"}, {"闽南语", "3"}, {"英语", "4"}, {"日语", "5"}, {"韩语", "6"}};
            for (String[] m : fb) {
                langNameById.put(m[1], m[0]);
                langIdsByName.put(m[0], new ArrayList<>(Collections.singletonList(m[1])));
            }
        }
        boolean hasCat = false;
        try {
            if (hasTable("song_category")) {
                Cursor c = db.rawQuery("SELECT id, name FROM song_category ORDER BY id", null);
                while (c.moveToNext()) {
                    String id = str(c, 0), nm = str(c, 1);
                    if (id.isEmpty() || nm.isEmpty()) continue;
                    categoryNameById.put(id, nm);
                    if (!categoryListCache.contains(nm)) categoryListCache.add(nm);
                    hasCat = true;
                }
                c.close();
            }
        } catch (Exception ignored) {}
        try {
            if (hasTable("song_type")) {
                List<String> tcols = tableCols("song_type");
                boolean hasCategoryCol = tcols.contains("category_id");
                Cursor c = db.rawQuery("SELECT id, name" + (hasCategoryCol ? ", category_id" : "") + " FROM song_type ORDER BY id", null);
                while (c.moveToNext()) {
                    String id = str(c, 0), nm = str(c, 1);
                    if (id.isEmpty() || nm.isEmpty()) continue;
                    typeNameById.put(id, nm);
                    if (!typeIdByName.containsKey(nm)) typeIdByName.put(nm, id);
                    if (hasCategoryCol) {
                        String catId = str(c, 2);
                        String cat = categoryNameById.get(catId);
                        if (cat != null) {
                            List<String> ids = categoryTypeIds.get(cat);
                            if (ids == null) { ids = new ArrayList<>(); categoryTypeIds.put(cat, ids); }
                            ids.add(id);
                        }
                    }
                }
                c.close();
                if (!hasCat) {
                    for (String nm : typeIdByName.keySet()) if (!categoryListCache.contains(nm)) categoryListCache.add(nm);
                }
            }
        } catch (Exception ignored) {}
    }
    private static String nameCol() { String c = col("name", "title", "song_name"); return c == null ? "name" : c; }
    private static String singerCol() { String c = col("singer_names", "singer", "singer_name", "artist"); return c == null ? "singer_names" : c; }
    private static String hotOrder() { String c = col("temperature", "hot", "play_count", "count"); return c == null ? "rowid" : "CAST(" + c + " AS REAL) DESC, rowid ASC"; }

    private static String baseWhere() {
        String st = col("status");
        return st == null ? "" : st + "=1";
    }
    private static String andBase(String where) {
        String b = baseWhere();
        if (b.isEmpty()) return where == null ? "" : where;
        if (where == null || where.isEmpty()) return b;
        return "(" + where + ") AND " + b;
    }
    private static long countWhere(String where, String[] args) {
        if (!hasDb()) return 0;
        String w = andBase(where);
        String sql = "SELECT COUNT(*) FROM \"" + songTable.replace("\"", "") + "\""
            + (w.isEmpty() ? "" : " WHERE " + w);
        try {
            Cursor c = db.rawQuery(sql, args);
            long n = c.moveToFirst() ? c.getLong(0) : 0;
            c.close();
            return n;
        } catch (Exception e) { return 0; }
    }
    static List<Song> hot(int limit, int offset) { return query("", null, hotOrder(), limit, offset); }
    private static String searchWhere(String q, java.util.List<String> argList) {
        String esc = q.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        String like = "%" + esc + "%";
        String acro = col("acronym", "pinyin", "initial", "py");
        argList.add(like);
        argList.add(like);
        String where = nameCol() + " LIKE ? ESCAPE '\\' OR " + singerCol() + " LIKE ? ESCAPE '\\'";
        if (acro != null) {
            where += " OR " + acro + " LIKE ? ESCAPE '\\'";
            argList.add(esc.toUpperCase(Locale.ROOT) + "%");
        }
        return where;
    }
    static long countSearch(String q, String lang) {
        List<String> args = new ArrayList<>();
        String where = searchWhereAll(q, lang, args);
        if (where.isEmpty()) return songCount();
        return countWhere(where, args.toArray(new String[0]));
    }
    static long countSearch(String q) { return countSearch(q, "全部"); }
    static List<Song> search(String q, int limit, int offset) { return search(q, "全部", limit, offset); }
    static List<Song> search(String q, String lang, int limit, int offset) {
        List<String> args = new ArrayList<>();
        String where = searchWhereAll(q, lang, args);
        if (where.isEmpty()) return hot(limit, offset);
        return query(where, args.toArray(new String[0]), hotOrder(), limit, offset);
    }
    private static String searchWhereAll(String q, String lang, List<String> args) {
        List<String> parts = new ArrayList<>();
        if (q != null && !q.trim().isEmpty()) parts.add("(" + searchWhere(q, args) + ")");
        String lw = langWhere(lang == null ? "" : lang, args);
        if (!lw.isEmpty()) parts.add("(" + lw + ")");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(" AND ");
            sb.append(parts.get(i));
        }
        return sb.toString();
    }
    private static String singerNameWhere(String name, List<String> args) {
        String c = singerCol();
        if (c == null || name == null || name.trim().isEmpty()) return "";
        String esc = name.trim().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
        args.add("%" + esc + "%");
        return c + " LIKE ? ESCAPE '\\'";
    }
    static List<Song> bySinger(String name, int limit, int offset) {
        List<String> args = new ArrayList<>();
        String where = singerNameWhere(name, args);
        if (where.isEmpty()) return new ArrayList<>();
        return query(where, args.toArray(new String[0]), hotOrder(), limit, offset);
    }
    static long countBySinger(String name) {
        List<String> args = new ArrayList<>();
        String where = singerNameWhere(name, args);
        if (where.isEmpty()) return 0;
        return countWhere(where, args.toArray(new String[0]));
    }
    private static String langWhere(String lang, List<String> args) {
        String c = col("language_id", "language", "lang");
        if (c == null) return "";
        String l = lang == null ? "" : lang.trim();
        if (l.isEmpty() || "全部".equals(l) || "全部歌曲".equals(l)) return "";
        if ("其他".equals(l)) {
            List<String> ids = new ArrayList<>();
            synchronized (Core.class) {
                if (!metaLoaded) ensureMetaLocked();
                for (String s : STD_LANGS) {
                    List<String> v = langIdsByName.get(s);
                    if (v != null) ids.addAll(v);
                }
            }
            StringBuilder sb = new StringBuilder("(" + c + " IS NULL OR CAST(" + c + " AS TEXT) NOT IN (");
            for (int i = 0; i < ids.size(); i++) {
                if (i > 0) sb.append(",");
                sb.append("?");
                args.add(ids.get(i));
            }
            if (ids.isEmpty()) sb.append("''");
            sb.append("))");
            return sb.toString();
        }
        List<String> ids = new ArrayList<>();
        synchronized (Core.class) {
            if (!metaLoaded) ensureMetaLocked();
            List<String> v = langIdsByName.get(l);
            if (v != null) ids.addAll(v);
        }
        if (ids.isEmpty()) ids.add(l);
        StringBuilder sb = new StringBuilder(c + " IN (");
        for (int i = 0; i < ids.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append("?");
            args.add(ids.get(i));
        }
        sb.append(")");
        return sb.toString();
    }
    static long countLang(String lang) {
        String c = col("language_id", "language", "lang");
        if (c == null || lang == null || lang.isEmpty() || "全部".equals(lang)) return countWhere("", null);
        List<String> args = new ArrayList<>();
        String where = langWhere(lang, args);
        return countWhere(where, args.toArray(new String[0]));
    }
    static List<Song> byLang(String lang, int limit, int offset) {
        String c = col("language_id", "language", "lang");
        if (c == null || lang == null || lang.isEmpty() || "全部".equals(lang)) return hot(limit, offset);
        List<String> args = new ArrayList<>();
        String where = langWhere(lang, args);
        return query(where, args.toArray(new String[0]), hotOrder(), limit, offset);
    }

    /** 首字母 + 语种筛选（排行榜快速定位，避免翻数百页）。 */
    private static String initialWhere(String lang, String initial, List<String> args) {
        List<String> parts = new ArrayList<>();
        String acro = col("acronym", "pinyin", "initial", "py");
        if (acro != null && initial != null && !initial.trim().isEmpty()) {
            parts.add("UPPER(" + acro + ") LIKE ? ESCAPE '\\'");
            args.add(initial.trim().toUpperCase(Locale.ROOT).replace("\\", "\\\\").replace("%", "\\%") + "%");
        }
        String lw = langWhere(lang == null ? "" : lang, args);
        if (!lw.isEmpty()) parts.add("(" + lw + ")");
        return String.join(" AND ", parts);
    }

    static List<Song> byInitial(String lang, String initial, int limit, int offset) {
        List<String> args = new ArrayList<>();
        String where = initialWhere(lang, initial, args);
        if (where.isEmpty()) return hot(limit, offset);
        return query(where, args.toArray(new String[0]), hotOrder(), limit, offset);
    }

    static long countInitial(String lang, String initial) {
        List<String> args = new ArrayList<>();
        String where = initialWhere(lang, initial, args);
        if (where.isEmpty()) return songCount();
        return countWhere(where, args.toArray(new String[0]));
    }

    static boolean hasAcronym() { return col("acronym", "pinyin", "initial", "py") != null; }
    private static boolean hasTable(String name) {
        try {
            Cursor c = db.rawQuery("SELECT 1 FROM sqlite_master WHERE type='table' AND name=? COLLATE NOCASE", new String[]{name});
            boolean ok = c.moveToFirst(); c.close(); return ok;
        } catch (Exception e) { return false; }
    }
    static List<String> categories() {
        List<String> out = new ArrayList<>();
        if (!hasDb()) return out;
        synchronized (Core.class) {
            if (!metaLoaded) ensureMetaLocked();
            if (!categoryListCache.isEmpty()) return new ArrayList<>(categoryListCache);
        }
        String c = col("type", "category");
        if (c != null) {
            try {
                Cursor cur = db.rawQuery("SELECT DISTINCT CAST(" + c + " AS TEXT) FROM \"" + songTable.replace("\"", "")
                    + "\" WHERE CAST(" + c + " AS TEXT) NOT GLOB '[0-9]*' LIMIT 60", null);
                while (cur.moveToNext()) { String v = str(cur, 0); if (!v.isEmpty()) out.add(v); }
                cur.close();
            } catch (Exception ignored) {}
        }
        return out;
    }
    private static String categoryWhere(String cat, List<String> args) {
        String c = col("type_id", "type", "category");
        if (c == null) return null;
        List<String> ids = new ArrayList<>();
        synchronized (Core.class) {
            if (!metaLoaded) ensureMetaLocked();
            List<String> v = categoryTypeIds.get(cat);
            if (v != null) ids.addAll(v);
            String single = typeIdByName.get(cat);
            if (single != null && !ids.contains(single)) ids.add(single);
        }
        if (!ids.isEmpty()) {
            StringBuilder sb = new StringBuilder("(" + c + " IN (");
            for (int i = 0; i < ids.size(); i++) {
                if (i > 0) sb.append(",");
                sb.append("?");
                args.add(ids.get(i));
            }
            sb.append(") OR CAST(" + c + " AS TEXT)=?)");
            args.add(cat);
            return sb.toString();
        }
        args.add(cat);
        return "CAST(" + c + " AS TEXT)=?";
    }
    static List<Song> byCategory(String cat, int limit, int offset) {
        List<String> args = new ArrayList<>();
        String where = categoryWhere(cat, args);
        if (where == null) return search(cat, limit, offset);
        return query(where, args.toArray(new String[0]), hotOrder(), limit, offset);
    }
    static long countCategory(String cat) {
        List<String> args = new ArrayList<>();
        String where = categoryWhere(cat, args);
        if (where == null) return countSearch(cat);
        return countWhere(where, args.toArray(new String[0]));
    }
    static Map<String, Long> categoryCounts() {
        Map<String, Long> out = new LinkedHashMap<>();
        List<String> cats = categories();
        for (String cat : cats) out.put(cat, 0L);
        if (cats.isEmpty()) return out;
        String c = col("type_id", "type", "category");
        if (c == null) return out;
        boolean done = false;
        synchronized (Core.class) {
            if (!metaLoaded) ensureMetaLocked();
            done = !categoryTypeIds.isEmpty();
        }
        if (done) {
            try {
                String st = col("status");
                String sql = "SELECT t.category_id, COUNT(*) FROM \"" + songTable.replace("\"", "") + "\" s JOIN song_type t ON t.id=s." + c
                    + (st == null ? "" : " WHERE s." + st + "=1") + " GROUP BY 1";
                Cursor cur = db.rawQuery(sql, null);
                Map<String, Long> byCatId = new HashMap<>();
                while (cur.moveToNext()) byCatId.put(str(cur, 0), cur.getLong(1));
                cur.close();
                for (String cat : cats) {
                    String catId = null;
                    for (Map.Entry<String, String> en : categoryNameById.entrySet()) if (cat.equals(en.getValue())) { catId = en.getKey(); break; }
                    Long n = catId == null ? null : byCatId.get(catId);
                    out.put(cat, n == null ? 0L : n);
                }
                return out;
            } catch (Exception ignored) {}
        }
        for (String cat : cats) {
            List<String> args = new ArrayList<>();
            String where = categoryWhere(cat, args);
            out.put(cat, where == null ? countSearch(cat) : countWhere(where, args.toArray(new String[0])));
        }
        return out;
    }
    static List<String> types(String cat) {
        List<String> out = new ArrayList<>();
        if (!hasDb() || cat == null || cat.isEmpty()) return out;
        synchronized (Core.class) {
            if (!metaLoaded) ensureMetaLocked();
            List<String> ids = categoryTypeIds.get(cat);
            if (ids != null) for (String id : ids) {
                String n = typeNameById.get(id);
                if (n != null && !out.contains(n)) out.add(n);
            }
        }
        return out;
    }
    private static String typeWhere(String cat, String type, List<String> args) {
        String c = col("type_id", "type", "category");
        if (c == null) return null;
        List<String> ids = new ArrayList<>();
        synchronized (Core.class) {
            if (!metaLoaded) ensureMetaLocked();
            List<String> catIds = categoryTypeIds.get(cat);
            if (catIds != null) for (String id : catIds) {
                if (type != null && type.equals(typeNameById.get(id)) && !ids.contains(id)) ids.add(id);
            }
            String single = typeIdByName.get(type);
            if (single != null && !ids.contains(single)) ids.add(single);
        }
        if (!ids.isEmpty()) {
            StringBuilder sb = new StringBuilder("(" + c + " IN (");
            for (int i = 0; i < ids.size(); i++) {
                if (i > 0) sb.append(",");
                sb.append("?");
                args.add(ids.get(i));
            }
            sb.append(") OR CAST(" + c + " AS TEXT)=?)");
            args.add(type);
            return sb.toString();
        }
        args.add(type);
        return "CAST(" + c + " AS TEXT)=?";
    }
    static List<Song> byType(String cat, String type, int limit, int offset) {
        List<String> args = new ArrayList<>();
        String where = typeWhere(cat, type, args);
        if (where == null) return search(type, limit, offset);
        return query(where, args.toArray(new String[0]), hotOrder(), limit, offset);
    }
    static long countType(String cat, String type) {
        List<String> args = new ArrayList<>();
        String where = typeWhere(cat, type, args);
        if (where == null) return countSearch(type);
        return countWhere(where, args.toArray(new String[0]));
    }
    static Map<String, Long> typeCounts(String cat) {
        Map<String, Long> out = new LinkedHashMap<>();
        List<String> list = types(cat);
        for (String t : list) out.put(t, 0L);
        if (list.isEmpty()) return out;
        String c = col("type_id", "type", "category");
        if (c == null) return out;
        String catId = null;
        synchronized (Core.class) {
            if (!metaLoaded) ensureMetaLocked();
            for (Map.Entry<String, String> en : categoryNameById.entrySet()) if (cat.equals(en.getValue())) { catId = en.getKey(); break; }
        }
        if (catId != null) {
            try {
                String st = col("status");
                String sql = "SELECT s." + c + ", COUNT(*) FROM \"" + songTable.replace("\"", "") + "\" s JOIN song_type t ON t.id=s." + c
                    + " WHERE t.category_id=?" + (st == null ? "" : " AND s." + st + "=1") + " GROUP BY 1";
                Cursor cur = db.rawQuery(sql, new String[]{catId});
                Map<String, Long> byId = new HashMap<>();
                while (cur.moveToNext()) byId.put(str(cur, 0), cur.getLong(1));
                cur.close();
                for (String t : list) {
                    String tid = null;
                    synchronized (Core.class) { tid = typeIdByName.get(t); }
                    Long n = tid == null ? null : byId.get(tid);
                    out.put(t, n == null ? 0L : n);
                }
                return out;
            } catch (Exception ignored) {}
        }
        for (String t : list) out.put(t, countType(cat, t));
        return out;
    }
    private static final int[] PY_BOUNDS = {1601, 1637, 1833, 2078, 2274, 2302, 2436, 2594, 2787, 3106,
        3212, 3472, 3635, 3723, 3736, 3858, 4027, 4086, 4391, 4558, 4684, 4925, 5249, 5589};
    private static final String PY_LETTERS = "ABCDEFGHJKLMNOPQRSTWXYZ";
    private static String computePinyinInitials(String name) {
        StringBuilder sb = new StringBuilder();
        if (name == null) return "";
        for (int i = 0; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (ch >= 'a' && ch <= 'z') { sb.append((char) (ch - 32)); continue; }
            if ((ch >= 'A' && ch <= 'Z') || (ch >= '0' && ch <= '9')) { sb.append(ch); continue; }
            if (ch < 128) continue;
            try {
                byte[] b = String.valueOf(ch).getBytes("GBK");
                if (b.length != 2) continue;
                int b1 = b[0] & 0xFF, b2 = b[1] & 0xFF;
                if (b1 < 0xB0 || b1 > 0xD7) continue;
                int code = (b1 - 0xA0) * 100 + (b2 - 0xA0);
                if (code < 1601 || code >= 5589) continue;
                for (int k = 0; k < PY_LETTERS.length(); k++) {
                    if (code < PY_BOUNDS[k + 1]) { sb.append(PY_LETTERS.charAt(k)); break; }
                }
            } catch (Exception ignored) {}
        }
        return sb.toString();
    }
    static final class SingerEntry {
        final String name, nameLower, area, type, img, acronym;
        SingerEntry(String name, String area, String type, String img, String acronym) {
            this.name = name; this.nameLower = name == null ? "" : name.toLowerCase(Locale.ROOT);
            this.area = area; this.type = type; this.img = img; this.acronym = acronym;
        }
    }
    private static String singerTableName() {
        if (hasTable("singer")) return "singer";
        if (hasTable("singers")) return "singers";
        return null;
    }
    private static List<String> tableCols(String table) {
        List<String> out = new ArrayList<>();
        try {
            Cursor c = db.rawQuery("PRAGMA table_info(\"" + table + "\")", null);
            while (c.moveToNext()) out.add(str(c, 1).toLowerCase(Locale.ROOT));
            c.close();
        } catch (Exception ignored) {}
        return out;
    }
    private static String pickCol(List<String> cols, String... names) {
        for (String n : names) if (cols.contains(n)) return n;
        return null;
    }
    private static String singerTypeLabel(String v) {
        String s = v == null ? "" : v.trim();
        if (s.equals("1") || s.equals("男") || s.equalsIgnoreCase("male") || s.equals("M")) return "男";
        if (s.equals("2") || s.equals("女") || s.equalsIgnoreCase("female") || s.equals("F")) return "女";
        if (s.equals("3") || s.equals("组合") || s.equals("乐队") || s.equalsIgnoreCase("group")) return "组合";
        return s;
    }
    private static String singerAreaLabel(String v) {
        String s = v == null ? "" : v.trim();
        if (s.equals("内地") || s.equals("中国大陆") || s.equals("大陆")) return "大陆";
        if (s.equals("港台") || s.equals("中国港台") || s.equals("香港") || s.equals("台湾") || s.equals("中国香港") || s.equals("中国台湾")) return "港台";
        if (s.equals("中国") || s.equals("华语")) return "中国";
        if (s.equals("外国") || s.equals("国外") || s.equals("海外") || s.equals("欧美") || s.equals("日韩") || s.equals("日本") || s.equals("韩国")) return "外国";
        return s;
    }
    private static String singerCdnPath() {
        String path = "";
        try {
            if (hasTable("global_confs")) {
                Cursor c = db.rawQuery("SELECT cdn_path FROM global_confs WHERE cdn_path IS NOT NULL AND TRIM(cdn_path) != '' LIMIT 1", null);
                if (c.moveToFirst()) path = str(c, 0);
                c.close();
            }
        } catch (Exception ignored) {}
        if (path == null || path.trim().isEmpty()) path = "https://pub.mcdn.cherryonline.cn/";
        path = path.trim();
        return path.endsWith("/") ? path : path + "/";
    }
    private static String resolveSingerImageUrl(String image, String cdnPath) {
        String value = image == null ? "" : image.trim();
        if (value.isEmpty()) return "";
        if (value.startsWith("/") || value.startsWith("file://")) return value;
        String url = (value.startsWith("http://") || value.startsWith("https://"))
            ? value : cdnPath + Uri.encode(value, "/");
        return url.indexOf('?') >= 0 ? url : url + "?imageView2/1/w/100/h/100/q/95!/format/webp";
    }
    private static Map<String, String> loadLookup(String table) {
        Map<String, String> out = new HashMap<>();
        try {
            if (!hasTable(table)) return out;
            Cursor c = db.rawQuery("SELECT id, name FROM \"" + table + "\"", null);
            while (c.moveToNext()) {
                String id = str(c, 0), nm = str(c, 1);
                if (!id.isEmpty() && !nm.isEmpty()) out.put(id, nm);
            }
            c.close();
        } catch (Exception ignored) {}
        return out;
    }
    private static void ensureSingers() {
        synchronized (Core.class) {
            String key = dbPath + "|" + songTable;
            if (singerLoaded && key.equals(singerKey)) return;
            singerKey = key; singerLoaded = true;
            singerEntries.clear(); singerIndex.clear();
            if (!hasDb()) return;
            String cdnPath = singerCdnPath();
            try {
                String table = singerTableName();
                if (table != null) {
                    List<String> sc = tableCols(table);
                    String nameCol = pickCol(sc, "name", "singer_name", "title");
                    String acroCol = pickCol(sc, "acronym", "pinyin", "initial", "py");
                    String areaCol = pickCol(sc, "area", "country", "zone");
                    String typeCol = pickCol(sc, "type", "type_id", "sex", "gender", "category");
                    String imgCol = pickCol(sc, "image", "avatar", "photo", "pic", "img", "cover", "head_img");
                    String formCol = pickCol(sc, "form_id");
                    String regionCol = pickCol(sc, "region_id");
                    Map<String, String> formMap = formCol == null ? Collections.<String, String>emptyMap() : loadLookup("singer_form");
                    Map<String, String> regionMap = regionCol == null ? Collections.<String, String>emptyMap() : loadLookup("singer_region");
                    if (nameCol != null) {
                        StringBuilder sel = new StringBuilder("\"" + nameCol + "\"");
                        int idxAcro = -1, idxArea = -1, idxType = -1, idxImg = -1, idxForm = -1, idxRegion = -1;
                        int next = 1;
                        if (acroCol != null) { sel.append(",\"").append(acroCol).append("\""); idxAcro = next++; }
                        if (areaCol != null) { sel.append(",\"").append(areaCol).append("\""); idxArea = next++; }
                        if (typeCol != null) { sel.append(",\"").append(typeCol).append("\""); idxType = next++; }
                        if (imgCol != null) { sel.append(",\"").append(imgCol).append("\""); idxImg = next++; }
                        if (formCol != null) { sel.append(",\"").append(formCol).append("\""); idxForm = next++; }
                        if (regionCol != null) { sel.append(",\"").append(regionCol).append("\""); idxRegion = next; }
                        Cursor c = db.rawQuery("SELECT " + sel + " FROM \"" + table + "\" ORDER BY rowid", null);
                        while (c.moveToNext()) {
                            String name = str(c, 0);
                            if (name.isEmpty() || singerIndex.containsKey(name)) continue;
                            String acronym = idxAcro < 0 ? "" : str(c, idxAcro).toUpperCase(Locale.ROOT);
                            String areaRaw = idxArea < 0 ? "" : str(c, idxArea);
                            String typeRaw = idxType < 0 ? "" : str(c, idxType);
                            if (idxRegion >= 0) {
                                String rn = regionMap.get(str(c, idxRegion));
                                if (rn != null && !rn.isEmpty()) areaRaw = rn;
                            }
                            if (idxForm >= 0) {
                                String fn = formMap.get(str(c, idxForm));
                                if (fn != null && !fn.isEmpty()) typeRaw = fn;
                            }
                            String img = idxImg < 0 ? "" : resolveSingerImageUrl(str(c, idxImg), cdnPath);
                            String area = singerAreaLabel(areaRaw);
                            String type = singerTypeLabel(typeRaw);
                            if (acronym.isEmpty()) acronym = computePinyinInitials(name);
                            SingerEntry e = new SingerEntry(name, area, type, img, acronym);
                            singerEntries.add(e);
                            singerIndex.put(name, e);
                        }
                        c.close();
                    }
                }
                if (singerEntries.isEmpty() && col("singer_names", "singer", "singer_name", "artist") != null) {
                    Cursor c = db.rawQuery("SELECT DISTINCT " + singerCol() + " FROM \"" + songTable.replace("\"", "") + "\"", null);
                    while (c.moveToNext()) {
                        String raw = str(c, 0);
                        if (raw.isEmpty()) continue;
                        for (String part : raw.split("[/、,，&+]")) {
                            String nm = part.trim();
                            if (nm.isEmpty() || singerIndex.containsKey(nm)) continue;
                            SingerEntry e = new SingerEntry(nm, "", "", "", computePinyinInitials(nm));
                            singerEntries.add(e);
                            singerIndex.put(nm, e);
                        }
                    }
                    c.close();
                }
            } catch (Exception ignored) {}
        }
    }
    static String singerImage(String name) {
        ensureSingers();
        synchronized (Core.class) {
            SingerEntry e = singerIndex.get(name);
            return e == null ? "" : e.img;
        }
    }
    static List<String> singerGroups() {
        List<String> groups = new ArrayList<>();
        groups.add("全部歌手");
        groups.add("大陆男");
        groups.add("大陆女");
        groups.add("港台男");
        groups.add("港台女");
        groups.add("中国组合");
        groups.add("外国组合");
        return groups;
    }
    private static boolean singerInGroup(SingerEntry e, String group) {
        if (group == null || group.isEmpty() || "全部歌手".equals(group) || "全部".equals(group)) return true;
        String area = e.area == null ? "" : e.area;
        String type = e.type == null ? "" : e.type;
        switch (group) {
            case "大陆男": return "大陆".equals(area) && "男".equals(type);
            case "大陆女": return "大陆".equals(area) && "女".equals(type);
            case "港台男": return "港台".equals(area) && "男".equals(type);
            case "港台女": return "港台".equals(area) && "女".equals(type);
            case "中国组合": return ("大陆".equals(area) || "港台".equals(area) || "中国".equals(area)) && "组合".equals(type);
            case "外国组合": return "外国".equals(area) && "组合".equals(type);
            case "男": return "男".equals(type);
            case "女": return "女".equals(type);
            case "组合": return "组合".equals(type);
            case "大陆": return "大陆".equals(area);
            case "港台": return "港台".equals(area);
            case "中国": return "中国".equals(area) || "大陆".equals(area) || "港台".equals(area);
            case "外国": return "外国".equals(area);
            default: return group.equals(area) || group.equals(type);
        }
    }
    private static boolean singerMatches(SingerEntry e, String upper, String lower) {
        if (e.nameLower.contains(lower)) return true;
        if (!upper.isEmpty() && !e.acronym.isEmpty()) {
            if (e.acronym.startsWith(upper)) return true;
            String q = upper.replace(" ", "");
            String ac = e.acronym.replace(" ", "");
            if (!q.isEmpty() && ac.startsWith(q)) return true;
        }
        return false;
    }
    private static boolean queryIsCode(String lower) {
        if (lower.isEmpty()) return false;
        for (int i = 0; i < lower.length(); i++) {
            char ch = lower.charAt(i);
            if (!((ch >= 'a' && ch <= 'z') || (ch >= '0' && ch <= '9'))) return false;
        }
        return true;
    }
    static final class SingerPage {
        final List<String> names;
        final int total;
        SingerPage(List<String> names, int total) { this.names = names; this.total = total; }
    }
    static SingerPage singerPage(String q, String group, int limit, int offset) {
        List<String> out = new ArrayList<>();
        if (!hasDb() || limit <= 0) return new SingerPage(out, 0);
        ensureSingers();
        String query = q == null ? "" : q.trim();
        String lower = query.toLowerCase(Locale.ROOT);
        String upper = query.toUpperCase(Locale.ROOT);
        boolean letters = queryIsCode(lower);
        int total = 0;
        int start = Math.max(0, offset);
        synchronized (Core.class) {
            for (SingerEntry e : singerEntries) {
                if (!singerInGroup(e, group)) continue;
                boolean hit;
                if (query.isEmpty()) hit = true;
                else if (letters) hit = singerMatches(e, upper, lower);
                else hit = e.nameLower.contains(lower) || (!upper.isEmpty() && e.acronym.startsWith(upper));
                if (!hit) continue;
                if (total >= start && out.size() < limit) out.add(e.name);
                total++;
            }
        }
        return new SingerPage(out, total);
    }
    static List<String> singers(String q, String group, int limit) {
        return singerPage(q, group, limit, 0).names;
    }
    static List<String> singers(String q, int limit) { return singers(q, "全部歌手", limit); }
    static int singerCount(String q, String group) {
        return singerPage(q, group, 1, 0).total;
    }
    static Set<String> favs() {
        return new HashSet<>(prefs().getStringSet("favs", new HashSet<>()));
    }
    static boolean isFav(Song s) { return favs().contains(s.number); }
    static void toggleFav(Song s) {
        Set<String> f = favs();
        if (!f.remove(s.number)) f.add(s.number);
        prefs().edit().putStringSet("favs", f).apply();
        notifyChange();
    }
    static List<Song> favSongs() {
        List<Song> out = new ArrayList<>();
        if (!hasDb()) return out;
        String cNum = col("number", "id", "song_id", "code");
        if (cNum == null) return out;
        for (String n : favs()) out.addAll(query(cNum + "=?", new String[]{n}, "", 1, 0));
        return out;
    }
    static void bumpFreq(Song s) {
        SharedPreferences p = prefs();
        p.edit().putInt("freq_" + s.number, p.getInt("freq_" + s.number, 0) + 1).apply();
    }
    static List<Song> frequent() {
        if (!hasDb()) return new ArrayList<>();
        List<Map.Entry<String, Integer>> e = new ArrayList<>();
        for (Map.Entry<String, ?> en : prefs().getAll().entrySet())
            if (en.getKey().startsWith("freq_") && en.getValue() instanceof Integer)
                e.add(new AbstractMap.SimpleEntry<>(en.getKey().substring(5), (Integer) en.getValue()));
        e.sort((a, b) -> b.getValue() - a.getValue());
        List<Song> out = new ArrayList<>();
        String cNum = col("number", "id", "song_id", "code");
        if (cNum == null) return out;
        for (Map.Entry<String, Integer> en : e.subList(0, Math.min(60, e.size())))
            out.addAll(query(cNum + "=?", new String[]{en.getKey()}, "", 1, 0));
        return out;
    }

    static List<Song> history() {
        List<Song> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(prefs().getString("history", "[]"));
            if (a.length() > 1) {
                JSONArray one = new JSONArray();
                one.put(a.getJSONObject(0));
                prefs().edit().putString("history", one.toString()).apply();
                a = one;
            }
            for (int i = 0; i < a.length(); i++) out.add(songFrom(a.getJSONObject(i)));
        } catch (Exception ignored) {}
        return out;
    }
    static void addHistory(Song s) {
        if (s == null || s.name.isEmpty()) return;
        JSONArray a = new JSONArray();
        a.put(s.json());
        prefs().edit().putString("history", a.toString()).apply();
    }
    static void clearHistory() { prefs().edit().remove("history").apply(); notifyChange(); }
    static void clearFavs() { prefs().edit().remove("favs").apply(); notifyChange(); }
    static void clearFreq() {
        SharedPreferences.Editor e = prefs().edit();
        for (String k : prefs().getAll().keySet()) if (k.startsWith("freq_")) e.remove(k);
        e.apply(); notifyChange();
    }
    static boolean inQueue(Song s) {
        synchronized (Core.class) {
            for (Song q : queue) if (q.number.equals(s.number) && q.name.equals(s.name)) return true;
        }
        return current != null && current.number.equals(s.number) && current.name.equals(s.name);
    }
    static long countWordCount(int n) {
        String c = nameCol();
        if (n >= 10) return countWhere("LENGTH(" + c + ")>=10", null);
        return countWhere("LENGTH(" + c + ")=?", new String[]{String.valueOf(n)});
    }
    static List<Song> byWordCount(int n, int limit, int offset) {
        String c = nameCol();
        if (n >= 10) return query("LENGTH(" + c + ")>=10", null, hotOrder(), limit, offset);
        return query("LENGTH(" + c + ")=?", new String[]{String.valueOf(n)}, hotOrder(), limit, offset);
    }
    static Map<String, Long> langCounts() {
        Map<String, Long> out = new LinkedHashMap<>();
        if (!hasDb()) return out;
        String c = col("language_id", "language", "lang");
        if (c == null) { out.put("全部", countWhere("", null)); return out; }
        Map<String, Long> byName = new HashMap<>();
        try {
            String b = baseWhere();
            String sql = "SELECT CAST(" + c + " AS TEXT), COUNT(*) FROM \"" + songTable.replace("\"", "") + "\""
                + (b.isEmpty() ? "" : " WHERE " + b) + " GROUP BY 1";
            Cursor cur = db.rawQuery(sql, null);
            while (cur.moveToNext()) {
                String raw = str(cur, 0);
                long n = cur.getLong(1);
                String nm;
                synchronized (Core.class) {
                    if (!metaLoaded) ensureMetaLocked();
                    nm = langNameById.get(raw);
                }
                if (nm == null || !isStdLang(nm)) nm = "其他";
                Long old = byName.get(nm);
                byName.put(nm, old == null ? n : old + n);
            }
            cur.close();
        } catch (Exception ignored) {}
        List<String> names = new ArrayList<>(byName.keySet());
        names.sort((a, b) -> {
            if ("其他".equals(a) && "其他".equals(b)) return 0;
            if ("其他".equals(a)) return 1;
            if ("其他".equals(b)) return -1;
            return Long.compare(byName.get(b), byName.get(a));
        });
        for (String nm : names) out.put(nm, byName.get(nm));
        return out;
    }
    static int singerCount(String q) { return singerCount(q, "全部歌手"); }

    static List<String> singersPage(String q, int limit, int offset) {
        return singerPage(q, "全部歌手", limit, offset).names;
    }
    static List<String> singersPage(String q, String group, int limit, int offset) {
        return singerPage(q, group, limit, offset).names;
    }
    static synchronized void enqueue(Song s, boolean top) {
        if (s == null || s.name == null || s.name.trim().isEmpty()) return;
        bumpFreq(s);
        if (top) queue.add(0, s); else queue.add(s);
        persistPlaybackState();
        notifyChange();
        prefetchQueue();
    }
    static synchronized Song nextSong() {
        if (queue.isEmpty()) return null;
        current = queue.remove(0);
        lastPosMs = 0;
        persistPlaybackState();
        notifyChange();
        prefetchQueue();
        return current;
    }
    static synchronized Song nextPublicSong(String avoidKey) {
        if (!hasDb()) return null;
        for (int attempt = 0; attempt < 4; attempt++) {
            List<Song> picks = query("", null, "RANDOM()", 24, 0);
            for (Song s : picks) {
                if (!canPlay(s)) continue;
                String k = s.number + "|" + s.name;
                if (k.equals(avoidKey) || publicRecent.contains(k)) continue;
                rememberPublic(k);
                return s;
            }
        }
        publicRecent.clear();
        List<Song> picks = query("", null, "RANDOM()", 24, 0);
        for (Song s : picks) {
            if (!canPlay(s) || (s.number + "|" + s.name).equals(avoidKey)) continue;
            rememberPublic(s.number + "|" + s.name);
            return s;
        }
        return null;
    }
    private static void rememberPublic(String k) {
        publicRecent.add(k);
        while (publicRecent.size() > 60) {
            Iterator<String> it = publicRecent.iterator();
            if (!it.hasNext()) break;
            it.next();
            it.remove();
        }
    }
    static synchronized void rememberPosition(long pos) { lastPosMs = Math.max(0L, pos); }
    static synchronized void persistPlaybackState() {
        try {
            SharedPreferences.Editor e = prefs().edit();
            if (current == null && queue.isEmpty()) {
                e.remove("playState").apply();
                return;
            }
            JSONObject state = new JSONObject();
            if (current != null) {
                state.put("current", current.json());
                state.put("pos", lastPosMs);
            } else {
                state.put("current", JSONObject.NULL);
            }
            JSONArray q = new JSONArray();
            for (Song s : queue) q.put(s.json());
            state.put("queue", q);
            state.put("public", publicBroadcast);
            e.putString("playState", state.toString()).apply();
        } catch (Exception ignored) {}
    }
    static synchronized boolean restorePlaybackState() {
        publicBroadcast = false;
        if (current != null || !queue.isEmpty()) return false;
        resumePosMs = 0;
        String raw = prefs().getString("playState", "");
        if (raw == null || raw.isEmpty()) return false;
        try {
            JSONObject o = new JSONObject(raw);
            JSONArray q = o.optJSONArray("queue");
            if (q != null) for (int i = 0; i < q.length(); i++) {
                Song s = songFrom(q.getJSONObject(i));
                if (s.name != null && !s.name.trim().isEmpty()) queue.add(s);
            }
            if (!o.isNull("current")) {
                Song c = songFrom(o.getJSONObject("current"));
                if (c.name != null && !c.name.trim().isEmpty()) {
                    current = c;
                    resumePosMs = Math.max(0L, o.optLong("pos", 0));
                }
            }
            boolean pub = o.optBoolean("public", false);
            // 旧版本不保存公播标记：用户点过的歌会记入已唱记录，公播歌曲不会。
            if (current != null && !o.has("public")) {
                boolean inHistory = false;
                for (Song h : history()) {
                    if (h.number.equals(current.number) && h.name.equals(current.name)) {
                        inHistory = true;
                        break;
                    }
                }
                pub = !inHistory;
            }
            publicBroadcast = current != null && pub;
            lastPosMs = 0;
            return current != null || !queue.isEmpty();
        } catch (Exception ignored) { return false; }
    }
    static synchronized long consumeResumePos() {
        long p = resumePosMs;
        resumePosMs = 0;
        return p;
    }
    static synchronized long savedPosForCurrent() {
        if (current == null) return 0;
        try {
            JSONObject o = new JSONObject(prefs().getString("playState", ""));
            if (o.isNull("current")) return 0;
            Song c = songFrom(o.getJSONObject("current"));
            if (c.number.equals(current.number) && c.name.equals(current.name)) return Math.max(0L, o.optLong("pos", 0));
        } catch (Exception ignored) {}
        return 0;
    }

    static String directUrl(Song s) {
        String v = s.url == null ? "" : s.url.trim();
        if (v.isEmpty()) return "";
        if (v.startsWith("{") || v.startsWith("[")) {
            try {
                String f = findUrl(v.startsWith("{") ? new JSONObject(v) : new JSONArray(v));
                if (f != null) v = f;
            } catch (Exception ignored) {}
        }
        for (String part : v.split("[;|]+")) {
            String p = part.trim().replaceAll("^\"|\"$", "");
            if (p.startsWith("http://") || p.startsWith("https://") || p.startsWith("content://")) return p;
            if (p.startsWith("file://")) return p;
            if (p.startsWith("/") && new File(p).isFile()) return "file://" + p;
        }
        String p = v.replace("\\", "/");
        for (File base : localDirs()) {
            File f = new File(base, p);
            if (f.isFile()) return "file://" + f.getAbsolutePath();
        }
        // 本地文件型曲库（如 songs 表）：url/path 常是裸文件名（7352627.ts / 7570216.ls），
        // 真实文件需结合 disk_id / path / filename_prefix 拼出或按文件名在存储中定位。
        String fn = new File(p).getName();
        List<String> cands = new ArrayList<>();
        if (s.path != null && !s.path.trim().isEmpty()) cands.add(s.path.trim().replace("\\", "/"));
        if (s.prefix != null && !s.prefix.trim().isEmpty()) cands.add(s.prefix.trim().replace("\\", "/") + "/" + fn);
        if (s.diskId != null && !s.diskId.trim().isEmpty()) {
            String d = s.diskId.trim().replace("\\", "/");
            cands.add(d + "/" + fn);
            if (s.path != null && !s.path.trim().isEmpty()) cands.add(d + "/" + s.path.trim().replace("\\", "/"));
        }
        for (File base : localDirs()) {
            for (String c : cands) {
                File f = new File(base, c);
                if (f.isFile() && f.length() > 0) return "file://" + f.getAbsolutePath();
            }
        }
        String local = findLocalFile(s);
        if (!local.isEmpty()) return local;
        // 按文件名在存储根（含外接盘）定向递归查找，结果缓存，避免逐首全盘扫描
        if (!fn.isEmpty()) {
            String hit = findByNameCached(fn);
            if (!hit.isEmpty()) return hit;
        }
        if (p.startsWith("/") && (p.contains(".mkv") || p.contains(".mp4") || p.contains(".mp3") || p.contains(".ts"))) return "file://" + p;
        return "";
    }
    /** 文件名 -> 完整路径缓存（空串表示已搜索但未找到，避免反复扫盘）。 */
    private static final Map<String, String> LOCAL_NAME_CACHE = new ConcurrentHashMap<>();
    private static int localScanBudget;
    private static String findByNameCached(final String fileName) {
        String c = LOCAL_NAME_CACHE.get(fileName);
        if (c != null) return c.isEmpty() ? "" : c;
        String hit = "";
        localScanBudget = 40000;
        for (File root : localDirs()) {
            if (localScanBudget <= 0) break;
            hit = findInDir(root, Collections.singleton(fileName), 3);
            if (!hit.isEmpty()) break;
        }
        LOCAL_NAME_CACHE.put(fileName, hit);
        return hit;
    }
    static List<File> localDirs() {
        LinkedHashMap<String, File> dirs = new LinkedHashMap<>();
        if (!dbPath.isEmpty() && new File(dbPath).getParentFile() != null)
            dirs.put(dbPath, new File(dbPath).getParentFile());
        String[] common = {"/storage/emulated/0/ktv", "/storage/emulated/0/KTV",
            "/storage/emulated/0/Download/ktv", "/storage/emulated/0/Download/KTV",
            "/storage/emulated/0/Movies/ktv", "/storage/emulated/0/KTV",
            "/storage/emulated/0/Download", "/storage/emulated/0"};
        for (String d : common) dirs.put(d, new File(d));
        // 外接 U 盘 / SD 卡通常挂载在 /storage/XXXX-XXXX 或 /mnt 下，本地 KTV 曲库媒体文件常在此
        File[] vols = new File("/storage").listFiles();
        if (vols != null) for (File v : vols) {
            String n = v.getName();
            if (!n.equals("emulated") && !n.equals("self") && v.isDirectory()) dirs.put(v.getAbsolutePath(), v);
        }
        File[] mnts = new File("/mnt").listFiles();
        if (mnts != null) for (File v : mnts) {
            if (v.isDirectory() && !v.getName().equals("sdcard")) dirs.put(v.getAbsolutePath(), v);
        }
        dirs.put("files", ctx().getFilesDir());
        dirs.put("filesktv", new File(ctx().getFilesDir(), "ktv"));
        return new ArrayList<>(dirs.values());
    }
    static String findLocalFile(Song s) {
        LinkedHashSet<String> names = new LinkedHashSet<>();
        String[] raw = {s.url, s.number, s.name, s.name + "-" + s.singer, s.singer + "-" + s.name,
            s.name + " - " + s.singer, s.singer + " - " + s.name};
        String[] exts = {".mkv", ".mp4", ".m4v", ".ts", ".avi", ".mov", ".webm", ".mp3", ".m4a", ".flac"};
        for (String r : raw) {
            if (r == null) continue;
            String b = new File(r.trim().replace("\\", "/")).getName();
            if (b.isEmpty()) continue;
            names.add(b);
            String lower = b.toLowerCase(Locale.ROOT);
            boolean hasExt = false;
            for (String e : exts) if (lower.endsWith(e)) hasExt = true;
            if (!hasExt) for (String e : exts) names.add(b + e);
        }
        for (File base : localDirs()) {
            for (String n : names) {
                File f = new File(base, n);
                if (f.isFile() && f.length() > 0) return "file://" + f.getAbsolutePath();
            }
        }
        return "";
    }
    private static String findInDir(File dir, Set<String> names, int depth) {
        if (dir == null || depth < 0 || !dir.isDirectory() || localScanBudget <= 0) return "";
        File[] list = null;
        try { list = dir.listFiles(); } catch (Exception ignored) {}
        if (list == null) return "";
        for (File f : list) {
            if (--localScanBudget <= 0) break;
            if (f.isFile() && names.contains(f.getName()) && f.length() > 0)
                return "file://" + f.getAbsolutePath();
        }
        for (File f : list) if (f.isDirectory() && !f.getName().startsWith(".") && localScanBudget > 0) {
            String hit = findInDir(f, names, depth - 1);
            if (!hit.isEmpty()) return hit;
        }
        return "";
    }
    static long builtinNumber(Song s) {
        return builtinNumberOf(s == null ? "" : s.number);
    }
    /** 兼容纯数字编号，以及带固定前后缀的单段数字编号（如 HD_10012544、10012544-HD）。 */
    static long builtinNumberOf(String number) {
        if (number == null) return -1;
        String raw = number.trim();
        if (raw.isEmpty()) return -1;
        try {
            long n = Long.parseLong(raw);
            return n >= 0 ? n : -1;
        } catch (Exception ignored) {}
        // REAL 列导出的 "10012544.0" 形态
        Matcher dec = Pattern.compile("^([0-9]+)\\.0+$").matcher(raw);
        if (dec.matches()) {
            try { long n = Long.parseLong(dec.group(1)); return n >= 0 ? n : -1; }
            catch (Exception ignored) {}
        }
        Matcher m = Pattern.compile("^[^0-9]*([0-9]{5,12})[^0-9]*$").matcher(raw);
        if (m.find()) {
            try { return Long.parseLong(m.group(1)); } catch (Exception ignored) {}
        }
        return -1;
    }
    static boolean hasResolver() { return true; }
    static boolean canPlay(Song s) { return builtinNumber(s) >= 0 || !directUrl(s).isEmpty(); }
    static long countWithUrl() {
        if (!hasDb()) return 0;
        List<String> cs = new ArrayList<>();
        for (String n : URL_COLS) { String c = col(n); if (c != null) cs.add(c); }
        if (cs.isEmpty()) return 0;
        StringBuilder where = new StringBuilder();
        for (int i = 0; i < cs.size(); i++) {
            if (i > 0) where.append(" OR ");
            where.append(cs.get(i)).append(" IS NOT NULL AND TRIM(CAST(").append(cs.get(i)).append(" AS TEXT))<>''");
        }
        try {
            Cursor c = db.rawQuery("SELECT COUNT(*) FROM \"" + songTable.replace("\"", "") + "\" WHERE " + where, null);
            long n = c.moveToFirst() ? c.getLong(0) : 0;
            c.close();
            return n;
        } catch (Exception e) { return 0; }
    }
    static String resolveUrl(Song s) throws Exception {
        File pf = prefetchReady(s);
        if (pf != null) return "file://" + pf.getAbsolutePath();
        return resolveRemoteUrl(s);
    }
    static String resolveRemoteUrl(Song s) throws Exception {
        String direct = directUrl(s);
        if (!direct.isEmpty()) return direct;
        long num = builtinNumber(s);
        if (num < 0) throw new Exception("曲库只有歌目且编号不是数字，内置解析无法匹配：" + (s.number == null || s.number.isEmpty() ? s.name : s.number));
        String u = builtinPlayUrl(num);
        if (u == null || !u.startsWith("http")) throw new Exception("内置播放解析未返回地址：" + s.name);
        return u;
    }
    private static String md5Hex(String str) throws Exception {
        byte[] digest = MessageDigest.getInstance("MD5").digest(str.getBytes(StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        for (byte b : digest) sb.append(String.format(Locale.ROOT, "%02x", b & 255));
        return sb.toString();
    }
    private static void resetValidator() {
        synchronized (VAL_LOCK) { valCache = ""; valExp = 0; }
    }
    private static String validator() {
        synchronized (VAL_LOCK) {
            long now = System.currentTimeMillis();
            if (!valCache.isEmpty() && now < valExp) return valCache;
            try {
                String ts = String.valueOf(now);
                String sign = md5Hex(md5Hex(VAL_SN + VAL_MAC + ts + VAL_SALT + VAL_SECRET) + VAL_MAC + VAL_SN);
                String json = "{\"mac\":\"" + VAL_MAC + "\",\"sign\":\"" + sign + "\",\"sn\":\"" + VAL_SN
                    + "\",\"timestamp\":\"" + ts + "\",\"status\":\"success\"}";
                Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
                cipher.init(Cipher.ENCRYPT_MODE,
                    new SecretKeySpec(VAL_KEY.getBytes(StandardCharsets.UTF_8), "AES"),
                    new IvParameterSpec(VAL_IV.getBytes(StandardCharsets.UTF_8)));
                valCache = Base64.encodeToString(cipher.doFinal(json.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
                valExp = now + 150000L;
            } catch (Throwable t) {
                valCache = "";
                valExp = 0;
            }
            return valCache;
        }
    }
    private static String aesEcb(boolean encrypt, String data) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
        cipher.init(encrypt ? Cipher.ENCRYPT_MODE : Cipher.DECRYPT_MODE,
            new SecretKeySpec(AES_KEY.getBytes(StandardCharsets.UTF_8), "AES"));
        if (encrypt) return Base64.encodeToString(cipher.doFinal(data.getBytes(StandardCharsets.UTF_8)), Base64.NO_WRAP);
        return new String(cipher.doFinal(Base64.decode(data, Base64.DEFAULT)), StandardCharsets.UTF_8);
    }
    private static String httpPost(String url, String body, boolean withValidator) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000); c.setReadTimeout(20000);
        c.setRequestMethod("POST");
        c.setRequestProperty("User-Agent", UA);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        if (withValidator) {
            String v = validator();
            if (!v.isEmpty()) c.setRequestProperty("validator", v);
        }
        c.setDoOutput(true);
        try (OutputStream out = c.getOutputStream()) { out.write(body.getBytes(StandardCharsets.UTF_8)); }
        int code = c.getResponseCode();
        if (code < 200 || code >= 300) {
            InputStream es = c.getErrorStream();
            String msg = es == null ? "" : readAll(es);
            c.disconnect();
            throw new Exception("HTTP " + code + (msg.isEmpty() ? "" : " " + msg.substring(0, Math.min(80, msg.length()))));
        }
        String resp = readAll(c.getInputStream());
        c.disconnect();
        return resp;
    }
    static String junescape(String str) {
        if (str == null || str.indexOf('\\') < 0) return str == null ? "" : str;
        StringBuilder sb = new StringBuilder(str.length());
        int i = 0;
        while (i < str.length()) {
            char ch = str.charAt(i);
            if (ch != '\\' || i + 1 >= str.length()) {
                sb.append(ch);
            } else {
                char nx = str.charAt(i + 1);
                switch (nx) {
                    case 'b': sb.append('\b'); i++; break;
                    case 'f': sb.append('\f'); i++; break;
                    case 'n': sb.append('\n'); i++; break;
                    case 'r': sb.append('\r'); i++; break;
                    case 't': sb.append('\t'); i++; break;
                    case 'u':
                        if (i + 5 < str.length()) {
                            try { sb.append((char) Integer.parseInt(str.substring(i + 2, i + 6), 16)); i += 5; }
                            catch (Throwable t) { sb.append("\\u"); i++; }
                        } else { sb.append("\\u"); i++; }
                        break;
                    default: sb.append(nx); i++; break;
                }
            }
            i++;
        }
        return sb.toString();
    }
    private static String jstr(String src, String key) {
        Matcher m = JSON_DATA.matcher(src);
        return m.find() ? junescape(m.group(1)) : "";
    }
    private static final java.util.concurrent.ExecutorService URL_WARM_POOL =
        java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "ktv-url-warm");
            t.setDaemon(true);
            return t;
        });
    private static final java.util.Set<String> URL_WARM_SCHEDULED = new java.util.HashSet<>();

    /** 预解析队列靠前歌曲的播放地址到 URL_CACHE，降低轮到时 auth_key 过期或解析慢导致的失败。 */
    static void warmPlayUrls(final List<Song> songs) {
        if (songs == null || songs.isEmpty()) return;
        try {
            URL_WARM_POOL.execute(() -> {
                for (Song s : songs) {
                    if (s == null) continue;
                    long num = builtinNumber(s);
                    if (num < 0) continue;
                    synchronized (URL_CACHE) { if (URL_CACHE.containsKey(num)) continue; }
                    synchronized (URL_WARM_SCHEDULED) { if (!URL_WARM_SCHEDULED.add(String.valueOf(num))) continue; }
                    try { builtinPlayUrl(num); } catch (Throwable ignored) {
                    } finally {
                        synchronized (URL_WARM_SCHEDULED) { URL_WARM_SCHEDULED.remove(String.valueOf(num)); }
                    }
                }
            });
        } catch (Throwable ignored) {}
    }

    /** 预热当前已点队列的前几首播放地址（在起播后后台调用，不阻塞 UI）。 */
    static void warmUpcomingQueue() {
        List<Song> snap;
        synchronized (Core.class) { snap = new ArrayList<>(queue); }
        warmPlayUrls(snap.subList(0, Math.min(4, snap.size())));
    }

    /** 手动重试当前歌曲时清空 URL 缓存，强制重新解析。 */
    static void invalidatePlayUrl(Song s) {
        if (s == null) return;
        long num = builtinNumber(s);
        if (num < 0) return;
        synchronized (URL_CACHE) {
            URL_CACHE.remove(num);
            URL_CACHE_EXP.remove(num);
        }
    }

    /** auth_key 过期（HTTP 403）时强制重新解析播放地址。 */
    static String refreshPlayUrl(Song s) throws Exception {
        if (s == null) return "";
        long num = builtinNumber(s);
        if (num >= 0) {
            synchronized (URL_CACHE) {
                URL_CACHE.remove(num);
                URL_CACHE_EXP.remove(num);
            }
            return builtinPlayUrl(num);
        }
        return resolveRemoteUrl(s);
    }

    static String builtinPlayUrl(long num) throws Exception {
        long now = System.currentTimeMillis();
        synchronized (URL_CACHE) {
            String cached = URL_CACHE.get(num);
            Long exp = URL_CACHE_EXP.get(num);
            if (cached != null && exp != null && now < exp) return cached;
        }
        String lastErr = "";
        for (int i = 0; i < 2; i++) {
            try {
                String resp = httpPost(PLAY_URL, aesEcb(true, "{\"number\":" + num + "}"), true).trim();
                if (resp.startsWith("\"") && resp.endsWith("\"") && resp.length() >= 2) resp = resp.substring(1, resp.length() - 1);
                String plain = aesEcb(false, resp);
                String data = junescape(jstr(plain, "data"));
                if (data.startsWith("http")) {
                    synchronized (URL_CACHE) {
                        URL_CACHE.put(num, data);
                        URL_CACHE_EXP.put(num, System.currentTimeMillis() + 600000L);
                    }
                    return data;
                }
                lastErr = plain.substring(0, Math.min(120, plain.length()));
            } catch (Throwable t) {
                lastErr = String.valueOf(t);
            }
            resetValidator();
        }
        throw new Exception("内置播放解析失败：" + lastErr);
    }
    private static String findUrl(Object o) {
        if (o instanceof JSONObject) {
            JSONObject j = (JSONObject) o;
            Iterator<String> it = j.keys();
            while (it.hasNext()) {
                String k = it.next(); Object v = j.opt(k);
                if (v instanceof String && ((String) v).startsWith("http")
                    && (k.toLowerCase(Locale.ROOT).contains("url") || ((String) v).contains(".mkv") || ((String) v).contains(".mp4")))
                    return (String) v;
                String r = findUrl(v); if (r != null) return r;
            }
        } else if (o instanceof JSONArray) {
            JSONArray a = (JSONArray) o;
            for (int i = 0; i < a.length(); i++) { String r = findUrl(a.opt(i)); if (r != null) return r; }
        }
        return null;
    }
    static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }

    static String[] fetchOfficialDbMeta() throws Exception {
        Exception last = null;
        for (String base : DB_BASES) {
            try {
                String resp = httpPost(base + DB_API, "{}", true);
                JSONObject o = new JSONObject(resp);
                if (o.optInt("statusCode", 0) != 1) throw new Exception("曲库接口返回异常");
                JSONObject d = o.optJSONObject("data");
                String url = d == null ? "" : d.optString("url", "").trim();
                if (url.isEmpty()) throw new Exception("曲库接口无 url 返回");
                String ver = d.optString("versionName", "").trim();
                return new String[]{ver.isEmpty() ? "最新版" : ver, url};
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new Exception("曲库接口无响应");
    }

    static synchronized String downloadDb(String url, java.util.function.Consumer<String> progress) throws Exception {
        File dir = new File(ctx().getFilesDir(), "ktv"); dir.mkdirs();
        File part = new File(dir, "song.db.part");
        File dest = new File(dir, "song.db");
        long have = part.isFile() ? part.length() : 0;
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(10000); c.setReadTimeout(30000);
        if (have > 0) c.setRequestProperty("Range", "bytes=" + have + "-");
        int code = c.getResponseCode();
        if (code != 200 && code != 206) throw new Exception("下载失败 HTTP " + code);
        if (code == 200) have = 0;
        long total = c.getContentLengthLong() + have;
        try (InputStream in = c.getInputStream();
             OutputStream out = new FileOutputStream(part, have > 0)) {
            byte[] buf = new byte[65536]; int n; long done = have;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n); done += n;
                if (progress != null) progress.accept("下载曲库 " + (done / 1048576) + "MB"
                    + (total > 0 ? " / " + (total / 1048576) + "MB" : ""));
            }
        }
        long cnt = validateDb(part);
        if (cnt <= 0) { part.delete(); throw new Exception("下载文件不是可识别的歌曲库（无 song 等歌曲表数据）"); }
        if (db != null) { try { db.close(); } catch (Exception ignored) {} db = null; }
        if (dest.exists()) dest.delete();
        if (!part.renameTo(dest)) throw new Exception("曲库落盘失败");
        return useDbPath(dest.getAbsolutePath());
    }

    private static final String[] PREFETCH_EXTS = {".mkv", ".mp4", ".m4v", ".ts", ".webm", ".avi", ".mov", ".mp3", ".m4a", ".flac"};
    private static final int PREFETCH_BATCH = 3;
    private static final long RESERVE_BYTES = 1024L * 1024L * 1024L;
    private static final Object PREFETCH_LOCK = new Object();
    private static boolean prefetchRunning, prefetchDirty;

    static int maxPrefetch() {
        int v = prefs().getInt("cacheMax", 4);
        return v < 1 ? 4 : v;
    }
    static void setMaxPrefetch(int n) {
        prefs().edit().putInt("cacheMax", Math.max(1, n)).apply();
        try { prunePrefetch(prefetchDir(), null); } catch (Throwable ignored) {}
    }
    static boolean prefetchEnabled() { return prefs().getBoolean("prefetch", true); }
    static void setPrefetch(boolean on) {
        prefs().edit().putBoolean("prefetch", on).apply();
        if (on) prefetchQueue();
    }
    static File prefetchDir() {
        File d = new File(ctx().getFilesDir(), "ktv/prefetch");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }
    private static String prefetchKey(Song s) {
        String n = s.number == null ? "" : s.number.replaceAll("[^0-9A-Za-z_-]", "_");
        if (n.isEmpty()) n = "s";
        String cfg = "builtin";
        return n + "_" + Integer.toHexString(((s.number == null ? "" : s.number) + "|" + (s.name == null ? "" : s.name) + "|" + cfg).hashCode());
    }
    static File prefetchReady(Song s) {
        if (s == null) return null;
        try {
            File dir = prefetchDir();
            String key = prefetchKey(s);
            for (String ext : PREFETCH_EXTS) {
                File f = new File(dir, key + ext);
                if (f.isFile() && f.length() > 10240) {
                    f.setLastModified(System.currentTimeMillis());
                    return f;
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }
    private static String prefetchExt(String url) {
        String p = url.toLowerCase(Locale.ROOT).split("\\?")[0].split("#")[0];
        for (String ext : PREFETCH_EXTS) if (p.endsWith(ext)) return ext;
        return ".mkv";
    }
    static void prefetchQueue() {
        if (!prefetchEnabled()) return;
        synchronized (PREFETCH_LOCK) {
            if (prefetchRunning) { prefetchDirty = true; return; }
            prefetchRunning = true;
            prefetchDirty = false;
        }
        Thread t = new Thread(() -> {
            int started = 0;
            try {
                List<Song> todo = new ArrayList<>();
                synchronized (Core.class) { todo.addAll(queue); }
                for (Song s : todo) {
                    if (started >= PREFETCH_BATCH || !prefetchEnabled()) break;
                    if (s == null) continue;
                    synchronized (Core.class) {
                        boolean still = false;
                        for (Song q : queue) if (q.number.equals(s.number) && q.name.equals(s.name)) { still = true; break; }
                        if (!still) continue;
                    }
                    if (prefetchReady(s) != null) continue;
                    started++;
                    prefetchOne(s);
                }
            } catch (Throwable ignored) {
            } finally {
                boolean again;
                synchronized (PREFETCH_LOCK) {
                    prefetchRunning = false;
                    again = (prefetchDirty || started >= PREFETCH_BATCH) && prefetchEnabled();
                    prefetchDirty = false;
                }
                if (again) prefetchQueue();
            }
        }, "ktv-prefetch");
        t.setDaemon(true);
        t.start();
    }
    private static File prefetchOne(Song s) {
        File part = null;
        try {
            File ready = prefetchReady(s);
            if (ready != null) return ready;
            String u = resolveRemoteUrl(s);
            if (u == null) return null;
            String lower = u.toLowerCase(Locale.ROOT);
            if (!(lower.startsWith("http://") || lower.startsWith("https://"))) return null;
            if (lower.contains(".m3u8") || lower.contains(".mpd")) return null;
            File dir = prefetchDir();
            String key = prefetchKey(s);
            String ext = prefetchExt(u);
            File dest = new File(dir, key + ext);
            part = new File(dir, key + ext + ".part");
            if (part.exists()) part.delete();
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(10000); c.setReadTimeout(20000);
            c.setInstanceFollowRedirects(true);
            c.setRequestProperty("User-Agent", "okhttp/3.8.0");
            int code = c.getResponseCode();
            if (code < 200 || code >= 300) { c.disconnect(); part.delete(); return null; }
            long total = c.getContentLengthLong();
            if (total > 0 && total < 10240) { c.disconnect(); part.delete(); return null; }
            long done = 0;
            boolean stopped = false;
            try (InputStream in = c.getInputStream(); OutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[65536];
                int n;
                while ((n = in.read(buf)) > 0) {
                    if (!prefetchEnabled()) { stopped = true; break; }
                    out.write(buf, 0, n);
                    done += n;
                }
            } catch (Throwable th) {
                part.delete();
                return null;
            }
            if (stopped || done < 10240 || (total > 0 && done != total)) { part.delete(); return null; }
            if (dest.exists()) dest.delete();
            if (!part.renameTo(dest)) { part.delete(); return null; }
            dest.setLastModified(System.currentTimeMillis());
            prunePrefetch(dir, dest);
            enforceStorageReserve();
            return dest;
        } catch (Throwable ignored) {
            try { if (part != null) part.delete(); } catch (Throwable ignored2) {}
            return null;
        }
    }
    private static void prunePrefetch(File dir, File keep) {
        try {
            File[] fs = dir.listFiles();
            if (fs == null) return;
            long now = System.currentTimeMillis();
            List<File> files = new ArrayList<>();
            for (File f : fs) {
                if (!f.isFile()) continue;
                if (f.getName().endsWith(".part")) {
                    if (f != keep && now - f.lastModified() > 900000L) f.delete();
                    continue;
                }
                files.add(f);
            }
            files.sort((a, b) -> Long.compare(a.lastModified(), b.lastModified()));
            int maxFiles = maxPrefetch();
            while (files.size() > maxFiles) {
                File old = files.remove(0);
                if (old.equals(keep)) { files.add(old); continue; }
                old.delete();
            }
        } catch (Throwable ignored) {}
    }
    static void clearPrefetchCache() {
        try {
            File[] fs = prefetchDir().listFiles();
            if (fs != null) for (File f : fs) if (f.isFile()) f.delete();
        } catch (Throwable ignored) {}
    }
    static long[] prefetchCacheStats() {
        long count = 0, bytes = 0;
        try {
            File[] fs = prefetchDir().listFiles();
            if (fs != null) for (File f : fs) {
                if (!f.isFile()) continue;
                bytes += f.length();
                if (!f.getName().endsWith(".part")) count++;
            }
        } catch (Throwable ignored) {}
        return new long[]{count, bytes};
    }
    static String prefetchCacheSummary() {
        long[] st = prefetchCacheStats();
        long mb = st[1] / 1048576L;
        return st[0] + " 首 / " + (mb > 0 ? mb + "MB" : Math.max(0, st[1] / 1024L) + "KB");
    }
    private static Set<String> protectedCacheKeys() {
        Set<String> keys = new HashSet<>();
        synchronized (Core.class) {
            if (current != null) keys.add(prefetchKey(current));
            for (Song s : queue) if (s != null) keys.add(prefetchKey(s));
        }
        return keys;
    }
    static int enforceStorageReserve() {
        if (!prefs().getBoolean("autoDeleteCache", true)) return 0;
        int deleted = 0;
        try {
            File dir = prefetchDir();
            if (dir.getUsableSpace() >= RESERVE_BYTES) return 0;
            Set<String> keys = protectedCacheKeys();
            File[] fs = dir.listFiles();
            if (fs == null) return 0;
            List<File> files = new ArrayList<>();
            for (File f : fs) if (f.isFile()) files.add(f);
            files.sort((a, b) -> Long.compare(a.lastModified(), b.lastModified()));
            for (File f : files) {
                if (dir.getUsableSpace() >= RESERVE_BYTES) break;
                String name = f.getName();
                boolean protect = false;
                for (String k : keys) if (name.startsWith(k + ".")) { protect = true; break; }
                if (name.endsWith(".part") && System.currentTimeMillis() - f.lastModified() < 900000L) protect = true;
                if (protect) continue;
                if (f.delete()) deleted++;
            }
        } catch (Throwable ignored) {}
        return deleted;
    }
    static synchronized void resetDb() {
        if (db != null) { try { db.close(); } catch (Exception ignored) {} db = null; }
        dbPath = ""; songTable = "song"; cols.clear();
        resetCaches();
        File internal = new File(ctx().getFilesDir(), "ktv/song.db");
        if (internal.isFile()) internal.delete();
        File internal2 = new File(ctx().getFilesDir(), "song.db");
        if (internal2.isFile()) internal2.delete();
        prefs().edit().remove("dbPath").putBoolean("dbReset", true).apply();
        notifyChange();
    }

    static byte[] assetBytes(String rel) {
        try {
            File dir = env == null ? null : env.assetsDirectory();
            if (dir != null) {
                File[] fs = {new File(dir, rel), new File(dir, "assets/" + rel)};
                for (File f : fs) {
                    if (!f.isFile()) continue;
                    try (InputStream in = new FileInputStream(f)) {
                        ByteArrayOutputStream bos = new ByteArrayOutputStream();
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                        return bos.toByteArray();
                    }
                }
            }
            File archive = env == null ? null : env.archive();
            if (archive != null && archive.isFile()) {
                try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(archive)) {
                    java.util.zip.ZipEntry e = zf.getEntry("assets/" + rel);
                    if (e == null) e = zf.getEntry(rel);
                    if (e != null) try (InputStream in = zf.getInputStream(e)) {
                        ByteArrayOutputStream bos = new ByteArrayOutputStream();
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                        return bos.toByteArray();
                    }
                }
            }
        } catch (Throwable ignored) {}
        return null;
    }
    static String lanIp() {
        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            while (nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
                }
            }
        } catch (Exception ignored) {}
        return "127.0.0.1";
    }
    static Bitmap qrBitmap(String text, int size) {
        try {
            BitMatrix m = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size);
            Bitmap b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
            for (int y = 0; y < size; y++) for (int x = 0; x < size; x++)
                b.setPixel(x, y, m.get(x, y) ? Color.BLACK : Color.WHITE);
            return b;
        } catch (Exception e) { return null; }
    }

    private static boolean serverStarting;
    static synchronized void startServer() {
        if (serverStarting || (server != null && !server.isClosed())) return;
        serverStarting = true;
        new Thread(() -> {
            try {
                ServerSocket ss = new ServerSocket(PORT);
                synchronized (Core.class) { server = ss; serverStarting = false; }
                while (!ss.isClosed()) {
                    Socket s = ss.accept();
                    new Thread(() -> handle(s)).start();
                }
            } catch (Exception e) {
                synchronized (Core.class) { serverStarting = false; }
                status = "扫码控制台启动失败（端口 " + PORT + " 被占用？）：" + e.getMessage();
            }
        }).start();
    }
    static synchronized void stopServer() {
        try { if (server != null) server.close(); } catch (Exception ignored) {}
        server = null;
    }

    private static void handle(Socket s) {
        try {
            s.setSoTimeout(10000);
            InputStream raw = s.getInputStream();
            ByteArrayOutputStream head = new ByteArrayOutputStream();
            int matched = 0;
            while (head.size() < 16384) {
                int b = raw.read();
                if (b < 0) break;
                head.write(b);
                if ((matched == 0 || matched == 2) && b == '\r') matched++;
                else if ((matched == 1 || matched == 3) && b == '\n') matched++;
                else matched = b == '\r' ? 1 : 0;
                if (matched == 4) break;
            }
            String[] lines = new String(head.toByteArray(), StandardCharsets.UTF_8).split("\r\n");
            if (lines.length == 0 || lines[0].isEmpty()) { s.close(); return; }
            String[] parts = lines[0].split(" ");
            String path = parts.length > 1 ? parts[1] : "/";
            int len = 0;
            for (String h : lines)
                if (h.toLowerCase(Locale.ROOT).startsWith("content-length:"))
                    len = Integer.parseInt(h.substring(15).trim());
            if (len < 0 || len > 1048576) { s.close(); return; }
            byte[] bodyBytes = new byte[len];
            int read = 0;
            while (read < len) { int n = raw.read(bodyBytes, read, len - read); if (n < 0) break; read += n; }
            String body = new String(bodyBytes, 0, read, StandardCharsets.UTF_8);
            String rpath = path.split("\\?")[0];
            if (rpath.equals("/logo.png") || rpath.equals("/favicon.ico")) {
                byte[] img = assetBytes("ktv-logo.png");
                OutputStream out = s.getOutputStream();
                if (img != null && img.length > 0) {
                    out.write(("HTTP/1.1 200 OK\r\nContent-Type: image/png\r\nContent-Length: " + img.length
                        + "\r\nCache-Control: public,max-age=86400\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                    out.write(img);
                } else {
                    byte[] nf = "not found".getBytes(StandardCharsets.UTF_8);
                    out.write(("HTTP/1.1 404 Not Found\r\nContent-Type: text/plain; charset=utf-8\r\nContent-Length: " + nf.length
                        + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
                    out.write(nf);
                }
                out.flush(); s.close(); return;
            }
            String resp; String type = "application/json; charset=utf-8";
            if (path.equals("/") || path.startsWith("/index")) { resp = consoleHtml(); type = "text/html; charset=utf-8"; }
            else resp = api(path, body);
            byte[] bytes = resp.getBytes(StandardCharsets.UTF_8);
            OutputStream out = s.getOutputStream();
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: " + type + "\r\nContent-Length: " + bytes.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            out.write(bytes); out.flush(); s.close();
        } catch (Exception ignored) { try { s.close(); } catch (Exception e2) {} }
    }

    private static Map<String, String> params(String path) {
        Map<String, String> m = new HashMap<>();
        int i = path.indexOf('?');
        if (i < 0) return m;
        for (String kv : path.substring(i + 1).split("&")) {
            String[] p = kv.split("=", 2);
            try { m.put(URLDecoder.decode(p[0], "UTF-8"), p.length > 1 ? URLDecoder.decode(p[1], "UTF-8") : ""); }
            catch (Exception ignored) {}
        }
        return m;
    }
    private static Song songFrom(JSONObject o) {
        Song s = new Song();
        s.number = o.optString("number"); s.name = o.optString("name");
        s.singer = o.optString("singer"); s.lang = o.optString("lang"); s.type = o.optString("type");
        s.url = o.optString("url");
        return s;
    }
    private static String api(String path, String body) {
        try {
            Map<String, String> p = params(path);
            String route = path.split("\\?")[0];
            JSONObject o = new JSONObject();
            if (route.equals("/api/state")) {
                o.put("current", current == null ? JSONObject.NULL : current.json());
                o.put("playing", playing); o.put("status", status);
                o.put("vocalOriginal", vocalOriginal); o.put("volume", volume); o.put("muted", muted); o.put("tone", tone);
                JSONArray q = new JSONArray();
                synchronized (Core.class) { for (Song s : queue) q.put(s.json()); }
                o.put("queue", q); o.put("db", hasDb()); o.put("count", songCount());
            } else if (route.equals("/api/search")) {
                JSONArray a = new JSONArray();
                for (Song s : search(p.getOrDefault("q", ""), 60, 0)) a.put(s.json());
                o.put("songs", a);
            } else if (route.equals("/api/hot")) {
                JSONArray a = new JSONArray();
                for (Song s : hot(60, 0)) a.put(s.json());
                o.put("songs", a);
            } else if (route.equals("/api/singers")) {
                String q = p.getOrDefault("q", "");
                String group = p.getOrDefault("group", "全部歌手");
                int offset = 0, limit = 48;
                try { offset = Math.max(0, Integer.parseInt(p.getOrDefault("offset", "0"))); } catch (Exception ignored) {}
                try { limit = Math.max(1, Math.min(120, Integer.parseInt(p.getOrDefault("limit", "48")))); } catch (Exception ignored) {}
                List<String> names = singersPage(q, group, limit, offset);
                JSONArray a = new JSONArray();
                for (String nm : names) {
                    JSONObject so = new JSONObject();
                    so.put("name", nm);
                    so.put("img", String.valueOf(singerImage(nm)));
                    a.put(so);
                }
                o.put("singers", a);
                o.put("total", singerCount(q, group));
                o.put("groups", new JSONArray(singerGroups()));
            } else if (route.equals("/api/singer")) {
                String nm = p.getOrDefault("name", "");
                JSONArray a = new JSONArray();
                for (Song s : bySinger(nm, 60, 0)) a.put(s.json());
                o.put("songs", a);
                o.put("total", countBySinger(nm));
                o.put("name", nm);
            } else if (route.equals("/api/point") || route.equals("/api/top") || route.equals("/api/fav")) {
                Song s = songFrom(new JSONObject(body));
                if (route.equals("/api/fav")) { toggleFav(s); o.put("ok", true); }
                else if (inQueue(s)) { o.put("ok", false); o.put("error", "已在已点列表中"); }
                else if (!canPlay(s)) { o.put("ok", false); o.put("error", "曲库只有歌目、编号不是数字，内置解析无法匹配；可放 MV 文件或使用带直链的 db"); }
                else { enqueue(s, route.equals("/api/top")); o.put("ok", true); }
            } else if (route.equals("/api/control")) {
                String c = new JSONObject(body).optString("cmd");
                sendCommand(c);
                o.put("ok", true);
            } else if (route.equals("/api/volume")) {
                JSONObject b = new JSONObject(body);
                if (b.has("volume")) volume = Math.max(0, Math.min(100, b.optInt("volume", volume)));
                if (b.has("muted")) muted = b.optBoolean("muted", muted);
                if (b.has("vocalOriginal")) vocalOriginal = b.optBoolean("vocalOriginal", vocalOriginal);
                sendCommand("volume");
                o.put("ok", true);
                o.put("volume", volume);
                o.put("muted", muted);
                o.put("vocalOriginal", vocalOriginal);
            } else if (route.equals("/api/queue/remove")) {
                int idx = new JSONObject(body).optInt("index", -1);
                synchronized (Core.class) { if (idx >= 0 && idx < queue.size()) queue.remove(idx); }
                notifyChange(); prefetchQueue(); o.put("ok", true);
            } else if (route.equals("/api/queue/top")) {
                int idx = new JSONObject(body).optInt("index", -1);
                synchronized (Core.class) {
                    if (idx > 0 && idx < queue.size()) queue.add(0, queue.remove(idx));
                }
                notifyChange(); prefetchQueue(); o.put("ok", true);
            } else o.put("error", "unknown");
            return o.toString();
        } catch (Exception e) {
            return "{\"error\":\"" + String.valueOf(e.getMessage()).replace("\"", "'") + "\"}";
        }
    }

    private static String consoleCss() {
        return "*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}"
            + "html,body{margin:0;background:#10031f;color:#fff;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI','PingFang SC','Microsoft YaHei',sans-serif}"
            + "body{min-height:100vh;background:linear-gradient(155deg,#260943 0,#10031f 56%,#080110 100%);overflow-x:hidden}"
            + "button,input{font:inherit}button{border:0;color:inherit;cursor:pointer;background:none}"
            + ".aurora{position:fixed;border-radius:50%;filter:blur(70px);opacity:.45;pointer-events:none}"
            + ".a1{width:280px;height:280px;background:#7d20d7;right:-110px;top:-80px}"
            + ".a2{width:260px;height:260px;background:#d82c9e;left:-150px;bottom:80px;opacity:.23}"
            + ".app{position:relative;z-index:1;width:min(100%,520px);margin:auto;min-height:100vh;padding:env(safe-area-inset-top) 0 calc(92px + env(safe-area-inset-bottom))}"
            + ".top{height:74px;padding:14px 18px 10px;display:flex;align-items:center;justify-content:space-between}"
            + ".brand{display:flex;align-items:center;gap:10px}"
            + ".mark{flex:0 0 42px;width:42px;height:42px;border-radius:12px;display:block;object-fit:cover;box-shadow:0 8px 24px rgba(123,40,220,.35)}"
            + ".brand h1{margin:0;font-size:19px;letter-spacing:.5px}.brand h1 em{font-style:normal;color:#ffd56a;font-size:13px;margin-left:3px}"
            + ".brand p{margin:4px 0 0;font-size:11px;color:#c9b9d6}"
            + ".dot{display:inline-block;width:6px;height:6px;border-radius:50%;background:#62e6a5;margin-right:5px;vertical-align:middle}"
            + ".dot.off{background:#ff769a}"
            + ".qbadge{display:flex;align-items:center;gap:7px;padding:7px 10px;border-radius:15px;background:linear-gradient(135deg,rgba(255,213,106,.16),rgba(255,165,55,.06));border:1px solid rgba(255,213,106,.2);color:#f7dfaa;font-size:11px}"
            + ".qbadge b{min-width:22px;height:22px;padding:0 5px;border-radius:8px;display:grid;place-items:center;background:linear-gradient(135deg,#ffd56a,#ffb23f);color:#431440;font-size:11px}"
            + ".page{display:none;padding:4px 16px 18px}.page.on{display:block}"
            + ".hero{position:relative;display:flex;align-items:center;gap:14px;padding:18px;border-radius:24px;background:linear-gradient(135deg,rgba(141,49,218,.62),rgba(95,28,147,.42) 56%,rgba(240,78,177,.22));border:1px solid rgba(255,255,255,.15);overflow:hidden;min-height:120px}"
            + ".album{flex:0 0 76px;width:76px;height:76px;border-radius:20px;background:linear-gradient(145deg,#f1a059,#ce3ac1 48%,#6532c8);display:grid;place-items:center;box-shadow:0 10px 26px rgba(20,0,35,.4)}"
            + ".disc{width:60px;height:60px;border-radius:16px;display:grid;place-items:center;background:repeating-radial-gradient(circle,#1d0e2b 0 4px,#2b143b 5px 8px);font-size:22px}"
            + ".eyebrow{font-size:11px;color:#eadff3;letter-spacing:1px}"
            + ".hero h2{margin:8px 0 4px;font-size:21px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}"
            + ".hero p{margin:0;font-size:12px;color:#d6c3e4;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}"
            + ".ctrls{display:grid;grid-template-columns:1fr 1.18fr 1fr;gap:12px;padding:18px 4px 14px}"
            + ".ctrls button{height:62px;border-radius:20px;background:rgba(255,255,255,.07);border:1px solid rgba(255,255,255,.09);display:flex;flex-direction:column;align-items:center;justify-content:center;font-size:11px;color:#dcd0e7;gap:5px}"
            + ".ctrls b{font-size:19px;font-weight:400;line-height:20px}"
            + ".ctrls .pri{height:70px;border-radius:24px;background:linear-gradient(145deg,#b551ff,#7028d8);color:#fff;box-shadow:0 12px 28px rgba(119,35,219,.4)}"
            + ".card{background:linear-gradient(145deg,rgba(255,255,255,.105),rgba(255,255,255,.05));border:1px solid rgba(255,255,255,.12);border-radius:20px;padding:14px;margin-bottom:12px}"
            + ".ptitle{display:flex;justify-content:space-between;align-items:center;margin-bottom:10px;font-size:14px;font-weight:600}"
            + ".ptitle small{font-weight:400;color:#b9a9c9;font-size:11px}"
            + ".seg{display:grid;grid-template-columns:1fr 1fr;gap:8px;margin-bottom:12px}"
            + ".seg button{height:38px;border-radius:12px;background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.08);font-size:13px;color:#cfc2dd}"
            + ".seg button.on{background:linear-gradient(135deg,rgba(156,77,255,.55),rgba(236,90,204,.35));border-color:rgba(255,255,255,.28);color:#fff;font-weight:600}"
            + ".arow{display:flex;justify-content:space-between;align-items:center;font-size:12px;color:#d6c9e2;margin:8px 0 2px}"
            + ".arow b{color:#ffd56a}"
            + "input[type=range]{width:100%;accent-color:#a35bff;height:26px}"
            + ".next{display:flex;align-items:center;gap:12px;padding:12px 14px;border-radius:18px;background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.1);margin-bottom:12px}"
            + ".next .no{width:38px;height:38px;border-radius:12px;background:linear-gradient(145deg,#3a2566,#1c1038);display:grid;place-items:center;color:#ffd56a;font-weight:700;font-size:13px}"
            + ".next small{display:block;font-size:10px;color:#b9a9c9}.next b{display:block;font-size:14px;margin-top:3px;max-width:150px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}"
            + ".next .go{margin-left:auto;font-size:12px;color:#ffd56a}"
            + ".head{display:flex;justify-content:space-between;align-items:flex-end;padding:6px 2px 12px}"
            + ".head p{margin:0;font-size:10px;letter-spacing:2px;color:#b9a9c9}.head h2{margin:4px 0 0;font-size:21px}.head span{font-size:11px;color:#b9a9c9}"
            + ".form{display:flex;gap:8px;margin-bottom:12px}"
            + ".form input{flex:1;min-width:0;height:42px;border-radius:14px;border:1px solid rgba(255,255,255,.14);background:rgba(255,255,255,.07);padding:0 14px;color:#fff;font-size:14px;outline:none}"
            + ".form button{height:42px;padding:0 16px;border-radius:14px;background:linear-gradient(135deg,#b551ff,#7028d8);font-size:13px;font-weight:600}"
            + ".bhead{display:flex;justify-content:space-between;align-items:center;padding:6px 2px;font-size:12px;color:#b9a9c9}"
            + ".row{display:flex;align-items:center;gap:10px;padding:10px 10px;border-radius:14px;background:rgba(255,255,255,.055);border:1px solid rgba(255,255,255,.07);margin-bottom:7px}"
            + ".idx{flex:0 0 24px;font-size:11px;color:#9c8fb0;text-align:center}.idx.play{color:#ffd56a;font-size:14px}"
            + ".info{flex:1;min-width:0}.info b{display:block;font-size:14px;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}"
            + ".info p{margin:3px 0 0;font-size:11px;color:#b9a9c9;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}"
            + ".info .live{display:inline-block;font-size:10px;color:#62e6a5;margin-bottom:2px}"
            + ".act{display:flex;gap:6px;flex:0 0 auto}"
            + ".act button{height:30px;padding:0 10px;border-radius:10px;font-size:11px;background:rgba(255,255,255,.1);border:1px solid rgba(255,255,255,.12);color:#fff}"
            + ".act button.p{background:linear-gradient(135deg,#ffd56a,#ffb23f);color:#431440;font-weight:600;border:0}"
            + ".act button.d{background:rgba(255,118,154,.16);border-color:rgba(255,118,154,.3);color:#ffb3c5}"
            + ".act button.dis{background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.08);color:#7d738f;font-weight:500;cursor:not-allowed;opacity:.75}"
            + ".empty{padding:26px 10px;text-align:center;color:#9c8fb0;font-size:12px}"
            + "nav{position:fixed;z-index:5;left:50%;bottom:0;transform:translateX(-50%);width:min(100%,520px);display:grid;grid-template-columns:repeat(3,1fr);gap:6px;padding:8px 14px calc(10px + env(safe-area-inset-bottom));background:linear-gradient(to top,rgba(8,1,16,.96),rgba(8,1,16,.72));border-top:1px solid rgba(255,255,255,.08)}"
            + "nav button{position:relative;height:50px;border-radius:16px;display:flex;flex-direction:column;align-items:center;justify-content:center;font-size:11px;color:#9c8fb0;gap:3px}"
            + "nav button i{font-style:normal;font-size:17px;line-height:18px}"
            + "nav button.on{color:#fff;background:rgba(255,255,255,.09)}"
            + "nav button b{position:absolute;top:4px;right:18px;min-width:16px;height:16px;padding:0 4px;border-radius:8px;background:#fd3359;font-size:10px;display:grid;place-items:center}"
            + "#toast{position:fixed;z-index:9;left:50%;bottom:96px;transform:translateX(-50%) translateY(8px);max-width:82%;padding:9px 16px;border-radius:14px;background:rgba(30,15,55,.95);border:1px solid rgba(255,255,255,.16);font-size:12px;opacity:0;pointer-events:none;transition:.2s}"
            + "#toast.on{opacity:1;transform:translateX(-50%) translateY(0)}"
            + ".tabs{display:grid;grid-template-columns:repeat(3,1fr);gap:8px;margin-bottom:12px}"
            + ".tabs button{height:40px;border-radius:14px;background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.08);font-size:13px;color:#cfc2dd}"
            + ".tabs button.on{background:linear-gradient(135deg,#9c4dff,#ec5acc);border-color:rgba(255,255,255,.26);color:#fff;font-weight:600;box-shadow:0 8px 20px rgba(120,50,220,.28)}"
            + ".pane{display:none}.pane.on{display:block}"
            + ".chips{display:flex;gap:6px;overflow-x:auto;padding:0 0 10px;scrollbar-width:none}"
            + ".chips::-webkit-scrollbar{display:none}"
            + ".chips button{flex:0 0 auto;height:30px;padding:0 12px;border-radius:15px;background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.09);font-size:12px;color:#cfc2dd}"
            + ".chips button.on{background:linear-gradient(135deg,rgba(156,77,255,.6),rgba(236,90,204,.42));border-color:rgba(255,255,255,.28);color:#fff}"
            + ".singers{display:grid;grid-template-columns:repeat(4,1fr);gap:8px}"
            + ".sgn{display:flex;flex-direction:column;align-items:center;gap:6px;padding:10px 4px;border-radius:16px;background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.08);min-width:0}"
            + ".sgn .av{position:relative;width:46px;height:46px;border-radius:50%;overflow:hidden;background:linear-gradient(135deg,#7d20d7,#d82c9e);display:grid;place-items:center;font-size:16px;font-weight:700;color:#fff}"
            + ".sgn .av img{position:absolute;inset:0;width:100%;height:100%;object-fit:cover}"
            + ".sgn b{max-width:100%;font-size:12px;font-weight:500;white-space:nowrap;overflow:hidden;text-overflow:ellipsis}"
            + ".more{display:none;width:100%;height:38px;margin-top:8px;border-radius:12px;background:rgba(255,255,255,.07);border:1px solid rgba(255,255,255,.1);font-size:12px;color:#d6c9e2}.more.on{display:block}"
            + ".backbar{display:flex;align-items:center;gap:10px;margin-bottom:10px;padding:2px 0}"
            + ".backbar button{height:32px;padding:0 12px;border-radius:11px;background:rgba(255,255,255,.08);border:1px solid rgba(255,255,255,.12);font-size:12px;color:#fff}"
            + ".backbar b{font-size:14px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}"
            + ".idx.top1{color:#ffd56a}.idx.top2{color:#ffb3c5}.idx.top3{color:#c9a4ff}"
            + ".off{display:none;margin:0 16px 8px;padding:8px 12px;border-radius:12px;background:rgba(255,118,154,.15);border:1px solid rgba(255,118,154,.3);color:#ffb3c5;font-size:11px}"
            + ".off.on{display:block}";
    }

    private static String consoleBody() {
        return "<div class=\"aurora a1\"></div><div class=\"aurora a2\"></div>"
            + "<div class=\"app\">"
            + "<header class=\"top\"><div class=\"brand\"><img class=\"mark\" src=\"/logo.png\" alt=\"多聚K歌\"><div><h1>多聚<em>KTV</em></h1>"
            + "<p><span id=\"connDot\" class=\"dot off\"></span><span id=\"conn\">正在连接…</span></p></div></div>"
            + "<button class=\"qbadge\" data-go=\"queue\"><b id=\"qCount\">0</b><span>已点歌曲</span></button></header>"
            + "<div id=\"offline\" class=\"off\">连接中断，正在重新连接…</div>"
            + "<main>"
            + "<section id=\"remote\" class=\"page on\">"
            + "<article class=\"hero\"><div class=\"album\"><div class=\"disc\">♪</div></div>"
            + "<div style=\"min-width:0;flex:1\"><div class=\"eyebrow\">正在播放</div><h2 id=\"nowTitle\">暂无歌曲</h2><p id=\"nowSinger\">请先点一首喜欢的歌</p></div></article>"
            + "<div class=\"ctrls\"><button onclick=\"ctl('replay')\"><b>↻</b>重唱</button>"
            + "<button id=\"playBtn\" class=\"pri\" onclick=\"ctl('pause')\"><b id=\"playIcon\">▶</b><span id=\"playText\">播放</span></button>"
            + "<button onclick=\"ctl('next')\"><b>›|</b>切歌</button></div>"
            + "<article class=\"card\"><div class=\"ptitle\"><span>🎤 声音控制</span><small>即时生效</small></div>"
            + "<div class=\"seg\"><button id=\"accomp\" onclick=\"setVocal(false)\">伴唱</button><button id=\"orig\" onclick=\"setVocal(true)\">原唱</button></div>"
            + "<div class=\"arow\"><span>音乐音量</span><b><span id=\"volVal\">80</span>%</b></div>"
            + "<input id=\"vol\" type=\"range\" min=\"0\" max=\"100\" value=\"80\" oninput=\"setVol(this.value)\">"
            + "<div class=\"arow\"><span>升降调</span><b id=\"toneVal\">0 半音</b></div>"
            + "<div class=\"act\" style=\"justify-content:flex-start\"><button onclick=\"ctl('toneDown')\">降调</button><button onclick=\"ctl('toneUp')\">升调</button><button id=\"muteBtn\" onclick=\"ctl('mute')\">静音</button></div>"
            + "</article>"
            + "<article class=\"next\"><div class=\"no\">♪</div><div style=\"min-width:0\"><small>下一首</small><b id=\"nextSong\">队列为空</b></div>"
            + "<button class=\"go\" data-go=\"queue\">查看队列 ›</button></article>"
            + "</section>"
            + "<section id=\"search\" class=\"page\">"
            + "<div class=\"head\"><div><p>SONG LIBRARY</p><h2>想唱什么？</h2></div><span id=\"libInfo\">曲库加载中…</span></div>"
            + "<div class=\"tabs\"><button class=\"on\" data-tab=\"rank\" onclick=\"setTab('rank')\">排行榜</button><button data-tab=\"name\" onclick=\"setTab('name')\">歌名</button><button data-tab=\"singer\" onclick=\"setTab('singer')\">歌手</button></div>"
            + "<div id=\"pane-rank\" class=\"pane on\">"
            + "<div class=\"bhead\"><span>热歌排行榜</span><span id=\"rankCount\"></span></div>"
            + "<div id=\"rankList\"></div></div>"
            + "<div id=\"pane-name\" class=\"pane\">"
            + "<form class=\"form\" onsubmit=\"doSearch();return false\"><input id=\"q\" autocomplete=\"off\" placeholder=\"输入歌名 / 首字母\"><button type=\"submit\">搜索</button></form>"
            + "<div class=\"bhead\"><span id=\"nameTitle\">输入歌名搜索</span><span id=\"nameCount\"></span></div>"
            + "<div id=\"nameList\"></div></div>"
            + "<div id=\"pane-singer\" class=\"pane\">"
            + "<form class=\"form\" onsubmit=\"doSingerSearch();return false\"><input id=\"sq\" autocomplete=\"off\" placeholder=\"搜索歌手名 / 首字母\"><button type=\"submit\">搜索</button></form>"
            + "<div class=\"chips\" id=\"singerGroups\"></div>"
            + "<div id=\"singerBrowse\"><div class=\"bhead\"><span id=\"singerTitle\">歌手列表</span><span id=\"singerCount\"></span></div>"
            + "<div id=\"singerList\" class=\"singers\"></div>"
            + "<button id=\"singerMore\" class=\"more\" onclick=\"loadSingers(true)\">加载更多</button></div>"
            + "<div id=\"singerSongs\" style=\"display:none\"><div class=\"backbar\"><button onclick=\"backSingers()\">‹ 返回歌手</button><b id=\"singerSongTitle\"></b></div>"
            + "<div class=\"bhead\"><span>歌手歌曲</span><span id=\"singerSongCount\"></span></div>"
            + "<div id=\"singerSongList\"></div></div>"
            + "</div>"
            + "</section>"
            + "<section id=\"queue\" class=\"page\">"
            + "<div class=\"head\"><div><p>PLAY QUEUE</p><h2>已点歌单</h2></div><span id=\"queueHead\">0 首</span></div>"
            + "<div class=\"bhead\"><span>置顶歌曲将排在当前歌曲之后</span><span></span></div>"
            + "<div id=\"queueList\"></div>"
            + "</section>"
            + "</main>"
            + "<nav><button class=\"on\" data-go=\"remote\"><i>⌂</i>遥控</button>"
            + "<button data-go=\"search\"><i>⌕</i>搜歌</button>"
            + "<button data-go=\"queue\"><i>≡</i>已点<b id=\"navCount\" style=\"display:none\">0</b></button></nav>"
            + "</div><div id=\"toast\"></div>";
    }

    private static String consoleJs() {
        return "var page='remote',lastQueueKey='',volTimer=0,volBusy=false;"
            + "var tab='rank',groups=[],singerItems=[],singerState={q:'',group:'全部歌手',offset:0,total:0,loading:false};"
            + "var S=[[],[],[]];"
            + "function $(id){return document.getElementById(id)}"
            + "function esc(s){var m={38:'&amp;',60:'&lt;',62:'&gt;'};return String(s==null?'':s).replace(/[&<>]/g,function(c){return m[c.charCodeAt(0)]||c}).replace(/\\x27/g,'&#39;').replace(/\\x22/g,'&quot;')}"
            + "function toast(t){var e=$('toast');e.textContent=t;e.className='on';clearTimeout(e._t);e._t=setTimeout(function(){e.className=''},1800)}"
            + "function setConn(ok){$('offline').className=ok?'off':'off on';$('connDot').className=ok?'dot':'dot off';$('conn').textContent=ok?'已连接':'正在连接…'}"
            + "function api(u,b){var o=b?{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(b),cache:'no-store'}:{cache:'no-store'};return fetch(u,o).then(function(r){return r.json()}).then(function(d){if(d&&(d.ok===false||d.error))throw new Error(d.error||'操作失败');setConn(true);return d}).catch(function(e){if(!b)setConn(false);throw e})}"
            + "function open(p){page=p;var ps=document.querySelectorAll('.page');for(var i=0;i<ps.length;i++)ps[i].className='page'+(ps[i].id===p?' on':'');var ns=document.querySelectorAll('nav button');for(var j=0;j<ns.length;j++)ns[j].className=ns[j].getAttribute('data-go')===p?'on':'';if(p==='search')refreshTab();if(p==='queue')loadState()}"
            + "document.addEventListener('click',function(e){var b=e.target&&e.target.closest?e.target.closest('[data-go]'):null;if(b)open(b.getAttribute('data-go'))});"
            + "var QSET={},QKEY='';"
            + "function qkey(s){return (s.number||'')+'|'+(s.name||'')}"
            + "function songRow(s,i,k,rank){var cls='idx'+(rank&&i<3?' top'+(i+1):'');var q=QSET[qkey(s)];return '<div class=row><div class=\"'+cls+'\">'+(i+1)+'</div><div class=info><b>'+esc(s.name)+'</b><p>'+esc(s.singer)+(s.lang?' · '+esc(s.lang):'')+'</p></div><div class=act>'+(q?'<button class=\"p dis\" disabled>已点</button>':'<button class=p onclick=point('+k+','+i+',0)>点歌</button>')+'<button onclick=point('+k+','+i+',1)>顶歌</button></div></div>'}"
            + "function rerenderLists(){var ids=['rankList','nameList','singerSongList'];for(var i=0;i<ids.length;i++){var e=$(ids[i]);if(e&&e._a)renderSongs.apply(null,e._a)}}"
            + "function point(k,i,top){var s=S[k][i];if(!s)return;api(top?'/api/top':'/api/point',s).then(function(){if(!top){QSET[qkey(s)]=1;rerenderLists()}toast((top?'已顶歌：':'已点歌：')+s.name);loadState()}).catch(function(e){toast(e.message);loadState()})}"
            + "function renderSongs(el,count,title,elTitle,k,rank){S[k]=S[k]||[];var a=S[k];var box=$(el);box._a=[el,count,title,elTitle,k,rank];box.innerHTML=a.length?a.map(function(s,i){return songRow(s,i,k,rank)}).join(''):'<div class=empty>暂无歌曲</div>';$(count).textContent=a.length?a.length+' 首':'';if(elTitle)$(elTitle).textContent=title}"
            + "function setTab(t){tab=t;var bs=document.querySelectorAll('#search .tabs button');for(var i=0;i<bs.length;i++)bs[i].className=bs[i].getAttribute('data-tab')===t?'on':'';var ps=document.querySelectorAll('#search .pane');for(var j=0;j<ps.length;j++)ps[j].className='pane'+(ps[j].id==='pane-'+t?' on':'');refreshTab()}"
            + "function refreshTab(){if(tab==='rank')loadRank();else if(tab==='name'){if($('q').value.trim())doSearch()}else if(tab==='singer'){if($('singerSongs').style.display!=='none')return;loadSingers(false)}}"
            + "function loadRank(){api('/api/hot').then(function(d){S[0]=d.songs||[];renderSongs('rankList','rankCount','热歌排行榜',null,0,true)}).catch(function(e){S[0]=[];renderSongs('rankList','rankCount','热歌排行榜',null,0,true);toast(e.message)})}"
            + "function doSearch(){var q=$('q').value.trim();if(!q){S[1]=[];renderSongs('nameList','nameCount','输入歌名搜索','nameTitle',1,false);return}$('nameCount').textContent='搜索中…';api('/api/search?q='+encodeURIComponent(q)).then(function(d){S[1]=d.songs||[];renderSongs('nameList','nameCount','搜索：'+q,'nameTitle',1,false)}).catch(function(e){S[1]=[];renderSongs('nameList','nameCount','搜索：'+q,'nameTitle',1,false);toast(e.message)})}"
            + "function renderGroups(){var h='';for(var i=0;i<groups.length;i++)h+='<button class=\"'+(groups[i]===singerState.group?'on':'')+'\" onclick=setGroup('+i+')>'+esc(groups[i])+'</button>';$('singerGroups').innerHTML=h}"
            + "function setGroup(i){if(!groups[i])return;singerState.group=groups[i];renderGroups();loadSingers(false)}"
            + "function doSingerSearch(){singerState.q=$('sq').value.trim();loadSingers(false)}"
            + "function renderSingers(){var h='';for(var i=0;i<singerItems.length;i++){var s=singerItems[i];var ch=esc((s.name||'?').slice(0,1));var img=s.img?'<img src=\"'+esc(s.img)+'\" loading=lazy onerror=\"this.remove()\">':'';h+='<button class=sgn onclick=pickSinger('+i+')><span class=av>'+ch+img+'</span><b>'+esc(s.name)+'</b></button>'}if(!singerItems.length)h='<div class=empty style=\"grid-column:1/-1\">没有找到歌手</div>';$('singerList').innerHTML=h;$('singerTitle').textContent=singerState.group;$('singerCount').textContent=singerState.total?singerItems.length+' / '+singerState.total+' 位':'';var more=$('singerMore');more.className=singerItems.length<singerState.total?'more on':'more';more.textContent='加载更多歌手'}"
            + "function loadSingers(append){if(singerState.loading)return;singerState.loading=true;if(!append){singerState.offset=0;singerItems=[];$('singerBrowse').style.display='block';$('singerSongs').style.display='none';$('singerList').innerHTML='<div class=empty style=\"grid-column:1/-1\">加载中…</div>';$('singerMore').className='more';$('singerCount').textContent=''}if(append)$('singerMore').textContent='加载中…';var url='/api/singers?limit=48&offset='+singerState.offset+'&group='+encodeURIComponent(singerState.group)+'&q='+encodeURIComponent(singerState.q);api(url).then(function(d){singerState.loading=false;var gs=d.groups||[];if(gs.length&&!groups.length){groups=gs;renderGroups()}var arr=d.singers||[];singerState.total=d.total||0;singerState.offset+=arr.length;if(append)singerItems=singerItems.concat(arr);else singerItems=arr;renderSingers()}).catch(function(e){singerState.loading=false;$('singerMore').textContent='加载更多';toast(e.message)})}"
            + "function pickSinger(i){var s=singerItems[i];if(!s)return;$('singerBrowse').style.display='none';$('singerSongs').style.display='block';$('singerSongTitle').textContent=s.name;$('singerSongCount').textContent='加载中…';$('singerSongList').innerHTML='';api('/api/singer?name='+encodeURIComponent(s.name)).then(function(d){S[2]=d.songs||[];renderSongs('singerSongList','singerSongCount','',null,2,false)}).catch(function(e){S[2]=[];renderSongs('singerSongList','singerSongCount','',null,2,false);toast(e.message)})}"
            + "function backSingers(){$('singerSongs').style.display='none';$('singerBrowse').style.display='block'}"
            + "function ctl(c){api('/api/control',{cmd:c}).then(function(){loadState()}).catch(function(e){toast(e.message)})}"
            + "function setVol(v){v=Number(v);$('volVal').textContent=v;clearTimeout(volTimer);volTimer=setTimeout(function(){api('/api/volume',{volume:v}).catch(function(){})},140)}"
            + "function setVocal(on){api('/api/volume',{vocalOriginal:!!on}).then(function(){loadState()}).catch(function(e){toast(e.message)})}"
            + "function queueTop(i){api('/api/queue/top',{index:i}).then(function(){toast('已置顶');loadState()}).catch(function(e){toast(e.message)})}"
            + "function queueDel(i){api('/api/queue/remove',{index:i}).then(function(){toast('已删除');loadState()}).catch(function(e){toast(e.message)})}"
            + "function renderQueue(q){$('queueHead').textContent=q.length+' 首';var el=$('queueList');if(!q.length){el.innerHTML='<div class=empty>队列空，去搜歌点几首吧</div>';return}el.innerHTML=q.map(function(s,i){return '<div class=row><div class=idx>'+('0'+(i+1)).slice(-2)+'</div><div class=info><b>'+esc(s.name)+'</b><p>'+esc(s.singer)+(s.lang?' · '+esc(s.lang):'')+'</p></div><div class=act><button onclick=queueTop('+i+')>置顶</button><button class=d onclick=queueDel('+i+')>删除</button></div></div>'}).join('')}"
            + "function renderState(d){d=d||{};var c=d.current||{};var playing=!!d.playing&&!!c.name;$('nowTitle').textContent=c.name||'暂无歌曲';$('nowSinger').textContent=c.name?(c.singer||'未知歌手'):'请先点一首喜欢的歌';$('playIcon').textContent=playing?'Ⅱ':'▶';$('playText').textContent=playing?'暂停':'播放';var q=d.queue||[];var nq=q[0]||null;$('nextSong').textContent=nq?nq.name:'队列为空';$('libInfo').textContent=d.db?('曲库 '+d.count+' 首'):'曲库未就绪';if(!volBusy){var v=typeof d.volume==='number'?d.volume:80;$('vol').value=v;$('volVal').textContent=v}$('muteBtn').textContent=d.muted?'取消静音':'静音';$('toneVal').textContent=(d.tone>0?'+':'')+(d.tone||0)+' 半音';$('accomp').className=d.vocalOriginal?'':'on';$('orig').className=d.vocalOriginal?'on':'';$('qCount').textContent=q.length;var nc=$('navCount');nc.textContent=q.length;nc.style.display=q.length?'grid':'none';var key=q.map(function(x){return x.number+x.name}).join('|');if(key!==lastQueueKey||page==='queue'){lastQueueKey=key;renderQueue(q)}var ns={};for(var qi=0;qi<q.length;qi++)ns[qkey(q[qi])]=1;var nk=Object.keys(ns).sort().join(',');if(nk!==QKEY){QKEY=nk;QSET=ns;rerenderLists()}}"
            + "function loadState(){api('/api/state').then(renderState).catch(function(){})}"
            + "var vb=function(){volBusy=true};var ve=function(){setTimeout(function(){volBusy=false},450)};"
            + "var vi=$('vol');vi.addEventListener('pointerdown',vb);vi.addEventListener('touchstart',vb);vi.addEventListener('mousedown',vb);"
            + "vi.addEventListener('pointerup',ve);vi.addEventListener('touchend',ve);vi.addEventListener('mouseup',ve);vi.addEventListener('pointercancel',ve);vi.addEventListener('touchcancel',ve);"
            + "loadState();setInterval(function(){if(!document.hidden)loadState()},2500);";
    }
    private static String consoleHtml() {
        StringBuilder sb = new StringBuilder(consoleBody().length() + consoleCss().length() + consoleJs().length() + 600);
        sb.append("<!doctype html><html lang=zh><head><meta charset=utf-8>")
            .append("<meta name=viewport content='width=device-width,initial-scale=1,maximum-scale=1,viewport-fit=cover'>")
            .append("<meta name=theme-color content='#17052f'><link rel=icon type=image/png href=/logo.png><title>多聚K歌 手机点歌</title><style>")
            .append(consoleCss()).append("</style></head><body>")
            .append(consoleBody()).append("<script>").append(consoleJs()).append("</script></body></html>");
        return sb.toString();
    }
}
