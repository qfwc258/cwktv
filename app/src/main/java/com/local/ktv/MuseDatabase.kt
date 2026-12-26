package com.local.ktv

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.util.Log
import java.io.File
import java.util.Locale

class MuseDatabase @JvmOverloads constructor(private val initialSourceFile: File? = null) {
    private var sourceFile: File? = initialSourceFile
    private var database: SQLiteDatabase? = null
    private var available = false
    private var cdnPath = DEFAULT_CDN_PATH
    /** 多曲库聚合中心：官方 Muse 与多个本地 .db 可同时启用、合并检索。 */
    private var compat: CatalogRegistry? = null
    /** singers 表实际列缓存：避免歌星搜索引用不存在的拼音列被 SQLite 异常吞掉而返回空。 */
    @Volatile private var singerColumnsCache: Set<String>? = null
    /** songs 表是否含 name_trim 前缀索引列（官方 Muse 库必有，裁剪库可能缺失）。 */
    @Volatile private var nameTrimAvailable: Boolean? = null

    fun open(): Boolean {
        if (database != null || compat != null) return isAvailable()
        // 多曲库模式：由 CatalogRegistry 统一打开全部已启用曲库（官方 + 多个本地库）。
        // 其内部官方实例以 initialSourceFile != null 构造，不会递归回到此分支。
        if (initialSourceFile == null && runCatching { CatalogRegistry.activateAll() }.getOrDefault(false)) {
            compat = CatalogRegistry
            available = true
            sourceFile = CatalogRegistry.primaryFile()
            return true
        }
        val file = (sourceFile?.takeIf { it.exists() } ?: findDatabaseFile()) ?: return false
        sourceFile = file
        available = runCatching {
            database = SQLiteDatabase.openDatabase(
                file.absolutePath,
                null,
                SQLiteDatabase.OPEN_READONLY or SQLiteDatabase.NO_LOCALIZED_COLLATORS,
            )
            database?.isOpen == true
        }.onFailure { Log.e(TAG, "打开曲库数据库失败: ${file.absolutePath}", it) }.getOrDefault(false)
        if (available) {
            singerColumnsCache = null
            nameTrimAvailable = null
            cdnPath = readCdnPath()
        }
        return available
    }

    fun close() {
        runCatching { database?.close() }
        database = null
        compat = null
        available = false
        cdnPath = DEFAULT_CDN_PATH
        singerColumnsCache = null
        nameTrimAvailable = null
    }

    fun isAvailable(): Boolean = available && (compat != null || database?.isOpen == true)

    fun dbFile(): File? = sourceFile

    fun songCount(): Int {
        compat?.let { return it.songCount() }
        return count("SELECT COUNT(*) FROM songs WHERE deleted_at IS NULL")
    }

    fun singerCount(): Int {
        compat?.let { return it.singerCount() }
        return count("SELECT COUNT(*) FROM singers WHERE deleted_at IS NULL AND name != ''")
    }

    fun getCloudUrl(musicno: String): String? {
        compat?.let { return it.getCloudUrl(musicno) }
        // 官方曲库无 cloud_url 冗余列；歌曲下载地址由 JS 桥(w.w345.my)实时解析。
        return null
    }

    fun searchSongs(keyword: String?, offset: Int, limit: Int, language: String? = null): MutableList<Song> {
        compat?.let { return it.searchSongs(keyword, offset, limit, language) }
        val query = keyword?.trim().orEmpty()
        if (query.isEmpty()) return mutableListOf()
        val args = mutableListOf<String>()
        val condition = songKeywordCondition(query, args)
        val languageCondition = if (!language.isNullOrEmpty() && language != "全部") {
            args += language
            " AND s.lang=?"
        } else {
            ""
        }
        args += limit.toString()
        args += offset.toString()
        return songs(
            "$SONG_SELECT WHERE s.deleted_at IS NULL " +
                "AND $condition$languageCondition " +
                "$RECOMMEND_ORDER, s.name ASC LIMIT ? OFFSET ?",
            args.toTypedArray(),
        )
    }

    fun searchSongCount(keyword: String?, language: String? = null): Int {
        compat?.let { return it.searchSongCount(keyword, language) }
        val query = keyword?.trim().orEmpty()
        if (query.isEmpty()) return 0
        val args = mutableListOf<String>()
        val condition = songKeywordCondition(query, args, tableAlias = "")
        val languageCondition = if (!language.isNullOrEmpty() && language != "全部") {
            args += language
            " AND lang=?"
        } else {
            ""
        }
        // 命中数达上限即提前终止扫描,避免为分页显示对整个歌曲表做完整 COUNT。
        args += SEARCH_COUNT_CAP.toString()
        return count(
            "SELECT COUNT(*) FROM (SELECT 1 FROM songs WHERE deleted_at IS NULL " +
                "AND $condition$languageCondition LIMIT ?)",
            args.toTypedArray(),
        )
    }

    /** 实时搜索首屏快速路径，多曲库模式下委托聚合中心，避免 2000 行全表合并。 */
    fun searchSongsAnyQuick(keyword: String?, limit: Int = 30): MutableList<Song> {
        compat?.let { return it.searchSongsAnyQuick(keyword, limit) }
        val q = keyword?.trim().orEmpty()
        return if (q.isEmpty()) hotSongs(0, limit) else searchSongsAny(q, 0, limit)
    }

    fun hotSongsQuick(limit: Int = 30): MutableList<Song> {
        compat?.let { return it.hotSongsQuick(limit) }
        return hotSongs(0, limit)
    }

    fun searchSingersQuick(keyword: String?, limit: Int = 3): MutableList<Array<String?>> {
        compat?.let { return it.searchSingersQuick(keyword, limit) }
        return searchSingers(keyword, "", "", 0, limit)
    }

