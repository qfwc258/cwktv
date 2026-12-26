package com.local.ktv

import android.content.Context
import android.util.Log
import kotlin.concurrent.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantReadWriteLock

/**
 * 首页推荐卡的「曲库真实字段」描述：标题/副标题/点击目标均由当前启用曲库的字典表生成，
 * 切库或换库后首页卡片名称自动跟随曲库字段，不再写死为官方 Muse 库的主题名。
 * action: rank(榜单) | tag_group(标签组分组) | keyword(主题关键词)
 */
data class CatalogHomeCard(
    val title: String,
    val subtitle: String,
    val action: String,
    val param: String,
)

/**
 * 单个曲库「字段名」字典：全部取自该曲库真实字典表，供首页栏目名称/分组/推荐卡动态渲染。
 * 聚合层按 1:1 交错合并各启用曲库的字典，实现「首页字段名随曲库字段而变」。
 */
data class CatalogFields(
    val singerGroups: List<String> = emptyList(),
    val rankNames: List<String> = emptyList(),
    val tagGroups: List<String> = emptyList(),
    val languages: List<String> = emptyList(),
    val operaGenres: List<String> = emptyList(),
    val homeCards: List<CatalogHomeCard> = emptyList(),
    /** 次行备用推荐卡：多聚本地 3 张主卡保底后，官方 Muse 推荐卡另开一行作兜底入口。 */
    val localCards: List<CatalogHomeCard> = emptyList(),
)

/**
 * 多曲库聚合中心：官方 Muse 曲库与任意多个本地 .db 曲库可同时启用、合并检索。
 *
 * 所有查询方法签名与 [MuseDatabase] 完全一致，[MuseDatabase] 通过 `compat` 委托本对象；
 * 因此现有 TV 点歌页、排序、歌星、分类、手机点歌端无需改动即可跨库生效。
 *
 * 持久化：启用的曲库路径/名称/类型/开关/来源保存在 SharedPreferences，重启后自动恢复。
 * 合并策略：按 (歌名, 歌手) 去重、同名保留热度更高者、按 playCount 降序，分页与计数
 * 共用同一份合并结果，避免总页数与实际列表不符；播放取址按 [Song.catalogPath] 定位来源库，
 * 直链缓存亦按「来源库|编号」隔离，杜绝跨库同编号串歌。
 */
object CatalogRegistry {
    private const val TAG = "CatalogRegistry"
    private const val PREF_NAME = "catalog_registry"
    private const val KEY_ITEMS = "items"
    private const val OFFICIAL_PATH = "official://muse"
    private const val OFFICIAL_NAME = "官方 Muse 曲库"
    /** LRU 缓存条目上限：电视盒内存紧张，8 条已是较大占用。 */
    private const val MAX_QUERY_CACHE = 8
    /**
     * 跨库分页合并时每库单次向底层拉取的条数（游标增量取）。
     * 旧版 MAX_MERGE_ROWS=2000 把每库可翻到的歌曲封死在 2000 首；
     * 现改为按页取 + 游标，翻到哪页就取到哪页，读取不再有隐性上限。
     */
    private const val PAGE_FETCH_BATCH = 100

    data class CatalogItem(
        val path: String,
        val name: String,
        val kind: String, // official | local
        val enabled: Boolean,
        val songCount: Int = 0,
        val available: Boolean = false,
    )

    private data class Entry(
        val path: String,
        val name: String,
        val kind: String,
        val enabled: Boolean,
        val source: String = "pick",
    )

    private data class Source(
        val path: String,
        val name: String,
        val kind: String,
        val engine: Any,
        val songCount: Int,
    )

    private data class CacheKey(val epoch: Long, val kind: String, val args: List<Any?>)

    private val rwLock = ReentrantReadWriteLock()
    private val readLock = rwLock.readLock()
    private val writeLock = rwLock.writeLock()
    private val cacheLock = Any()

    @Volatile private var entries: List<Entry> = emptyList()
    @Volatile private var sources: List<Source> = emptyList()
    @Volatile private var official: MuseDatabase? = null
    private var officialSig = ""
    private val locals = LinkedHashMap<String, LocalCatalogDb>()
    private val localSigs = HashMap<String, String>()
    private val queryCache = LinkedHashMap<CacheKey, List<Any>>()
    /** 分页合并器缓存（按页取 + 游标），与 queryCache 同代次清理。 */
    private val pagerCache = LinkedHashMap<CacheKey, Any>()
    @Volatile private var cacheEpoch = 0L

    /** 当前是否有下载任务可被取消（P1 下载取消入口）。 */
    val downloadCanceled = AtomicBoolean(false)

    private inline fun <T> withRead(block: () -> T): T {
        readLock.lock()
        try {
            return block()
        } finally {
            readLock.unlock()
        }
    }

    private inline fun <T> withWrite(block: () -> T): T {
        writeLock.lock()
        try {
            return block()
        } finally {
            writeLock.unlock()
        }
    }

    private fun ctx(): Context = runCatching { KtvApplication.getInstance() }.getOrNull()
        ?: throw IllegalStateException("应用尚未初始化")

    private fun prefs() = ctx().getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    fun officialDbFile(): File = MuseDatabase.defaultDbFile()

    private fun fileSig(file: File): String = "${file.absolutePath}|${file.length()}|${file.lastModified()}"

