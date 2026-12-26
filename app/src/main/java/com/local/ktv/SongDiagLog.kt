package com.local.ktv

import java.util.ArrayDeque
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 点歌取址 / 下载链路的**最近失败明细**环形缓冲。
 *
 * 解决「点歌下载失败却看不到电视端到底卡在哪一步」的问题：
 * 取址(JS / 原生 / 多聚)、CDN 下载、文件校验各阶段把细分原因写进来，
 * 手机浏览器打开 http://<电视IP>:8765/api/v1/diag 即可直接查看，
 * 便于精确定位而不必盲改。仅驻留内存，最多保留 [MAX] 条，不落盘、不占存储。
 */
object SongDiagLog {
    private const val MAX = 40

    data class Entry(
        val time: String,
        val stage: String,
        val code: String,
        val title: String,
        val number: String,
        val catalog: String,
        val source: String,
        val httpCode: Int,
        val detail: String,
    )

    private val lock = Any()
    private val entries = ArrayDeque<Entry>()
    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US)

    @JvmStatic
    fun record(
        stage: String,
        code: String,
        title: String? = "",
        number: String? = "",
        catalog: String? = "",
        source: String? = "",
        httpCode: Int = 0,
        detail: String? = "",
    ) {
        val entry = Entry(
            time = synchronized(fmt) { fmt.format(Date()) },
            stage = stage,
            code = code,
            title = title.orEmpty().take(48),
            number = number.orEmpty().take(32),
            catalog = catalog.orEmpty().take(80),
            source = source.orEmpty().take(80),
            httpCode = httpCode,
            detail = detail.orEmpty().take(180),
        )
        synchronized(lock) {
            entries.addLast(entry)
            while (entries.size > MAX) entries.removeFirst()
        }
    }

    @JvmStatic
    fun recent(limit: Int = 20): List<Entry> = synchronized(lock) {
        val n = limit.coerceAtLeast(0)
        entries.toList().takeLast(n).asReversed()
    }

    @JvmStatic
    fun clear() = synchronized(lock) { entries.clear() }

    /** 生成手机浏览器可直接阅读的诊断页（纯静态 HTML，无外链，符合本地服务 CSP）。 */
    @JvmStatic
    fun htmlReport(): String = buildString {
        append("<!doctype html><html lang=\"zh-CN\"><head><meta charset=\"utf-8\">")
        append("<meta name=\"viewport\" content=\"width=device-width,initial-scale=1\">")
        append("<title>麦动 KTV 点歌诊断</title>")
        append("<style>body{font:14px/1.5 system-ui,sans-serif;margin:14px;color:#222;background:#fafafa}")
        append("h1{font-size:18px;margin:0 0 8px}h2{font-size:15px;margin:18px 0 6px}")
        append("table{border-collapse:collapse;width:100%;background:#fff;font-size:12px}")
        append("th,td{border:1px solid #ddd;padding:5px 6px;text-align:left;vertical-align:top;word-break:break-all}")
        append("th{background:#f0f0f0}.ok{color:#0a7}.bad{color:#c30}.mut{color:#888}")
        append("pre{background:#fff;border:1px solid #ddd;padding:8px;white-space:pre-wrap;word-break:break-all;font-size:12px}")
        append("</style></head><body>")
        append("<h1>麦动 KTV 点歌诊断</h1>")
        append("<p class=\"mut\">生成时间：").append(esc(synchronized(fmt) { fmt.format(Date()) }))
        append(" · 崩溃堆栈见 <a href=\"/api/v1/crashlog\">/api/v1/crashlog</a></p>")

        append("<h2>取址通道状态</h2><pre>")
        append(esc(runCatching { SongApiClient.diagStatus() }.getOrDefault("JS 桥状态读取失败")))
        append('\n')
        append(esc(runCatching { SongUrlResolver.diagStatus() }.getOrDefault("原生源状态读取失败")))
        append("</pre>")

        append("<h2>已启用曲库</h2><pre>")
        append(esc(runCatching { CatalogRegistry.diagStatus() }.getOrDefault("曲库状态读取失败")))
        append("</pre>")

        append("<h2>本地曲库表结构与首屏自检</h2><pre>")
        append(esc(runCatching { CatalogRegistry.diagSchema() }.getOrDefault("表结构读取失败")))
        append("</pre>")

        val list = recent(25)
        append("<h2>最近取址 / 下载失败（").append(list.size).append(" 条）</h2>")
        if (list.isEmpty()) {
            append("<p class=\"ok\">暂无失败记录。可点一首官方 Muse 歌与一首多聚歌复现后再刷新本页。</p>")
        } else {
            append("<table><tr><th>时间</th><th>阶段</th><th>原因码</th><th>歌名 / 编号</th><th>来源库 / 请求源</th><th>HTTP</th><th>详情</th></tr>")
            for (e in list) {
                append("<tr><td>").append(esc(e.time))
                append("</td><td>").append(esc(e.stage))
                append("</td><td class=\"bad\">").append(esc(e.code))
                append("</td><td>").append(esc(e.title))
                if (e.number.isNotEmpty()) append(" <span class=\"mut\">#").append(esc(e.number)).append("</span>")
                append("</td><td>")
                if (e.catalog.isNotEmpty()) append(esc(e.catalog)).append("<br>")
                if (e.source.isNotEmpty()) append(esc(e.source))
                append("</td><td>").append(if (e.httpCode > 0) e.httpCode.toString() else "-")
                append("</td><td>").append(esc(e.detail)).append("</td></tr>")
            }
            append("</table>")
        }
        append("</body></html>")
    }

    private fun esc(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&#39;")
}