    /**
     * 综合检索：同时匹配歌名与歌手（含歌手拼音列），供电视端「搜索点歌」弹窗、
     * 电视端主搜索页与手机端默认「歌曲」模式使用。
     *
     * 此前这些入口只按歌名检索，输入「林俊杰」等歌手名时完全搜不到该歌手的歌，
     * 用户直观感受就是「无法搜索歌手」。这里用非相关 IN 子查询反查 song_singer_relations
     * + singers，兼顾歌名与歌手/拼音，且避免逐行 EXISTS 带来的全表扫描卡顿。
     */
    fun searchSongsAny(keyword: String?, offset: Int, limit: Int, language: String? = null): MutableList<Song> {
        compat?.let { return it.searchSongsAny(keyword, offset, limit, language) }
        val query = keyword?.trim().orEmpty()
        if (query.isEmpty()) return hotSongs(offset, limit)
        // 中文首屏检索：先走「歌名前缀范围 + 歌手 IN」索引路径（实测 0.0002~0.04s，
        // 比 LIKE '%..%' 全表扫描 0.16~0.74s 快 5~10 倍）；一页未填满才回退包含匹配，
        // 既保证逐字输入毫秒级响应，又不遗漏歌名中间命中的歌曲。
        if (offset == 0 && limit <= 60 && !query.all { it.code < 128 } && hasNameTrim()) {
            val fast = searchSongsAnyInternal(query, 0, limit, language, prefixOnly = true)
            if (fast.size >= limit) return fast
        }
        return searchSongsAnyInternal(query, offset, limit, language, prefixOnly = false)
    }

    private fun searchSongsAnyInternal(
        query: String,
        offset: Int,
        limit: Int,
        language: String?,
        prefixOnly: Boolean,
    ): MutableList<Song> {
        val nameArgs = mutableListOf<String>()
        val nameCond = songKeywordCondition(query, nameArgs, prefixOnly = prefixOnly)
        val singerArgs = mutableListOf<String>()
        val singerCond = singerKeywordCondition(query, "sg.", singerArgs)
        // 用非相关 IN 子查询替代逐行 EXISTS：先一次性求出命中的歌手 id，再反查关联歌曲，
        // 实测 71 万首官方库上从 3.5s 降到 0.03~0.3s，结果完全一致。
        val singerMatch = singerSubquery(singerCond)
        val languageCondition = if (!language.isNullOrEmpty() && language != "全部") {
            " AND s.lang=?"
        } else {
            ""
        }
        // 占位符顺序须与 SQL 严格一致：歌名条件 → 歌手条件 → 语种 → LIMIT → OFFSET。
        val args = ArrayList<String>()
        args += nameArgs
        args += singerArgs
        if (languageCondition.isNotEmpty()) args += language.orEmpty()
        args += limit.toString()
        args += offset.toString()
        return songs(
            "$SONG_SELECT WHERE s.deleted_at IS NULL " +
                "AND ($nameCond OR $singerMatch)$languageCondition " +
                "$RECOMMEND_ORDER, s.name ASC LIMIT ? OFFSET ?",
            args.toTypedArray(),
        )
    }

    fun searchSongAnyCount(keyword: String?, language: String? = null): Int {
        compat?.let { return it.searchSongAnyCount(keyword, language) }
        val query = keyword?.trim().orEmpty()
        if (query.isEmpty()) return songCount()
        // 与首屏快速路径同源：中文先用索引前缀+歌手计数，无命中再回退包含匹配。
        if (!query.all { it.code < 128 } && hasNameTrim()) {
            val fast = searchSongAnyCountInternal(query, language, prefixOnly = true)
            if (fast > 0) return fast
        }
        return searchSongAnyCountInternal(query, language, prefixOnly = false)
    }

    private fun searchSongAnyCountInternal(
        query: String,
        language: String?,
        prefixOnly: Boolean,
    ): Int {
        val nameArgs = mutableListOf<String>()
        val nameCond = songKeywordCondition(query, nameArgs, tableAlias = "", prefixOnly = prefixOnly)
        val singerArgs = mutableListOf<String>()
        val singerCond = singerKeywordCondition(query, "sg.", singerArgs)
        val singerMatch = singerSubquery(singerCond)
        val languageCondition = if (!language.isNullOrEmpty() && language != "全部") {
            " AND lang=?"
        } else {
            ""
        }
        // 占位符顺序须与 SQL 严格一致：歌名条件 → 歌手条件 → 语种 → LIMIT。
        val ordered = ArrayList<String>()
        ordered += nameArgs
        ordered += singerArgs
        if (languageCondition.isNotEmpty()) ordered += language.orEmpty()
        ordered += SEARCH_COUNT_CAP.toString()
        return count(
            "SELECT COUNT(*) FROM (SELECT 1 FROM songs s WHERE s.deleted_at IS NULL " +
                "AND ($nameCond OR $singerMatch)$languageCondition LIMIT ?)",
            ordered.toTypedArray(),
        )
    }

    fun searchSongsBySingerKeyword(keyword: String?, offset: Int, limit: Int): MutableList<Song> {
        compat?.let { return it.searchSongsBySingerKeyword(keyword, offset, limit) }
        val query = keyword?.trim().orEmpty()
        if (query.isEmpty()) return mutableListOf()
        val singerArgs = mutableListOf<String>()
        val singerCondition = singerKeywordCondition(query, "sg.", singerArgs)
        return songs(
            "$SONG_SELECT WHERE s.deleted_at IS NULL AND ${singerSubquery(singerCondition)} " +
                "$RECOMMEND_ORDER LIMIT ? OFFSET ?",
            (singerArgs + limit.toString() + offset.toString()).toTypedArray(),
        )
    }

    fun searchSongsBySingerKeywordCount(keyword: String?): Int {
        compat?.let { return it.searchSongsBySingerKeywordCount(keyword) }
        val query = keyword?.trim().orEmpty()
        if (query.isEmpty()) return 0
        val singerArgs = mutableListOf<String>()
        val singerCondition = singerKeywordCondition(query, "sg.", singerArgs)
        return count(
            "SELECT COUNT(*) FROM songs s WHERE s.deleted_at IS NULL AND ${singerSubquery(singerCondition)}",
            singerArgs.toTypedArray(),
        )
    }

    /** 命中歌手对应的歌曲编号集合（非相关子查询，供 IN 复用，占位符即 [singerCondition] 的参数）。 */
    private fun singerSubquery(singerCondition: String): String =
        "s.id IN (SELECT ssr.song_id FROM song_singer_relations ssr " +
            "WHERE ssr.singer_id IN (" +
            "SELECT sg.id FROM singers sg WHERE sg.deleted_at IS NULL AND $singerCondition))"

