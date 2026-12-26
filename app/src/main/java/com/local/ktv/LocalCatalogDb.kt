package com.local.ktv

import android.content.Context
import android.content.SharedPreferences
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.math.min

/**
 * 多聚 KTV 本地曲库引擎（移植自 qfwc258/cwktv 的 Core 曲库部分）。
 *
 * 功能：
 * 1. 识别通用 KTV SQLite 曲库（song / songs / ktv_song / song_list … 表），
 *    自动探测编号、歌名、歌手、语种、分类、热度与直链列；
 * 2. 选择本地曲库文件（.db / .sqlite / .sqlite3）并导入到统一目录；
 * 3. 从官方接口下载最新曲库（约 110MB，支持 Range 断点续传）；
 * 4. 重新扫描常见存储位置中的可用曲库；
 * 5. 提供与 [MuseDatabase] 同名的查询适配方法，使麦动全部点歌/检索/歌手/分类
 *    界面无需改动即可直接使用所选本地曲库；
 * 6. 播放取址：优先使用曲库内直链，否则按数字编号走多聚内置解析接口。
 *
 * 与官方 Muse 曲库的关系：本引擎只接管用户通过「选择曲库文件 / 下载曲库 /
 * 重新扫描曲库」显式选中的外部曲库；点「重置曲库」即可回到官方 Muse 曲库。
 */

    private const val TAG = "LocalCatalogDb"
    private const val PREF_NAME = "duoju_local_catalog"
    private const val KEY_PATH = "db_path"
    private const val KEY_NAME = "db_name"
    private const val KEY_SOURCE = "db_source"
    private const val KEY_HISTORY = "db_history"
    private const val KEY_RESET = "db_reset"

    private const val AES_KEY = "K2q3kuCJEJex1RvkrmGUX4SnTWNeLprp"
    private const val UA = "okhttp/3.8.0"
    private const val PLAY_URL = "http://song.mysoto.cc/lycoosong/client/v5/song/query/url"
    private val DB_BASES = arrayOf("http://song.mysoto.cc/lycoosong/", "http://song.mysoto.net/lycoosong/")
    private const val DB_API = "client/v5/app_db_version/latest"
    private const val VAL_MAC = "0A0ADB298C24"
    private const val VAL_SN = "n70LMjY7fCa8OBCO8Y"
    private const val VAL_SALT = "-1469574415"
    private const val VAL_SECRET = "MYSOTO_BOOMING"
    private const val VAL_KEY = "wojiubugaosunimenglalisadeyauoei"
    private const val VAL_IV = "nglalisadeyanlei"
    private const val MAX_SCAN_CANDIDATES = 100

internal val URL_COLS = arrayOf(
        "url", "play_url", "playurl", "song_url", "mv_url", "video_url", "media_url", "ktv_url",
        "download_url", "link", "href", "address", "src", "source", "file_url", "file_path",
        "filepath", "local_path", "file", "filename", "path",
    )
    private val PREFERRED_TABLES = arrayOf("song", "songs", "ktv_song", "song_list", "music", "ktv", "media")
    /** 明确排除的辅助/字典表：fallback 选主表时绝不误选它们（这些表也含 name 列）。 */
    private val EXCLUDED_TABLES = setOf(
        "singer", "singers", "singer_form", "singer_region", "song_language", "song_type",
        "song_category", "song_singer", "song_module", "song_module_item", "song_heat",
        "local_song_heat", "song_download", "image_score", "music_score", "global_confs",
        "playlist", "playlists", "tag_group", "tag_groups", "android_metadata",
    )
    private val SINGER_NAME_COLS = arrayOf("singer_names", "singer", "singer_name", "artist")
    private val SINGER_PINYIN_COLS = arrayOf(
        "singer_pinyin", "singer_cap", "singer_full", "singer_initials", "singer_spell",
        "pinyin", "pinyin_full", "spell", "spell_full", "initials", "py", "jp", "abbr",
    )
    /** 与多聚 Core.java 一致：歌手名分隔符含 & 与 +（样本库 singer_names 用 + 连接）。 */
    private val SINGER_SPLIT = Regex("[,，;；/、|&+]+")
    private val STD_LANGS = arrayOf("国语", "粤语", "闽南语", "英语", "日语", "韩语")
    /** 真实多聚库 song_language 表 ID 映射（缺表兜底时防止全库语种错位）。 */
    private val LANG_FALLBACK = arrayOf(
        "1" to "藏语", "2" to "国语", "3" to "韩语", "4" to "日语", "5" to "闽南语",
        "6" to "英语", "7" to "粤语", "8" to "其他", "9" to "马来语", "10" to "泰语",
        "11" to "印尼语", "12" to "越语",
    )
    private val MEDIA_EXTS = arrayOf(
        ".mkv", ".mp4", ".m4v", ".ts", ".webm", ".avi", ".mov", ".mp3", ".m4a", ".flac",
    )

    private val VAL_LOCK = Any()
    /** 播放直链缓存按「来源库路径|编号」隔离，避免多个曲库编号相同时串歌。 */
    private val URL_CACHE = HashMap<String, String>()
    private val URL_CACHE_EXP = HashMap<String, Long>()
    // 多聚内置解析返回的 ktvmedia.mysoto.cc 链接带短期 auth_key，缓存过久(原 10 分钟)
    // 会在下载排队时复用过期链接导致 403/下载失败；收敛到 60 秒并保证失败重试可强制刷新。
    private const val URL_CACHE_TTL_MS = 60_000L
    private val JSON_DATA = Regex("\"data\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")

    /** 歌曲已在源站下线(40002)，此类失败应直接跳过，不反复重试或请求刷新地址。 */
    class SongOfflineException : IOException("歌曲已下线")

    private fun urlCacheKey(catalogPath: String?, num: Long): String = "${catalogPath.orEmpty()}|$num"

class LocalCatalogDb(private val initialPath: String = "") {
    init {
        if (initialPath.isNotEmpty()) runCatching { tryOpen(File(initialPath), "registry") }
    }

    @Volatile private var database: SQLiteDatabase? = null
    @Volatile private var dbPath: String = ""
    @Volatile private var songTable: String = "song"
    private val cols = HashMap<String, String>()
    private val metaLock = Any()
    private var metaKey = ""
    private var metaLoaded = false
    private val langNameById = HashMap<String, String>()
    private val langIdsByName = HashMap<String, MutableList<String>>()
    private val typeNameById = HashMap<String, String>()
    private val typeIdsByName = HashMap<String, MutableList<String>>()
    private val categoryTypeIds = HashMap<String, MutableList<String>>()
    private val categoryNameById = HashMap<String, String>()
    private val categoryListCache = ArrayList<String>()
    /** status 列是否确实采用「1=可点播」语义；不同版本多聚库可能不同，打开时用真实数据判定。 */
    @Volatile private var useStatus = false
    /** 多聚原生歌手表（singer）+ singer_form/singer_region 字典表元数据。 */
    @Volatile private var singerTable: String = ""
    private val singerCols = HashMap<String, String>()
    private val singerFormNameById = HashMap<String, String>()
    private val singerFormIdsByName = HashMap<String, MutableList<String>>()
    private val singerRegionNameById = HashMap<String, String>()
    private val singerRegionIdsByName = HashMap<String, MutableList<String>>()
    private var singerMetaLoaded = false