    /** 条目对应的磁盘文件；官方库指向默认库文件，本地库指向自身路径。 */
    private fun entryFile(e: Entry): File? = when (e.kind) {
        "official" -> officialDbFile().takeIf { it.isFile }
        else -> File(e.path).takeIf { it.isFile }
    }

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
                out.add(Entry(p, name, kind, o.optBoolean("enabled", true), o.optString("source", "pick")))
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
                .put("enabled", e.enabled)
                .put("source", e.source))
        }
        runCatching { prefs().edit().putString(KEY_ITEMS, arr.toString()).apply() }
    }

    /**
     * 打开全部已启用且文件存在的曲库；返回是否至少有一个可用。
     * 默认增量：只关闭已移除/变更的库、只打开新增的库，避免切库时全量重开 1GB 曲库。
     * [force] 为 true 时强制重开全部（用于文件被外部替换后的重扫）。
     */
    fun activateAll(force: Boolean = false): Boolean = withWrite {
        if (entries.isEmpty()) entries = loadEntries()
        val desired = ArrayList<Pair<Entry, File>>()
        for (e in entries) {
            if (!e.enabled) continue
            val file = if (e.kind == "official") officialDbFile() else File(e.path)
            if (file.isFile) desired.add(e to file)
        }
        val desiredLocalPaths = desired.filter { it.first.kind == "local" }.map { it.first.path }.toSet()
        for (path in locals.keys - desiredLocalPaths) {
            locals.remove(path)?.close()
            localSigs.remove(path)
        }
        val wantOfficial = desired.any { it.first.kind == "official" }
        if (!wantOfficial) {
            official?.close()
            official = null
            officialSig = ""
        } else {
            val sig = fileSig(officialDbFile())
            val cur = official
            if (force || cur == null || officialSig != sig) {
                cur?.close()
                official = MuseDatabase(officialDbFile()).takeIf { it.open() }
                officialSig = if (official != null) sig else ""
            }
        }
        val built = ArrayList<Source>()
        for ((e, file) in desired) {
            if (e.kind == "official") {
                val db = official ?: continue
                built.add(Source(OFFICIAL_PATH, OFFICIAL_NAME, "official", db,
                    runCatching { db.songCount() }.getOrDefault(0)))
            } else {
                val sig = fileSig(file)
                var db = locals[e.path]
                if (force || db == null || !db.isOpen() || localSigs[e.path] != sig) {
                    db?.close()
                    val fresh = LocalCatalogDb(e.path)
                    if (fresh.isOpen()) {
                        locals[e.path] = fresh
                        localSigs[e.path] = sig
                        db = fresh
                    } else {
                        locals.remove(e.path)
                        localSigs.remove(e.path)
                        db = null
                    }
                }
                val live = db ?: continue
                built.add(Source(e.path, e.name, "local", live, live.songCount()))
            }
        }
        // 多聚本地曲库为主力排在前面，官方 Muse 退居兜底；权重交错仍按 kind 保证 2:1。
        built.sortByDescending { if (it.kind == "local") 1 else 0 }
        sources = built
        cacheEpoch++
        // 切库/删库后立即释放旧代次的合并结果缓存，避免大对象滞留导致电视盒 OOM。
        synchronized(cacheLock) {
            queryCache.clear()
            pagerCache.clear()
        }
        sources.isNotEmpty()
    }

    fun closeAll() = withWrite {
        runCatching { official?.close() }
        official = null
        officialSig = ""
        for (db in locals.values) runCatching { db.close() }
        locals.clear()
        localSigs.clear()
        sources = emptyList()
        cacheEpoch++
        synchronized(cacheLock) {
            queryCache.clear()
            pagerCache.clear()
        }
    }

    /** 强制重开并重新统计全部启用曲库（重新扫描/切换后调用）。 */
    fun reload(): Boolean = activateAll(force = true)

    /** 重新扫描常见目录，将新发现的可用曲库自动加入启用，并刷新全部已启用库。 */
    fun rescan(): String = withWrite {
        if (entries.isEmpty()) entries = loadEntries()
        val known = entries.map { it.path }.toSet()
        // 按内容指纹去重：同一份曲库被复制到多个目录时，重扫只保留一个条目。
        val knownFps = entries.mapNotNull { e ->
            entryFile(e)?.let { runCatching { LocalCatalogDb.contentFingerprint(it) }.getOrNull() }
        }.toMutableSet()
        val added = ArrayList<Entry>()
        for (f in LocalCatalogDb.scanCandidates()) {
            val p = runCatching { f.canonicalPath }.getOrDefault(f.absolutePath)
            if (p in known || added.any { it.path == p }) continue
            if (LocalCatalogDb.validateDb(f) <= 0) continue
            val fp = runCatching { LocalCatalogDb.contentFingerprint(f) }.getOrNull()
            if (fp != null && !knownFps.add(fp)) continue
            added.add(Entry(p, f.name, "local", true, "rescan"))
            LocalCatalogDb.recordHistory(f, "rescan")
        }
        if (added.isNotEmpty()) saveEntries(entries + added)
        activateAll(force = true)
        activePath()
    }

    /** 当前已启用的曲库列表（含可用状态与歌曲数，歌曲数在打开时缓存，不重复全表 COUNT）。 */
    fun catalogs(): List<CatalogItem> = withRead {
        if (entries.isEmpty()) entries = loadEntries()
        val active = sources.associateBy { it.path }
        entries.map { e ->
            val src = active[e.path]
            CatalogItem(e.path, e.name, e.kind, e.enabled, src?.songCount ?: 0, src != null)
        }
    }

    /** 诊断页用的曲库摘要：启用状态、歌曲数与引擎是否就绪。 */
    fun diagStatus(): String = buildString {
        val items = runCatching { catalogs() }.getOrDefault(emptyList())
        append("启用模式：").append(if (isPureLocal()) "纯本地多聚" else if (hasOfficial()) "官方 Muse + 本地多聚" else "未就绪")
        append("；启用曲库 ").append(items.count { it.enabled }).append(" / ").append(items.size)
        for (item in items) {
            append('\n').append(if (item.enabled) "[启用]" else "[停用] ")
                .append(item.name).append(" (").append(item.kind).append(") ")
                .append(item.songCount).append(" 首")
                .append(if (item.available) "" else " · 未就绪")
        }
    }

    /** 诊断页用的本地库真实表结构 / 列识别 / 首屏命中自检。 */
    fun diagSchema(): String = withRead {
        val sb = StringBuilder()
        for (src in sources) {
            val local = src.engine as? LocalCatalogDb ?: continue
            sb.append(local.diagSchema())
            sb.append("\n  首屏自检：hotSongs=").append(runCatching { local.hotSongs(0, 3).size }.getOrDefault(-1))
                .append(" singers=").append(runCatching { local.singers("", "", 0, 3).size }.getOrDefault(-1))
                .append(" rankPlaylists=").append(runCatching { local.rankPlaylists().size }.getOrDefault(-1))
                .append(" songCount=").append(runCatching { local.songCount() }.getOrDefault(-1))
        }
        if (sb.isEmpty()) sb.append("暂无已打开的本地曲库")
        sb.toString()
    }

    /**
     * 添加一个本地曲库并启用；重复添加同一路径时仅确保启用。
     * [replaceSameSource] 为 true 时停用同来源旧版（保留文件与记录，可随时重新启用）。
     */
    fun addCatalog(path: String, source: String = "pick", replaceSameSource: Boolean = false): String = withWrite {
        val file = File(path.trim())
        if (!file.isFile) throw IOException("文件不存在：${file.absolutePath}")
        val count = LocalCatalogDb.validateDb(file)
        if (count <= 0) throw IOException("不是可识别的歌曲库（无 song 等歌曲表数据）：${file.name}")
        if (entries.isEmpty()) entries = loadEntries()
        val canonical = runCatching { file.canonicalPath }.getOrDefault(file.absolutePath)
        // 内容指纹去重：同内容曲库（重复下载、改名或换目录）不再新增第二条，直接启用已有条目。
        val fp = runCatching { LocalCatalogDb.contentFingerprint(file) }.getOrNull()
        val same = if (fp == null) null else entries.firstOrNull { e ->
            e.path != canonical && entryFile(e)?.let { other ->
                other.length() == file.length() &&
                    runCatching { LocalCatalogDb.contentFingerprint(other) }.getOrNull() == fp
            } == true
        }
        if (same != null) {
            saveEntries(entries.map { if (it.path == same.path) it.copy(enabled = true) else it })
            activateAll()
            return@withWrite "已存在相同曲库「${same.name}」，已直接启用（未重复添加）"
        }
        var list = entries
        if (replaceSameSource && source == "download") {
            list = list.map { if (it.source == "download" && it.path != canonical) it.copy(enabled = false) else it }
        }
        val existing = list.firstOrNull { it.path == canonical }
        if (existing == null) {
            saveEntries(list + Entry(canonical, file.name, "local", true, source))
        } else {
            saveEntries(list.map {
                if (it.path == canonical) it.copy(enabled = true, name = file.name, source = source) else it
            })
        }
        LocalCatalogDb.recordHistory(file, source)
        activateAll()
        "${file.name}（$count 首）"
    }

    /** 确保官方 Muse 曲库处于启用状态（不影响已启用的本地曲库）。 */
    fun enableOfficial() = withWrite {
        if (entries.isEmpty()) entries = loadEntries()
        if (entries.none { it.path == OFFICIAL_PATH }) {
            saveEntries(listOf(Entry(OFFICIAL_PATH, OFFICIAL_NAME, "official", true)) + entries)
        } else {
            saveEntries(entries.map { if (it.path == OFFICIAL_PATH) it.copy(enabled = true) else it })
        }
        activateAll()
    }

    /** 设置某个曲库的启用状态；官方 Muse 也可关闭，只保留本地库。 */
    fun setEnabled(path: String, enabled: Boolean) = withWrite {
        if (entries.isEmpty()) entries = loadEntries()
        saveEntries(entries.map { if (it.path == path) it.copy(enabled = enabled) else it })
        activateAll()
    }

    /** 是否已有启用的本地多聚曲库（可作为 Muse 不可用时的降级播放源）。 */
    fun hasEnabledLocal(): Boolean = catalogs().any { it.enabled && it.kind == "local" }

    /** 官方 Muse 不可用时一键切为纯本地曲库模式：停用官方、保留/启用全部本地库。 */
    fun switchToLocalOnly(): Boolean = withWrite {
        if (entries.isEmpty()) entries = loadEntries()
        val hasLocal = entries.any { it.kind == "local" }
        if (!hasLocal) return@withWrite false
        saveEntries(entries.map { e ->
            when {
                e.kind == "official" -> e.copy(enabled = false)
                e.kind == "local" -> e.copy(enabled = true)
                else -> e
            }
        })
        activateAll()
    }

    /** 移除某个本地曲库（不删除磁盘文件，仅从启用列表移除）。 */
    fun removeCatalog(path: String) = withWrite {
        if (entries.isEmpty()) entries = loadEntries()
        saveEntries(entries.filterNot { it.path == path && it.kind == "local" })
        activateAll()
    }

    /**
     * 删除曲库文件并释放磁盘空间，同时清理启用记录与历史记录。
     * 官方 Muse 条目本身保留（删掉其磁盘文件后可重新下载），本地条目则整条移除。
     * 删除前先关闭对应 SQLite 句柄，避免 Android 上文件被占用导致删除失败。
     */
    fun deleteCatalog(path: String): String = withWrite {
        if (entries.isEmpty()) entries = loadEntries()
        val entry = entries.firstOrNull { it.path == path }
            ?: throw IOException("曲库不在列表中：$path")
        val file = if (entry.kind == "official") officialDbFile() else File(entry.path)
        if (entry.kind == "official") {
            official?.close()
            official = null
            officialSig = ""
        } else {
            locals.remove(entry.path)?.close()
            localSigs.remove(entry.path)
        }
        if (file.isFile && !file.delete()) {
            throw IOException("无法删除文件：${file.name}（可能被占用）")
        }
        file.parentFile?.let { parent ->
            for (suffix in arrayOf(".download", ".gz.download", ".backup")) {
                runCatching { File(parent, "${file.name}$suffix").delete() }
            }
        }
        if (entry.kind != "official") {
            saveEntries(entries.filterNot { it.path == path })
            LocalCatalogDb.removeHistory(file.absolutePath)
        }
        cacheEpoch++
        activateAll()
        "已删除 ${file.name}"
    }

    /** 重置为仅官方 Muse 曲库（保留历史记录，不删除磁盘文件）。 */
    fun resetAll() = withWrite {
        saveEntries(listOf(Entry(OFFICIAL_PATH, OFFICIAL_NAME, "official", true)))
        activateAll()
    }

    /** 是否存在已启用的本地曲库；决定首启是否跳过官方引导。 */
    fun hasSavedCatalog(): Boolean = withRead {
        if (entries.isEmpty()) entries = loadEntries()
        entries.any { it.kind == "local" && it.enabled && File(it.path).isFile }
    }

    fun activeSourcesCount(): Int = withRead { sources.size }

    fun activePath(): String = withRead {
        sources.firstOrNull { it.kind == "local" }?.path.orEmpty()
    }

    fun selectedPath(): String = withRead {
        activePath().ifEmpty {
            entries.firstOrNull { it.kind == "local" && it.enabled }?.path.orEmpty()
        }
    }

    fun primaryFile(): File? = withRead { sources.firstOrNull()?.let { src ->
        if (src.kind == "official") officialDbFile() else File(src.path)
    } }

    fun isOpen(): Boolean = withRead { sources.isNotEmpty() }

    fun currentTable(): String = withRead { sources.firstOrNull()?.let { src ->
        runCatching { (src.engine as? LocalCatalogDb)?.currentTable() }.getOrDefault(null)
    } ?: "song" }

    fun urlFields(): List<String> = withRead { sources.flatMap { src ->
        runCatching { (src.engine as? LocalCatalogDb)?.urlFields().orEmpty() }.getOrDefault(emptyList())
    }.distinct() }

    fun songCount(): Int = withRead { sources.sumOf { it.songCount } }

    fun recentCatalogs(): List<Pair<String, String>> = LocalCatalogDb.recentCatalogs()

    fun selectionSummary(): String {
        if (entries.isEmpty()) entries = loadEntries()
        val on = entries.filter { it.enabled }
        if (on.isEmpty()) return "当前：无启用曲库 · 点击选择/添加"
        val names = on.joinToString(" + ") { it.name }
        val hasLocal = on.any { it.kind == "local" }
        val hasOfficial = on.any { it.kind == "official" }
        val role = if (hasLocal && hasOfficial) "多聚本地为主(2:1) · 官方兜底"
        else if (hasLocal) "多聚本地为主力"
        else "官方 Muse（建议添加多聚本地曲库作为主力）"
        return "已启用 ${on.size} 个：$names\n$role"
    }

    fun statusSummary(): String =
        "已启用 ${sources.size} 个曲库，共 ${songCount()} 首 · ${selectionSummary()}"

    // ────────────────────── 合并检索辅助（分页与计数同源） ──────────────────────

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

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> cached(key: CacheKey, compute: () -> List<T>): List<T> {
        synchronized(cacheLock) {
            val hit = queryCache.remove(key) as? List<T>
            if (hit != null) {
                queryCache[key] = hit
                return hit
            }
        }
        val value = compute()
        synchronized(cacheLock) {
            queryCache[key] = value
            while (queryCache.size > MAX_QUERY_CACHE) {
                queryCache.remove(queryCache.keys.first())
            }
        }
        return value
    }

    /**
     * 交错权重：多聚本地曲库为主力，每轮取 2 条；官方 Muse 仅作兜底补充，每轮取 1 条。
     * 生效于所有歌曲/歌手/榜单/字典交错链路，本地内容从第一页即占约 2/3 配额。
     */
    private fun sourceWeight(src: Source): Int = if (src.kind == "local") 2 else 1

    /** 按库加权交错轮询合并去重（本地 2 : 官方 1），分页与总数均以此为准。 */
    private fun mergedSongs(cacheKey: String, fetch: (Source) -> MutableList<Song>): List<Song> =
        cached(CacheKey(cacheEpoch, "songs", listOf(cacheKey))) {
            val perSource = sources.map { src ->
                src to runCatching { fetch(src) }.getOrDefault(mutableListOf())
            }
            val best = LinkedHashMap<String, Song>()
            val cursors = HashMap<Source, Int>()
            // 各源独立游标按权重推进：本地每轮进 2 条、官方每轮进 1 条。
            // 原先按 playCount 全局排序时官方 hot_score 可达 21 亿，本地歌曲全被挤到队尾；
            // 之后 1:1 交错仍让抽风的官方占一半，现改为本地为主 2:1，官方仅兜底。
            while (true) {
                var advanced = false
                for ((src, list) in perSource) {
                    val from = cursors[src] ?: 0
                    val to = minOf(from + sourceWeight(src), list.size)
                    for (row in from until to) {
                        advanced = true
                        val item = list[row]
                        if (item.catalogPath == null) item.catalogPath = src.path
                        val k = songKey(item)
                        val cur = best[k]
                        if (cur == null) {
                            best[k] = item
                        } else if (directScore(item) > directScore(cur)) {
                            best[k] = item
                            addFallback(item, cur)
                        } else {
                            addFallback(cur, item)
                        }
                    }
                    cursors[src] = to
                }
                if (!advanced) break
            }
            best.values.toList()
        }

    private fun mergedRows(
        cacheKey: String,
        fetch: (Source) -> MutableList<Array<String?>>,
    ): List<Array<String?>> =
        cached(CacheKey(cacheEpoch, "rows", listOf(cacheKey))) {
            val perSource = sources.map { src ->
                src to runCatching { fetch(src) }.getOrDefault(mutableListOf())
            }
            val seen = HashSet<String>()
            val out = ArrayList<Array<String?>>()
            val cursors = HashMap<Source, Int>()
            while (true) {
                var advanced = false
                for ((src, list) in perSource) {
                    val from = cursors[src] ?: 0
                    val to = minOf(from + sourceWeight(src), list.size)
                    for (row in from until to) {
                        advanced = true
                        val item = list[row]
                        if (seen.add(rowKey(item))) out.add(item)
                    }
                    cursors[src] = to
                }
                if (!advanced) break
            }
            out
        }

    /** 歌手行去重键：官方库第 0 列是数字 id，本地库第 0 列是歌手名，统一按第 1 列（歌手名）合并。 */
    private fun singerRowKey(r: Array<String?>): String =
        (r.getOrNull(1).orEmpty().ifEmpty { r.getOrNull(0).orEmpty() })
            .trim().lowercase(Locale.ROOT)

    private fun <T> takePage(all: List<T>, offset: Int, limit: Int): MutableList<T> {
        if (limit <= 0 || offset < 0 || offset >= all.size) return mutableListOf()
        return ArrayList(all.subList(offset, (offset + limit).coerceAtMost(all.size)))
    }

    /**
     * 同名歌曲「能直接播」优先级（数值越大越优先）：
     * 3 = 本地文件已存在（path 指向真实文件）
     * 2 = 本地曲库行内直链（downloadUrl/videoUrl/originalUrl 非空，可直接播）
     * 1 = 本地曲库歌曲（可按库内编号解析直链）
     * 0 = 官方曲库歌曲（需要实时取链）
     */
    private fun directScore(s: Song): Int {
        val p = s.path
        if (!p.isNullOrEmpty() && runCatching { File(p).isFile }.getOrDefault(false)) return 3
        if (!s.downloadUrl.isNullOrEmpty() || !s.videoUrl.isNullOrEmpty() ||
            !s.originalUrl.isNullOrEmpty() || !s.accompanyUrl.isNullOrEmpty()
        ) return 2
        return if (isLocalCatalog(s.catalogPath)) 1 else 0
    }

    /** 同名歌曲跨库只留一条：被挤掉的其他库版本记为首选歌曲的兜底播放源。 */
    private fun addFallback(keeper: Song, dropped: Song) {
        if (keeper === dropped) return
        if (keeper.id == dropped.id && keeper.catalogPath == dropped.catalogPath) return
        val list = keeper.fallbacks ?: ArrayList<Song>().also { keeper.fallbacks = it }
        if (list.none { it.id == dropped.id && it.catalogPath == dropped.catalogPath }) list.add(dropped)
        // 落选者自身的备选一并挂过来，避免兜底链被截断。
        dropped.fallbacks?.let { more ->
            for (c in more) {
                if (list.none { it.id == c.id && it.catalogPath == c.catalogPath }) list.add(c)
            }
        }
        dropped.fallbacks = null
    }

    /**
     * 同名跨库兜底：首选版本取链/下载失败时取下一个备选（来自其他曲库）继续尝试。
     * 返回的备选会接管剩余备选列表，调用方直接对它重新播放/下载即可。
     */
    fun nextFallback(song: Song?): Song? {
        if (song == null) return null
        val list = song.fallbacks ?: return null
        val next = list.firstOrNull() ?: return null
        next.fallbacks = if (list.size > 1) ArrayList(list.drop(1)) else null
        return next
    }

    /**
     * 跨库「按页取 + 游标」合并器（取代旧的「每库一次读 2000 条再全量交错」）。
     * 每个库各自维护拉取游标：请求翻到第 offset+limit 条时只对该库增量取下一页；
     * 合并顺序仍与旧版一致（逐库 1:1 交错、同名去重），但不再有 2000 条/库的隐性上限。
     */
    private class PagedMerge<T : Any>(
        private val sources: List<Source>,
        private val fetch: (Source, Int, Int) -> MutableList<T>,
        private val itemKey: (T) -> String,
        private val onPick: (T, Source) -> Unit,
        private val better: (T, T) -> Boolean,
        private val onConflict: (T, T) -> Unit,
        private val batch: Int,
    ) {
        private val buffers = Array(sources.size) { ArrayList<T>() }
        private val exhausted = BooleanArray(sources.size)
        /** 各源独立消费游标；多聚本地为主每轮取 2 条、官方 Muse 兜底每轮取 1 条。 */
        private val cursors = IntArray(sources.size)
        private val weights = IntArray(sources.size) { if (sources[it].kind == "local") 2 else 1 }
        private val index = HashMap<String, Int>()
        val items = ArrayList<T>()

        @Synchronized
        fun ensure(need: Int): List<T> {
            while (items.size < need) {
                var advanced = false
                for (i in sources.indices) {
                    val want = cursors[i] + weights[i]
                    while (!exhausted[i] && buffers[i].size < want) {
                        val more = runCatching { fetch(sources[i], buffers[i].size, batch) }
                            .getOrDefault(mutableListOf())
                        if (more.isEmpty()) exhausted[i] = true else buffers[i].addAll(more)
                    }
                    val end = minOf(want, buffers[i].size)
                    for (c in cursors[i] until end) {
                        advanced = true
                        val item = buffers[i][c]
                        onPick(item, sources[i])
                        val k = itemKey(item)
                        val at = index[k]
                        if (at == null) {
                            index[k] = items.size
                            items.add(item)
                        } else {
                            val cur = items[at]
                            if (better(item, cur)) {
                                items[at] = item
                                onConflict(item, cur)
                            } else {
                                onConflict(cur, item)
                            }
                        }
                    }
                    cursors[i] = end
                }
                if (!advanced) break
            }
            return items
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T : Any> pagerFor(key: CacheKey, create: () -> PagedMerge<T>): PagedMerge<T> {
        synchronized(cacheLock) {
            val hit = pagerCache.remove(key) as? PagedMerge<T>
            if (hit != null) {
                pagerCache[key] = hit
                return hit
            }
        }
        val created = create()
        synchronized(cacheLock) {
            pagerCache[key] = created
            while (pagerCache.size > MAX_QUERY_CACHE) pagerCache.remove(pagerCache.keys.first())
        }
        return created
    }

    private fun <T : Any> pagedSlice(
        kind: String,
        cacheKey: String,
        offset: Int,
        limit: Int,
        fetch: (Source, Int, Int) -> MutableList<T>,
        itemKey: (T) -> String,
        onPick: (T, Source) -> Unit = { _, _ -> },
        better: (T, T) -> Boolean = { _, _ -> false },
        onConflict: (T, T) -> Unit = { _, _ -> },
    ): MutableList<T> = withRead {
        if (limit <= 0 || offset < 0) return@withRead mutableListOf()
        val pager = pagerFor(CacheKey(cacheEpoch, kind, listOf(cacheKey))) {
            PagedMerge(sources, fetch, itemKey, onPick, better, onConflict, PAGE_FETCH_BATCH)
        }
        val all = pager.ensure(offset + limit)
        if (offset >= all.size) mutableListOf() else takePage(all, offset, limit)
    }

    /** 歌曲分页合并：同名去重、优先能直接播的版本（本地直链/本地文件优先），其余留作兜底。 */
    private fun pagedSongs(
        cacheKey: String,
        offset: Int,
        limit: Int,
        fetch: (Source, Int, Int) -> MutableList<Song>,
    ): MutableList<Song> = pagedSlice(
        kind = "songs", cacheKey = cacheKey, offset = offset, limit = limit, fetch = fetch,
        itemKey = { songKey(it) },
        onPick = { s, src -> if (s.catalogPath == null) s.catalogPath = src.path },
        better = { a, b -> directScore(a) > directScore(b) },
        onConflict = { kept, dropped -> addFallback(kept, dropped) },
    )

    /** 行分页合并（歌单/分类/歌手等）。 */
    private fun pagedRows(
        cacheKey: String,
        offset: Int,
        limit: Int,
        itemKey: (Array<String?>) -> String,
        fetch: (Source, Int, Int) -> MutableList<Array<String?>>,
    ): MutableList<Array<String?>> = pagedSlice(
        kind = "rows", cacheKey = cacheKey, offset = offset, limit = limit, fetch = fetch, itemKey = itemKey,
    )

    /** 官方库按歌星取歌：按 id 有结果就用 id（UUID 不能当歌手名 LIKE），否则回退按名取。 */
    private fun officialSingerSongs(
        official: MuseDatabase,
        singerId: String,
        keyword: String?,
        offset: Int,
        limit: Int,
    ): MutableList<Song> {
        val hasById = runCatching {
            if (keyword == null) official.countSongsBySinger(singerId) > 0
            else official.countSearchSongsBySinger(singerId, keyword) > 0
        }.getOrDefault(false)
        return if (hasById) {
            if (keyword == null) official.songsBySinger(singerId, offset, limit)
            else official.searchSongsBySinger(singerId, keyword, offset, limit)
        } else {
            if (keyword == null) official.songsBySingerName(singerId, offset, limit)
            else official.searchSongsBySingerName(singerId, keyword, offset, limit)
        }
    }

    private fun countOfficialSingerSongs(official: MuseDatabase, singerId: String, keyword: String?): Int {
        return if (keyword == null) {
            val byId = official.countSongsBySinger(singerId)
            if (byId > 0) byId else official.countSongsBySingerName(singerId)
        } else {
            val byId = official.countSearchSongsBySinger(singerId, keyword)
            if (byId > 0) byId else official.countSearchSongsBySingerName(singerId, keyword)
        }
    }

    /** 逐库原生 COUNT 求和算总数（不再有 2000 截断上限）。 */
    private fun sumCount(cacheKey: String, fetch: (Source) -> Int): Int = withRead {
        cached(CacheKey(cacheEpoch, "count", listOf(cacheKey))) {
            var total = 0
            for (src in sources) {
                total += runCatching { fetch(src) }.getOrDefault(0)
            }
            listOf(total)
        }.first()
    }

    // ────────────────────── 与 MuseDatabase 对齐的查询 API ──────────────────────

    /** 给定路径是否为当前启用的本地多聚曲库（官方 Muse 库返回 false）。 */
    fun isLocalCatalog(path: String?): Boolean = withRead {
        !path.isNullOrEmpty() && path != OFFICIAL_PATH && locals.containsKey(path)
    }

    /** 当前是否仅启用本地多聚曲库（没有官方 Muse 源）。 */
    fun isPureLocal(): Boolean = withRead {
        sources.isNotEmpty() && sources.all { it.kind == "local" }
    }

    /** 当前是否启用了官方 Muse 源。 */
    fun hasOfficial(): Boolean = withRead { sources.any { it.kind == "official" } }

    /**
     * MuseDatabase 委托用：仅在纯本地多库模式才把编号交给多聚解析；
     * 官方库与本地库并用时，官方编号必须走官方通道，不能被误判成多聚编号。
     */
    fun getCloudUrl(musicno: String): String? =
        if (isPureLocal()) resolveByNumber(null, musicno) else officialCloudUrl(musicno)

    /** 官方 Muse 库无 cloud_url 冗余列，下载地址一律由 JS 桥/原生解析器实时获取。 */
    fun officialCloudUrl(musicno: String): String? = null

    /**
     * 按所属库解析播放直链；缓存键绑定库路径，避免跨库同编号串歌。
     * 优先使用该库行内直链，其次该库缓存，最后才按该库路径走内置编号解析。
     */
    fun resolveByNumber(catalogPath: String?, number: String?): String? {
        val num = number?.trim()?.toLongOrNull() ?: return null
        if (num < 0) return null
        val locals = withRead { sources.mapNotNull { it.engine as? LocalCatalogDb } }
        if (locals.isEmpty()) return null
        val preferred = if (catalogPath.isNullOrEmpty()) null else
            locals.firstOrNull { it.activePath() == catalogPath }
        // 官方库与本地库并用且调用方未指明来源库时，不可用官方编号去多聚解析。
        if (preferred == null && !isPureLocal()) return null
        val candidates = preferred?.let { listOf(it) } ?: locals
        for (db in candidates) {
            val direct = db.directUrlByNumber(num)
            if (!direct.isNullOrEmpty()) return direct
            val cached = db.cachedUrl(num, db.activePath())
            if (!cached.isNullOrEmpty()) return cached
        }
        for (db in candidates) {
            val resolved = runCatching {
                LocalCatalogDb.resolveByNumber(num.toString(), db.activePath())
            }.getOrNull()
            if (!resolved.isNullOrEmpty()) return resolved
        }
        return null
    }

    fun searchSongs(keyword: String?, offset: Int, limit: Int, language: String? = null): MutableList<Song> =
        pagedSongs("searchSongs|$keyword|$language", offset, limit) { src, off, lim -> src.on(
            { it.searchSongs(keyword, off, lim, language) },
            { it.searchSongs(keyword, off, lim, language) },
        ) }

    fun searchSongCount(keyword: String?, language: String? = null): Int =
        sumCount("searchSongCount|$keyword|$language") { src -> src.on(
            { it.searchSongCount(keyword, language) },
            { it.searchSongCount(keyword, language) },
        ) }

    /**
     * 首屏快速路径通用交错合并：逐库各取 [take] 条后按库 1:1 交错轮询去重。
     *
     * 电视端「搜索点歌」弹窗、手机端搜索与快搜都是逐字触发，之前经由
     * [mergeSongs] 每敲一个字就扫 71 万行（实测 3.5s/次，ARM 盒更慢），
     * 慢查询在 IO 池堆积，用户直观感受为「输入歌手名后一直不出结果」。
     * 首屏只展示前 limit 条，因此每库取 limit 条即可，无需全量合并。
     *
     * 关键：不再按 playCount 全局排序。官方库 hot_score 可达 21 亿而本地库仅几千，
     * 全局排序会让本地歌曲永远沉底，首页搜索/热歌/歌手关键词实际搜不到本地曲库。
     * 改为与 [mergedSongs] 一致的本地 2 : 官方 1 加权交错，本地曲库为主力、官方仅兜底。
     */
    private fun quickInterleave(
        cacheKey: CacheKey,
        take: Int,
        fetch: (Source) -> MutableList<Song>,
    ): MutableList<Song> = cached(cacheKey) {
        val perSource = sources.map { src ->
            src to runCatching { fetch(src) }.getOrDefault(mutableListOf()).also { rows ->
                rows.forEach { if (it.catalogPath == null) it.catalogPath = src.path }
            }
        }
        val best = LinkedHashMap<String, Song>()
        val cursors = HashMap<Source, Int>()
        while (best.size < take) {
            var advanced = false
            for ((src, rows) in perSource) {
                val from = cursors[src] ?: 0
                val to = minOf(from + sourceWeight(src), rows.size)
                for (row in from until to) {
                    advanced = true
                    val item = rows[row]
                    val k = songKey(item)
                    val cur = best[k]
                    if (cur == null) {
                        best[k] = item
                    } else if (directScore(item) > directScore(cur)) {
                        best[k] = item
                        addFallback(item, cur)
                    } else {
                        addFallback(cur, item)
                    }
                    if (best.size >= take) break
                }
                cursors[src] = to
                if (best.size >= take) break
            }
            if (!advanced) break
        }
        best.values.take(take).toList()
    }.toMutableList()

    fun searchSongsAnyQuick(keyword: String?, limit: Int = 30): MutableList<Song> = withRead {
        val q = keyword?.trim().orEmpty()
        val take = limit.coerceIn(1, 60)
        if (q.isEmpty()) return@withRead hotSongsQuick(take)
        // 逐字输入常出现回删/重复查询，命中缓存直接返回，免去磁盘 I/O。
        quickInterleave(CacheKey(cacheEpoch, "quick", listOf("any|$q|$take")), take) { src ->
            src.on(
                { it.searchSongsAny(q, 0, take) },
                { it.searchSongsAny(q, 0, take) },
            )
        }
    }

    /** 热歌首屏快速路径，用途同 [searchSongsAnyQuick]。 */
    fun hotSongsQuick(limit: Int = 30): MutableList<Song> = withRead {
        val take = limit.coerceIn(1, 60)
        quickInterleave(CacheKey(cacheEpoch, "quick", listOf("hot|$take")), take) { src ->
            src.on(
                { it.hotSongs(0, take) },
                { it.hotSongs(0, take) },
            )
        }
    }

    /** 综合检索（歌名 + 歌手），电视端与手机端默认搜索入口。 */
    fun searchSongsAny(keyword: String?, offset: Int, limit: Int, language: String? = null): MutableList<Song> =
        // 首屏且无语种筛选时直接走快速路径，杜绝逐字输入触发 2000 行全表扫描。
        if (offset == 0 && (language.isNullOrEmpty() || language == "全部") && limit <= 60) {
            searchSongsAnyQuick(keyword, limit)
        } else {
            pagedSongs("searchSongsAny|$keyword|$language", offset, limit) { src, off, lim -> src.on(
                { it.searchSongsAny(keyword, off, lim, language) },
                { it.searchSongsAny(keyword, off, lim, language) },
            ) }
        }

    fun searchSongAnyCount(keyword: String?, language: String? = null): Int =
        sumCount("searchSongAnyCount|$keyword|$language") { src -> src.on(
            { it.searchSongAnyCount(keyword, language) },
            { it.searchSongAnyCount(keyword, language) },
        ) }

    fun searchSongsBySingerKeyword(keyword: String?, offset: Int, limit: Int): MutableList<Song> =
        if (offset == 0 && limit <= 60) withRead {
            // 歌手关键词首屏：逐库只取所需条数并按库交错，避免官方热度淹没本地歌手歌曲
            val take = limit.coerceIn(1, 60)
            quickInterleave(CacheKey(cacheEpoch, "quick", listOf("singerKw|$keyword|$take")), take) { src ->
                src.on(
                    { it.searchSongsBySingerKeyword(keyword, 0, take) },
                    { it.searchSongsBySingerKeyword(keyword, 0, take) },
                )
            }
        } else {
            pagedSongs("searchSongsBySingerKeyword|$keyword", offset, limit) { src, off, lim -> src.on(
                { it.searchSongsBySingerKeyword(keyword, off, lim) },
                { it.searchSongsBySingerKeyword(keyword, off, lim) },
            ) }
        }

    fun searchSongsBySingerKeywordCount(keyword: String?): Int =
        sumCount("searchSongsBySingerKeywordCount|$keyword") { src -> src.on(
            { it.searchSongsBySingerKeywordCount(keyword) },
            { it.searchSongsBySingerKeywordCount(keyword) },
        ) }

    /** 歌手首屏快速路径：逐库只取所需条数，供「搜索点歌」弹窗「歌星直达」行使用。 */
    fun searchSingersQuick(keyword: String?, limit: Int = 3): MutableList<Array<String?>> = withRead {
        val take = limit.coerceIn(1, 8)
        cached(CacheKey(cacheEpoch, "quick", listOf("singers|$keyword|$take"))) {
            val perSource = take * 2
            val perSourceRows = sources.map { src ->
                runCatching {
                    src.on(
                        { it.searchSingers(keyword, "", "", 0, perSource) },
                        { it.searchSingers(keyword, "", "", 0, perSource) },
                    )
                }.getOrDefault(mutableListOf())
            }
            val seen = HashSet<String>()
            val out = ArrayList<Array<String?>>()
            // 本地 2 : 官方 1 加权交错取歌手，保证「歌星直达」以本地曲库歌手为主力。
            val cursors = IntArray(sources.size)
            while (out.size < take) {
                var advanced = false
                for (i in sources.indices) {
                    val rows = perSourceRows.getOrNull(i).orEmpty()
                    val from = cursors[i]
                    val to = minOf(from + sourceWeight(sources[i]), rows.size)
                    for (row in from until to) {
                        advanced = true
                        val item = rows[row]
                        if (seen.add(singerRowKey(item))) out.add(item)
                        if (out.size >= take) break
                    }
                    cursors[i] = to
                    if (out.size >= take) break
                }
                if (!advanced) break
            }
            out.take(take).toMutableList()
        }.toMutableList()
    }

    fun searchSingers(keyword: String?, area: String?, type: String?, offset: Int, limit: Int): MutableList<Array<String?>> =
        // 首屏无地区/类型筛选时走逐库限量快速路径，避免逐字输入触发 2000 行歌手合并。
        if (offset == 0 && (area.isNullOrEmpty() || area == "全部") &&
            (type.isNullOrEmpty() || type == "全部") && limit <= 8
        ) {
            searchSingersQuick(keyword, limit)
        } else {
            pagedRows("searchSingers|$keyword|$area|$type", offset, limit, ::singerRowKey) { src, off, lim -> src.on(
                { it.searchSingers(keyword, area, type, off, lim) },
                { it.searchSingers(keyword, area, type, off, lim) },
            ) }
        }

    fun searchSingerCount(keyword: String?, area: String?, type: String?): Int =
        sumCount("searchSingerCount|$keyword|$area|$type") { src -> src.on(
            { it.searchSingerCount(keyword, area, type) },
            { it.searchSingerCount(keyword, area, type) },
        ) }

    fun hotSongs(offset: Int, limit: Int): MutableList<Song> =
        pagedSongs("hotSongs", offset, limit) { src, off, lim -> src.on(
            { it.hotSongs(off, lim) }, { it.hotSongs(off, lim) },
        ) }

    fun hdSongs(offset: Int, limit: Int): MutableList<Song> =
        pagedSongs("hdSongs", offset, limit) { src, off, lim -> src.on(
            { it.hdSongs(off, lim) }, { it.hdSongs(off, lim) },
        ) }

    fun quickSongs(limit: Int): MutableList<Song> = withRead {
        if (limit <= 0) return@withRead mutableListOf()
        // 底层 quickSongs 只有 limit 没有 offset，无法按游标翻页：一次按所需条数取齐。
        cached(CacheKey(cacheEpoch, "songs", listOf("quickSongs|$limit"))) {
            val perSource = sources.map { src ->
                src to runCatching { src.on({ it.quickSongs(limit) }, { it.quickSongs(limit) }) }
                    .getOrDefault(mutableListOf())
            }
            val best = LinkedHashMap<String, Song>()
            val cursors = HashMap<Source, Int>()
            while (true) {
                var advanced = false
                for ((src, list) in perSource) {
                    val from = cursors[src] ?: 0
                    val to = minOf(from + sourceWeight(src), list.size)
                    for (row in from until to) {
                        advanced = true
                        val item = list[row]
                        if (item.catalogPath == null) item.catalogPath = src.path
                        val k = songKey(item)
                        val cur = best[k]
                        if (cur == null) {
                            best[k] = item
                        } else if (directScore(item) > directScore(cur)) {
                            best[k] = item
                            addFallback(item, cur)
                        } else {
                            addFallback(cur, item)
                        }
                    }
                    cursors[src] = to
                }
                if (!advanced) break
            }
            best.values.take(limit).toList()
        }.toMutableList()
    }

    fun songsByLanguage(language: String?, offset: Int, limit: Int): MutableList<Song> =
        pagedSongs("songsByLanguage|$language", offset, limit) { src, off, lim -> src.on(
            { it.songsByLanguage(language, off, lim) },
            { it.songsByLanguage(language, off, lim) },
        ) }

    fun countByLanguage(language: String?): Int =
        sumCount("songsByLanguage|$language") { src -> src.on(
            { it.countByLanguage(language) },
            { it.countByLanguage(language) },
        ) }

    fun songsByWordCount(wordCount: Int, offset: Int, limit: Int): MutableList<Song> =
        pagedSongs("songsByWordCount|$wordCount", offset, limit) { src, off, lim -> src.on(
            { it.songsByWordCount(wordCount, off, lim) },
            { it.songsByWordCount(wordCount, off, lim) },
        ) }

    fun countByWordCount(wordCount: Int): Int =
        sumCount("songsByWordCount|$wordCount") { src -> src.on(
            { it.countByWordCount(wordCount) },
            { it.countByWordCount(wordCount) },
        ) }

    fun languages(): MutableList<String> = withRead {
        cached(CacheKey(cacheEpoch, "languages", emptyList())) {
            val seen = HashSet<String>()
            for (src in sources) {
                for (l in runCatching { src.on({ it.languages() }, { it.languages() }) }.getOrDefault(mutableListOf())) {
                    seen.add(l.lowercase(Locale.ROOT))
                }
            }
            seen.toList()
        }.toMutableList()
    }

    fun singers(area: String?, type: String?, offset: Int, limit: Int): MutableList<Array<String?>> =
        pagedRows("singers|$area|$type", offset, limit, ::singerRowKey) { src, off, lim -> src.on(
            { it.singers(area, type, off, lim) },
            { it.singers(area, type, off, lim) },
        ) }

    fun singerCount(area: String? = null, type: String? = null): Int =
        sumCount("singers|$area|$type") { src -> src.on(
            { it.singerCount(area, type) },
            { it.singerCount(area, type) },
        ) }

    /**
     * 点击歌星取歌：官方 Muse 库 singers.id 为 UUID（旧版可能是数字），
     * 本地多聚库歌手行第 0 列直接是歌手名。绝不能只按「是否数字」区分，
     * 否则官方库 UUID 会被当成歌手名去做 name LIKE，导致歌星下永远无歌曲。
     *
     * 策略：官方库优先按 id 精确取歌，取不到再回退按名取歌（兼容歌手名传入）；
     * 本地库按歌手名跨库检索（UUID 不可能作为歌手名命中，天然无副作用）。
     */
    fun songsBySinger(singerId: String, offset: Int, limit: Int): MutableList<Song> =
        pagedSongs("songsBySinger|$singerId", offset, limit) { src, off, lim -> src.on(
            { official -> officialSingerSongs(official, singerId, null, off, lim) },
            { it.songsBySingerName(singerId, off, lim) },
        ) }

    fun countSongsBySinger(singerId: String): Int =
        sumCount("songsBySinger|$singerId") { src -> src.on(
            { official -> countOfficialSingerSongs(official, singerId, null) },
            { it.countSongsBySingerName(singerId) },
        ) }

    fun searchSongsBySinger(singerId: String, keyword: String?, offset: Int, limit: Int): MutableList<Song> =
        pagedSongs("searchSongsBySinger|$singerId|$keyword", offset, limit) { src, off, lim -> src.on(
            { official -> officialSingerSongs(official, singerId, keyword, off, lim) },
            { it.searchSongsBySinger(singerId, keyword, off, lim) },
        ) }

    fun countSearchSongsBySinger(singerId: String, keyword: String?): Int =
        sumCount("searchSongsBySinger|$singerId|$keyword") { src -> src.on(
            { official -> countOfficialSingerSongs(official, singerId, keyword) },
            { it.countSearchSongsBySinger(singerId, keyword) },
        ) }

    fun songsBySingerName(singerName: String, offset: Int, limit: Int): MutableList<Song> =
        pagedSongs("songsBySingerName|$singerName", offset, limit) { src, off, lim -> src.on(
            { it.songsBySingerName(singerName, off, lim) },
            { it.songsBySingerName(singerName, off, lim) },
        ) }

    fun countSongsBySingerName(singerName: String): Int =
        sumCount("songsBySingerName|$singerName") { src -> src.on(
            { it.countSongsBySingerName(singerName) },
            { it.countSongsBySingerName(singerName) },
        ) }

    fun playlists(offset: Int, limit: Int): MutableList<Array<String?>> =
        pagedRows("playlists", offset, limit, ::rowKey) { src, off, lim -> src.on(
            { it.playlists(off, lim) }, { it.playlists(off, lim) },
        ) }

    /**
     * 本地曲库在「官方榜单/歌单 ID」下应贡献的歌曲。
     * 本地虚拟 ID（duoju_*）直接用本库数据；官方 ID 则反查官方歌单名，
     * 按主题（新歌榜/热歌榜/戏曲/广场舞/语种…）取本地同主题歌曲注入，
     * 与官方结果在 [pagedSongs] 中按本地 2 : 官方 1 加权交错，解决「排行榜与首页各入口无本地内容」。
     */
    private fun localPlaylistSongs(
        local: LocalCatalogDb,
        playlistId: String,
        keyword: String?,
        offset: Int,
        limit: Int,
    ): MutableList<Song> {
        val q = keyword?.trim().orEmpty()
        if (playlistId.isEmpty() || playlistId.startsWith("duoju_")) {
            return if (q.isEmpty()) local.songsInPlaylist(playlistId, offset, limit)
            else local.searchSongsInPlaylist(playlistId, keyword, offset, limit)
        }
        val theme = runCatching { official?.playlistNameById(playlistId) }.getOrNull().orEmpty()
        if (theme.isEmpty()) return mutableListOf()
        return if (q.isEmpty()) local.themeSongs(theme, offset, limit)
        else local.searchThemeSongs(theme, keyword, offset, limit)
    }

    /** 本地曲库在某个榜单/歌单（含官方主题注入）下贡献的命中数，走 COUNT 不拉全量列表。 */
    private fun localPlaylistSongCount(local: LocalCatalogDb, playlistId: String, keyword: String?): Int {
        val q = keyword?.trim().orEmpty()
        if (playlistId.isEmpty() || playlistId.startsWith("duoju_")) {
            return if (q.isEmpty()) local.playlistSongCount(playlistId)
            else local.countSearchSongsInPlaylist(playlistId, keyword)
        }
        val theme = runCatching { official?.playlistNameById(playlistId) }.getOrNull().orEmpty()
        if (theme.isEmpty()) return 0
        return if (q.isEmpty()) local.countThemeSongs(theme) else local.countSearchThemeSongs(theme, keyword)
    }

    /** 按本地 2 : 官方 1 加权交错合并字符串字典（去重、保序）。 */
    private fun interleaveStringLists(lists: List<List<String>>, weights: List<Int>): List<String> {
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        val cursors = IntArray(lists.size)
        while (true) {
            var advanced = false
            for (i in lists.indices) {
                val list = lists[i]
                val from = cursors[i]
                val to = minOf(from + (weights.getOrNull(i) ?: 1), list.size)
                for (j in from until to) {
                    advanced = true
                    val v = list[j].trim()
                    if (v.isNotEmpty() && seen.add(v.lowercase(Locale.ROOT))) out.add(v)
                }
                cursors[i] = to
            }
            if (!advanced) break
        }
        return out
    }

    /** 轻量歌手分组字典：本地 2 : 官方 1 加权交错真实地区/性别字典，不触发 COUNT。 */
    fun singerGroups(): List<String> = withRead {
        interleaveStringLists(
            sources.map { src ->
                runCatching { src.on({ it.singerGroups() }, { it.singerGroups() }) }.getOrDefault(emptyList())
            },
            sources.map(::sourceWeight),
        )
    }

    /**
     * 首页「字段名」聚合字典：把所有启用曲库的真实字典表按本地 2 : 官方 1 加权交错合并，
     * 使首页推荐卡、歌手分组、榜单、标签组、语种、剧种名称随曲库字段而变，且以多聚本地为主力。
     * 纯本地模式只用本地多聚库字段；官方+本地并用时本地占约 2/3，官方仅作兜底补充。
     * 每个引擎只读取一次 [CatalogFields]，避免本地库重复跑大量 COUNT 查询。
     */
    fun fields(): CatalogFields = withRead {
        cached(CacheKey(cacheEpoch, "dict", listOf("fields"))) {
            val perSource = sources.map { src ->
                runCatching { src.on({ it.fields() }, { it.fields() }) }.getOrDefault(CatalogFields())
            }
            val weights = sources.map(::sourceWeight)
            val singerGroups = interleaveStringLists(perSource.map { it.singerGroups }, weights)
            val rankNames = interleaveStringLists(perSource.map { it.rankNames }, weights)
            val tagGroups = interleaveStringLists(perSource.map { it.tagGroups }, weights)
            val languages = interleaveStringLists(perSource.map { it.languages }, weights)
            val operaGenres = interleaveStringLists(perSource.map { it.operaGenres }, weights)
            // 首页推荐卡：多聚本地 3 张保底（主力），官方推荐卡单独一行入口（localCards 字段复用为「官方推荐行」）。
            // 本地卡不足 3 张时用官方卡补足；纯本地模式则首页仍直接用本地卡。
            val localCards = ArrayList<CatalogHomeCard>()
            val officialCards = ArrayList<CatalogHomeCard>()
            val seenTitles = HashSet<String>()
            sources.forEachIndexed { idx, src ->
                val list = perSource.getOrNull(idx)?.homeCards.orEmpty()
                val target = if (src.kind == "local") localCards else officialCards
                for (card in list) {
                    if (card.title.isNotEmpty() && seenTitles.add(card.title.lowercase(Locale.ROOT))) {
                        target.add(card)
                    }
                }
            }
            val cards = ArrayList<CatalogHomeCard>()
            if (localCards.isNotEmpty()) {
                cards.addAll(localCards.take(3))
                if (cards.size < 3) {
                    for (card in officialCards) {
                        if (cards.size >= 3) break
                        if (cards.none { it.title.equals(card.title, ignoreCase = true) }) cards.add(card)
                    }
                }
            } else {
                cards.addAll(officialCards.take(3))
            }
            val officialRow = if (localCards.isNotEmpty()) officialCards else emptyList()
            listOf(CatalogFields(singerGroups, rankNames, tagGroups, languages, operaGenres, cards, officialRow))
        }.first()
    }

    fun rankPlaylists(): MutableList<Array<String?>> = withRead {
        mergedRows("rankPlaylists") { src -> src.on({ it.rankPlaylists() }, { it.rankPlaylists() }) }.toMutableList()
    }

    /** 官方歌单/榜单 ID → 名称（供 MuseDatabase 委托；仅查官方引擎，不递归）。 */
    fun playlistNameById(playlistId: String): String? = withRead {
        runCatching { official?.playlistNameById(playlistId) }.getOrNull()
    }

    fun rankSongs(playlistId: String, offset: Int, limit: Int): MutableList<Song> =
        pagedSongs("rankSongs|$playlistId", offset, limit) { src, off, lim -> src.on(
            { it.rankSongs(playlistId, off, lim) },
            { localPlaylistSongs(it, playlistId, null, off, lim) },
        ) }

    fun rankSongCount(playlistId: String): Int =
        sumCount("rankSongs|$playlistId") { src -> src.on(
            { it.rankSongCount(playlistId) },
            { localPlaylistSongCount(it, playlistId, null) },
        ) }

    fun playlistSongCount(playlistId: String): Int =
        sumCount("songsInPlaylist|$playlistId") { src -> src.on(
            { it.playlistSongCount(playlistId) },
            { localPlaylistSongCount(it, playlistId, null) },
        ) }

    fun categoryPlaylists(keyword: String?, offset: Int, limit: Int): MutableList<Array<String?>> =
        pagedRows("categoryPlaylists|$keyword", offset, limit, ::rowKey) { src, off, lim -> src.on(
            { it.categoryPlaylists(keyword, off, lim) },
            { it.categoryPlaylists(keyword, off, lim) },
        ) }

    fun categoryPlaylistCount(keyword: String?): Int =
        sumCount("categoryPlaylists|$keyword") { src -> src.on(
            { it.categoryPlaylistCount(keyword) },
            { it.categoryPlaylistCount(keyword) },
        ) }

    fun tagGroupPlaylists(groupName: String?, offset: Int, limit: Int): MutableList<Array<String?>> =
        pagedRows("tagGroupPlaylists|$groupName", offset, limit, ::rowKey) { src, off, lim -> src.on(
            { it.tagGroupPlaylists(groupName, off, lim) },
            { it.tagGroupPlaylists(groupName, off, lim) },
        ) }

    fun tagGroupPlaylistCount(groupName: String?): Int =
        sumCount("tagGroupPlaylists|$groupName") { src -> src.on(
            { it.tagGroupPlaylistCount(groupName) },
            { it.tagGroupPlaylistCount(groupName) },
        ) }

    fun songsInPlaylist(playlistId: String, offset: Int, limit: Int): MutableList<Song> =
        pagedSongs("songsInPlaylist|$playlistId", offset, limit) { src, off, lim -> src.on(
            { it.songsInPlaylist(playlistId, off, lim) },
            { localPlaylistSongs(it, playlistId, null, off, lim) },
        ) }

    fun searchSongsInPlaylist(playlistId: String, keyword: String?, offset: Int, limit: Int): MutableList<Song> =
        pagedSongs("searchSongsInPlaylist|$playlistId|$keyword", offset, limit) { src, off, lim -> src.on(
            { it.searchSongsInPlaylist(playlistId, keyword, off, lim) },
            { localPlaylistSongs(it, playlistId, keyword, off, lim) },
        ) }

    fun countSearchSongsInPlaylist(playlistId: String, keyword: String?): Int =
        sumCount("searchSongsInPlaylist|$playlistId|$keyword") { src -> src.on(
            { it.countSearchSongsInPlaylist(playlistId, keyword) },
            { localPlaylistSongCount(it, playlistId, keyword) },
        ) }

    /** 按「编号 + 来源库路径哈希」定位歌曲（客户端跨库唯一 id 的还原入口）。 */
    fun songByCatalogHash(songId: String, catalogHash: String): Song? = withRead {
        for (src in sources) {
            if (Integer.toHexString(src.path.hashCode()) != catalogHash) continue
            val found = runCatching {
                src.on({ it.songById(songId) }, { it.songById(songId) })
            }.getOrNull() ?: continue
            found.catalogPath = src.path
            return@withRead found
        }
        null
    }

    fun songById(songId: String?): Song? {
        if (songId.isNullOrEmpty()) return null
        return withRead {
            for (src in sources) {
                val s = runCatching { src.on({ it.songById(songId) }, { it.songById(songId) }) }.getOrNull()
                if (s != null) return@withRead s.apply { catalogPath = src.path }
            }
            null
        }
    }

    fun songsByFilenames(filenames: Collection<String>): MutableList<Song> {
        val key = "songsByFilenames|" + filenames.sorted().joinToString("\u0001")
        return withRead { takePage(mergedSongs(key) { src -> src.on(
            { it.songsByFilenames(filenames) }, { it.songsByFilenames(filenames) },
        ) }, 0, filenames.size.coerceAtLeast(1)) }
    }

    fun localPathSongs(): MutableList<Song> = withRead {
        mergedSongs("localPathSongs") { src -> src.on(
            { it.localPathSongs() }, { it.localPathSongs() },
        ) }.toMutableList()
    }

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
        // 同版本已下载落盘：直接启用，不再重复下载几百 MB。
        if (dest.isFile && LocalCatalogDb.validateDb(dest) > 0) {
            runCatching { part.delete(); mark.delete() }
            val summary = addCatalog(dest.absolutePath, "download", replaceSameSource = true)
            return "v$ver · $summary（未重复下载）"
        }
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
        // 内容与托管目录里已有库完全相同（同库不同版本名）：直接复用已有文件，不落第二份。
        LocalCatalogDb.findSameContent(dir, part)?.let { same ->
            part.delete(); mark.delete()
            val summary = addCatalog(same.absolutePath, "download", replaceSameSource = true)
            Log.i(TAG, "downloadDuojuDb dedup: v$ver -> ${same.name}")
            return "v$ver · $summary（未重复下载）"
        }
        // 下载的新版本作为独立曲库落盘，并停用同来源旧版（保留文件，可随时重新启用）。
        val finalDest = if (dest.isFile && LocalCatalogDb.validateDb(dest) == count) {
            part.delete(); mark.delete(); dest
        } else {
            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) throw IOException("曲库落盘失败")
            mark.delete()
            dest
        }
        addCatalog(finalDest.absolutePath, "download", replaceSameSource = true)
        Log.i(TAG, "downloadDuojuDb ready: v$ver $count songs -> ${finalDest.name}")
        return "v$ver · $count 首"
    }

    fun cancelDownload() {
        downloadCanceled.set(true)
    }
}