    fun searchSingers(
        keyword: String?,
        area: String?,
        type: String?,
        offset: Int,
        limit: Int,
    ): MutableList<Array<String?>> {
        compat?.let { return it.searchSingers(keyword, area, type, offset, limit) }
        val query = keyword?.trim().orEmpty()
        if (query.isEmpty()) return singers(area, type, offset, limit)
        val args = mutableListOf<String>()
        val condition = singerKeywordCondition(query, "", args)
        val filters = StringBuilder()
        if (!area.isNullOrEmpty()) {
            filters.append(" AND area=?")
            args += area
        }
        if (!type.isNullOrEmpty()) {
            filters.append(" AND type=?")
            args += type
        }
        args += limit.toString()
        args += offset.toString()
        return rows(
            "SELECT id, name, type, area, hot_score, image FROM singers " +
                "WHERE deleted_at IS NULL AND name != '' AND name != '#0000FF' AND $condition$filters " +
                "ORDER BY local_hot_score DESC, hot_score DESC, name ASC LIMIT ? OFFSET ?",
            args.toTypedArray(),
        ) { cursor ->
            arrayOf(
                cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3),
                cursor.getInt(4).toString(), resolveSingerImageUrl(cursor.getString(5)),
            )
        }
    }

    fun searchSingerCount(keyword: String?, area: String?, type: String?): Int {
        compat?.let { return it.searchSingerCount(keyword, area, type) }
        val query = keyword?.trim().orEmpty()
        if (query.isEmpty()) return singerCount(area, type)
        val args = mutableListOf<String>()
        val condition = singerKeywordCondition(query, "", args)
        val filters = StringBuilder()
        if (!area.isNullOrEmpty()) {
            filters.append(" AND area=?")
            args += area
        }
        if (!type.isNullOrEmpty()) {
            filters.append(" AND type=?")
            args += type
        }
        return count(
            "SELECT COUNT(*) FROM singers WHERE deleted_at IS NULL AND name != '' AND name != '#0000FF' " +
                "AND $condition$filters",
            args.toTypedArray(),
        )
    }

    fun hotSongs(offset: Int, limit: Int): MutableList<Song> {
        compat?.let { return it.hotSongs(offset, limit) }
        return songs(
            "$SONG_SELECT WHERE s.deleted_at IS NULL $RECOMMEND_ORDER LIMIT ? OFFSET ?",
            pageArgs(limit, offset),
        )
    }

    fun hdSongs(offset: Int, limit: Int): MutableList<Song> {
        compat?.let { return it.hdSongs(offset, limit) }
        return songs(
            "$SONG_SELECT WHERE s.deleted_at IS NULL AND s.name LIKE '%(HD)%' " +
                "$RECOMMEND_ORDER LIMIT ? OFFSET ?",
            pageArgs(limit, offset),
        )
    }

    fun quickSongs(limit: Int): MutableList<Song> {
        compat?.let { return it.quickSongs(limit) }
        return songs(
            "$SONG_SELECT WHERE s.deleted_at IS NULL LIMIT ?",
            arrayOf(limit.toString()),
        )
    }

    fun songsByLanguage(language: String?, offset: Int, limit: Int): MutableList<Song> {
        compat?.let { return it.songsByLanguage(language, offset, limit) }
        if (language.isNullOrEmpty() || language == "全部") return hotSongs(offset, limit)
        return songs(
            "$SONG_SELECT WHERE s.deleted_at IS NULL AND s.lang=? $RECOMMEND_ORDER LIMIT ? OFFSET ?",
            arrayOf(language, limit.toString(), offset.toString()),
        )
    }

    fun countByLanguage(language: String?): Int = if (language.isNullOrEmpty() || language == "全部") {
        compat?.let { return it.countByLanguage(language) }
        songCount()
    } else {
        count(
            "SELECT COUNT(*) FROM songs WHERE deleted_at IS NULL AND lang=?",
            arrayOf(language),
        )
    }

    fun songsByWordCount(wordCount: Int, offset: Int, limit: Int): MutableList<Song> {
        compat?.let { return it.songsByWordCount(wordCount, offset, limit) }
        if (wordCount <= 0) return hotSongs(offset, limit)
        val condition = if (wordCount >= 6) "s.name_len >= 6" else "s.name_len = $wordCount"
        return songs(
            "$SONG_SELECT WHERE s.deleted_at IS NULL AND $condition $RECOMMEND_ORDER LIMIT ? OFFSET ?",
            pageArgs(limit, offset),
        )
    }

    fun countByWordCount(wordCount: Int): Int {
        compat?.let { return it.countByWordCount(wordCount) }
        if (wordCount <= 0) return songCount()
        val condition = if (wordCount >= 6) "name_len >= 6" else "name_len = $wordCount"
        return count("SELECT COUNT(*) FROM songs WHERE deleted_at IS NULL AND $condition")
    }

    fun languages(): MutableList<String> {
        compat?.let { return it.languages() }
        return stringRows(
            "SELECT name FROM song_langs WHERE deleted_at IS NULL ORDER BY sort_no ASC",
        )
    }

    fun singers(area: String?, type: String?, offset: Int, limit: Int): MutableList<Array<String?>> {
        compat?.let { return it.singers(area, type, offset, limit) }
        val args = mutableListOf<String>()
        val sql = StringBuilder(
            "SELECT id, name, type, area, hot_score, image FROM singers " +
                "WHERE deleted_at IS NULL AND name != '' AND name != '#0000FF' ",
        )
        appendSingerFilters(sql, args, area, type)
        sql.append("ORDER BY local_hot_score DESC, hot_score DESC, name ASC LIMIT ? OFFSET ?")
        args += limit.toString()
        args += offset.toString()
        return rows(sql.toString(), args.toTypedArray()) { cursor ->
            arrayOf(
                cursor.getString(0), cursor.getString(1), cursor.getString(2), cursor.getString(3),
                cursor.getInt(4).toString(), resolveSingerImageUrl(cursor.getString(5)),
            )
        }
    }

    fun singerCount(area: String?, type: String?): Int {
        compat?.let { return it.singerCount(area, type) }
        val args = mutableListOf<String>()
        val sql = StringBuilder(
            "SELECT COUNT(*) FROM singers WHERE deleted_at IS NULL AND name != '' AND name != '#0000FF' ",
        )
        appendSingerFilters(sql, args, area, type)
        return count(sql.toString(), args.toTypedArray())
    }

    fun songsBySinger(singerId: String, offset: Int, limit: Int): MutableList<Song> {
        compat?.let { return it.songsBySinger(singerId, offset, limit) }
        return songs(
            "$SONG_SELECT INNER JOIN song_singer_relations ssr ON s.id=ssr.song_id " +
                "WHERE ssr.singer_id=? AND s.deleted_at IS NULL " +
                "$RECOMMEND_ORDER LIMIT ? OFFSET ?",
            arrayOf(singerId, limit.toString(), offset.toString()),
        )
    }

    fun countSongsBySinger(singerId: String): Int {
        compat?.let { return it.countSongsBySinger(singerId) }
        return count(
            "SELECT COUNT(*) FROM song_singer_relations ssr INNER JOIN songs s ON s.id=ssr.song_id " +
                "WHERE ssr.singer_id=? AND s.deleted_at IS NULL",
            arrayOf(singerId),
        )
    }

    fun searchSongsBySinger(
        singerId: String,
        keyword: String?,
        offset: Int,
        limit: Int,
    ): MutableList<Song> {
        compat?.let { return it.searchSongsBySinger(singerId, keyword, offset, limit) }
        val query = keyword?.trim().orEmpty()
        if (query.isEmpty()) return songsBySinger(singerId, offset, limit)
        val args = mutableListOf(singerId)
        val condition = songKeywordCondition(query, args)
        args += limit.toString()
        args += offset.toString()
        return songs(
            "$SONG_SELECT INNER JOIN song_singer_relations ssr ON s.id=ssr.song_id " +
                "WHERE ssr.singer_id=? AND s.deleted_at IS NULL AND $condition " +
                "$RECOMMEND_ORDER LIMIT ? OFFSET ?",
            args.toTypedArray(),
        )
    }

    fun countSearchSongsBySinger(singerId: String, keyword: String?): Int {
        compat?.let { return it.countSearchSongsBySinger(singerId, keyword) }
        val query = keyword?.trim().orEmpty()
        if (query.isEmpty()) return countSongsBySinger(singerId)
        val args = mutableListOf(singerId)
        val condition = songKeywordCondition(query, args)
        return count(
            "SELECT COUNT(*) FROM songs s INNER JOIN song_singer_relations ssr ON s.id=ssr.song_id " +
                "WHERE ssr.singer_id=? AND s.deleted_at IS NULL AND $condition",
            args.toTypedArray(),
        )
    }

    fun songsBySingerName(singerName: String, offset: Int, limit: Int): MutableList<Song> {
        compat?.let { return it.songsBySingerName(singerName, offset, limit) }
        val pattern = "%$singerName%"
        return songs(
            "$SONG_SELECT WHERE s.deleted_at IS NULL " +
                "AND s.id IN (SELECT ssr.song_id FROM song_singer_relations ssr " +
                "INNER JOIN singers sg ON ssr.singer_id=sg.id WHERE sg.name LIKE ?) " +
                "$RECOMMEND_ORDER LIMIT ? OFFSET ?",
            arrayOf(pattern, limit.toString(), offset.toString()),
        )
    }

    fun countSongsBySingerName(singerName: String): Int {
        compat?.let { return it.countSongsBySingerName(singerName) }
        val pattern = "%$singerName%"
        return count(
            "SELECT COUNT(*) FROM songs s WHERE s.deleted_at IS NULL " +
                "AND s.id IN (SELECT ssr.song_id FROM song_singer_relations ssr " +
                "INNER JOIN singers sg ON ssr.singer_id=sg.id WHERE sg.name LIKE ?)",
            arrayOf(pattern),
        )
    }

    /** 按歌手名 + 歌名关键词检索（本地库歌手名传入官方库时的兜底路径）。 */
    fun searchSongsBySingerName(
        singerName: String,
        keyword: String?,
        offset: Int,
        limit: Int,
    ): MutableList<Song> {
        val args = mutableListOf<String>()
        val nameCond = songKeywordCondition(keyword.orEmpty(), args, "s.")
        args += "%$singerName%"
        args += limit.toString()
        args += offset.toString()
        return songs(
            "$SONG_SELECT WHERE s.deleted_at IS NULL AND $nameCond " +
                "AND s.id IN (SELECT ssr.song_id FROM song_singer_relations ssr " +
                "INNER JOIN singers sg ON ssr.singer_id=sg.id WHERE sg.name LIKE ?) " +
                "$RECOMMEND_ORDER LIMIT ? OFFSET ?",
            args.toTypedArray(),
        )
    }

    fun countSearchSongsBySingerName(singerName: String, keyword: String?): Int {
        val args = mutableListOf<String>()
        val nameCond = songKeywordCondition(keyword.orEmpty(), args, "s.")
        args += "%$singerName%"
        return count(
            "SELECT COUNT(*) FROM songs s WHERE s.deleted_at IS NULL AND $nameCond " +
                "AND s.id IN (SELECT ssr.song_id FROM song_singer_relations ssr " +
                "INNER JOIN singers sg ON ssr.singer_id=sg.id WHERE sg.name LIKE ?)",
            args.toTypedArray(),
        )
    }

    fun playlists(offset: Int, limit: Int): MutableList<Array<String?>> {
        compat?.let { return it.playlists(offset, limit) }
        return rows(
            "SELECT id, name, song_count, hot_score FROM playlists WHERE deleted_at IS NULL " +
                "ORDER BY hot_score DESC LIMIT ? OFFSET ?",
            pageArgs(limit, offset),
        ) { cursor ->
            arrayOf(cursor.getString(0), cursor.getString(1), cursor.getInt(2).toString(), cursor.getLong(3).toString())
        }
    }

    fun rankPlaylists(): MutableList<Array<String?>> {
        compat?.let { return it.rankPlaylists() }
        return rows(
            "SELECT id, name, rank_type, song_count FROM playlists " +
                "WHERE deleted_at IS NULL AND type=2 " +
                "ORDER BY CASE WHEN rank_type IS NULL THEN 1 ELSE 0 END, rank_type ASC, rec_score DESC",
        ) { cursor ->
            arrayOf(cursor.getString(0), cursor.getString(1), cursor.getInt(2).toString(), cursor.getInt(3).toString())
        }
    }

    /** 按官方歌单/榜单 ID 反查名称，供聚合层把同主题本地歌曲注入该榜单/歌单。 */
    fun playlistNameById(playlistId: String): String? {
        compat?.let { return it.playlistNameById(playlistId) }
        if (playlistId.isEmpty()) return null
        return rows(
            "SELECT name FROM playlists WHERE id=? AND deleted_at IS NULL LIMIT 1",
            arrayOf(playlistId),
        ) { it.getString(0) }.firstOrNull()
    }

    fun rankSongs(playlistId: String, offset: Int, limit: Int): MutableList<Song> {
        compat?.let { return it.rankSongs(playlistId, offset, limit) }
        return songsInPlaylist(playlistId, offset, limit)
    }

    fun rankSongCount(playlistId: String): Int {
        compat?.let { return it.rankSongCount(playlistId) }
        return count(
            "SELECT COUNT(*) FROM playlist_songs ps INNER JOIN songs s ON s.id=ps.song_id " +
                "WHERE ps.playlist_id=? AND s.deleted_at IS NULL",
            arrayOf(playlistId),
        )
    }

    fun playlistSongCount(playlistId: String): Int {
        compat?.let { return it.playlistSongCount(playlistId) }
        return rankSongCount(playlistId)
    }

    fun categoryPlaylists(keyword: String?, offset: Int, limit: Int): MutableList<Array<String?>> {
        compat?.let { return it.categoryPlaylists(keyword, offset, limit) }
        val query = keyword?.trim().orEmpty()
        val args = mutableListOf<String>()
        val searchCondition = if (query.isEmpty()) {
            ""
        } else {
            " AND " + textKeywordCondition(query, "", listOf("name", "name_cap", "name_full"), args)
        }
        args += limit.toString()
        args += offset.toString()
        return rows(
            "SELECT id, name, song_count, image FROM playlists " +
                "WHERE deleted_at IS NULL AND type=1$searchCondition " +
                "ORDER BY CASE WHEN rec_score IS NULL THEN 1 ELSE 0 END, rec_score DESC, hot_score DESC " +
                "LIMIT ? OFFSET ?",
            args.toTypedArray(),
        ) { cursor ->
            arrayOf(cursor.getString(0), cursor.getString(1), cursor.getInt(2).toString(), cursor.getString(3))
        }
    }

    fun categoryPlaylistCount(keyword: String?): Int {
        compat?.let { return it.categoryPlaylistCount(keyword) }
        val query = keyword?.trim().orEmpty()
        val args = mutableListOf<String>()
        val searchCondition = if (query.isEmpty()) {
            ""
        } else {
            " AND " + textKeywordCondition(query, "", listOf("name", "name_cap", "name_full"), args)
        }
        return count(
            "SELECT COUNT(*) FROM playlists WHERE deleted_at IS NULL AND type=1$searchCondition",
            args.toTypedArray(),
        )
    }

    /** 读取 tag_groups 标签组(如"戏曲")的 tags 名称列表, 保持组内配置顺序。 */
    private fun tagGroupPlaylistNames(groupName: String?): List<String> {
        if (groupName.isNullOrBlank()) return emptyList()
        val tagsJson = rows(
            "SELECT tags FROM tag_groups WHERE deleted_at IS NULL AND name=? AND type=1 " +
                "ORDER BY sort_no LIMIT 1",
            arrayOf(groupName),
        ) { it.getString(0) }.firstOrNull() ?: return emptyList()
        return runCatching {
            val arr = org.json.JSONArray(tagsJson)
            (0 until arr.length()).mapNotNull { index ->
                arr.optString(index).takeIf { it.isNotEmpty() }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * 标签组内歌单(如"戏曲"→黄梅戏/京剧/粤剧…type=3 剧种歌单), 按组内 tags 顺序返回分页。
     * 用于幻灯片分类入口: 金调同款"组名→子歌单网格"行为。
     */
    fun tagGroupPlaylists(groupName: String?, offset: Int, limit: Int): MutableList<Array<String?>> {
        compat?.let { return it.tagGroupPlaylists(groupName, offset, limit) }
        val names = tagGroupPlaylistNames(groupName)
        if (names.isEmpty()) return mutableListOf()
        val placeholders = names.joinToString(",") { "?" }
        val all = rows(
            "SELECT id, name, song_count, image FROM playlists " +
                "WHERE deleted_at IS NULL AND type=3 AND name IN ($placeholders)",
            names.toTypedArray(),
        ) { cursor ->
            arrayOf(cursor.getString(0), cursor.getString(1), cursor.getInt(2).toString(), cursor.getString(3))
        }.sortedBy { playlist -> names.indexOfFirst { it == playlist[1] } }
        return all.drop(offset).take(limit).toMutableList()
    }

    fun tagGroupPlaylistCount(groupName: String?): Int {
        compat?.let { return it.tagGroupPlaylistCount(groupName) }
        return tagGroupPlaylistNames(groupName).size
    }

    /** 轻量歌手分组字典，兼容委托聚合层；官方库只读 singer_areas/singer_types。 */
    fun singerGroups(): List<String> {
        compat?.let { return it.singerGroups() }
        return (stringRows("SELECT name FROM singer_areas WHERE deleted_at IS NULL ORDER BY sort_no ASC") +
            stringRows("SELECT name FROM singer_types WHERE deleted_at IS NULL ORDER BY sort_no ASC"))
            .filter { it.isNotEmpty() }
    }

    /**
     * 官方曲库真实「字段名」字典：歌手分组(singer_areas/singer_types)、榜单(playlists type=2)、
     * 标签组(tag_groups)、语种(song_langs)、戏曲剧种(tag_groups 戏曲组)、首页三张真实主题卡。
     * 全部取自官方库字典表，供首页栏目名称随曲库字段而变；compat 模式下委托聚合层交错合并。
     */
    fun fields(): CatalogFields {
        compat?.let { return it.fields() }
        val areas = stringRows("SELECT name FROM singer_areas WHERE deleted_at IS NULL ORDER BY sort_no ASC")
        val types = stringRows("SELECT name FROM singer_types WHERE deleted_at IS NULL ORDER BY sort_no ASC")
        val singerGroups = (areas + types).filter { it.isNotEmpty() }
        val rankNames = rows(
            "SELECT name FROM playlists WHERE deleted_at IS NULL AND type=2 " +
                "ORDER BY CASE WHEN rank_type IS NULL THEN 1 ELSE 0 END, rank_type ASC, rec_score DESC",
        ) { it.getString(0) }.filterNotNull().filter(String::isNotEmpty)
        val groupNames = stringRows("SELECT name FROM tag_groups WHERE deleted_at IS NULL ORDER BY sort_no ASC")
        val languages = stringRows("SELECT name FROM song_langs WHERE deleted_at IS NULL ORDER BY sort_no ASC")
        val operas = tagGroupPlaylistNames("戏曲")
        val cards = ArrayList<CatalogHomeCard>()
        val firstRank = rankNames.firstOrNull()
        if (firstRank != null) {
            cards.add(CatalogHomeCard(firstRank, "真实榜单 · 按热度排序", "rank", firstRank))
        }
        val operaGroup = groupNames.firstOrNull { it.contains("戏曲") }
        if (operaGroup != null) {
            cards.add(CatalogHomeCard(operaGroup, "经典剧种精选", "tag_group", operaGroup))
        }
        // 从曲风/主题标签组的真实 tags 里挑一个含「舞」或首个主题词，避免写死「广场舞」。
        val allTags = groupNames.flatMap { tagGroupPlaylistNames(it) }
        val dance = allTags.firstOrNull { it.contains("舞") || it.contains("DISCO", true) }
        val theme = dance ?: allTags.firstOrNull() ?: rankNames.getOrNull(1)
        if (theme != null) {
            cards.add(CatalogHomeCard(theme, "热门主题合集", "keyword", theme))
        }
        return CatalogFields(
            singerGroups = singerGroups,
            rankNames = rankNames,
            tagGroups = groupNames,
            languages = languages,
            operaGenres = operas,
            homeCards = cards,
        )
    }

    fun songsInPlaylist(playlistId: String, offset: Int, limit: Int): MutableList<Song> {
        compat?.let { return it.songsInPlaylist(playlistId, offset, limit) }
        return songs(
            "$SONG_SELECT INNER JOIN playlist_songs ps ON s.id=ps.song_id " +
                "WHERE ps.playlist_id=? AND s.deleted_at IS NULL " +
                "ORDER BY ps.sort_no ASC LIMIT ? OFFSET ?",
            arrayOf(playlistId, limit.toString(), offset.toString()),
        )
    }

    fun searchSongsInPlaylist(
        playlistId: String,
        keyword: String?,
        offset: Int,
        limit: Int,
    ): MutableList<Song> {
        compat?.let { return it.searchSongsInPlaylist(playlistId, keyword, offset, limit) }
        val query = keyword?.trim().orEmpty()
        if (query.isEmpty()) return songsInPlaylist(playlistId, offset, limit)
        val args = mutableListOf(playlistId)
        val condition = songKeywordCondition(query, args)
        args += limit.toString()
        args += offset.toString()
        return songs(
            "$SONG_SELECT INNER JOIN playlist_songs ps ON s.id=ps.song_id " +
                "WHERE ps.playlist_id=? AND s.deleted_at IS NULL AND $condition " +
                "ORDER BY ps.sort_no ASC LIMIT ? OFFSET ?",
            args.toTypedArray(),
        )
    }

    fun countSearchSongsInPlaylist(playlistId: String, keyword: String?): Int {
        compat?.let { return it.countSearchSongsInPlaylist(playlistId, keyword) }
        val query = keyword?.trim().orEmpty()
        if (query.isEmpty()) return playlistSongCount(playlistId)
        val args = mutableListOf(playlistId)
        val condition = songKeywordCondition(query, args)
        return count(
            "SELECT COUNT(*) FROM songs s INNER JOIN playlist_songs ps ON s.id=ps.song_id " +
                "WHERE ps.playlist_id=? AND s.deleted_at IS NULL AND $condition",
            args.toTypedArray(),
        )
    }

    fun songById(songId: String?): Song? {
        compat?.let { return it.songById(songId) }
        if (songId == null) return null
        return songs(
            "$SONG_SELECT WHERE s.id=? AND s.deleted_at IS NULL LIMIT 1",
            arrayOf(songId),
        ).firstOrNull()
    }

    fun songsByFilenames(filenames: Collection<String>): MutableList<Song> {
        compat?.let { return it.songsByFilenames(filenames) }
        if (filenames.isEmpty()) return mutableListOf()
        val result = mutableListOf<Song>()
        filenames.distinct().chunked(400).forEach { chunk ->
            val placeholders = List(chunk.size) { "?" }.joinToString(",")
            result += songs(
                "$SONG_SELECT WHERE s.deleted_at IS NULL AND s.filename IN ($placeholders)",
                chunk.toTypedArray(),
            )
        }
        return result
    }

    /** Songs imported or downloaded by earlier app versions keep their directory in songs.path. */
    fun localPathSongs(): MutableList<Song> {
        compat?.let { return it.localPathSongs() }
        return songs(
            "$SONG_SELECT WHERE s.deleted_at IS NULL " +
                "AND s.path IS NOT NULL AND TRIM(s.path) != ''",
        )
    }

    private fun songs(sql: String, args: Array<String>? = null): MutableList<Song> = rows(sql, args, ::songFromCursor)

    private fun songFromCursor(cursor: Cursor): Song = Song().apply {
        dbId = cursor.getString(0)
        title = cursor.getString(1)
        pinyin = cursor.getString(2)
        pinyinFull = cursor.getString(3)
        language = cursor.getString(4)
        filename = cursor.getString(5)
        dbPath = cursor.getString(6)
        accomp = cursor.getString(7)?.trim()?.toIntOrNull() ?: 0
        hotScore = cursor.getInt(8)
        localHotScore = cursor.getInt(9)
        lyricPath = cursor.getString(10)
        originalPath = cursor.getString(11)
        // Column 12 mirrors the numeric accomp mode in this schema, not a file path.
        accompanyPath = ""
        pOrigin = cursor.getString(13)
        pAccomp = cursor.getString(14)
        singerNames = cursor.getString(15)
        oModeChannels = cursor.getString(16)
        remote = false
        id = dbId
        singer = singerNames ?: "未知歌手"
        category = language ?: "国语"
        playCount = if (localHotScore > 0) localHotScore else hotScore
        path = resolveSongFilePath(this)
    }

    private fun count(sql: String, args: Array<String>? = null): Int {
        val db = database?.takeIf { isAvailable() } ?: return 0
        return runCatching {
            db.rawQuery(sql, args).use { cursor -> if (cursor.moveToFirst()) cursor.getInt(0) else 0 }
        }.getOrDefault(0)
    }

    private fun stringRows(sql: String): MutableList<String> =
        rows(sql) { it.getString(0) }.filterNotNull().filter(String::isNotEmpty).toMutableList()

    private fun <T> rows(sql: String, args: Array<String>? = null, mapper: (Cursor) -> T): MutableList<T> {
        val db = database?.takeIf { isAvailable() } ?: return mutableListOf()
        return runCatching {
            db.rawQuery(sql, args).use { cursor ->
                buildList {
                    while (cursor.moveToNext()) add(mapper(cursor))
                }.toMutableList()
            }
        }.onFailure { Log.e(TAG, "曲库查询失败", it) }.getOrDefault(mutableListOf())
    }

    private fun appendSingerFilters(sql: StringBuilder, args: MutableList<String>, area: String?, type: String?) {
        if (!area.isNullOrEmpty() && area != "全部") {
            sql.append("AND area=? ")
            args += area
        }
        if (!type.isNullOrEmpty() && type != "全部") {
            sql.append("AND type=? ")
            args += type
        }
    }

    private fun songKeywordCondition(
        query: String,
        args: MutableList<String>,
        tableAlias: String = "s.",
        prefixOnly: Boolean = false,
    ): String = textKeywordCondition(
        query,
        tableAlias,
        listOf("name", "name_cap", "name_full", "name_trim"),
        args,
        prefixOnly,
    )

    private fun textKeywordCondition(
        query: String,
        tableAlias: String,
        columns: List<String>,
        args: MutableList<String>,
        prefixOnly: Boolean = false,
    ): String {
        val latinQuery = query.all { it.code < 128 }
        return if (latinQuery) {
            // 拼音/英文前缀：改用「>= 前缀 AND < 前缀+Unicode上界」的范围扫描，
            // 命中 idx_name_cap_1_... / idx_name_full_1_... B-Tree 索引。
            // 实测 71 万首官方库单字母 "L"：GLOB 'L*' 约 82s（逐字输入直接卡死、看似无反应），
            // 范围扫描仅 0.01s。同时兼容大小写混排曲库（官方库全大写，本地库可能全小写）。
            val upper = query.uppercase(Locale.ROOT)
            val lower = query.lowercase(Locale.ROOT)
            val maxChar = String(Character.toChars(0x10FFFF))
            val indexed = columns.filter { it == "name_cap" || it == "name_full" }.ifEmpty { columns }
            val clauses = ArrayList<String>()
            for (col in indexed) {
                args += upper
                args += upper + maxChar
                clauses += "($tableAlias$col >= ? AND $tableAlias$col < ?)"
                if (lower != upper) {
                    args += lower
                    args += lower + maxChar
                    clauses += "($tableAlias$col >= ? AND $tableAlias$col < ?)"
                }
            }
            clauses.joinToString(prefix = "(", postfix = ")", separator = " OR ")
        } else if (prefixOnly && columns.contains("name_trim")) {
            // 中文前缀范围：命中官方库 idx_name_trim_1_rec_score_-1_... 索引，
            // SQLite 直接做 B-Tree 范围搜索，比 LIKE '%..%' 全表扫描快一个数量级。
            // 上界用 Unicode 最大字符，覆盖所有以 query 开头的字符串。
            args += query
            args += query + String(Character.toChars(0x10FFFF))
            "($tableAlias" + "name_trim >= ? AND $tableAlias" + "name_trim < ?)"
        } else {
            // 中文:LIKE '%..%' 本就走全表扫描,这里只在中文列(name_trim / name)上匹配,
            // 去掉拼音列可显著减少每行的比较次数。
            val pattern = "%$query%"
            val textColumns = columns.filter { it == "name_trim" || it == "name" }.ifEmpty { columns }
            repeat(textColumns.size) { args += pattern }
            textColumns.joinToString(prefix = "(", postfix = ")", separator = " OR ") {
                "$tableAlias$it LIKE ?"
            }
        }
    }

    /** 探测 songs.name_trim 列是否存在，避免在裁剪版曲库上拼装前缀索引条件导致 SQL 报错。 */
    private fun hasNameTrim(): Boolean {
        nameTrimAvailable?.let { return it }
        val probed = runCatching {
            val db = database ?: return@runCatching false
            db.rawQuery("PRAGMA table_info(songs)", null)?.use { c ->
                val cols = HashSet<String>()
                while (c.moveToNext()) cols.add(c.getString(1).lowercase(Locale.ROOT))
                cols.contains("name_trim")
            } == true
        }.getOrDefault(false)
        nameTrimAvailable = probed
        return probed
    }

    /**
     * 官方 Muse 曲库 singers 表固定列（已从正式 67 万首曲库 schema 核实）：
     * name / name_cap(首字母) / name_full(全拼) / name_trim。
     * MuseDatabase 只对接官方 Muse 库（本地多聚库走 LocalCatalogDb），因此这 4 列无条件可靠。
     * 核心列不再完全依赖 PRAGMA 探测：一旦探测因只读库/游标异常/ROM 差异返回空集，
     * 旧实现会让 singerKeywordCondition 拼出 "1=0"，导致电视端歌星页、搜索点歌弹窗
     * 与手机端歌手搜索三条路径同时恒为空（用户表现为「两端都搜不到歌手」）。
     */
    private val OFFICIAL_SINGER_COLUMNS = setOf("name", "name_cap", "name_full", "name_trim")

    /**
     * 歌星检索条件：按 singers 表实际存在的列动态拼装。
     * 历史上这里直接复用 songs 表的 [textKeywordCondition]，一旦 singers 表缺少
     * name_cap / name_full / name_trim 中任一列，SQLite 抛 "no such column" 后被
     * rows()/count() 吞掉，表现为「歌星搜索完全搜不出结果」。
     * 现在先探测实际列（探测失败回退官方固定列），缺列时优雅回退到 name，
     * GLOB 大小写双试兼顾拼音列大小写差异，且绝不返回 "1=0"。
     */

    private fun singerColumns(): Set<String> {
        singerColumnsCache?.let { return it }
        val probed = runCatching {
            database?.rawQuery("PRAGMA table_info(singers)", null)?.use { c ->
                val out = HashSet<String>()
                while (c.moveToNext()) out.add(c.getString(1).lowercase(Locale.ROOT))
                out
            }
        }.getOrNull().orEmpty()
        // 探测成功则用真实列（避免给裁剪版库引入不存在的列导致 SQL 报错）；
        // 探测为空才回退官方固定 4 列，消除 1=0 恒空隐患。
        val cols = if (probed.contains("name") || probed.contains("name_cap")) {
            probed
        } else {
            Log.w(TAG, "PRAGMA table_info(singers) 未返回名称列，回退官方固定列以恢复歌手搜索")
            probed + OFFICIAL_SINGER_COLUMNS
        }
        singerColumnsCache = cols
        return cols
    }

    private fun singerKeywordCondition(
        query: String,
        tableAlias: String,
        args: MutableList<String>,
    ): String {
        val cols = singerColumns()
        val latin = query.all { it.code < 128 }
        val clauses = ArrayList<String>()
        // 拼音列候选：官方 Muse 库通常为 name_cap(首字母)/name_full(全拼)，
        // 兼容其它导出库可能使用的 pinyin/spell/initials 等命名（仅拼装实际存在的列）。
        val pinyinCols = listOf("name_cap", "name_full", "name_pinyin", "pinyin", "pinyin_full",
            "spell", "spell_full", "initials", "initial", "py", "jp", "abbr")
            .filter { cols.contains(it) }
        if (latin && pinyinCols.isNotEmpty()) {
            val upper = query.uppercase(Locale.ROOT)
            val lower = query.lowercase(Locale.ROOT)
            val maxChar = String(Character.toChars(0x10FFFF))
            for (col in pinyinCols) {
                args += upper
                args += upper + maxChar
                clauses += "(${tableAlias}$col >= ? AND ${tableAlias}$col < ?)"
                if (lower != upper) {
                    args += lower
                    args += lower + maxChar
                    clauses += "(${tableAlias}$col >= ? AND ${tableAlias}$col < ?)"
                }
            }
        }
        // 中文查询、无拼音列、或英文/数字歌手名：都在文本列上做包含匹配。
        if (!latin || clauses.isEmpty() || cols.contains("name")) {
            val pattern = "%$query%"
            if (cols.contains("name_trim")) {
                args += pattern
                clauses += "${tableAlias}name_trim LIKE ?"
            }
            if (cols.contains("name")) {
                args += pattern
                clauses += "${tableAlias}name LIKE ?"
            }
        }
        // 绝不返回 "1=0"：即使列探测全部落空，也用 name 列包含匹配兜底，
        // 保证歌手检索在任何情况下都不会恒为空。
        if (clauses.isEmpty()) {
            args += "%$query%"
            return "(${tableAlias}name LIKE ?)"
        }
        return clauses.joinToString(" OR ", "(", ")")
    }

    private fun readCdnPath(): String {
        val db = database ?: return DEFAULT_CDN_PATH
        return runCatching {
            db.rawQuery(
                "SELECT cdn_path FROM global_confs WHERE cdn_path IS NOT NULL AND TRIM(cdn_path) != '' LIMIT 1",
                null,
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else DEFAULT_CDN_PATH
            }
        }.getOrDefault(DEFAULT_CDN_PATH).trimEnd('/') + "/"
    }

    private fun resolveSingerImageUrl(image: String?): String? {
        val value = image?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (value.startsWith("/")) return value
        val url = if (value.startsWith("http://") || value.startsWith("https://")) {
            value
        } else {
            cdnPath + Uri.encode(value, "/")
        }
        return if ('?' in url) url else "$url?imageView2/1/w/100/h/100/q/95!/format/webp"
    }

    companion object {
        private const val TAG = "MuseDatabase"
        private const val DEFAULT_CDN_PATH = "https://pub.mcdn.cherryonline.cn/"
        const val PAGE_SIZE = 10
        /** 搜索结果条数统计上限:达到该值即视为“足够多”,终止 COUNT 扫描以加速检索。 */
        const val SEARCH_COUNT_CAP = 2000
        /**
         * 视频根目录。**必须是运行时取值**：存储根由 [AppPaths.init] 在启动时解析，
         * 不能再像以前那样用 `const val` 把 `/storage/emulated/0/...` 编译期内联进去。
         */
        val VIDEO_ROOT: String get() = AppPaths.videoDir.absolutePath
        const val CLOUD_SONG_DIR = "cloud-song"
        const val LOCAL_SONG_DIR = "local"

        private const val SONG_SELECT =
            "SELECT s.id, s.name, s.name_cap, s.name_full, s.lang, s.filename, " +
                "s.path, s.accomp, s.hot_score, s.local_hot_score, s.lyrics, " +
                "s.original, s.accomp as accomp_path, '' as p_origin, '' as p_accomp, " +
                "(SELECT group_concat(sg.name,'、') FROM song_singer_relations ssr " +
                "INNER JOIN singers sg ON sg.id=ssr.singer_id WHERE ssr.song_id=s.id) AS singer_names, " +
                "s.o_mode_channels_str FROM songs s "
        // Matches the source database's rec/local-hot/hot composite indexes. DESC already puts NULL last.
        private const val RECOMMEND_ORDER =
            "ORDER BY s.rec_score DESC, s.local_hot_score DESC, s.hot_score DESC"

        @JvmStatic
        fun resolveSongFilePath(song: Song?): String {
            if (song == null) return ""
            song.dbPath?.takeIf(String::isNotEmpty)?.let { path ->
                val relative = path.trimStart('/')
                return File(File(AppPaths.root, relative), song.filename.orEmpty()).absolutePath
            }
            return song.filename?.takeIf(String::isNotEmpty)?.let { filename ->
                File(AppPaths.cloudSongsDir, filename).absolutePath
            }.orEmpty()
        }

        @JvmStatic
        fun getStandardLocalPath(filename: String?): String =
            filename?.takeIf(String::isNotEmpty)?.let { "$VIDEO_ROOT/$CLOUD_SONG_DIR/$it" }.orEmpty()

        @JvmStatic
        fun songDirectories(): List<File> = listOf(AppPaths.cloudSongsDir)

        @JvmStatic
        fun defaultDbFile(): File = AppPaths.databaseFile

        private fun findDatabaseFile(): File? {
            return AppPaths.databaseFile.takeIf { it.exists() && it.canRead() }
        }

        private fun pageArgs(limit: Int, offset: Int) = arrayOf(limit.toString(), offset.toString())
    }
}
