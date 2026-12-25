package com.local.ktv

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 多曲库聚合中心：官方 Muse 曲库与任意多个本地 .db 曲库可同时启用、合并检索。
 *
 * 所有查询方法签名与 [MuseDatabase] 完全一致，[MuseDatabase] 通过 `compat` 委托本对象；
 * 因此现有 TV 点歌页、排序、歌星、分类、手机点歌端无需改动即可跨库生效。
 *
 * 持久化：启用的曲库路径/名称/类型/开关保存在 SharedPreferences，重启后自动恢复。
 * 合并策略：按 (歌名, 歌手) 去重、按 playCount 降序，正确支持分页 offset/limit；
 * 播放取址按歌曲自带 [Song.catalogPath] 定位来源库，避免跨库编号冲突。
 */
object CatalogRegistry {
    private const val TAG = "CatalogRegistry"
    private const val PREF_NAME = "catalog_registry"
    private const val KEY_ITEMS = "items"
    private const val OFFICIAL_PATH = "official://muse"
    private const val OFFICIAL_NAME = "官方 Muse 曲库"

    data class CatalogItem(
        val path: String,
        val name: String,
        val kind: String, // official | local
        val enabled: Boolean,
        val songCount: Int = 0,
        val available: Boolean = false,
    )

    private data class Entry(val path: String, val name: String, val kind: String, val enabled: Boolean)
    private data class Source(val path: String, val name: String, val kind: String, val engine: Any)

    @Volatile private var entries: List<Entry> = emptyList()
    @Volatile private var sources: List<Source> = emptyList()
    @Volatile private var official: MuseDatabase? = null
    private val locals = LinkedHashMap<String, LocalCatalogDb>()
    private val lock = Any()

    /** 当前是否有下载任务可被取消（P1 下载取消入口）。 */
    val downloadCanceled = AtomicBoolean(false)

    private fun ctx(): Context = runCatching { KtvApplication.getInstance() }.getOrNull()
        ?: throw IllegalStateException("应用尚未初始化")

    private fun prefs() = ctx().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun officialDbFile(): File = MuseDatabase.defaultDbFile()

    // ────────────────────── 持久化与启用管理 ──────────────────────