    private fun tryOpen(file: File, source: String = "pick"): Boolean {
        if (!file.isFile || file.length() < 1024) return false
        return runCatching {
            val db = SQLiteDatabase.openDatabase(
                file.absolutePath, null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            )
            val table = detectTable(db)
            if (table.isEmpty()) { db.close(); return false }
            val count = db.rawQuery("SELECT COUNT(*) FROM \"${table.replace("\"", "")}\"", null).use { c ->
                if (c.moveToFirst()) c.getLong(0) else 0L
            }
            if (count <= 0) { db.close(); return false }
            synchronized(this) {
                database?.close()
                database = db
                dbPath = file.absolutePath
                songTable = table
                // 打开可用性只取决于「句柄打开 + 表识别 + 有数据」，与列映射/元数据加载解耦：
                // validateDb 已证明库可读，绝不能因 loadColsLocked 等异常就关闭句柄把整个库
                // 判成「不可用」（否则表现为「下载完多聚库仍提示不可用」）。
                // 元数据加载失败先做最小列绑定兜底，剩余差异交给查询时 ensureColsUsable() 自愈。
                runCatching {
                    loadColsLocked()
                    loadSingerMetaLocked()
                    resetCachesLocked()
                }.onFailure { err ->
                    Log.w(TAG, "loadColsLocked failed, fallback minimal cols: ${file.absolutePath}", err)
                    bindMinimalColsLocked()
                    runCatching { loadSingerMetaLocked() }
                    runCatching { resetCachesLocked() }
                }
            }
            recordHistory(file, source)
            true
        }.onFailure { Log.w(TAG, "tryOpen failed: ${file.absolutePath}", it) }.getOrDefault(false)
    }

    /**
     * 采样真实数据，统计指定列在前 [cap] 行内非空值个数。
     * 仅用于新增列探测，避免仅凭列名猜测在异版本曲库上落空。
     */
    private fun probeNonEmpty(colName: String, whereStatus: String, cap: Int = 30): Int = runCatching {
        val db = database ?: return 0
        val safeCol = colName.replace("\"", "")
        val safeTable = songTable.replace("\"", "")
        db.rawQuery("SELECT \"$safeCol\" FROM \"$safeTable\"$whereStatus LIMIT $cap", null).use { c ->
            var n = 0
            while (c.moveToNext()) if (!c.isNull(0) && c.getString(0).trim().isNotEmpty()) n++
            n
        }
    }.getOrDefault(0)

    /** 判定 song.status 是否确实为「1=可点播」；否则关闭过滤，防止异版本库全表被过滤空。 */
    private fun detectStatusUsableLocked() {
        useStatus = false
        val db = database ?: return
        val hasStatus = runCatching {
            db.rawQuery("PRAGMA table_info(\"${songTable.replace("\"", "")}\")", null).use { c ->
                var hit = false
                while (c.moveToNext()) if (c.getString(1).equals("status", true)) hit = true
                hit
            }
        }.getOrDefault(false)
        if (!hasStatus) return
        useStatus = runCatching {
            db.rawQuery(
                "SELECT 1 FROM \"${songTable.replace("\"", "")}\" WHERE status=1 LIMIT 1", null,
            ).use { it.moveToFirst() }
        }.getOrDefault(false)
    }

    /**
     * 读取 song 表真实列并做别名归一化 + 数据驱动探测。
     *
     * 真机多聚库存在多个版本（如 song_V3.3.4.db / song____.db_e57d8b04.db），
     * 歌名/歌手列命名可能不同（name / song / songName / 歌曲名 / singer / artist…）。
     * 若 selectSql 找不到歌名列会拼成 '' AS t，query() 再逐行跳过空歌名，
     * 表现为「曲库管理显示几十万首，首页却一首都读不出」。
     * 这里在标准候选未命中（或命中列实际为空）时，结合列类型、列名特征与真实数据
     * 非空率推断并写入规范别名键，使后续 col("name", ...) / col("singer_names", ...)
     * 统一命中真实列，不再依赖真机具体库版本。
     */
    private fun loadColsLocked() {
        cols.clear()
        val db = database ?: return
        // 先判定 status 语义，再按有效行采样（否则 status 语义不同会把所有列采空）。
        detectStatusUsableLocked()
        val raw = LinkedHashMap<String, String>()
        val types = HashMap<String, String>()
        runCatching {
            db.rawQuery("PRAGMA table_info(\"${songTable.replace("\"", "")}\")", null).use { c ->
                while (c.moveToNext()) {
                    val key = c.getString(1).lowercase(Locale.ROOT)
                    raw[key] = c.getString(1)
                    types[key] = c.getString(2).orEmpty().uppercase(Locale.ROOT)
                }
            }
        }
        // 兜底：个别只读/异版本 SQLite 库 PRAGMA table_info 可能返回空，
        // 改用 SELECT * LIMIT 1 的 Cursor.getColumnNames() 拿真实列名。
        if (raw.isEmpty()) runCatching {
            db.rawQuery("SELECT * FROM \"${songTable.replace("\"", "")}\" LIMIT 1", null).use { c ->
                for (cn in c.columnNames) {
                    if (cn.isNullOrEmpty() || cn.equals("rowid", true)) continue
                    val key = cn.lowercase(Locale.ROOT)
                    raw[key] = cn
                }
            }
        }
        cols.putAll(raw)
        // 结构优先：多聚原生 song 表标准列名稳定（真机与样本库仅在 type/type_id 等个别列不同），
        // 直接按 PRAGMA 真实列名绑定规范键，不依赖任何采样/打分环节，避免异版本 status 语义
        // 或前 30 行空值把标准列挤掉，导致「表名/列都读到、歌名却判缺失」的假阴性。
        for (std in arrayOf(
            "number", "id", "name", "singer_names", "temperature", "url",
            "language_id", "type", "type_id", "acronym", "local_heat", "status",
        )) raw[std]?.let { cols[std] = it }
        val isText = { k: String ->
            val t = types[k].orEmpty()
            t.contains("CHAR") || t.contains("TEXT") || t.contains("CLOB") || t.isEmpty()
        }
        // 按真实数据采样每个文本列的非空率（仅前 30 行，毫秒级）。
        val whereStatus = if (useStatus) " WHERE status=1" else ""
        val nonEmpty = HashMap<String, Int>()
        for (k in raw.keys) {
            if (isText(k)) nonEmpty[k] = probeNonEmpty(raw[k]!!, whereStatus)
        }

        // 歌名列归一化：标准候选（且非空）> 名称特征 + 非空率最高 > 任意非空文本列
        val nameCandidates = arrayOf(
            "name", "title", "song_name", "songname", "song_title", "songtitle",
            "song", "music_name", "musicname", "ktv_name", "track_name", "track",
            "songname_cn", "name_cn", "歌名", "歌曲名", "曲目",
        )
        val nameHit = nameCandidates.firstOrNull { raw.containsKey(it) && (nonEmpty[it] ?: 0) > 0 }
            ?: nameCandidates.firstOrNull { raw.containsKey(it) }
        if (nameHit != null) {
            cols["name"] = raw[nameHit]!!
        } else {
            val exclude = Regex("url|path|link|href|pinyin|acronym|initial|spell|jppy|abbr|" +
                "singer|artist|lang|type|cat|time|date|status|state|id|no|num|count|hot|temp|" +
                "price|format|size|md5|hash|download|favorite|edition|valid|copyright|encrypt")
            val guess = raw.keys
                .filter { (nonEmpty[it] ?: 0) > 0 && isText(it) && !exclude.containsMatchIn(it) }
                .maxWithOrNull(
                    compareBy<String> { k ->
                        (if (k.contains("song") || k.contains("title") || k.contains("name") || k.contains("歌")) 4 else 0) +
                            (if (k.contains("cn") || k.contains("zh")) 1 else 0)
                    }.thenBy { nonEmpty[it] ?: 0 },
                ) ?: raw.keys.firstOrNull { (nonEmpty[it] ?: 0) > 0 && !exclude.containsMatchIn(it) }
            if (guess != null) cols["name"] = raw[guess]!!
        }

        // 歌手列归一化：标准候选 > 含 singer/artist/歌手 的列（按非空率优先）
        val singerCandidates = arrayOf(
            "singer_names", "singer", "singer_name", "singers", "artist", "artists",
            "artist_name", "singer_str", "song_singer", "singers_name", "歌手", "演唱者",
        )
        val singerHit = singerCandidates.firstOrNull { raw.containsKey(it) }
        if (singerHit != null) {
            cols["singer_names"] = raw[singerHit]!!
        } else {
            val guess = raw.keys
                .filter { k -> k.contains("singer") || k.contains("artist") || k.contains("歌手") || k.contains("演唱") }
                .maxWithOrNull(compareBy<String> { nonEmpty[it] ?: 0 })
            if (guess != null) cols["singer_names"] = raw[guess]!!
        }
    }

    /**
     * 最小列绑定兜底：仅当 loadColsLocked() 异常时使用，不采样、不打分，
     * 直接把 PRAGMA 真实列名写入规范键，保证首页 SQL 拼得出真实歌名/歌手列，
     * 不因任何异常把「可读的库」退化成「歌名全缺失」。
     */
    private fun bindMinimalColsLocked() {
        val db = database ?: return
        cols.clear()
        val raw = LinkedHashMap<String, String>()
        runCatching {
            db.rawQuery("PRAGMA table_info(\"${songTable.replace("\"", "")}\")", null).use { c ->
                while (c.moveToNext()) {
                    val key = c.getString(1).lowercase(Locale.ROOT)
                    raw[key] = c.getString(1)
                }
            }
        }
        if (raw.isEmpty()) runCatching {
            db.rawQuery("SELECT * FROM \"${songTable.replace("\"", "")}\" LIMIT 1", null).use { c ->
                for (cn in c.columnNames) {
                    if (cn.isNullOrEmpty() || cn.equals("rowid", true)) continue
                    raw[cn.lowercase(Locale.ROOT)] = cn
                }
            }
        }
        cols.putAll(raw)
        for (std in arrayOf(
            "number", "id", "name", "singer_names", "temperature", "url",
            "language_id", "type", "type_id", "acronym", "local_heat", "status",
        )) raw[std]?.let { cols[std] = it }
        if (!cols.containsKey("name")) {
            arrayOf("title", "song_name", "songname", "song", "歌名").firstOrNull { raw.containsKey(it) }
                ?.let { cols["name"] = raw[it]!! }
        }
        if (!cols.containsKey("singer_names")) {
            arrayOf("singer", "singer_name", "singers", "artist", "歌手").firstOrNull { raw.containsKey(it) }
                ?.let { cols["singer_names"] = raw[it]!! }
        }
        runCatching { detectStatusUsableLocked() }
    }

    /**
     * 探测多聚原生歌手表 singer(id, acronym, name, form_id, region_id) 及字典表
     * singer_form(1男/2女/3组合)、singer_region(1大陆/2港台/3国外)。
     * 多聚 song.singer_names 存的是「歌手名字符串」(可多名用分隔符并列),
     * 而 song_singer 关联表为空, 因此歌手列表/分组/拼音检索必须走 singer 表。
     */
    /** 与多聚 Core.java 一致的歌手性别/地区归一化，保证异版本库分组不落空、标签统一。 */
    private fun singerTypeLabel(v: String): String = when (v.trim()) {
        "1", "男", "male", "M", "male singer" -> "男"
        "2", "女", "female", "F", "female singer" -> "女"
        "3", "组合", "乐队", "group", "组合/乐队" -> "组合"
        else -> v.trim()
    }

    private fun singerAreaLabel(v: String): String = when (v.trim()) {
        "内地", "中国大陆", "大陆", "Mainland" -> "大陆"
        "港台", "中国港台", "香港", "台湾", "中国香港", "中国台湾", "港澳台" -> "港台"
        "中国", "华语" -> "中国"
        "外国", "国外", "海外", "欧美", "日韩", "日本", "韩国", "外语" -> "外国"
        else -> v.trim()
    }

    /** 与多聚 Core.java 一致：优先读 global_confs.cdn_path，缺省回退默认 CDN 前缀。 */
    private fun singerCdnPath(): String {
        var path = ""
        val db = database ?: return "https://pub.mcdn.cherryonline.cn/"
        if (hasTable("global_confs")) runCatching {
            db.rawQuery("SELECT cdn_path FROM global_confs WHERE cdn_path IS NOT NULL AND TRIM(cdn_path)<>'' LIMIT 1", null)
                .use { c -> if (c.moveToFirst()) path = str(c, 0) }
        }
        if (path.isBlank()) path = "https://pub.mcdn.cherryonline.cn/"
        path = path.trim()
        return if (path.endsWith("/")) path else "$path/"
    }

    private fun resolveSingerImageUrl(image: String, cdnPath: String): String {
        val v = image.trim()
        if (v.isEmpty()) return ""
        if (v.startsWith("/") || v.startsWith("file://")) return v
        val url = if (v.startsWith("http://") || v.startsWith("https://")) v
        else cdnPath + Uri.encode(v, "/")
        return if (url.contains('?')) url else "$url?imageView2/1/w/100/h/100/q/95!/format/webp"
    }

    private fun loadSingerMetaLocked() {
        singerTable = ""
        singerCols.clear()
        singerFormNameById.clear(); singerFormIdsByName.clear()
        singerRegionNameById.clear(); singerRegionIdsByName.clear()
        singerMetaLoaded = false
        val db = database ?: return
        // 兼容 singer / singers 两种歌手表命名。
        val table = runCatching {
            db.rawQuery(
                "SELECT name FROM sqlite_master WHERE type='table' AND name IN ('singer','singers') COLLATE NOCASE", null,
            ).use { c -> if (c.moveToFirst()) c.getString(0) else "" }
        }.getOrDefault("")
        if (table.isEmpty()) return
        val sc = HashMap<String, String>()
        runCatching {
            db.rawQuery("PRAGMA table_info(\"$table\")", null).use { c ->
                while (c.moveToNext()) sc[c.getString(1).lowercase(Locale.ROOT)] = c.getString(1)
            }
        }
        // 只强制要求歌手名列；不同版本多聚库的 singer 表未必都有 acronym 列，
        // 缺列时拼音检索自动回退到内置首字母映射，不影响歌手列表与分组读取。
        val singerNameKey = arrayOf("name", "singer_name", "singername", "singer", "歌手名", "歌手", "name_cn")
            .firstOrNull { sc.containsKey(it) } ?: return
        if (singerNameKey != "name") sc["name"] = sc[singerNameKey]!!
        val regionKey = arrayOf("region_id", "region", "area_id", "area").firstOrNull { sc.containsKey(it) }
        if (regionKey != null && regionKey != "region_id") sc["region_id"] = sc[regionKey]!!
        val formKey = arrayOf("form_id", "form", "sex_id", "sex", "gender_id", "gender", "type_id")
            .firstOrNull { sc.containsKey(it) }
        if (formKey != null && formKey != "form_id") sc["form_id"] = sc[formKey]!!
        // 条件性识别歌手头像列（样本库无此列，仅真机新版多聚库生效）。
        val imgKey = arrayOf("image", "avatar", "photo", "pic", "img", "cover", "head_img", "singer_img")
            .firstOrNull { sc.containsKey(it) }
        if (imgKey != null) sc["image"] = sc[imgKey]!!
        singerTable = table
        singerCols.putAll(sc)
        if (hasTable("singer_form")) runCatching {
            db.rawQuery("SELECT id, name FROM singer_form", null).use { c ->
                while (c.moveToNext()) {
                    val id = str(c, 0); val raw = str(c, 1)
                    if (id.isEmpty() || raw.isEmpty()) continue
                    val nm = singerTypeLabel(raw)
                    singerFormNameById[id] = nm
                    singerFormIdsByName.getOrPut(nm) { ArrayList() }.add(id)
                    // 保留原始值别名，兼容按库内原名筛选。
                    if (raw != nm) singerFormIdsByName.getOrPut(raw) { ArrayList() }.add(id)
                }
            }
        }
        if (hasTable("singer_region")) runCatching {
            db.rawQuery("SELECT id, name FROM singer_region", null).use { c ->
                while (c.moveToNext()) {
                    val id = str(c, 0); val raw = str(c, 1)
                    if (id.isEmpty() || raw.isEmpty()) continue
                    val nm = singerAreaLabel(raw)
                    singerRegionNameById[id] = nm
                    singerRegionIdsByName.getOrPut(nm) { ArrayList() }.add(id)
                    if (raw != nm) singerRegionIdsByName.getOrPut(raw) { ArrayList() }.add(id)
                }
            }
        }
        singerMetaLoaded = true
    }

    /** 列映射自愈：句柄已打开但 cols 为空（半初始化/异常残留）时，按真实 PRAGMA 列即时重建。 */
    @Volatile private var colsSelfHealed = false
    @Volatile private var lastSelfHealMs = 0L
    private fun ensureColsUsable() {
        val db = database?.takeIf { it.isOpen } ?: return
        if (cols.containsKey("name") && cols.containsKey("singer_names")) return
        synchronized(this) {
            if (cols.containsKey("name") && cols.containsKey("singer_names")) return
            val now = System.currentTimeMillis()
            if (now - lastSelfHealMs < 1000L) return
            lastSelfHealMs = now
            runCatching {
                loadColsLocked()
                loadSingerMetaLocked()
                colsSelfHealed = true
                Log.w(TAG, "列映射自愈重建: $dbPath songTable=$songTable cols=$cols")
            }.onFailure { Log.w(TAG, "ensureColsUsable failed", it) }
        }
    }

    private fun col(vararg names: String): String? {
        if (cols.isEmpty()) ensureColsUsable()
        for (n in names) cols[n]?.let { return "\"$it\"" }
        return null
    }

    private fun resetCachesLocked() {
        metaLoaded = false
        metaKey = ""
        langNameById.clear(); langIdsByName.clear()
        typeNameById.clear(); typeIdsByName.clear(); categoryTypeIds.clear()
        categoryNameById.clear(); categoryListCache.clear()
        themeCardsCache = null
        synchronized(VAL_LOCK) { valCache = ""; valExp = 0L }
    }

    fun currentTable(): String = songTable
    fun activePath(): String = dbPath
    fun isOpen(): Boolean = synchronized(this) { database?.isOpen == true }

    /** 诊断页输出：真实表名/全部原始列+类型、识别结果、实际首页查询 SQL 与报错、singer/字典表状态。 */
    fun diagSchema(): String = synchronized(this) {
        val db = database?.takeIf { it.isOpen } ?: return@synchronized "本地库未打开"
        ensureColsUsable()
        buildString {
            append("版本：v").append(BuildConfig.VERSION_NAME)
            if (colsSelfHealed) append("（列映射已自愈重建）")
            append("\n  文件：").append(dbPath).append("  歌曲表：").append(songTable)
            append("\n  规范列映射：编号=").append(col("number", "id", "song_id", "code") ?: "rowid")
                .append(" 歌名=").append(col("name", "title", "song_name") ?: "缺失")
                .append(" 歌手=").append(col("singer_names", "singer", "singer_name", "artist") ?: "缺失")
                .append(" 热度=").append(col("temperature", "hot", "play_count", "count", "local_heat") ?: "rowid")
                .append(" 语种=").append(col("language_id", "language", "lang") ?: "缺失")
                .append(" 曲风=").append(col("type_id", "type", "category") ?: "缺失")
                .append(" 直链=").append(col("url") ?: "缺失")
            append("\n  song 全部列(原名:类型)：").append(runCatching {
                db.rawQuery("PRAGMA table_info(\"${songTable.replace("\"", "")}\")", null).use { c ->
                    val list = ArrayList<String>()
                    while (c.moveToNext()) list.add(c.getString(1) + ":" + c.getString(2))
                    list.joinToString(", ")
                }
            }.getOrDefault("读取失败"))
            append("\n  识别：编号=").append(col("number", "id", "song_id", "code") ?: "rowid")
                .append(" 歌名=").append(col("name", "title", "song_name") ?: "缺失")
                .append(" 歌手=").append(col("singer_names", "singer", "singer_name", "artist") ?: "缺失")
                .append(" 热度=").append(col("temperature", "hot", "play_count", "count", "local_heat") ?: "rowid")
                .append(" 状态=").append(if (useStatus) "status=1" else "不过滤")
            // 与首页完全一致地跑一次真实查询，把 SQL 与异常原样暴露，便于定位为何「有总数却无列表」。
            val realSql = buildString {
                append(selectSql())
                val w = withStatus(null)
                if (w.isNotEmpty()) append(" WHERE $w")
                append(" ORDER BY ").append(orderByHot())
                append(" LIMIT 3 OFFSET 0")
            }
            append("\n  首页查询SQL：").append(realSql)
            append("\n  首页查询结果：").append(runCatching {
                db.rawQuery(realSql, null).use { c ->
                    var n = 0
                    val samples = ArrayList<String>()
                    while (c.moveToNext() && n < 3) {
                        n++
                        samples.add("编号=" + str(c, 0) + " 歌名=" + str(c, 1) + " 歌手=" + str(c, 2))
                    }
                    "命中行=$n" + (if (samples.isEmpty()) "" else " | " + samples.joinToString(" ; "))
                }
            }.getOrElse { "SQL异常：" + it.javaClass.simpleName + " " + it.message })
            append("\n  status=1计数：").append(runCatching {
                db.rawQuery("SELECT COUNT(*) FROM \"${songTable.replace("\"", "")}\" WHERE status=1", null)
                    .use { c -> if (c.moveToFirst()) c.getInt(0).toString() else "?" }
            }.getOrDefault("读失败"))
            // 直接按真实列名采样前 3 行原始值，一步区分「列识别失败」与「源数据本身为空」。
            val rawName = col("name", "title", "song_name", "song") ?: "name"
            val rawSinger = col("singer_names", "singer", "singer_name", "artist") ?: "singer_names"
            append("\n  原始行采样：").append(runCatching {
                db.rawQuery("SELECT $rawName, $rawSinger FROM \"${songTable.replace("\"", "")}\" WHERE status=1 LIMIT 3", null)
                    .use { c ->
                        val samples = ArrayList<String>()
                        while (c.moveToNext()) samples.add("歌名=" + str(c, 0) + " 歌手=" + str(c, 1))
                        "命中=" + samples.size + (if (samples.isEmpty()) "" else " | " + samples.joinToString(" ; "))
                    }
            }.getOrElse { "采样异常：" + it.javaClass.simpleName + " " + it.message })
            append("\n  singer 表：").append(singerTable.ifEmpty { "未识别" })
                .append(" 列：").append(singerCols.values.joinToString(", "))
            append("\n  字典表：song_language=").append(hasTable("song_language"))
                .append(" song_type=").append(hasTable("song_type"))
                .append(" song_category=").append(hasTable("song_category"))
                .append(" singer_form=").append(hasTable("singer_form"))
                .append(" singer_region=").append(hasTable("singer_region"))
        }
    }

    /** 关闭当前单库实例（多库注册表关闭时调用）。 */
    fun close() {
        synchronized(this) {
            runCatching { database?.close() }
            database = null
            dbPath = ""
            songTable = "song"
            cols.clear()
            useStatus = false
            singerTable = ""
            singerCols.clear()
            singerMetaLoaded = false
            resetCachesLocked()
        }
    }

    /**
     * 按编号从当前库行内直链字段直接读取播放地址（不经过内置编号解析接口）。
     * 两库并用时，这是最可靠的「按来源库取址」方式，避免编号体系不同导致串歌。
     */
    fun directUrlByNumber(num: Long): String? {
        val sql = "${selectSql()} WHERE n = ? LIMIT 1"
        val direct = synchronized(this) {
            val db = database?.takeIf { it.isOpen }
            if (db == null) null else runCatching {
                db.rawQuery(sql, arrayOf(num.toString())).use { c ->
                    var found: String? = null
                    if (c.moveToFirst()) {
                        for (i in 6 until c.columnCount) {
                            val v = str(c, i)
                            if (v.isEmpty()) continue
                            found = directUrlFromRow(v, File(dbPath).parentFile)
                            if (!found.isNullOrEmpty()) break
                        }
                    }
                    found
                }
            }.onFailure { Log.w(TAG, "directUrlByNumber failed: $dbPath|$num", it) }.getOrNull()
        }
        if (!direct.isNullOrEmpty()) {
            val key = urlCacheKey(activePath(), num)
            synchronized(URL_CACHE) {
                URL_CACHE[key] = direct
                URL_CACHE_EXP[key] = System.currentTimeMillis() + URL_CACHE_TTL_MS
            }
        }
        return direct
    }

    /** 读取按所属库路径 + 编号解析的播放地址缓存。 */
    fun cachedUrl(num: Long, catalogPath: String? = null): String? {
        val now = System.currentTimeMillis()
        val key = urlCacheKey(catalogPath, num)
        synchronized(URL_CACHE) {
            val cached = URL_CACHE[key] ?: return null
            val exp = URL_CACHE_EXP[key] ?: return null
            return cached.takeIf { now < exp }
        }
    }

    fun urlFields(): List<String> {
        synchronized(this) { return URL_COLS.filter { cols.containsKey(it) }.mapNotNull { cols[it] } }
    }

    fun countWithUrl(): Long {
        synchronized(this) {
            val db = database?.takeIf { it.isOpen } ?: return 0L
            val list = URL_COLS.mapNotNull { cols[it] }
            if (list.isEmpty()) return 0L
            val where = list.joinToString(" OR ") { "\"$it\" IS NOT NULL AND TRIM(CAST(\"$it\" AS TEXT))<>''" }
            return runCatching {
                db.rawQuery("SELECT COUNT(*) FROM \"${songTable.replace("\"", "")}\" WHERE $where", null).use { c ->
                    if (c.moveToFirst()) c.getLong(0) else 0L
                }
            }.getOrDefault(0L)
        }
    }

    /** 多聚 song.status=1 表示可点播；仅当真实数据确认 1=可点播时才过滤，列表与计数共用。 */
    private fun statusClause(): String = if (useStatus) "status=1" else ""

    private fun withStatus(where: String?): String {
        val st = statusClause()
        if (st.isEmpty()) return where.orEmpty()
        return if (where.isNullOrEmpty()) st else "($where) AND $st"
    }

    fun songCount(): Int {
        synchronized(this) {
            val db = database?.takeIf { it.isOpen } ?: return 0
            val w = statusClause()
            return runCatching {
                db.rawQuery(
                    "SELECT COUNT(*) FROM \"${songTable.replace("\"", "")}\"" +
                        (if (w.isEmpty()) "" else " WHERE $w"),
                    null,
                ).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
            }.getOrDefault(0)
        }
    }

    private fun hasTable(name: String): Boolean = runCatching {
        synchronized(this) {
            database?.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type='table' AND name=? COLLATE NOCASE",
                arrayOf(name),
            )?.use { it.moveToFirst() } == true
        }
    }.getOrDefault(false)

    private fun ensureMetaLocked() {
        val key = "$dbPath|$songTable"
        if (metaLoaded && key == metaKey) return
        metaKey = key; metaLoaded = true
        langNameById.clear(); langIdsByName.clear()
        typeNameById.clear(); typeIdsByName.clear(); categoryTypeIds.clear()
        categoryNameById.clear(); categoryListCache.clear()
        val db = database ?: return
        if (hasTable("song_language")) {
            runCatching {
                db.rawQuery("SELECT id, name FROM song_language", null).use { c ->
                    while (c.moveToNext()) {
                        val id = str(c, 0); val nm = str(c, 1)
                        if (id.isEmpty() || nm.isEmpty()) continue
                        langNameById[id] = nm
                        langIdsByName.getOrPut(nm) { ArrayList() }.add(id)
                    }
                }
            }
        }
        if (langIdsByName.isEmpty()) {
            for ((id, nm) in LANG_FALLBACK) {
                langNameById[id] = nm
                langIdsByName[nm] = arrayListOf(id)
            }
        }
        if (hasTable("song_category")) {
            runCatching {
                db.rawQuery("SELECT id, name FROM song_category ORDER BY id", null).use { c ->
                    while (c.moveToNext()) {
                        val id = str(c, 0); val nm = str(c, 1)
                        if (id.isEmpty() || nm.isEmpty()) continue
                        categoryNameById[id] = nm
                        categoryListCache.add(nm)
                    }
                }
            }
        }
        if (hasTable("song_type")) {
            val hasCatCol = runCatching {
                db.rawQuery("PRAGMA table_info(song_type)", null).use { c ->
                    var hit = false
                    while (c.moveToNext()) if (c.getString(1).equals("category_id", true)) hit = true
                    hit
                }
            }.getOrDefault(false)
            runCatching {
                db.rawQuery(
                    "SELECT id, name" + (if (hasCatCol) ", category_id" else "") + " FROM song_type ORDER BY id",
                    null,
                ).use { c ->
                    while (c.moveToNext()) {
                        val id = str(c, 0); val nm = str(c, 1)
                        if (id.isEmpty() || nm.isEmpty()) continue
                        typeNameById[id] = nm
                        typeIdsByName.getOrPut(nm) { ArrayList() }.add(id)
                        if (hasCatCol) {
                            val catId = str(c, 2)
                            categoryTypeIds.getOrPut(categoryNameById[catId].orEmpty().ifEmpty { catId }) {
                                ArrayList()
                            }.add(id)
                        }
                    }
                }
            }
        }
        // #6 文本分类回退：异版本库无 song_category/song_type 字典表时，从 song 表
        // 的文本分类列（非纯数字）读 distinct 值，作为分类/曲风/主题入口，避免首页分类全空。
        if (categoryListCache.isEmpty() && typeIdsByName.isEmpty()) {
            val cTextCat = col("category", "type", "genre", "song_type", "song_category")
                ?: col("class", "style", "tag")
            if (cTextCat != null) runCatching {
                val w = statusClause()
                db.rawQuery(
                    "SELECT DISTINCT CAST($cTextCat AS TEXT) FROM \"${songTable.replace("\"", "")}\"" +
                        (if (w.isEmpty()) "" else " WHERE $w") +
                        " AND CAST($cTextCat AS TEXT) NOT GLOB '[0-9]*' LIMIT 60",
                    null,
                ).use { c ->
                    while (c.moveToNext()) {
                        val nm = str(c, 0)
                        if (nm.isEmpty()) continue
                        categoryListCache.add(nm)
                        typeIdsByName.getOrPut(nm) { ArrayList() }.add(nm)
                    }
                }
            }
        }
    }

    private fun langName(v: String?): String {
        val key = v?.trim().orEmpty()
        synchronized(metaLock) {
            if (!metaLoaded) ensureMetaLocked()
            return langNameById[key] ?: key.ifEmpty { "其他" }
        }
    }

    private fun langIdsFor(name: String?): List<String> {
        val key = name?.trim().orEmpty()
        if (key.isEmpty() || key == "全部") return emptyList()
        synchronized(metaLock) {
            if (!metaLoaded) ensureMetaLocked()
            return langIdsByName[key] ?: listOf(key)
        }
    }

    private fun str(c: Cursor, i: Int): String = runCatching {
        c.getString(i)?.trim().orEmpty()
    }.getOrDefault("")

    // ────────────────────── 查询适配（兼容 MuseDatabase） ──────────────────────

    private fun selectSql(): String {
        val cNum = col("number", "id", "song_id", "songid", "song_no", "code", "nid", "idx") ?: "rowid"
        val cName = col("name", "title", "song_name", "songname", "song_title", "song", "music_name")
        val cSinger = col("singer_names", "singer", "singer_name", "singers", "artist", "artist_name")
        val cLang = col("language_id", "language", "lang", "lang_id")
        val cType = col("type_id", "type", "category", "genre_id")
        val cHot = col("temperature", "hot", "play_count", "count", "local_heat", "heat", "sort")
        val urlCols = URL_COLS.mapNotNull { col(it) }
        return buildString {
            append("SELECT $cNum AS n,")
            append("${cName ?: "''"} AS t,")
            append("${cSinger ?: "''"} AS s,")
            append("${cLang ?: "''"} AS l,")
            append("${cType ?: "''"} AS y,")
            append("${cHot ?: "0"} AS h")
            if (urlCols.isEmpty()) append(",'' AS u0")
            else urlCols.forEachIndexed { i, c -> append(",$c AS u$i") }
            append(" FROM \"${songTable.replace("\"", "")}\"")
        }
    }

    private fun query(
        where: String? = null,
        args: Array<String>? = null,
        order: String? = null,
        limit: Int = 60,
        offset: Int = 0,
    ): MutableList<Song> {
        synchronized(this) {
            val db = database?.takeIf { it.isOpen } ?: return mutableListOf()
            val w = withStatus(where)
            val sql = buildString {
                append(selectSql())
                if (w.isNotEmpty()) append(" WHERE $w")
                if (!order.isNullOrEmpty()) append(" ORDER BY $order")
                append(" LIMIT $limit OFFSET $offset")
            }
            val out = mutableListOf<Song>()
            runCatching {
                db.rawQuery(sql, args).use { c ->
                    val urlCount = c.columnCount - 6
                    while (c.moveToNext()) {
                        val name = str(c, 1)
                        if (name.isEmpty()) continue
                        var direct = ""
                        for (i in 0 until urlCount) {
                            val v = str(c, 6 + i)
                            if (v.isNotEmpty()) {
                                direct = directUrlFromRow(v, File(dbPath).parentFile)
                                if (direct.isNotEmpty()) break
                            }
                        }
                        val number = str(c, 0)
                        out += Song().apply {
                            id = number
                            dbId = number
                            title = name
                            singer = str(c, 2).ifEmpty { "未知歌手" }
                            singerNames = singer
                            language = langName(str(c, 3))
                            val rawType = str(c, 4)
                            // langName() 已确保 metaLoaded，直接读曲风名映射避免重复加锁。
                            category = (typeNameById[rawType] ?: rawType).ifEmpty { language }
                            hotScore = runCatching { c.getInt(5) }.getOrDefault(0)
                            playCount = hotScore
                            pinyin = initials("$title $singer")
                            downloadUrl = direct
                            videoUrl = direct
                            remote = false
                            path = direct.removePrefix("file://").takeIf { direct.startsWith("file://") }
                        }
                    }
                }
            }.onFailure { Log.e(TAG, "query failed: $sql", it) }
            return out
        }
    }

    private fun count(where: String? = null, args: Array<String>? = null): Int {
        synchronized(this) {
            val db = database?.takeIf { it.isOpen } ?: return 0
            val w = withStatus(where)
            val sql = "SELECT COUNT(*) FROM \"${songTable.replace("\"", "")}\"" +
                (if (w.isEmpty()) "" else " WHERE $w")
            return runCatching {
                db.rawQuery(sql, args).use { c -> if (c.moveToFirst()) c.getInt(0) else 0 }
            }.getOrDefault(0)
        }
    }

    /**
     * 歌曲检索可匹配的列：歌名列 + 若曲库自带拼音/首字母/全拼列则一并检索。
     * 之前仅按歌名 GLOB 前缀匹配，英文歌名中间单词、带拼音列的曲库都搜不到。
     */
    private fun nameColumns(): List<String> {
        val out = LinkedHashSet<String>()
        listOf(
            "name", "title", "song_name",
            "name_cap", "name_full", "name_trim",
            "pinyin", "pinyin_full", "spell", "spell_full",
            "initials", "initial", "jp", "py", "abbr",
        ).forEach { key -> cols[key]?.let { out.add(it) } }
        if (out.isEmpty()) out.add("name")
        return out.toList()
    }

    private val NAME_PINYIN_COLS = arrayOf(
        "name_cap", "name_full", "name_trim",
        "pinyin", "pinyin_full", "spell", "spell_full",
        "initials", "initial", "jp", "py", "abbr",
    )

    private fun hasNamePinyinCol(): Boolean = NAME_PINYIN_COLS.any { cols.containsKey(it) }
    private fun hasSingerPinyinCol(): Boolean = SINGER_PINYIN_COLS.any { cols.containsKey(it) }
    private fun isLatinQuery(q: String): Boolean = q.isNotEmpty() && q.all { it.code < 128 }

    /**
     * 拉丁（拼音简码）查询且曲库未自带拼音列时，用内置汉字首字母映射在内存中匹配名称。
     * 扫描有上限（60000 行），命中数也设上限，避免拖慢大库；返回可用于 SQL 反查的名称集合。
     */
    /** 首字母兜底匹配结果缓存：同一关键词在歌曲/歌手/计数之间复用，避免逐字输入反复扫表。 */
    private val pinyinMatchCache = LinkedHashMap<String, List<String>>()

    private fun pinyinMatches(keyword: String, nameColumn: String, split: Regex?, cap: Int): List<String> {
        if (!isLatinQuery(keyword)) return emptyList()
        val cacheKey = "${activePath()}|$keyword|$nameColumn|${split != null}|$cap"
        synchronized(pinyinMatchCache) {
            pinyinMatchCache[cacheKey]?.let { return it }
        }
        val out = LinkedHashSet<String>()
        synchronized(this) {
            val db = database?.takeIf { it.isOpen } ?: return emptyList()
            runCatching {
                db.rawQuery(
                    "SELECT $nameColumn FROM \"${songTable.replace("\"", "")}\" LIMIT 60000",
                    null,
                ).use { c ->
                    while (c.moveToNext()) {
                        val raw = str(c, 0)
                        if (raw.isEmpty()) continue
                        val parts = if (split != null) raw.split(split) else listOf(raw)
                        for (p in parts) {
                            val name = p.trim().trim('"', '\'', '(', ')', '（', '）')
                            if (name.isEmpty()) continue
                            if (name.contains(keyword, true) ||
                                PinyinInitials.initials(name).contains(keyword, true)
                            ) {
                                out.add(name)
                            }
                            if (out.size >= cap) break
                        }
                        if (out.size >= cap) break
                    }
                }
            }.onFailure { Log.w(TAG, "pinyinMatches failed: $keyword", it) }
        }
        val result = out.toList()
        synchronized(pinyinMatchCache) {
            pinyinMatchCache[cacheKey] = result
            while (pinyinMatchCache.size > 32) {
                pinyinMatchCache.remove(pinyinMatchCache.keys.first())
            }
        }
        return result
    }

    /** 转义 LIKE 通配符，避免歌名/歌手含 % 或 _ 时误匹配全表。 */
    private fun likeEsc(s: String): String = s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
    private fun likeContains(s: String): String = "%${likeEsc(s)}%"

    private fun nameCondition(keyword: String, args: MutableList<String>): String {
        val columns = nameColumns()
        val cName = col("name", "title", "song_name") ?: columns.first()
        val cAcr = col("acronym")
        if (isLatinQuery(keyword)) {
            // 多聚 song.acronym 存歌名拼音首字母，前缀命中 song_acronym_index 索引。
            if (cAcr != null) {
                args.add("${likeEsc(keyword.uppercase(Locale.ROOT))}%")
                args.add(likeContains(keyword))
                return "($cAcr LIKE ? ESCAPE '\\' OR $cName LIKE ? ESCAPE '\\')"
            }
            // 无拼音列的本地库：拼音简码（如 yywn）用内置首字母映射兜底。
            if (!hasNamePinyinCol()) {
                val hits = pinyinMatches(keyword, cName, null, 150)
                if (hits.isNotEmpty()) {
                    val clauses = hits.map { "$cName LIKE ? ESCAPE '\\'" }
                    hits.forEach { args.add(likeContains(it)) }
                    return clauses.joinToString(" OR ", "(", ")")
                }
            }
        }
        val pattern = likeContains(keyword)
        columns.forEach { args.add(pattern) }
        return columns.joinToString(" OR ", "(", ")") { "$it LIKE ? ESCAPE '\\'" }
    }

    private fun singerCondition(keyword: String, args: MutableList<String>): String {
        val columns = singerColumns()
        val cSinger = col(*SINGER_NAME_COLS)
        if (cSinger != null && isLatinQuery(keyword)) {
            // 多聚原生库：直接由 singer.acronym 索引定位歌手名，再在 song.singer_names 上精确匹配，
            // 避免旧的 60000 行内存首字母扫描漏掉大库后半段的歌手。
            val hits = if (singerTable.isNotEmpty()) {
                searchSingerTableNames(keyword, null, null).take(120)
            } else if (!hasSingerPinyinCol()) {
                pinyinMatches(keyword, cSinger, SINGER_SPLIT, 150)
            } else emptyList()
            if (hits.isNotEmpty()) {
                val clauses = hits.map { "$cSinger LIKE ? ESCAPE '\\'" }
                hits.forEach { args.add(likeContains(it)) }
                return clauses.joinToString(" OR ", "(", ")")
            }
        }
        if (columns.isEmpty()) return "0"
        val pattern = likeContains(keyword)
        columns.forEach { args.add(pattern) }
        return columns.joinToString(" OR ", "(", ")") { "$it LIKE ? ESCAPE '\\'" }
    }

    private fun languageCondition(language: String?, args: MutableList<String>): String {
        val ids = langIdsFor(language)
        if (ids.isEmpty()) return ""
        val cLang = col("language_id", "language", "lang") ?: return ""
        return if (ids.size == 1) {
            args.add(ids[0])
            "$cLang=?"
        } else {
            repeat(ids.size) { args.add(ids[it]) }
            "$cLang IN (${ids.joinToString(",") { "?" }})"
        }
    }

    /** 多聚分类筛选：song_category → song_type.category_id 映射到歌曲 type_id；无字典表时按文本列匹配。 */
    private fun categoryCondition(cat: String, args: MutableList<String>): String {
        val cType = col("type_id", "type", "category", "genre_id") ?: return ""
        val ids = synchronized(metaLock) {
            if (!metaLoaded) ensureMetaLocked()
            categoryTypeIds[cat].orEmpty().toList().ifEmpty { typeIdsByName[cat].orEmpty().toList() }
        }
        if (ids.isNotEmpty()) {
            ids.forEach { args.add(it) }
            return "CAST($cType AS TEXT) IN (${ids.joinToString(",") { "?" }})"
        }
        args.add("%$cat%")
        return "CAST($cType AS TEXT) LIKE ?"
    }

    private fun pageArgs(limit: Int, offset: Int) = arrayOf(limit.toString(), offset.toString())
    /** 与多聚 Core.java 一致：热度列按 REAL 排序，rowid ASC 兜底保证同热度分页稳定不跳歌。 */
    private fun orderByHot(): String {
        val cHot = col("temperature", "hot", "play_count", "count", "local_heat", "heat", "sort")
        return if (cHot == null) "rowid ASC" else "CAST($cHot AS REAL) DESC, rowid ASC"
    }
    private fun initials(value: String): String = buildString {
        value.forEach { ch ->
            when (ch) {
                in 'A'..'Z', in '0'..'9' -> append(ch)
                in 'a'..'z' -> append(ch.uppercaseChar())
            }
        }
    }.ifEmpty { value }

    fun searchSongs(keyword: String?, offset: Int, limit: Int, language: String? = null): MutableList<Song> {
        val q = keyword?.trim().orEmpty()
        if (q.isEmpty()) return hotSongs(offset, limit)
        val args = ArrayList<String>()
        val cond = nameCondition(q, args)
        val langCond = languageCondition(language, args)
        // 注意：query() 会把 LIMIT/OFFSET 作为字面量拼进 SQL，args 只能放 WHERE 的占位符值。
        // 之前这里多追加了 limit/offset，导致绑定参数个数不匹配、查询被 runCatching 吞掉永远返回空。
        return query("$cond${if (langCond.isEmpty()) "" else " AND $langCond"}",
            args.toTypedArray(), orderByHot(), limit, offset)
    }

    fun searchSongCount(keyword: String?, language: String? = null): Int {
        val q = keyword?.trim().orEmpty()
        if (q.isEmpty()) return songCount()
        val args = ArrayList<String>()
        val cond = nameCondition(q, args)
        val langCond = languageCondition(language, args)
        return count("$cond${if (langCond.isEmpty()) "" else " AND $langCond"}", args.toTypedArray())
    }

    /** 综合检索：歌名列 + 歌手名/拼音列同时匹配，供电视端与手机端默认搜索使用。 */
    fun searchSongsAny(keyword: String?, offset: Int, limit: Int, language: String? = null): MutableList<Song> {
        val q = keyword?.trim().orEmpty()
        if (q.isEmpty()) return hotSongs(offset, limit)
        val args = ArrayList<String>()
        val nameArgs = ArrayList<String>()
        val nameCond = nameCondition(q, nameArgs)
        val singerArgs = ArrayList<String>()
        val singerCond = singerCondition(q, singerArgs)
        val langArgs = ArrayList<String>()
        val langCond = languageCondition(language, langArgs)
        val where = StringBuilder("($nameCond OR $singerCond)")
        val ordered = ArrayList<String>()
        ordered += nameArgs
        ordered += singerArgs
        if (langCond.isNotEmpty()) {
            where.append(" AND ").append(langCond)
            ordered += langArgs
        }
        return query(where.toString(), ordered.toTypedArray(), orderByHot(), limit, offset)
    }

    fun searchSongAnyCount(keyword: String?, language: String? = null): Int {
        val q = keyword?.trim().orEmpty()
        if (q.isEmpty()) return songCount()
        val nameArgs = ArrayList<String>()
        val nameCond = nameCondition(q, nameArgs)
        val singerArgs = ArrayList<String>()
        val singerCond = singerCondition(q, singerArgs)
        val langArgs = ArrayList<String>()
        val langCond = languageCondition(language, langArgs)
        val where = StringBuilder("($nameCond OR $singerCond)")
        val ordered = ArrayList<String>()
        ordered += nameArgs
        ordered += singerArgs
        if (langCond.isNotEmpty()) {
            where.append(" AND ").append(langCond)
            ordered += langArgs
        }
        return count(where.toString(), ordered.toTypedArray())
    }

    fun searchSongsBySingerKeyword(keyword: String?, offset: Int, limit: Int): MutableList<Song> {
        val q = keyword?.trim().orEmpty()
        if (q.isEmpty()) return hotSongs(offset, limit)
        val args = ArrayList<String>()
        val cond = singerCondition(q, args)
        return query(cond, args.toTypedArray(), orderByHot(), limit, offset)
    }

    fun searchSongsBySingerKeywordCount(keyword: String?): Int {
        val q = keyword?.trim().orEmpty()
        if (q.isEmpty()) return songCount()
        val args = ArrayList<String>()
        return count(singerCondition(q, args), args.toTypedArray())
    }

    fun hotSongs(offset: Int, limit: Int): MutableList<Song> = query(order = orderByHot(), limit = limit, offset = offset)

    fun hdSongs(offset: Int, limit: Int): MutableList<Song> {
        val cName = col("name", "title", "song_name") ?: return mutableListOf()
        return query("$cName LIKE '%(HD)%'", null, orderByHot(), limit, offset)
    }

    fun quickSongs(limit: Int): MutableList<Song> = query(limit = limit)

    fun songsByLanguage(language: String?, offset: Int, limit: Int): MutableList<Song> {
        val args = ArrayList<String>()
        val cond = languageCondition(language, args)
        return query(cond.ifEmpty { null }, args.toTypedArray().takeIf { it.isNotEmpty() }, orderByHot(), limit, offset)
    }

    fun countByLanguage(language: String?): Int {
        val args = ArrayList<String>()
        val cond = languageCondition(language, args)
        return count(cond.ifEmpty { null }, args.toTypedArray().takeIf { it.isNotEmpty() })
    }

    fun songsByWordCount(wordCount: Int, offset: Int, limit: Int): MutableList<Song> {
        if (wordCount <= 0) return hotSongs(offset, limit)
        val cName = col("name", "title", "song_name") ?: return mutableListOf()
        return query(if (wordCount >= 6) "length($cName)>=6" else "length($cName)=$wordCount",
            null, orderByHot(), limit, offset)
    }

    fun countByWordCount(wordCount: Int): Int {
        if (wordCount <= 0) return songCount()
        val cName = col("name", "title", "song_name") ?: return 0
        return count(if (wordCount >= 6) "length($cName)>=6" else "length($cName)=$wordCount")
    }

    fun languages(): MutableList<String> {
        synchronized(metaLock) {
            if (!metaLoaded) ensureMetaLocked()
            return langIdsByName.keys.sorted().toMutableList()
        }
    }

    /**
     * 多聚原生 singer 表的地区/性别分组条件。
     * MainActivity.singerFilter 传入 area=大陆/港台/中国/外国、type=男/女/组合。
     * 字典表 singer_region(1大陆/2港台/3国外)、singer_form(1男/2女/3组合)。
     */
    private fun singerTableWhere(area: String?, type: String?, args: MutableList<String>): String {
        val clauses = ArrayList<String>()
        val cRegion = singerCols["region_id"]
        val cForm = singerCols["form_id"]
        if (cRegion != null && !area.isNullOrEmpty()) {
            val normArea = singerAreaLabel(area)
            val ids = when (normArea) {
                "中国" -> singerRegionIdsByName["大陆"].orEmpty() + singerRegionIdsByName["港台"].orEmpty()
                "外国" -> singerRegionIdsByName["外国"].orEmpty() + singerRegionIdsByName["国外"].orEmpty()
                else -> singerRegionIdsByName[normArea].orEmpty()
            }.ifEmpty {
                when (area) {
                    "大陆" -> listOf("1")
                    "港台" -> listOf("2")
                    "中国" -> listOf("1", "2")
                    else -> listOf("3")
                }
            }
            if (ids.isNotEmpty()) {
                args.addAll(ids)
                clauses.add("$cRegion IN (${ids.joinToString(",") { "?" }})")
            }
        }
        if (cForm != null && !type.isNullOrEmpty()) {
            val ids = singerFormIdsByName[type].orEmpty().ifEmpty {
                when (type) {
                    "男" -> listOf("1")
                    "女" -> listOf("2")
                    "组合" -> listOf("3")
                    else -> emptyList()
                }
            }
            if (ids.isNotEmpty()) {
                args.addAll(ids)
                clauses.add("$cForm IN (${ids.joinToString(",") { "?" }})")
            }
        }
        return clauses.joinToString(" AND ")
    }

    fun singers(area: String?, type: String?, offset: Int, limit: Int): MutableList<Array<String?>> {
        // 多聚原生库：直接读 singer 表，支持地区/性别分组与拼音首字母(acronym)索引排序。
        if (singerTable.isNotEmpty()) {
            val cName = singerCols["name"] ?: return mutableListOf()
            val args = ArrayList<String>()
            val where = singerTableWhere(area, type, args)
            // 多聚 singer.id 即导入热度序(周杰伦/凤凰传奇/郑源…)，按 id 排序首屏为热门歌手；
            // 若按 acronym 排序则首屏全是 A1 TRIP 等冷门英文名，观感与官方库不一致。
            val cId = singerCols["id"]
            val cImg = singerCols["image"]
            val order = if (cId != null) "$cId ASC" else "$cName COLLATE NOCASE"
            val sql = "SELECT $cName${if (cImg != null) ", $cImg" else ""} FROM \"$singerTable\"" +
                (if (where.isEmpty()) "" else " WHERE $where") +
                " ORDER BY $order LIMIT ? OFFSET ?"
            val cdn = if (cImg != null) singerCdnPath() else ""
            return synchronized(this) {
                val db = database?.takeIf { it.isOpen } ?: return@synchronized mutableListOf()
                runCatching {
                    db.rawQuery(sql, (args + pageArgs(limit, offset)).toTypedArray()).use { c ->
                        buildList {
                            while (c.moveToNext()) {
                                val n = str(c, 0)
                                if (n.isEmpty()) continue
                                val img = if (cImg != null) resolveSingerImageUrl(str(c, 1), cdn) else ""
                                add(arrayOf<String?>(n, n, img, "", "0", null))
                            }
                        }.toMutableList()
                    }
                }.onFailure { Log.w(TAG, "singers(singer table) failed: $sql", it) }
                    .getOrDefault(mutableListOf())
            }
        }
        // 通用单表库回退：无歌手地区/性别元数据，细分分组不参与（不能因此返回空列表，
        // 否则无 singer 表的真机库在带分组参数时歌星页会全空）。
        val cSinger = col("singer_names", "singer", "singer_name", "artist") ?: return mutableListOf()
        synchronized(this) {
            val db = database?.takeIf { it.isOpen } ?: return mutableListOf()
            return runCatching {
                db.rawQuery(
                    "SELECT DISTINCT $cSinger FROM \"${songTable.replace("\"", "")}\" " +
                        "WHERE $cSinger IS NOT NULL AND TRIM($cSinger)<>'' " +
                        "ORDER BY $cSinger COLLATE NOCASE LIMIT ? OFFSET ?",
                    pageArgs(limit, offset),
                ).use { c ->
                    buildList {
                        while (c.moveToNext()) {
                            val n = str(c, 0)
                            if (n.isNotEmpty()) add(arrayOf<String?>(n, n, "", "", "0", null))
                        }
                    }.toMutableList()
                }
            }.getOrDefault(mutableListOf())
        }
    }

    fun singerCount(area: String? = null, type: String? = null): Int {
        if (singerTable.isNotEmpty()) {
            val args = ArrayList<String>()
            val where = singerTableWhere(area, type, args)
            val sql = "SELECT COUNT(*) FROM \"$singerTable\"" + (if (where.isEmpty()) "" else " WHERE $where")
            return runCatching {
                synchronized(this) {
                    database?.rawQuery(sql, args.toTypedArray().takeIf { it.isNotEmpty() })
                        ?.use { if (it.moveToFirst()) it.getInt(0) else 0 } ?: 0
                }
            }.getOrDefault(0)
        }
        val cSinger = col("singer_names", "singer", "singer_name", "artist") ?: return 0
        return runCatching {
            synchronized(this) {
                database?.rawQuery(
                    "SELECT COUNT(DISTINCT $cSinger) FROM \"${songTable.replace("\"", "")}\" " +
                        "WHERE $cSinger IS NOT NULL AND TRIM($cSinger)<>''",
                    null,
                )?.use { if (it.moveToFirst()) it.getInt(0) else 0 } ?: 0
            }
        }.getOrDefault(0)
    }

    /** 歌手检索可匹配的列：歌手名 + 曲库自带的拼音/首字母/全拼列（若存在）。 */
    private fun singerColumns(): List<String> {
        val out = LinkedHashSet<String>()
        SINGER_NAME_COLS.forEach { col(it)?.let(out::add) }
        SINGER_PINYIN_COLS.forEach { col(it)?.let(out::add) }
        return out.toList()
    }

    /**
     * 多聚原生 singer 表按拼音首字母/中文名检索，支持地区/性别分组。
     * 拉丁输入走 acronym LIKE 'PREFIX%' 命中 singer_acronym_index 索引；
     * 中文输入走 name LIKE '%q%' 命中 singer_name_index。
     */
    private fun searchSingerTableNames(q: String, area: String?, type: String?): List<String> {
        val cName = singerCols["name"] ?: return emptyList()
        val cAcr = singerCols["acronym"]
        val latin = isLatinQuery(q)
        val clauses = ArrayList<String>()
        val args = ArrayList<String>()
        if (latin && cAcr != null) {
            args.add("${q.uppercase(Locale.ROOT)}%")
            clauses.add("$cAcr LIKE ?")
            args.add("%$q%")
            clauses.add("$cName LIKE ?")
        } else {
            args.add("%$q%")
            clauses.add("$cName LIKE ?")
        }
        val group = singerTableWhere(area, type, args)
        val where = "(${clauses.joinToString(" OR ")})" + (if (group.isEmpty()) "" else " AND $group")
        val cId = singerCols["id"]
        val order = if (cId != null) "$cId ASC" else "$cName COLLATE NOCASE"
        val sql = "SELECT $cName FROM \"$singerTable\" WHERE $where ORDER BY $order LIMIT 40000"
        return synchronized(this) {
            val db = database?.takeIf { it.isOpen } ?: return@synchronized emptyList()
            runCatching {
                db.rawQuery(sql, args.toTypedArray()).use { c ->
                    buildList {
                        while (c.moveToNext()) {
                            val n = str(c, 0)
                            if (n.isNotEmpty()) add(n)
                        }
                    }
                }
            }.onFailure { Log.w(TAG, "searchSingerTableNames failed: $sql", it) }
                .getOrDefault(emptyList())
        }
    }

    /**
     * 通用单表库歌星搜索：同时匹配歌手名与拼音列、拆分一歌多歌手字段，
     * 分页与计数共用同一份结果。多聚原生库走 [searchSingerTableNames]。
     */
    private fun searchSingerNames(q: String): List<String> {
        if (singerTable.isNotEmpty()) return searchSingerTableNames(q, null, null)
        val cSinger = col(*SINGER_NAME_COLS) ?: return emptyList()
        val latinQuery = isLatinQuery(q)
        // 无歌手拼音列的本地库：拼音简码用内置首字母映射兜底，歌星页同样可搜。
        if (latinQuery && !hasSingerPinyinCol()) {
            return pinyinMatches(q, cSinger, SINGER_SPLIT, 40000)
                .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it })
        }
        val columns = singerColumns()
        val pattern = "%$q%"
        val args = ArrayList<String>()
        repeat(columns.size) { args.add(pattern) }
        val cond = columns.joinToString(" OR ", "(", ")") { "$it LIKE ?" }
        val out = LinkedHashSet<String>()
        synchronized(this) {
            val db = database?.takeIf { it.isOpen } ?: return emptyList()
            runCatching {
                db.rawQuery(
                    "SELECT $cSinger FROM \"${songTable.replace("\"", "")}\" WHERE $cond LIMIT 40000",
                    args.toTypedArray(),
                ).use { c ->
                    while (c.moveToNext()) {
                        val raw = str(c, 0)
                        if (raw.isEmpty()) continue
                        for (part in raw.split(SINGER_SPLIT)) {
                            val name = part.trim().trim('"', '\'', '(', ')', '（', '）')
                            if (name.isEmpty()) continue
                            // 拼音列命中时，中文歌手名本身不含拼音串，需保留；
                            // 纯英文/数字歌手名仍要求包含关键词，避免拼音命中带出无关英文名。
                            if (latinQuery && name.none { it.code >= 128 } &&
                                !name.contains(q, ignoreCase = true)
                            ) continue
                            out.add(name)
                        }
                    }
                }
            }.onFailure { Log.w(TAG, "searchSingers failed: $q", it) }
        }
        return out.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it })
    }

    fun searchSingers(keyword: String?, area: String?, type: String?, offset: Int, limit: Int): MutableList<Array<String?>> {
        val q = keyword?.trim().orEmpty()
        if (q.isEmpty()) return singers(area, type, offset, limit)
        val names = if (singerTable.isNotEmpty()) searchSingerTableNames(q, area, type) else searchSingerNames(q)
        return names.drop(offset).take(limit)
            .map { n -> arrayOf<String?>(n, n, "", "", "0", null) }.toMutableList()
    }

    fun searchSingerCount(keyword: String?, area: String?, type: String?): Int {
        val q = keyword?.trim().orEmpty()
        if (q.isEmpty()) return singerCount(area, type)
        return if (singerTable.isNotEmpty()) searchSingerTableNames(q, area, type).size else searchSingerNames(q).size
    }

    private fun singerWhere(singerName: String, args: MutableList<String>): String =
        singerCondition(singerName, args)

    fun songsBySinger(singerId: String, offset: Int, limit: Int): MutableList<Song> =
        songsBySingerName(singerId, offset, limit)

    fun countSongsBySinger(singerId: String): Int = countSongsBySingerName(singerId)

    fun searchSongsBySinger(singerId: String, keyword: String?, offset: Int, limit: Int): MutableList<Song> {
        val args = ArrayList<String>()
        val cond = singerWhere(singerId, args)
        val q = keyword?.trim().orEmpty()
        val where = if (q.isEmpty()) cond else {
            val nameCond = nameCondition(q, args)
            "$cond AND $nameCond"
        }
        return query(where, args.toTypedArray(), orderByHot(), limit, offset)
    }

    fun countSearchSongsBySinger(singerId: String, keyword: String?): Int {
        val args = ArrayList<String>()
        val cond = singerWhere(singerId, args)
        val q = keyword?.trim().orEmpty()
        val where = if (q.isEmpty()) cond else {
            val nameCond = nameCondition(q, args)
            "$cond AND $nameCond"
        }
        return count(where, args.toTypedArray())
    }

    fun songsBySingerName(singerName: String, offset: Int, limit: Int): MutableList<Song> {
        val args = ArrayList<String>()
        val cond = singerWhere(singerName, args)
        return query(cond, args.toTypedArray(), orderByHot(), limit, offset)
    }

    fun countSongsBySingerName(singerName: String): Int {
        val args = ArrayList<String>()
        return count(singerWhere(singerName, args), args.toTypedArray())
    }

    // ────────────────────── 主题歌单匹配（供官方榜单/歌单注入本地歌曲） ──────────────────────

    /** 泛榜单词：命中即认为该歌单可贡献本地曲库歌曲，按热度或入库顺序取全部本地歌。 */
    private val GENERIC_THEME_WORDS = arrayOf(
        "热歌", "热门", "排行", "榜单", "飙升", "推荐", "经典", "精选", "金曲",
        "流行", "必唱", "点唱", "新歌", "最新", "新曲", "榜", "红歌", "好歌", "名曲",
    )

    /** 细分主题词 → 命中本地歌名或分类列的关键词。 */
    private val THEME_KEYWORDS: List<Pair<Array<String>, Array<String>>> = listOf(
        arrayOf("戏曲", "黄梅戏", "京剧", "粤剧", "越剧", "豫剧", "评剧", "昆曲", "曲剧", "梆子", "花鼓戏", "二人转", "潮剧", "剧种") to
            arrayOf("戏曲", "黄梅戏", "京剧", "粤剧", "越剧", "豫剧", "评剧", "昆曲", "曲剧", "梆子", "花鼓戏", "二人转", "潮剧"),
        arrayOf("广场舞", "舞曲", "劲舞", "热舞", "交谊舞", "健身舞", "水兵舞") to
            arrayOf("广场舞", "舞曲", "劲舞", "热舞", "交谊舞", "健身舞", "水兵舞"),
        arrayOf("红歌", "军歌", "爱国", "颂歌") to arrayOf("红歌", "军歌", "爱国", "颂歌"),
        arrayOf("民歌", "民族", "民谣") to arrayOf("民歌", "民族", "民谣"),
        arrayOf("儿歌", "少儿", "童谣", "儿童") to arrayOf("儿歌", "少儿", "童谣", "儿童"),
        arrayOf("情歌", "爱情", "恋爱") to arrayOf("情歌", "爱情", "恋爱"),
        arrayOf("摇滚", "朋克", "金属") to arrayOf("摇滚", "朋克", "金属"),
        arrayOf("古风", "中国风", "国风", "戏歌") to arrayOf("古风", "中国风", "国风", "戏歌"),
        arrayOf("怀旧", "老歌") to arrayOf("怀旧", "老歌"),
        arrayOf("DJ", "dj", "迪斯科", "电音") to arrayOf("DJ", "dj", "迪斯科", "电音"),
    )

    /**
     * 按官方歌单/榜单名称解析本地曲库的 WHERE 条件。
     * 返回 null 表示主题不相关、不贡献本地歌曲，绝不把无关本地歌塞进任意官方歌单；
     * 返回空串表示"全部本地歌"（用于热歌榜/新歌榜等泛榜单，按对应顺序取）。
     */
    private fun themeCondition(theme: String, args: MutableList<String>): String? {
        val t = theme.trim()
        if (t.isEmpty()) return null
        synchronized(metaLock) { if (!metaLoaded) ensureMetaLocked() }
        // 1) 语种或分类名直接命中（多聚库 song_language / song_category）
        if (langIdsByName.containsKey(t)) {
            val langArgs = ArrayList<String>()
            val cond = languageCondition(t, langArgs)
            if (cond.isNotEmpty()) { args.addAll(langArgs); return cond }
        }
        synchronized(metaLock) {
            if (categoryListCache.any { it.equals(t, true) }) {
                val catArgs = ArrayList<String>()
                val cond = categoryCondition(t, catArgs)
                if (cond.isNotEmpty()) { args.addAll(catArgs); return cond }
            }
        }
        // 2) 细分主题关键词（如"黄梅戏""广场舞""红歌"）
        // 多聚 song.type_id 是整数外键, 必须经 song_type 名称表映射为 type_id IN(...),
        // 直接对整数列做 LIKE '%关键词%' 永远不命中(这是此前戏曲/广场舞无本地歌的根因)。
        val cName = col("name", "title", "song_name")
        val cType = col("type_id", "type", "category")
        for ((triggers, keywords) in THEME_KEYWORDS) {
            if (triggers.any { t.contains(it, true) }) {
                val clauses = ArrayList<String>()
                val typeIds = LinkedHashSet<String>()
                synchronized(metaLock) {
                    for ((nm, ids) in typeIdsByName) {
                        if (keywords.any { nm.contains(it, true) }) typeIds.addAll(ids)
                    }
                }
                if (cType != null && typeIds.isNotEmpty()) {
                    args.addAll(typeIds)
                    clauses.add("$cType IN (${typeIds.joinToString(",") { "?" }})")
                }
                if (cName != null) {
                    for (kw in keywords) {
                        args.add("%$kw%")
                        clauses.add("$cName LIKE ?")
                    }
                }
                if (clauses.isEmpty()) return null
                return clauses.joinToString(" OR ", "(", ")")
            }
        }
        // 2b) 曲风名直接命中(song_type 的 45 个细分曲风, 如"舞曲""京剧""黄梅戏""怀旧")
        synchronized(metaLock) {
            val ids = typeIdsByName.entries.firstOrNull { it.key.equals(t, true) }?.value.orEmpty()
            if (ids.isNotEmpty() && cType != null) {
                args.addAll(ids)
                return "$cType IN (${ids.joinToString(",") { "?" }})"
            }
        }
        // 3) 泛榜单词（热歌榜/新歌榜/飙升榜…）→ 全部本地歌按热度或入库顺序
        if (GENERIC_THEME_WORDS.any { t.contains(it, true) }) return ""
        // 4) 其它名称用词面模糊匹配歌名，避免全量注入污染官方歌单
        val nameArgs = ArrayList<String>()
        val cond = nameCondition(t, nameArgs)
        args.addAll(nameArgs)
        return cond
    }

    /** 按官方榜单/歌单名称取本地主题歌曲，供官方榜单/歌单注入本地内容。 */
    fun themeSongs(theme: String, offset: Int, limit: Int): MutableList<Song> {
        val args = ArrayList<String>()
        val cond = themeCondition(theme, args) ?: return mutableListOf()
        val order = if (theme.contains("新歌") || theme.contains("最新") || theme.contains("新曲")) {
            "rowid DESC"
        } else orderByHot()
        return query(cond.ifEmpty { null }, args.toTypedArray().takeIf { it.isNotEmpty() }, order, limit, offset)
    }

    fun countThemeSongs(theme: String): Int {
        val args = ArrayList<String>()
        val cond = themeCondition(theme, args) ?: return 0
        return count(cond.ifEmpty { null }, args.toTypedArray().takeIf { it.isNotEmpty() })
    }

    /** 在官方歌单主题内按关键词检索本地歌曲。 */
    fun searchThemeSongs(theme: String, keyword: String?, offset: Int, limit: Int): MutableList<Song> {
        val args = ArrayList<String>()
        val cond = themeCondition(theme, args) ?: return mutableListOf()
        val q = keyword?.trim().orEmpty()
        val nameArgs = ArrayList<String>()
        val nameCond = nameCondition(q, nameArgs)
        args.addAll(nameArgs)
        val where = listOf(cond, nameCond).filter(String::isNotEmpty).joinToString(" AND ")
        return query(where, args.toTypedArray().takeIf { it.isNotEmpty() }, orderByHot(), limit, offset)
    }

    /** 主题歌单内按关键词检索的本地命中数（计数用，不拉全量列表数数）。 */
    fun countSearchThemeSongs(theme: String, keyword: String?): Int {
        val args = ArrayList<String>()
        val cond = themeCondition(theme, args) ?: return 0
        val q = keyword?.trim().orEmpty()
        if (q.isEmpty()) return count(cond.ifEmpty { null }, args.toTypedArray().takeIf { it.isNotEmpty() })
        val nameArgs = ArrayList<String>()
        val nameCond = nameCondition(q, nameArgs)
        args.addAll(nameArgs)
        val where = listOf(cond, nameCond).filter(String::isNotEmpty).joinToString(" AND ")
        return count(where, args.toTypedArray().takeIf { it.isNotEmpty() })
    }

    /** 本地曲库贡献的主题歌单名（仅在库内确有匹配歌曲时生成卡片）。 */
    private val THEME_CARD_NAMES = arrayOf(
        "广场舞", "戏曲", "红歌", "民歌", "儿歌", "情歌", "摇滚", "古风", "怀旧", "DJ",
    )

    /** 戏曲标签组的剧种子歌单名（仅作字典表缺失时的兜底）；正常从 song_type 的戏曲大类动态读取。 */
    private val OPERA_GENRES_FALLBACK = arrayOf(
        "黄梅戏", "京剧", "粤剧", "越剧", "豫剧", "评剧", "昆曲", "曲剧", "花鼓戏", "二人转", "潮剧",
    )

    /** 从 song_type 中「戏曲」大类(category_id)动态读取真实剧种名，字段随曲库而变。 */
    private fun operaGenres(): List<String> = synchronized(metaLock) {
        if (!metaLoaded) ensureMetaLocked()
        val operaCatIds = categoryNameById.entries
            .filter { it.value.contains("戏曲") }
            .map { it.key }.toSet()
        val fromDict = categoryTypeIds.entries
            .filter { operaCatIds.contains(it.key) }
            .flatMap { it.value }
            .mapNotNull { typeNameById[it] }
            .distinct()
        fromDict.ifEmpty { OPERA_GENRES_FALLBACK.toList() }
    }

    /** 轻量歌手分组字典（只读 singer_region/singer_form，不跑任何 COUNT，可供主线程即时渲染）。 */
    fun singerGroups(): List<String> = synchronized(metaLock) {
        if (!metaLoaded) ensureMetaLocked()
        (singerRegionNameById.values.distinct().toList() + singerFormNameById.values.distinct().toList())
            .filter { it.isNotEmpty() }
    }

    /**
     * 本库真实「字段名」字典：歌手分组、榜单、标签组、语种、戏曲剧种、首页三张推荐卡，
     * 全部来自 song_category / song_type / song_language / singer_region / singer_form 真实字典表。
     * 供首页栏目名称随曲库字段而变，避免写死官方 Muse 库的主题名。
     */
    fun fields(): CatalogFields {
        // 先在 metaLock 内取字典快照，再在锁外做 COUNT，避免 metaLock→this 的锁顺序风险。
        val (regions, forms, cats, types, langs) = synchronized(metaLock) {
            if (!metaLoaded) ensureMetaLocked()
            val r = singerRegionNameById.values.distinct().toList()
            val f = singerFormNameById.values.distinct().toList()
            val c = categoryListCache.toList()
            val t = typeIdsByName.keys.sorted()
            val l = langIdsByName.keys.sorted()
            FiveDict(r, f, c, t, l)
        }
        val singerGroups = (regions + forms).filter { it.isNotEmpty() }
        val operas = operaGenres()
        // 榜单名：用真实大类 + 曲风，按库内确有歌曲筛选；最多取前 6 个，与官方榜单交错展示。
        val rankNames = (cats + types).filter { countThemeSongs(it) > 0 }.distinct().take(6)
        val tagGroups = cats
        // 首页三张推荐卡：标题与副标题全部取自真实字段，点击目标落到本库真实主题歌单。
        val cards = ArrayList<CatalogHomeCard>()
        val firstTheme = rankNames.firstOrNull()
        if (firstTheme != null) {
            cards.add(CatalogHomeCard(firstTheme, "本地曲库 · 热门分类", "keyword", firstTheme))
        }
        val operaTheme = operas.firstOrNull { countThemeSongs(it) > 0 }
        if (operaTheme != null) {
            cards.add(CatalogHomeCard(operaTheme, "本地曲库 · 经典剧种", "keyword", operaTheme))
        }
        val danceTheme = (types + cats).firstOrNull {
            (it.contains("舞") || it.contains("迪高") || it.contains("DISCO", true)) && countThemeSongs(it) > 0
        }
        if (danceTheme != null) {
            cards.add(CatalogHomeCard(danceTheme, "本地曲库 · 舞曲精选", "keyword", danceTheme))
        }
        return CatalogFields(
            singerGroups = singerGroups,
            rankNames = rankNames,
            tagGroups = tagGroups,
            languages = langs,
            operaGenres = operas,
            homeCards = cards,
        )
    }

    private data class FiveDict(
        val regions: List<String>,
        val forms: List<String>,
        val cats: List<String>,
        val types: List<String>,
        val langs: List<String>,
    )

    /** 主题卡片缓存（避免每次 categoryPlaylists 都跑 10 次 COUNT）。 */
    private var themeCardsCache: List<String>? = null

    private fun themeCards(): List<String> {
        themeCardsCache?.let { return it }
        val out = THEME_CARD_NAMES.filter { countThemeSongs(it) > 0 }
        themeCardsCache = out
        return out
    }

    private fun themeConditionForPlaylist(playlistId: String, args: MutableList<String>): String? =
        themeCondition(playlistId.removePrefix("duoju_theme:"), args)

    /** 曲风名 → song.type_id IN(...) 条件（多聚 song_type 表 45 个细分曲风）。 */
    private fun typeCondition(typeName: String, args: MutableList<String>): String {
        val cType = col("type_id", "type", "category") ?: return ""
        val ids = synchronized(metaLock) {
            if (!metaLoaded) ensureMetaLocked()
            typeIdsByName[typeName].orEmpty().toList()
        }
        if (ids.isEmpty()) return ""
        args.addAll(ids)
        return "$cType IN (${ids.joinToString(",") { "?" }})"
    }

    // 多聚曲库没有麦动专属歌单表：用语种/曲风/分类/热度榜单/主题虚拟出等价歌单入口。
    private fun virtualPlaylists(): MutableList<Array<String?>> {
        val out = mutableListOf<Array<String?>>()
        out.add(arrayOf("duoju_hot", "热门排行", "0", "0"))
        out.add(arrayOf("duoju_new", "最新曲库", "0", "0"))
        for (lang in languages()) out.add(arrayOf("duoju_lang:$lang", lang, "0", "0"))
        synchronized(metaLock) {
            if (!metaLoaded) ensureMetaLocked()
            for (cat in categoryListCache) out.add(arrayOf("duoju_cat:$cat", cat, "0", "0"))
            for (nm in typeIdsByName.keys.sorted()) out.add(arrayOf("duoju_type:$nm", nm, "0", "0"))
        }
        for (theme in themeCards()) out.add(arrayOf("duoju_theme:$theme", theme, "0", "0"))
        return out
    }

    fun playlists(offset: Int, limit: Int): MutableList<Array<String?>> =
        virtualPlaylists().drop(offset).take(limit).toMutableList()

    /**
     * 本地榜单名全部取自真实字典表：总榜 + song_category 大类 + song_type 曲风（仅保留库内确有歌曲者）。
     * 使排行榜页的榜单字段名随本地曲库字段而变，而非固定「热门排行/最新曲库」。
     */
    fun rankPlaylists(): MutableList<Array<String?>> {
        val out = mutableListOf(
            arrayOf<String?>("duoju_hot", "热门排行", "1", "0"),
            arrayOf<String?>("duoju_new", "最新曲库", "2", "0"),
        )
        val (cats, dict) = synchronized(metaLock) {
            if (!metaLoaded) ensureMetaLocked()
            val c = categoryListCache.toList()
            Pair(c, c + typeIdsByName.keys.sorted())
        }
        val seen = HashSet<String>()
        val catSet = cats.map { it.lowercase(Locale.ROOT) }.toSet()
        for (name in dict) {
            if (name.isEmpty() || !seen.add(name.lowercase(Locale.ROOT))) continue
            if (countThemeSongs(name) <= 0) continue
            val id = if (catSet.contains(name.lowercase(Locale.ROOT))) "duoju_cat:$name" else "duoju_type:$name"
            out.add(arrayOf<String?>(id, name, "0", "0"))
        }
        return out
    }

    fun rankSongs(playlistId: String, offset: Int, limit: Int): MutableList<Song> =
        songsInPlaylist(playlistId, offset, limit)

    fun rankSongCount(playlistId: String): Int = when (playlistId) {
        "duoju_hot", "duoju_new", "" -> songCount()
        else -> playlistSongCount(playlistId)
    }

    fun playlistSongCount(playlistId: String): Int = when {
        playlistId.startsWith("duoju_lang:") -> countByLanguage(playlistId.removePrefix("duoju_lang:"))
        playlistId.startsWith("duoju_cat:") -> {
            val args = ArrayList<String>()
            val cond = categoryCondition(playlistId.removePrefix("duoju_cat:"), args)
            if (cond.isEmpty()) 0 else count(cond, args.toTypedArray())
        }
        playlistId.startsWith("duoju_type:") -> {
            val args = ArrayList<String>()
            val cond = typeCondition(playlistId.removePrefix("duoju_type:"), args)
            if (cond.isEmpty()) 0 else count(cond, args.toTypedArray())
        }
        playlistId.startsWith("duoju_theme:") -> countThemeSongs(playlistId.removePrefix("duoju_theme:"))
        playlistId.isEmpty() || playlistId == "duoju_hot" || playlistId == "duoju_new" -> songCount()
        // 其它为官方曲库的歌单 ID：本库不参与，不能回退成全部/热门歌曲污染合并结果。
        else -> 0
    }

    fun categoryPlaylists(keyword: String?, offset: Int, limit: Int): MutableList<Array<String?>> {
        val q = keyword?.trim().orEmpty()
        val base = virtualPlaylists().filter { q.isEmpty() || it[1].orEmpty().contains(q, true) }.toMutableList()
        // 按主题关键词（如「广场舞」「戏曲」）检索分类歌单时，若词面未命中卡片名，
        // 但本地库确有该主题歌曲，则补一张对应主题的虚拟歌单卡片。
        if (q.isNotEmpty() && base.none { it[1].orEmpty().equals(q, true) } && countThemeSongs(q) > 0) {
            base.add(arrayOf("duoju_theme:$q", q, "0", "0"))
        }
        return base.drop(offset).take(limit).toMutableList()
    }

    fun categoryPlaylistCount(keyword: String?): Int = categoryPlaylists(keyword, 0, Int.MAX_VALUE).size

    /** 戏曲标签组：本地库按剧种（黄梅戏/京剧…）生成等价剧种歌单卡片，与官方剧种歌单交错。 */
    fun tagGroupPlaylists(groupName: String?, offset: Int, limit: Int): MutableList<Array<String?>> {
        if (groupName.isNullOrBlank()) return mutableListOf()
        val out = when {
            groupName.contains("戏曲") -> operaGenres().filter { countThemeSongs(it) > 0 }
                .map { arrayOf<String?>("duoju_theme:$it", it, "0", "0") }
            countThemeSongs(groupName) > 0 ->
                listOf(arrayOf<String?>("duoju_theme:$groupName", groupName, "0", "0"))
            else -> emptyList()
        }
        return out.drop(offset).take(limit).toMutableList()
    }

    fun tagGroupPlaylistCount(groupName: String?): Int = tagGroupPlaylists(groupName, 0, Int.MAX_VALUE).size

    fun songsInPlaylist(playlistId: String, offset: Int, limit: Int): MutableList<Song> = when {
        playlistId.startsWith("duoju_lang:") ->
            songsByLanguage(playlistId.removePrefix("duoju_lang:"), offset, limit)
        playlistId.startsWith("duoju_cat:") -> {
            val args = ArrayList<String>()
            val cond = categoryCondition(playlistId.removePrefix("duoju_cat:"), args)
            if (cond.isEmpty()) mutableListOf() else query(cond, args.toTypedArray(), orderByHot(), limit, offset)
        }
        playlistId.startsWith("duoju_type:") -> {
            val args = ArrayList<String>()
            val cond = typeCondition(playlistId.removePrefix("duoju_type:"), args)
            if (cond.isEmpty()) mutableListOf() else query(cond, args.toTypedArray(), orderByHot(), limit, offset)
        }
        playlistId.startsWith("duoju_theme:") -> {
            val theme = playlistId.removePrefix("duoju_theme:")
            val order = if (theme.contains("新歌") || theme.contains("最新")) "rowid DESC" else orderByHot()
            val args = ArrayList<String>()
            val cond = themeConditionForPlaylist(playlistId, args)
            if (cond == null) mutableListOf()
            else query(cond.ifEmpty { null }, args.toTypedArray().takeIf { it.isNotEmpty() }, order, limit, offset)
        }
        playlistId == "duoju_new" -> query(order = "rowid DESC", limit = limit, offset = offset)
        playlistId.isEmpty() || playlistId == "duoju_hot" -> hotSongs(offset, limit)
        else -> mutableListOf()
    }

    private fun knownVirtualPlaylist(playlistId: String): Boolean =
        playlistId.isEmpty() || playlistId == "duoju_hot" || playlistId == "duoju_new" ||
            playlistId.startsWith("duoju_lang:") || playlistId.startsWith("duoju_cat:") ||
            playlistId.startsWith("duoju_type:") || playlistId.startsWith("duoju_theme:")

    fun searchSongsInPlaylist(playlistId: String, keyword: String?, offset: Int, limit: Int): MutableList<Song> {
        if (!knownVirtualPlaylist(playlistId)) return mutableListOf()
        val q = keyword?.trim().orEmpty()
        if (q.isEmpty()) return songsInPlaylist(playlistId, offset, limit)
        val args = ArrayList<String>()
        val cond = nameCondition(q, args)
        val scopeCond = when {
            playlistId.startsWith("duoju_lang:") -> languageCondition(playlistId.removePrefix("duoju_lang:"), args)
            playlistId.startsWith("duoju_cat:") -> categoryCondition(playlistId.removePrefix("duoju_cat:"), args)
            playlistId.startsWith("duoju_type:") -> typeCondition(playlistId.removePrefix("duoju_type:"), args)
            playlistId.startsWith("duoju_theme:") -> themeConditionForPlaylist(playlistId, args).orEmpty()
            else -> ""
        }
        val where = listOf(cond, scopeCond).filter(String::isNotEmpty).joinToString(" AND ")
        return query(where, args.toTypedArray(), orderByHot(), limit, offset)
    }

    fun countSearchSongsInPlaylist(playlistId: String, keyword: String?): Int {
        if (!knownVirtualPlaylist(playlistId)) return 0
        val q = keyword?.trim().orEmpty()
        if (q.isEmpty()) return playlistSongCount(playlistId)
        val args = ArrayList<String>()
        val cond = nameCondition(q, args)
        val scopeCond = when {
            playlistId.startsWith("duoju_lang:") -> languageCondition(playlistId.removePrefix("duoju_lang:"), args)
            playlistId.startsWith("duoju_cat:") -> categoryCondition(playlistId.removePrefix("duoju_cat:"), args)
            playlistId.startsWith("duoju_type:") -> typeCondition(playlistId.removePrefix("duoju_type:"), args)
            playlistId.startsWith("duoju_theme:") -> themeConditionForPlaylist(playlistId, args).orEmpty()
            else -> ""
        }
        val where = listOf(cond, scopeCond).filter(String::isNotEmpty).joinToString(" AND ")
        return count(where, args.toTypedArray())
    }

    fun songById(songId: String?): Song? {
        if (songId == null) return null
        val cNum = col("number", "id", "song_id", "code") ?: return null
        return query("$cNum=?", arrayOf(songId), limit = 1).firstOrNull()
    }

    fun songsByFilenames(filenames: Collection<String>): MutableList<Song> {
        if (filenames.isEmpty()) return mutableListOf()
        val out = mutableListOf<Song>()
        for (f in filenames.distinct()) {
            songById(f)?.let { out.add(it) }
        }
        return out
    }

    fun localPathSongs(): MutableList<Song> {
        val cPath = col(*URL_COLS) ?: return mutableListOf()
        return query("TRIM(CAST($cPath AS TEXT)) LIKE '%/%'", null, limit = 500)
    }


    companion object {
    @Volatile private var valCache = ""
    @Volatile private var valExp = 0L

    /** 下载失败重试前清掉该编号缓存，强制重新向源站取新 auth_key 链接。 */
    @JvmStatic
    fun invalidateUrlCache(num: Long, catalogPath: String? = null) {
        synchronized(URL_CACHE) {
            val key = urlCacheKey(catalogPath, num)
            URL_CACHE.remove(key)
            URL_CACHE_EXP.remove(key)
        }
    }

    /** 内部统一存放导入/下载得到的曲库文件。 */
    val managedDir: File get() = File(AppPaths.databaseDir, "duoju")

    /** 内容指纹缓存：路径|大小|修改时间 -> 指纹，避免同一次扫描反复读文件。 */
    private val FINGERPRINT_CACHE = java.util.concurrent.ConcurrentHashMap<String, String>()

    /**
     * 曲库内容指纹：文件大小 + 头/尾各 1MB 字节的 MD5。
     * 同一份曲库即使复制到不同路径、改成不同文件名，指纹也完全一致；
     * 相比整库 MD5（1GB 需数十秒），只采样 2MB，毫秒级完成，适合下载/导入前去重。
     */
    fun contentFingerprint(file: File): String {
        val len = file.length()
        val cacheKey = "${file.absolutePath}|$len|${file.lastModified()}"
        FINGERPRINT_CACHE[cacheKey]?.let { return it }
        val digest = MessageDigest.getInstance("MD5")
        digest.update(len.toString().toByteArray(StandardCharsets.UTF_8))
        // 电视盒内存紧张，采样块限制为 256KB（头尾各 256KB + 文件大小，足以区分不同曲库）。
        val sample = ByteArray(256 * 1024)
        RandomAccessFile(file, "r").use { raf ->
            val head = raf.read(sample)
            if (head > 0) digest.update(sample, 0, head)
            if (len > sample.size * 2L) {
                raf.seek(len - sample.size)
                val tail = raf.read(sample)
                if (tail > 0) digest.update(sample, 0, tail)
            }
        }
        val fp = digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it) }
        if (FINGERPRINT_CACHE.size > 128) FINGERPRINT_CACHE.clear()
        FINGERPRINT_CACHE[cacheKey] = fp
        return fp
    }

    /** 在目录中查找与 [file] 内容完全相同的已有曲库（用于导入/下载去重）。 */
    fun findSameContent(dir: File, file: File): File? {
        val fp = runCatching { contentFingerprint(file) }.getOrNull() ?: return null
        val list = runCatching { dir.listFiles() }.getOrNull() ?: return null
        for (candidate in list) {
            if (!candidate.isFile || !isDbFile(candidate)) continue
            if (candidate.absolutePath == file.absolutePath) continue
            if (candidate.length() != file.length()) continue
            if (runCatching { contentFingerprint(candidate) }.getOrNull() == fp) return candidate
        }
        return null
    }

    /** 从历史记录中移除已删除的曲库路径。 */
    fun removeHistory(path: String) {
        runCatching {
            val arr = JSONArray(prefs().getString(KEY_HISTORY, "[]").orEmpty().ifBlank { "[]" })
            val cleaned = JSONArray()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (item.optString("path", "") == path) continue
                cleaned.put(item)
            }
            val editor = prefs().edit().putString(KEY_HISTORY, cleaned.toString())
            if (prefs().getString(KEY_PATH, "") == path) editor.remove(KEY_PATH).remove(KEY_NAME)
            editor.apply()
        }
    }

    private fun ctx(): Context = runCatching { KtvApplication.getInstance() }.getOrNull()
        ?: throw IllegalStateException("应用尚未初始化")

    private fun prefs(): SharedPreferences =
        ctx().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    /** 导入本地曲库到应用私有目录（按源文件名+路径哈希独立命名，支持多个曲库并存）。 */
    @Synchronized
    @Throws(Exception::class)
    fun importCatalog(path: String?, progress: ((String) -> Unit)? = null): String {
        val src = File(path?.trim().orEmpty())
        if (!src.isFile) throw IOException("文件不存在：${src.absolutePath}")
        val count = validateDb(src)
        if (count <= 0) throw IOException("不是可识别的歌曲库（无 song 等歌曲表数据）：${src.name}")
        managedDir.mkdirs()
        // 已在托管目录里的库直接复用，不再复制出一份副本。
        if (src.parentFile?.absolutePath == managedDir.absolutePath) return src.absolutePath
        // 内容指纹去重：同一份库从不同路径重复导入时，直接复用已有副本，避免占双份空间。
        findSameContent(managedDir, src)?.let { return it.absolutePath }
        val safeName = src.name.replace(Regex("[^A-Za-z0-9._-]"), "_").take(40)
        val digest = runCatching {
            MessageDigest.getInstance("MD5").digest(src.absolutePath.toByteArray(StandardCharsets.UTF_8))
        }.getOrNull()
        val hash = digest?.joinToString("") { "%02x".format(it) }?.take(8) ?: "00000000"
        val dest = File(managedDir, "song_${safeName}_${hash}.db")
        if (src.absolutePath == dest.absolutePath) return dest.absolutePath
        if (dest.isFile && validateDb(dest) > 0) return dest.absolutePath
        val part = File(managedDir, "song.db.importing")
        val total = src.length()
        var done = 0L
        FileInputStream(src).use { input ->
            FileOutputStream(part).use { output ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    output.write(buf, 0, n)
                    done += n
                    if (progress != null && total > 0) {
                        progress("导入曲库 ${done / 1048576}MB / ${total / 1048576}MB")
                    }
                }
            }
        }
        if (validateDb(part) <= 0) {
            part.delete()
            throw IOException("导入校验失败，源文件可能不完整")
        }
        if (dest.exists()) dest.delete()
        if (!part.renameTo(dest)) {
            part.delete()
            throw IOException("曲库落盘失败")
        }
        return dest.absolutePath
    }

    /** 写入最近使用列表；多库启用状态由 [CatalogRegistry] 统一持久化。 */
    fun recordHistory(file: File, source: String = "pick") {
        val name = file.name
        try {
            val arr = JSONArray(prefs().getString(KEY_HISTORY, "[]").orEmpty().ifBlank { "[]" })
            val cleaned = JSONArray()
            cleaned.put(JSONObject().put("path", file.absolutePath).put("name", name))
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val p = item.optString("path", "")
                if (p.isEmpty() || p == file.absolutePath || !File(p).isFile) continue
                cleaned.put(JSONObject().put("path", p).put("name", item.optString("name", File(p).name)))
                if (cleaned.length() >= 8) break
            }
            prefs().edit()
                .putString(KEY_PATH, file.absolutePath)
                .putString(KEY_NAME, name)
                .putString(KEY_SOURCE, source)
                .putBoolean(KEY_RESET, false)
                .putString(KEY_HISTORY, cleaned.toString())
                .apply()
        } catch (e: Exception) {
            Log.w(TAG, "recordHistory failed", e)
        }
    }

    /** 最近选择过的曲库（名称 → 路径），按最近使用顺序，仅返回目前仍存在的文件。 */
    fun recentCatalogs(): List<Pair<String, String>> {
        val out = LinkedHashMap<String, String>()
        val current = prefs().getString(KEY_PATH, "").orEmpty()
        if (current.isNotEmpty() && File(current).isFile) {
            out[current] = prefs().getString(KEY_NAME, "").orEmpty().ifBlank { File(current).name }
        }
        runCatching {
            val arr = JSONArray(prefs().getString(KEY_HISTORY, "[]").orEmpty().ifBlank { "[]" })
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val p = item.optString("path", "")
                if (p.isNotEmpty() && File(p).isFile && !out.containsKey(p)) {
                    out[p] = item.optString("name", File(p).name)
                }
            }
        }
        return out.map { (path, name) -> name to path }
    }

    private fun detectTable(db: SQLiteDatabase): String {
        val tables = ArrayList<String>()
        runCatching {
            db.rawQuery("SELECT name FROM sqlite_master WHERE type='table'", null).use { c ->
                while (c.moveToNext()) tables.add(c.getString(0))
            }
        }
        for (prefix in PREFERRED_TABLES) {
            for (t in tables) if (t.equals(prefix, ignoreCase = true)) return t
        }
        // 显式排除全部辅助/字典表；对剩余候选按「列完整度 + 行数」打分选主表，
        // 防止异版本主表改名时误选 image_score/music_score/song_module_item 等含 name 列的小表。
        val essential = arrayOf("name", "title", "song_name", "number", "singer_names", "singer", "url")
        var bestTable = ""
        var bestScore = -1L
        for (t in tables) {
            if (t.startsWith("sqlite_") || EXCLUDED_TABLES.contains(t.lowercase(Locale.ROOT))) continue
            val colsOfTable = runCatching {
                db.rawQuery("PRAGMA table_info(\"${t.replace("\"", "")}\")", null).use { c ->
                    val set = HashSet<String>()
                    while (c.moveToNext()) set.add(c.getString(1).lowercase(Locale.ROOT))
                    set
                }
            }.getOrDefault(emptySet())
            val nameHit = colsOfTable.any { it == "name" || it == "title" || it == "song_name" || it.contains("song") }
            if (!nameHit) continue
            val colScore = essential.count { colsOfTable.contains(it) } * 1_000_000L
            val rowScore = runCatching {
                db.rawQuery("SELECT COUNT(*) FROM \"${t.replace("\"", "")}\"", null).use { c ->
                    if (c.moveToFirst()) c.getLong(0) else 0L
                }
            }.getOrDefault(0L).coerceAtMost(10_000_000L)
            val score = colScore + rowScore
            if (score > bestScore) { bestScore = score; bestTable = t }
        }
        return bestTable
    }

    /** 返回曲库歌曲数；不可识别返回 -1。 */
    @JvmStatic
    fun validateDb(file: File?): Long {
        if (file == null || !file.isFile || file.length() < 1024) return -1L
        var db: SQLiteDatabase? = null
        return try {
            db = SQLiteDatabase.openDatabase(
                file.absolutePath, null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            )
            val table = detectTable(db)
            if (table.isEmpty()) return -1L
            db.rawQuery("SELECT COUNT(*) FROM \"${table.replace("\"", "")}\"", null).use { c ->
                if (c.moveToFirst()) c.getLong(0) else 0L
            }
        } catch (e: Exception) {
            Log.w(TAG, "validateDb failed: ${file.absolutePath}", e)
            -1L
        } finally {
            runCatching { db?.close() }
        }
    }

    fun scanCandidates(): List<File> {
        val found = LinkedHashMap<String, File>()
        val dirs = arrayOf(
            "/storage/emulated/0/Download", "/storage/emulated/0/Downloads",
            "/storage/emulated/0/Documents", "/storage/emulated/0/ktv", "/storage/emulated/0/KTV",
            "/storage/emulated/0/KTV/database", "/storage/emulated/0", "/sdcard/Download", "/sdcard",
        )
        val seenDirs = HashSet<String>()
        for (p in dirs) {
            val dir = File(p)
            val key = runCatching { dir.canonicalPath }.getOrDefault(dir.absolutePath)
            if (!seenDirs.add(key)) continue
            scanDir(dir, 0, found)
        }
        val files = runCatching { ctx().filesDir }.getOrNull()
        if (files != null) {
            scanDir(files, 0, found)
            files.parentFile?.let { scanDir(File(it, "files"), 0, found) }
        }
        scanDir(AppPaths.databaseDir, 0, found)
        scanDir(managedDir, 0, found)
        val out = ArrayList<File>()
        for (f in found.values) {
            if (out.size >= MAX_SCAN_CANDIDATES) break
            if (validateDb(f) > 0) out.add(f)
        }
        out.sortByDescending { it.lastModified() }
        return out
    }

    private fun scanDir(dir: File, depth: Int, found: MutableMap<String, File>) {
        if (depth > 2 || found.size >= 200) return
        val list = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (f in list) {
            val n = f.name.lowercase(Locale.ROOT)
            if (f.isDirectory) {
                if (!n.startsWith(".") && n != "android") scanDir(f, depth + 1, found)
            } else if (n.endsWith(".db") || n.endsWith(".sqlite") || n.endsWith(".sqlite3")) {
                val key = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
                found[key] = f
            }
        }
    }

    /**
     * 重新扫描曲库：优先恢复用户已持久化的选择（重扫不静默改掉用户选中的库），
     * 仅当该库不存在或损坏时，才从常见目录自动寻找最新可用曲库。
     */

    fun fetchOfficialDbMeta(): Array<String> {
        var last: Exception? = null
        for (base in DB_BASES) {
            try {
                val resp = httpPost(base + DB_API, "{}", true)
                val o = JSONObject(resp)
                if (o.optInt("statusCode", 0) != 1) throw IOException("曲库接口返回异常")
                val d = o.optJSONObject("data")
                val url = d?.optString("url", "")?.trim().orEmpty()
                if (url.isEmpty()) throw IOException("曲库接口无 url 返回")
                val ver = d.optString("versionName", "").trim()
                return arrayOf(ver.ifEmpty { "最新版" }, url)
            } catch (e: Exception) {
                last = e
            }
        }
        throw last ?: IOException("曲库接口无响应")
    }

    @JvmStatic
    fun directUrlFromRow(raw: String?, dbParent: File? = null): String {
        var v = raw?.trim().orEmpty()
        if (v.isEmpty()) return ""
        if (v.startsWith("{") || v.startsWith("[")) {
            runCatching {
                val url = findUrlInJson(if (v.startsWith("{")) JSONObject(v) else JSONArray(v))
                if (!url.isNullOrEmpty()) v = url
            }
        }
        for (part in v.split(Regex("[;|]+"))) {
            val p = part.trim().trim('"')
            if (p.startsWith("http://") || p.startsWith("https://") || p.startsWith("content://")) return p
            if (p.startsWith("file://")) return p
            if (p.startsWith("/") && File(p).isFile()) return "file://$p"
        }
        val p = v.replace('\\', '/')
        for (base in localDirs(dbParent)) {
            val f = File(base, p)
            if (f.isFile) return "file://${f.absolutePath}"
        }
        return ""
    }

    private fun findUrlInJson(o: Any?): String? {
        if (o is JSONObject) {
            val it = o.keys()
            while (it.hasNext()) {
                val k = it.next()
                val v = o.opt(k)
                if (v is String && (v.startsWith("http") &&
                        (k.lowercase(Locale.ROOT).contains("url") ||
                            v.contains(".mkv") || v.contains(".mp4")))) return v
                findUrlInJson(v)?.let { return it }
            }
        } else if (o is JSONArray) {
            for (i in 0 until o.length()) findUrlInJson(o.opt(i))?.let { return it }
        }
        return null
    }

    private fun localDirs(dbParent: File? = null): List<File> {
        val out = LinkedHashMap<String, File>()
        dbParent?.let { out[it.absolutePath] = it }
        arrayOf(
            "/storage/emulated/0/ktv", "/storage/emulated/0/KTV",
            "/storage/emulated/0/Download/ktv", "/storage/emulated/0/Download/KTV",
            "/storage/emulated/0/Movies/ktv", "/storage/emulated/0/Music/ktv",
            "/storage/emulated/0/Download", "/storage/emulated/0",
        ).forEach { out[it] = File(it) }
        runCatching { ctx().filesDir.absolutePath.let { out[it] = File(it) } }
        return out.values.toList()
    }

    @JvmStatic
    @JvmOverloads
    fun resolveByNumber(number: String?, catalogPath: String? = null): String? {
        val num = number?.trim()?.toLongOrNull() ?: return null
        if (num < 0) return null
        return runCatching { builtinPlayUrl(num, catalogPath) }.onFailure {
            Log.w(TAG, "builtinPlayUrl failed: $catalogPath|$num", it)
            if (it !is SongOfflineException) {
                SongDiagLog.record("多聚内置", "DUOJU_HTTP_FAIL", number = num.toString(),
                    catalog = catalogPath.orEmpty(), source = PLAY_URL,
                    detail = it.message?.take(140).orEmpty())
            }
        }.getOrNull()
    }

    private fun builtinPlayUrl(num: Long, catalogPath: String?): String {
        val now = System.currentTimeMillis()
        val key = urlCacheKey(catalogPath, num)
        synchronized(URL_CACHE) {
            val cached = URL_CACHE[key]
            val exp = URL_CACHE_EXP[key]
            if (cached != null && exp != null && now < exp) return cached
        }
        var lastErr = ""
        repeat(2) {
            try {
                val resp = httpPost(PLAY_URL, aesEcb(true, "{\"number\":$num}"), true).trim()
                    .let { if (it.startsWith("\"") && it.endsWith("\"") && it.length >= 2) it.substring(1, it.length - 1) else it }
                val plain = aesEcb(false, resp)
                if (plain.contains("\"statusCode\":40002") || plain.contains("歌曲已下线")) {
                    // 源站明确该编号已下线：直接跳过(不重复请求、不触发多轮重试)。
                    SongDiagLog.record("多聚内置", "SONG_OFFLINE", number = num.toString(),
                        catalog = catalogPath.orEmpty(), source = PLAY_URL, detail = "歌曲已下线")
                    throw SongOfflineException()
                }
                val data = JSON_DATA.find(plain)?.groupValues?.getOrNull(1)?.let { unescapeJson(it) }.orEmpty()
                if (data.startsWith("http")) {
                    synchronized(URL_CACHE) {
                        URL_CACHE[key] = data
                        URL_CACHE_EXP[key] = System.currentTimeMillis() + URL_CACHE_TTL_MS
                    }
                    SongDiagLog.record("多聚内置", "OK", number = num.toString(),
                        catalog = catalogPath.orEmpty(), source = PLAY_URL,
                        detail = "urlHost=${runCatching { java.net.URI(data).host }.getOrNull() ?: "?"}")
                    return data
                }
                lastErr = plain.take(120)
                SongDiagLog.record("多聚内置", "DUOJU_NO_URL", number = num.toString(),
                    catalog = catalogPath.orEmpty(), source = PLAY_URL, detail = lastErr)
            } catch (t: Throwable) {
                if (t is SongOfflineException) throw t
                lastErr = t.toString()
            }
            resetValidator()
        }
        throw IOException("内置播放解析失败：$lastErr")
    }

    private fun unescapeJson(str: String): String {
        if (!str.contains('\\')) return str
        val sb = StringBuilder(str.length)
        var i = 0
        while (i < str.length) {
            val ch = str[i]
            if (ch != '\\' || i + 1 >= str.length) {
                sb.append(ch); i++; continue
            }
            when (val nx = str[i + 1]) {
                'b' -> sb.append('\b')
                'f' -> sb.append('\u000C')
                'n' -> sb.append('\n')
                'r' -> sb.append('\r')
                't' -> sb.append('\t')
                'u' -> {
                    if (i + 5 < str.length) {
                        runCatching { sb.append(Integer.parseInt(str.substring(i + 2, i + 6), 16).toChar()) }
                            .onFailure { sb.append("\\u") }
                        i += 5
                    } else {
                        sb.append("\\u")
                        i++
                    }
                }
                else -> sb.append(nx)
            }
            i++
        }
        return sb.toString()
    }

    // ────────────────────── 官方接口签名 ──────────────────────

    private fun md5Hex(str: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(str.toByteArray(StandardCharsets.UTF_8))
        return digest.joinToString("") { String.format(Locale.ROOT, "%02x", it.toInt() and 255) }
    }

    private fun resetValidator() {
        synchronized(VAL_LOCK) { valCache = ""; valExp = 0L }
    }

    private fun validator(): String {
        synchronized(VAL_LOCK) {
            val now = System.currentTimeMillis()
            if (valCache.isNotEmpty() && now < valExp) return valCache
            try {
                val ts = now.toString()
                val sign = md5Hex(md5Hex(VAL_SN + VAL_MAC + ts + VAL_SALT + VAL_SECRET) + VAL_MAC + VAL_SN)
                val json = "{\"mac\":\"$VAL_MAC\",\"sign\":\"$sign\",\"sn\":\"$VAL_SN\"," +
                    "\"timestamp\":\"$ts\",\"status\":\"success\"}"
                val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
                cipher.init(
                    Cipher.ENCRYPT_MODE,
                    SecretKeySpec(VAL_KEY.toByteArray(StandardCharsets.UTF_8), "AES"),
                    IvParameterSpec(VAL_IV.toByteArray(StandardCharsets.UTF_8)),
                )
                valCache = Base64.encodeToString(cipher.doFinal(json.toByteArray(StandardCharsets.UTF_8)), Base64.NO_WRAP)
                valExp = now + 150_000L
            } catch (t: Throwable) {
                valCache = ""; valExp = 0L
            }
            return valCache
        }
    }

    private fun aesEcb(encrypt: Boolean, data: String): String {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(
            if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE,
            SecretKeySpec(AES_KEY.toByteArray(StandardCharsets.UTF_8), "AES"),
        )
        return if (encrypt) {
            Base64.encodeToString(cipher.doFinal(data.toByteArray(StandardCharsets.UTF_8)), Base64.NO_WRAP)
        } else {
            String(cipher.doFinal(Base64.decode(data, Base64.DEFAULT)), StandardCharsets.UTF_8)
        }
    }

    @Throws(IOException::class)
    private fun httpPost(url: String, body: String, withValidator: Boolean): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15_000
        conn.readTimeout = 30_000
        conn.requestMethod = "POST"
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
        if (withValidator) validator().takeIf(String::isNotEmpty)?.let { conn.setRequestProperty("validator", it) }
        conn.doOutput = true
        try {
            conn.outputStream.use { it.write(body.toByteArray(StandardCharsets.UTF_8)) }
            val code = conn.responseCode
            if (code !in 200..299) {
                val msg = runCatching { conn.errorStream?.bufferedReader()?.use { r -> r.readText() } }.getOrNull().orEmpty()
                throw IOException("HTTP $code ${msg.take(80)}")
            }
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    fun formatSize(file: File): String {
        val n = file.length()
        return if (n >= 1048576) "${n / 1048576}MB" else "${maxOf(1L, n / 1024)}KB"
    }

    fun isDbFile(file: File): Boolean {
        val n = file.name.lowercase(Locale.ROOT)
        return n.endsWith(".db") || n.endsWith(".sqlite") || n.endsWith(".sqlite3")
    }

    /** 尝试从路径中解析文件扩展名，用于下载文件名提示。 */
    fun mediaExt(name: String): String? = MEDIA_EXTS.firstOrNull { name.lowercase(Locale.ROOT).endsWith(it) }

    fun clampLimit(limit: Int): Int = min(limit.coerceAtLeast(1), 500)
    }
}