    private fun loadEntries(): List<Entry> {
        val raw = runCatching { prefs().getString(KEY_ITEMS, "").orEmpty() }.getOrDefault("")
        val fallback = listOf(Entry(OFFICIAL_PATH, OFFICIAL_NAME, "official", true))
        if (raw.isBlank()) return fallback
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<Entry>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val p = o.optString("path", "").trim()
                if (p.isEmpty()) continue
                val kind = o.optString("kind", if (p == OFFICIAL_PATH) "official" else "local")
                val name = o.optString("name", "").ifBlank {
                    if (kind == "official") OFFICIAL_NAME else File(p).name
                }
                out.add(Entry(p, name, kind, o.optBoolean("enabled", true)))
            }
            if (out.none { it.path == OFFICIAL_PATH }) out.add(0, fallback[0])
            out
        }.getOrDefault(fallback)
    }

    private fun saveEntries(list: List<Entry>) {
        entries = list
        val arr = JSONArray()
        for (e in list) {
            arr.put(JSONObject()
                .put("path", e.path)
                .put("name", e.name)
                .put("kind", e.kind)
                .put("enabled", e.enabled))
        }
        runCatching { prefs().edit().putString(KEY_ITEMS, arr.toString()).apply() }
    }

    /** 打开全部已启用且文件存在的曲库；返回是否至少有一个可用。 */
    @Synchronized
    fun activateAll(): Boolean {
        if (entries.isEmpty()) entries = loadEntries()
        closeAll()
        val built = ArrayList<Source>()
        for (e in entries) {
            if (!e.enabled) continue
            if (e.kind == "official") {
                val file = officialDbFile()
                if (!file.isFile) continue
                val db = MuseDatabase(file).takeIf { it.open() } ?: continue
                official = db
                built.add(Source(OFFICIAL_PATH, OFFICIAL_NAME, "official", db))
            } else {
                val file = File(e.path)
                if (!file.isFile) continue
                val db = locals[e.path] ?: LocalCatalogDb(e.path).also { locals[e.path] = it }
                if (!db.isOpen()) continue
                built.add(Source(e.path, e.name, "local", db))
            }
        }
        sources = built
        return sources.isNotEmpty()
    }

    @Synchronized
    fun closeAll() {
        runCatching { official?.close() }
        official = null
        for (db in locals.values) runCatching { db.close() }
        locals.clear()
        sources = emptyList()
    }

    /** 关闭并重新打开全部启用曲库（重新扫描/切换后调用）。 */
    @Synchronized
    fun reload(): Boolean = activateAll()

    /** 重新扫描常见目录，将新发现的可用曲库自动加入启用，并刷新全部已启用库。 */
    @Synchronized
    fun rescan(): String {
        if (entries.isEmpty()) entries = loadEntries()
        val known = entries.map { it.path }.toSet()
        val added = ArrayList<Entry>()
        for (f in LocalCatalogDb.scanCandidates()) {
            val p = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
            if (p in known || added.any { it.path == p }) continue
            if (LocalCatalogDb.validateDb(f) > 0) {
                added.add(Entry(p, f.name, "local", true))
                LocalCatalogDb.recordHistory(f, "rescan")
            }
        }
        if (added.isNotEmpty()) saveEntries(entries + added)
        activateAll()
        return activePath()
    }

    /** 当前已启用的曲库列表（含可用状态与歌曲数）。 */
    fun catalogs(): List<CatalogItem> {
        if (entries.isEmpty()) entries = loadEntries()
        val active = sources.associateBy { it.path }
        return entries.map { e ->
            val src = active[e.path]
            val count = src?.let { s ->
                runCatching { s.on({ it.songCount() }, { it.songCount() }) }.getOrDefault(0)
            } ?: 0
            CatalogItem(e.path, e.name, e.kind, e.enabled, count, src != null)
        }
    }

    /** 添加一个本地曲库并启用；重复添加同一路径时仅确保启用。 */
    @Synchronized
    fun addCatalog(path: String, source: String = "pick"): String {
        val file = File(path.trim())
        if (!file.isFile) throw IOException("文件不存在：${file.absolutePath}")
        val count = LocalCatalogDb.validateDb(file)
        if (count <= 0) throw IOException("不是可识别的歌曲库（无 song 等歌曲表数据）：${file.name}")
        if (entries.isEmpty()) entries = loadEntries()
        val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        val existing = entries.firstOrNull { it.path == canonical }
        if (existing == null) {
            saveEntries(entries + Entry(canonical, file.name, "local", true))
        } else if (!existing.enabled) {
            saveEntries(entries.map { if (it.path == canonical) it.copy(enabled = true) else it })
        }
        LocalCatalogDb.recordHistory(file, source)
        activateAll()
        return "${file.name}（$count 首）"
    }

    /** 确保官方 Muse 曲库处于启用状态（不影响已启用的本地曲库）。 */
    @Synchronized
    fun enableOfficial() {
        if (entries.isEmpty()) entries = loadEntries()
        if (entries.none { it.path == OFFICIAL_PATH }) {
            saveEntries(listOf(Entry(OFFICIAL_PATH, OFFICIAL_NAME, "official", true)) + entries)
        } else {
            saveEntries(entries.map { if (it.path == OFFICIAL_PATH) it.copy(enabled = true) else it })
        }
        activateAll()
    }

    /** 设置某个曲库的启用状态；官方 Muse 也可关闭，只保留本地库。 */
    @Synchronized
    fun setEnabled(path: String, enabled: Boolean) {
        if (entries.isEmpty()) entries = loadEntries()
        saveEntries(entries.map { if (it.path == path) it.copy(enabled = enabled) else it })
        activateAll()
    }

    /** 移除某个本地曲库（不删除磁盘文件，仅从启用列表移除）。 */
    @Synchronized
    fun removeCatalog(path: String) {
        if (entries.isEmpty()) entries = loadEntries()
        saveEntries(entries.filterNot { it.path == path && it.kind == "local" })
        activateAll()
    }

    /** 重置为仅官方 Muse 曲库（保留历史记录，不删除磁盘文件）。 */
    @Synchronized
    fun resetAll() {
        saveEntries(listOf(Entry(OFFICIAL_PATH, OFFICIAL_NAME, "official", true)))
        activateAll()
    }

    /** 是否存在已启用的本地曲库；决定首启是否跳过官方引导。 */
    fun hasSavedCatalog(): Boolean {
        if (entries.isEmpty()) entries = loadEntries()
        return entries.any { it.kind == "local" && it.enabled && File(it.path).isFile }
    }

    fun activeSourcesCount(): Int = sources.size

    fun activePath(): String = sources.firstOrNull { it.kind == "local" }?.path.orEmpty()

    fun selectedPath(): String = activePath().ifEmpty {
        entries.firstOrNull { it.kind == "local" && it.enabled }?.path.orEmpty()
    }

    fun primaryFile(): File? = sources.firstOrNull()?.let { src ->
        if (src.kind == "official") officialDbFile() else File(src.path)
    }

    fun isOpen(): Boolean = sources.isNotEmpty()

    fun currentTable(): String = sources.firstOrNull()?.let { src ->
        runCatching { (src.engine as? LocalCatalogDb)?.currentTable() }.getOrDefault(null)
    } ?: "song"

    fun urlFields(): List<String> = sources.flatMap { src ->
        runCatching { (src.engine as? LocalCatalogDb)?.urlFields().orEmpty() }.getOrDefault(emptyList())
    }.distinct()

    fun songCount(): Int = sources.sumOf { src ->
        runCatching { src.on({ it.songCount() }, { it.songCount() }) }.getOrDefault(0)
    }

    fun recentCatalogs(): List<Pair<String, String>> = LocalCatalogDb.recentCatalogs()

    fun selectionSummary(): String {
        if (entries.isEmpty()) entries = loadEntries()
        val on = entries.filter { it.enabled }
        if (on.isEmpty()) return "当前：无启用曲库 · 点击选择/添加"
        val names = on.joinToString(" + ") { it.name }
        return "已启用 ${on.size} 个：$names"
    }

    fun statusSummary(): String =
        "已启用 ${sources.size} 个曲库，共 ${songCount()} 首 · ${selectionSummary()}"

    // ────────────────────── 合并检索辅助 ──────────────────────

    private inline fun <T> Source.on(
        muse: (MuseDatabase) -> T,
        local: (LocalCatalogDb) -> T,
    ): T = when (val e = engine) {
        is MuseDatabase -> muse(e)
        is LocalCatalogDb -> local(e)
        else -> throw IllegalStateException("未知曲库引擎")
    }

    private fun songKey(s: Song): String {
        val t = s.title.orEmpty().trim().lowercase(Locale.ROOT)
        val a = s.singer.orEmpty().trim().lowercase(Locale.ROOT)
        return if (t.isNotEmpty()) "$t|$a" else "${s.id}|${s.catalogPath}"
    }

    private fun rowKey(r: Array<String?>): String =
        r.firstOrNull().orEmpty().trim().lowercase(Locale.ROOT)
            .ifEmpty { r.joinToString("|").lowercase(Locale.ROOT) }

    private fun <T> mergePaged(
        offset: Int,
        limit: Int,
        fetch: (Source, Int) -> MutableList<T>,
        key: (T) -> String,
        comparator: Comparator<T>? = null,
    ): MutableList<T> {
        if (limit <= 0 || sources.isEmpty()) return mutableListOf()
        val take = (offset.toLong() + limit).coerceAtMost(800L).toInt()
        val seen = HashSet<String>()
        val out = ArrayList<T>()
        for (src in sources) {
            for (item in runCatching { fetch(src, take) }.getOrDefault(mutableListOf())) {
                if (seen.add(key(item))) out.add(item)
            }
        }
        if (comparator != null) out.sortWith(comparator)
        val from = offset.coerceAtMost(out.size)
        return out.subList(from, (from + limit).coerceAtMost(out.size)).toMutableList()
    }

    private fun <T> mergeAll(
        fetch: (Source) -> MutableList<T>,
        key: (T) -> String,
    ): MutableList<T> {
        if (sources.isEmpty()) return mutableListOf()
        val seen = HashSet<String>()
        val out = ArrayList<T>()
        for (src in sources) {
            for (item in runCatching { fetch(src) }.getOrDefault(mutableListOf())) {
                if (seen.add(key(item))) out.add(item)
            }
        }
        return out
    }

    private fun <T> countDistinct(
        fetch: (Source) -> MutableList<T>,
        key: (T) -> String,
    ): Int {
        if (sources.isEmpty()) return 0
        val seen = HashSet<String>()
        for (src in sources) {
            for (item in runCatching { fetch(src) }.getOrDefault(mutableListOf())) seen.add(key(item))
        }
        return seen.size
    }

    private fun mergeSongs(
        offset: Int,
        limit: Int,
        fetch: (Source, Int) -> MutableList<Song>,
    ): MutableList<Song> = mergePaged(
        offset, limit,
        fetch = { src, take ->
            fetch(src, take).onEach { if (it.catalogPath == null) it.catalogPath = src.path }
        },
        key = ::songKey,
        comparator = compareByDescending<Song> { it.playCount },
    )

    private fun mergeRows(
        offset: Int,
        limit: Int,
        fetch: (Source, Int) -> MutableList<Array<String?>>,
    ): MutableList<Array<String?>> = mergePaged(offset, limit, fetch, ::rowKey)

    // ────────────────────── 与 MuseDatabase 对齐的查询 API ──────────────────────

    fun getCloudUrl(musicno: String): String? = resolveByNumber(null, musicno)

    /** 按来源库解析播放直链；catalogPath 为空时遍历所有启用本地库。 */
    fun resolveByNumber(catalogPath: String?, number: String?): String? {
        val num = number?.trim()?.toLongOrNull() ?: return null
        if (sources.any { it.kind == "local" }) {
            val preferred = if (catalogPath.isNullOrEmpty()) null else
                (sources.firstOrNull { it.kind == "local" && it.path == catalogPath }?.engine as? LocalCatalogDb)
            val candidates = preferred?.let { listOf(it) } ?:
                sources.mapNotNull { it.engine as? LocalCatalogDb }
            for (db in candidates) {
                val cached = db.cachedUrl(num)
                if (!cached.isNullOrEmpty()) return cached
            }
            // 所有本地库共享按编号解析的结果缓存，避免逐库重复请求。
            return LocalCatalogDb.resolveByNumber(num.toString())
        }
        return null
    }

    fun searchSongs(keyword: String?, offset: Int, limit: Int, language: String? = null): MutableList<Song> =
        mergeSongs(offset, limit) { src, take -> src.on(
            { it.searchSongs(keyword, 0, take, language) },
            { it.searchSongs(keyword, 0, take, language) },
        ) }

    fun searchSongCount(keyword: String?, language: String? = null): Int =
        countDistinct({ src -> src.on(
            { it.searchSongs(keyword, 0, 800, language) },
            { it.searchSongs(keyword, 0, 800, language) },
        ) }, ::songKey)

    fun searchSongsBySingerKeyword(keyword: String?, offset: Int, limit: Int): MutableList<Song> =
        mergeSongs(offset, limit) { src, take -> src.on(
            { it.searchSongsBySingerKeyword(keyword, 0, take) },
            { it.searchSongsBySingerKeyword(keyword, 0, take) },
        ) }

    fun searchSongsBySingerKeywordCount(keyword: String?): Int = sources.sumOf { src ->
        runCatching { src.on(
            { it.searchSongsBySingerKeywordCount(keyword) },
            { it.searchSongsBySingerKeywordCount(keyword) },
        ) }.getOrDefault(0)
    }

    fun searchSingers(keyword: String?, area: String?, type: String?, offset: Int, limit: Int): MutableList<Array<String?>> =
        mergeRows(offset, limit) { src, take -> src.on(
            { it.searchSingers(keyword, area, type, 0, take) },
            { it.searchSingers(keyword, area, type, 0, take) },
        ) }

    fun searchSingerCount(keyword: String?, area: String?, type: String?): Int =
        countDistinct({ src -> src.on(
            { it.searchSingers(keyword, area, type, 0, 800) },
            { it.searchSingers(keyword, area, type, 0, 800) },
        ) }, ::rowKey)

    fun hotSongs(offset: Int, limit: Int): MutableList<Song> = mergeSongs(offset, limit) { src, take ->
        src.on({ it.hotSongs(0, take) }, { it.hotSongs(0, take) })
    }

    fun hdSongs(offset: Int, limit: Int): MutableList<Song> = mergeSongs(offset, limit) { src, take ->
        src.on({ it.hdSongs(0, take) }, { it.hdSongs(0, take) })
    }

    fun quickSongs(limit: Int): MutableList<Song> = mergeSongs(0, limit) { src, take ->
        src.on({ it.quickSongs(take) }, { it.quickSongs(take) })
    }

    fun songsByLanguage(language: String?, offset: Int, limit: Int): MutableList<Song> =
        mergeSongs(offset, limit) { src, take -> src.on(
            { it.songsByLanguage(language, 0, take) },
            { it.songsByLanguage(language, 0, take) },
        ) }

    fun countByLanguage(language: String?): Int = sources.sumOf { src ->
        runCatching { src.on({ it.countByLanguage(language) }, { it.countByLanguage(language) }) }.getOrDefault(0)
    }

    fun songsByWordCount(wordCount: Int, offset: Int, limit: Int): MutableList<Song> =
        mergeSongs(offset, limit) { src, take -> src.on(
            { it.songsByWordCount(wordCount, 0, take) },
            { it.songsByWordCount(wordCount, 0, take) },
        ) }

    fun countByWordCount(wordCount: Int): Int = sources.sumOf { src ->
        runCatching { src.on({ it.countByWordCount(wordCount) }, { it.countByWordCount(wordCount) }) }.getOrDefault(0)
    }

    fun languages(): MutableList<String> = mergeAll(
        fetch = { src -> src.on({ it.languages() }, { it.languages() }) },
        key = { it.lowercase(Locale.ROOT) },
    )

    fun singers(area: String?, type: String?, offset: Int, limit: Int): MutableList<Array<String?>> =
        mergeRows(offset, limit) { src, take -> src.on(
            { it.singers(area, type, 0, take) },
            { it.singers(area, type, 0, take) },
        ) }

    fun singerCount(area: String? = null, type: String? = null): Int =
        countDistinct({ src -> src.on({ it.singers(area, type, 0, 800) }, { it.singers(area, type, 0, 800) }) }, ::rowKey)

    fun songsBySinger(singerId: String, offset: Int, limit: Int): MutableList<Song> =
        mergeSongs(offset, limit) { src, take -> src.on(
            { it.songsBySinger(singerId, 0, take) },
            { it.songsBySinger(singerId, 0, take) },
        ) }

    fun countSongsBySinger(singerId: String): Int = sources.sumOf { src ->
        runCatching { src.on({ it.countSongsBySinger(singerId) }, { it.countSongsBySinger(singerId) }) }.getOrDefault(0)
    }

    fun searchSongsBySinger(singerId: String, keyword: String?, offset: Int, limit: Int): MutableList<Song> =
        mergeSongs(offset, limit) { src, take -> src.on(
            { it.searchSongsBySinger(singerId, keyword, 0, take) },
            { it.searchSongsBySinger(singerId, keyword, 0, take) },
        ) }

    fun countSearchSongsBySinger(singerId: String, keyword: String?): Int = sources.sumOf { src ->
        runCatching { src.on(
            { it.countSearchSongsBySinger(singerId, keyword) },
            { it.countSearchSongsBySinger(singerId, keyword) },
        ) }.getOrDefault(0)
    }

    fun songsBySingerName(singerName: String, offset: Int, limit: Int): MutableList<Song> =
        mergeSongs(offset, limit) { src, take -> src.on(
            { it.songsBySingerName(singerName, 0, take) },
            { it.songsBySingerName(singerName, 0, take) },
        ) }

    fun countSongsBySingerName(singerName: String): Int = sources.sumOf { src ->
        runCatching { src.on({ it.countSongsBySingerName(singerName) }, { it.countSongsBySingerName(singerName) }) }
            .getOrDefault(0)
    }

    fun playlists(offset: Int, limit: Int): MutableList<Array<String?>> = mergeRows(offset, limit) { src, take ->
        src.on({ it.playlists(0, take) }, { it.playlists(0, take) })
    }

    fun rankPlaylists(): MutableList<Array<String?>> = mergeAll(
        fetch = { src -> src.on({ it.rankPlaylists() }, { it.rankPlaylists() }) },
        key = ::rowKey,
    )

    fun rankSongs(playlistId: String, offset: Int, limit: Int): MutableList<Song> =
        mergeSongs(offset, limit) { src, take -> src.on(
            { it.rankSongs(playlistId, 0, take) },
            { it.rankSongs(playlistId, 0, take) },
        ) }

    fun rankSongCount(playlistId: String): Int = sources.sumOf { src ->
        runCatching { src.on({ it.rankSongCount(playlistId) }, { it.rankSongCount(playlistId) }) }.getOrDefault(0)
    }

    fun playlistSongCount(playlistId: String): Int = sources.sumOf { src ->
        runCatching { src.on({ it.playlistSongCount(playlistId) }, { it.playlistSongCount(playlistId) }) }.getOrDefault(0)
    }

    fun categoryPlaylists(keyword: String?, offset: Int, limit: Int): MutableList<Array<String?>> =
        mergeRows(offset, limit) { src, take -> src.on(
            { it.categoryPlaylists(keyword, 0, take) },
            { it.categoryPlaylists(keyword, 0, take) },
        ) }

    fun categoryPlaylistCount(keyword: String?): Int =
        countDistinct({ src -> src.on(
            { it.categoryPlaylists(keyword, 0, 800) },
            { it.categoryPlaylists(keyword, 0, 800) },
        ) }, ::rowKey)

    fun tagGroupPlaylists(groupName: String?, offset: Int, limit: Int): MutableList<Array<String?>> =
        mergeRows(offset, limit) { src, take -> src.on(
            { it.tagGroupPlaylists(groupName, 0, take) },
            { it.tagGroupPlaylists(groupName, 0, take) },
        ) }

    fun tagGroupPlaylistCount(groupName: String?): Int = sources.sumOf { src ->
        runCatching { src.on({ it.tagGroupPlaylistCount(groupName) }, { it.tagGroupPlaylistCount(groupName) }) }
            .getOrDefault(0)
    }

    fun songsInPlaylist(playlistId: String, offset: Int, limit: Int): MutableList<Song> =
        mergeSongs(offset, limit) { src, take -> src.on(
            { it.songsInPlaylist(playlistId, 0, take) },
            { it.songsInPlaylist(playlistId, 0, take) },
        ) }

    fun searchSongsInPlaylist(playlistId: String, keyword: String?, offset: Int, limit: Int): MutableList<Song> =
        mergeSongs(offset, limit) { src, take -> src.on(
            { it.searchSongsInPlaylist(playlistId, keyword, 0, take) },
            { it.searchSongsInPlaylist(playlistId, keyword, 0, take) },
        ) }

    fun countSearchSongsInPlaylist(playlistId: String, keyword: String?): Int = sources.sumOf { src ->
        runCatching { src.on(
            { it.countSearchSongsInPlaylist(playlistId, keyword) },
            { it.countSearchSongsInPlaylist(playlistId, keyword) },
        ) }.getOrDefault(0)
    }

    fun songById(songId: String?): Song? {
        if (songId.isNullOrEmpty()) return null
        for (src in sources) {
            val s = runCatching { src.on({ it.songById(songId) }, { it.songById(songId) }) }.getOrNull()
            if (s != null) return s.apply { catalogPath = src.path }
        }
        return null
    }

    fun songsByFilenames(filenames: Collection<String>): MutableList<Song> =
        mergeSongs(0, filenames.size.coerceAtLeast(1)) { src, take ->
            src.on({ it.songsByFilenames(filenames) }, { it.songsByFilenames(filenames) })
        }

    fun localPathSongs(): MutableList<Song> = mergeAll(
        fetch = { src -> src.on({ it.localPathSongs() }, { it.localPathSongs() }) },
        key = ::songKey,
    )

    // ────────────────────── 在线多聚曲库下载（带版本绑定续传与取消） ──────────────────────

    @Throws(Exception::class)
    fun downloadDuojuDb(progress: ((String) -> Unit)? = null): String {
        val meta = LocalCatalogDb.fetchOfficialDbMeta()
        val ver = meta[0]
        val url = meta[1]
        val dir = LocalCatalogDb.managedDir
        dir.mkdirs()
        val part = File(dir, "song.db.part")
        val mark = File(dir, "song.db.part.meta")
        val dest = File(dir, "song_${ver.replace(Regex("[^A-Za-z0-9._-]"), "_")}.db")
        downloadCanceled.set(false)
        val signature = "$ver|$url"
        var have = 0L
        if (part.isFile) {
            val oldSig = runCatching { mark.readText().trim() }.getOrDefault("")
            if (oldSig == signature) have = part.length()
            else { part.delete(); mark.delete() }
        }
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 12_000
        conn.readTimeout = 30_000
        conn.setRequestProperty("User-Agent", "okhttp/3.8.0")
        if (have > 0) conn.setRequestProperty("Range", "bytes=$have-")
        try {
            val code = conn.responseCode
            if (code != 200 && code != 206) throw IOException("下载失败 HTTP $code")
            if (code == 200) have = 0L
            val total = (conn.getHeaderField("Content-Length")?.toLongOrNull() ?: -1L) + have
            conn.inputStream.use { input ->
                FileOutputStream(part, have > 0).use { output ->
                    val buf = ByteArray(64 * 1024)
                    var done = have
                    while (true) {
                        if (downloadCanceled.get()) throw IOException("已取消下载")
                        val n = input.read(buf)
                        if (n <= 0) break
                        output.write(buf, 0, n)
                        done += n
                        progress?.invoke("下载曲库 ${done / 1048576}MB" +
                            (if (total > 0) " / ${total / 1048576}MB" else ""))
                    }
                }
            }
        } finally {
            runCatching { conn.disconnect() }
        }
        if (downloadCanceled.get()) throw IOException("已取消下载")
        mark.writeText(signature)
        val count = LocalCatalogDb.validateDb(part)
        if (count <= 0) {
            part.delete(); mark.delete()
            throw IOException("下载文件不是可识别的歌曲库")
        }
        // 下载的新版本作为独立曲库加入，不删除旧版本，方便随时切换/并用。
        val finalDest = if (dest.isFile && LocalCatalogDb.validateDb(dest) == count) {
            part.delete(); mark.delete(); dest
        } else {
            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) throw IOException("曲库落盘失败")
            mark.delete()
            dest
        }
        addCatalog(finalDest.absolutePath, "download")
        return "v$ver · $count 首"
    }

    fun cancelDownload() {
        downloadCanceled.set(true)
    }
}
