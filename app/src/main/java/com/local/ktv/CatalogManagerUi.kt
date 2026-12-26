package com.local.ktv

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/**
 * 多曲库管理与更换界面。
 *
 * 支持官方 Muse 曲库与任意多个本地 .db 同时勾选启用（跨库合并检索），
 * 可随时添加、移除、切换启用状态、在线下载、重新扫描或恢复默认。
 * 选择结果由 [CatalogRegistry] 持久化，重启后自动恢复。
 */
object CatalogManagerUi {

    private val GOLD = Color.rgb(255, 213, 106)
    private val TEXT = Color.rgb(240, 232, 250)
    private val DIM = Color.rgb(180, 165, 200)
    private val RED = Color.rgb(255, 140, 140)
    private const val TAG_ACTION = "catalog_action_item"
    private const val TAG_NAV = "catalog_nav_item"
    private val main = Handler(Looper.getMainLooper())
    private val io = Executors.newSingleThreadExecutor(
        KtvCrashGuard.factory("ktv-catalog-ui"),
    )

    /**
     * 弹窗内容滚动容器（TV/遥控适配）：
     * - 自身不可聚焦，避免方向键焦点被 ScrollView 抢走、内部操作项选不中；
     * - 高度上限为屏幕 84%，内容过高时在弹窗内滚动，不会被顶出屏幕。
     */
    private fun cappedScroll(context: Context): ScrollView =
        object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxH = (resources.displayMetrics.heightPixels * 0.84f).toInt()
                    .coerceAtLeast(dp(context, 160))
                super.onMeasure(
                    widthMeasureSpec,
                    View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST),
                )
            }
        }.apply {
            isFocusable = false
            isFocusableInTouchMode = false
            descendantFocusability = ViewGroup.FOCUS_AFTER_DESCENDANTS
        }

    /**
     * 弹窗打开后把遥控焦点移到第一个可操作项（否则默认落在底部「关闭」按钮，
     * 且 ScrollView 内部项没有焦点高亮，看起来像「遥控无法聚焦」）。
     */
    fun focusFirstAction(dialog: AlertDialog): Boolean {
        val root = dialog.window?.decorView ?: return false
        return focusFirstIn(root)
    }

    private fun focusFirstIn(root: View): Boolean {
        val target = findFirstByTag(root, TAG_ACTION)
            ?: findFirstByTag(root, TAG_NAV)
            ?: return false
        if (target.requestFocus() || target.requestFocusFromTouch()) return true
        root.post {
            val again = findFirstByTag(root, TAG_ACTION) ?: findFirstByTag(root, TAG_NAV)
            again?.requestFocus()
        }
        return false
    }

    private fun findFirstByTag(view: View, tag: Any): View? {
        if (view.tag == tag && view.visibility == View.VISIBLE && view.isEnabled && view.isFocusable) {
            return view
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                findFirstByTag(view.getChildAt(i), tag)?.let { return it }
            }
        }
        return null
    }

    fun buildManagerDialog(
        context: Context,
        onToggle: (String, Boolean) -> Unit,
        onAdd: () -> Unit,
        onSafPick: () -> Unit,
        onDelete: (String) -> Unit,
        onScanList: () -> Unit,
        onDownloadMuse: () -> Unit,
        onDownloadDuoju: () -> Unit,
        onCancelDownload: () -> Unit,
        onRescan: () -> Unit,
        onReset: () -> Unit,
        downloading: Boolean,
    ): AlertDialog {
        val scroll = cappedScroll(context)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 18), dp(context, 14), dp(context, 18), dp(context, 10))
        }
        scroll.addView(box)
        var dialogRef: AlertDialog? = null

        box.addView(title(context, "曲库管理 · 多库并用", 17f))
        box.addView(info(context, CatalogRegistry.selectionSummary(), GOLD).apply {
            setPadding(0, dp(context, 6), 0, dp(context, 2))
        })
        box.addView(info(context, "勾选多个曲库可同时生效，搜歌/歌星/排行自动跨库合并；选择会持久保存。", DIM, 12f))

        box.addView(title(context, "已添加曲库（点行切换启用）", 14f))
        val catalogsHolder = info(context, "正在读取曲库列表…", DIM, 13f)
        box.addView(catalogsHolder)

        // 内置真机曲库自检诊断：直接展示真实表名/全部列/首页查询 SQL 与命中数，
        // 便于在不借助电脑的情况下，一眼定位「曲库有总数却无列表」的列差异。
        box.addView(title(context, "曲库自检诊断（可长按复制）", 14f))
        val diagHolder = info(context, "正在检测本地曲库表结构…", DIM, 11f).apply {
            setTextIsSelectable(true)
            setPadding(dp(context, 10), dp(context, 8), dp(context, 10), dp(context, 8))
            background = GradientDrawable().apply {
                cornerRadius = dp(context, 10).toFloat()
                setColor(Color.rgb(24, 16, 40))
                setStroke(dp(context, 1), Color.rgb(96, 70, 130))
            }
        }
        box.addView(diagHolder)

        box.addView(title(context, "曲库操作", 14f))
        // 操作项始终可点：真正的互斥由各处理器里的 catalogBusy()/beginCatalogSwitch() 校验并弹提示，
        // 避免弹窗打开时恰逢下载中、按钮被一次性禁用后永远点不了。
        box.addView(action(context, "选择曲库文件（.db / .sqlite，添加并启用）") { dialogRef?.dismiss(); onAdd() })
        box.addView(action(context, "从系统文件管理器选择（SAF，免存储权限）") { dialogRef?.dismiss(); onSafPick() })
        box.addView(action(context, "扫描结果列表（添加其他曲库）") { dialogRef?.dismiss(); onScanList() })
        box.addView(action(context, "下载官方曲库（Muse）") { dialogRef?.dismiss(); onDownloadMuse() })
        box.addView(action(context, "下载多聚曲库") { dialogRef?.dismiss(); onDownloadDuoju() })
        if (downloading) {
            box.addView(action(context, "取消当前下载", color = RED) { dialogRef?.dismiss(); onCancelDownload() })
        }
        box.addView(action(context, "重新扫描曲库") { dialogRef?.dismiss(); onRescan() })
        box.addView(action(context, "重置为仅官方 Muse 曲库") { dialogRef?.dismiss(); onReset() })

        dialogRef = AlertDialog.Builder(context)
            .setTitle("本地曲库管理")
            .setView(scroll)
            .setNegativeButton("关闭", null)
            .create()
        io.execute {
            val catalogs = runCatching { CatalogRegistry.catalogs() }.getOrDefault(emptyList())
            main.post {
                if (dialogRef?.isShowing != true) return@post
                val insertAt = box.indexOfChild(catalogsHolder)
                box.removeView(catalogsHolder)
                if (catalogs.isEmpty()) {
                    box.addView(info(context, "暂无曲库，请先下载或选择本地文件", DIM, 13f), insertAt.coerceAtLeast(0))
                } else {
                    catalogs.forEachIndexed { index, item ->
                        val mark = if (item.enabled) "☑" else "☐"
                        val state = if (!item.available) "（文件不可用）" else "（${item.songCount} 首）"
                        val label = "$mark  ${item.name}  $state\n${item.path}"
                        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                        row.addView(
                            action(context, label, highlight = item.enabled && item.available) {
                                dialogRef?.dismiss()
                                onToggle(item.path, !item.enabled)
                            },
                            LinearLayout.LayoutParams(0, -2, 1f),
                        )
                        if (item.kind == "local") {
                            row.addView(
                                action(context, "删除文件", color = RED) {
                                    dialogRef?.dismiss()
                                    onDelete(item.path)
                                },
                                LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(context, 8) },
                            )
                        }
                        box.addView(row, insertAt.coerceAtLeast(0) + index, LinearLayout.LayoutParams(-1, -2))
                    }
                }
            }
        }
        // 诊断在 IO 线程执行，避免大库 PRAGMA/COUNT 卡住弹窗打开。
        io.execute {
            val diag = runCatching { CatalogRegistry.diagSchema() }.getOrDefault("诊断读取失败")
            main.post {
                if (dialogRef?.isShowing == true) diagHolder.text = diag
            }
        }
        return dialogRef!!
    }

    /** 弹窗式文件浏览器：IO 线程读取目录，不阻塞主线程；不依赖已废弃的 buildShell。 */
    fun buildFilePickerDialog(
        context: Context,
        startDir: String,
        onPicked: (File) -> Unit,
        onBack: () -> Unit,
    ): AlertDialog {
        val scroll = cappedScroll(context)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 8))
        }
        scroll.addView(box)
        var dir = File(startDir).takeIf { it.isDirectory } ?: File("/storage/emulated/0")
        var dialogRef: AlertDialog? = null
        var generation = 0
        var loader: () -> Unit = {}

        fun render(entries: List<File>, loading: Boolean) {
            box.removeAllViews()
            box.addView(title(context, "选择曲库文件", 15f))
            val pathText = info(context, dir.absolutePath, DIM, 12f)
            pathText.ellipsize = TextUtils.TruncateAt.MIDDLE
            pathText.maxLines = 1
            box.addView(pathText)
            val parent = dir.parentFile
            if (parent != null && parent.isDirectory) {
                box.addView(action(context, "⬆ 上一级  ${parent.name}", tag = TAG_NAV) {
                    dir = parent
                    loader()
                })
            }
            box.addView(action(context, "↩ 返回曲库管理", tag = TAG_NAV) {
                dialogRef?.dismiss()
                onBack()
            })
            if (loading) {
                box.addView(info(context, "正在读取目录…", DIM, 13f))
                return
            }
            if (entries.isEmpty()) {
                box.addView(info(context, "当前目录没有可选曲库文件（.db / .sqlite）", DIM, 13f))
            }
            for (f in entries) {
                val label = if (f.isDirectory) {
                    "📁 ${f.name}/"
                } else {
                    "♫ ${f.name}  (${LocalCatalogDb.formatSize(f)})"
                }
                box.addView(action(context, label) {
                    if (f.isDirectory) {
                        dir = f
                        loader()
                    } else {
                        dialogRef?.dismiss()
                        onPicked(f)
                    }
                })
            }
            // 进入子目录后内容被整体重建，原焦点已随旧视图移除 —— 把焦点落到首个条目上。
            if (dialogRef?.isShowing == true) {
                box.post { if (dialogRef?.isShowing == true) focusFirstIn(box) }
            }
        }

        loader = {
            val token = ++generation
            render(emptyList(), loading = true)
            val target = dir
            io.execute {
                val entries = runCatching { target.listFiles() }.getOrDefault(emptyArray())
                    .filter { it.isDirectory || LocalCatalogDb.isDbFile(it) }
                    .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
                main.post {
                    if (token == generation && dialogRef?.isShowing == true) render(entries, loading = false)
                }
            }
        }
        loader()
        dialogRef = AlertDialog.Builder(context)
            .setTitle("选择曲库文件")
            .setView(scroll)
            .setNegativeButton("关闭", null)
            .create()
        return dialogRef!!
    }

    /** 扫描结果列表：列出所有可识别曲库与历史曲库，点击即添加并启用。 */
    fun buildScanListDialog(
        context: Context,
        onPicked: (File) -> Unit,
        onBack: () -> Unit,
    ): AlertDialog {
        val scroll = cappedScroll(context)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 8))
        }
        scroll.addView(box)
        box.addView(title(context, "可用曲库列表", 15f))
        var dialogRef: AlertDialog? = null
        box.addView(action(context, "↩ 返回曲库管理", tag = TAG_NAV) {
            dialogRef?.dismiss()
            onBack()
        })
        val active = CatalogRegistry.activePath()
        io.execute {
            val found = LinkedHashMap<String, File>()
            runCatching { LocalCatalogDb.scanCandidates() }
                .getOrDefault(emptyList())
                .forEach { found[it.absolutePath] = it }
            LocalCatalogDb.recentCatalogs().forEach { (_, path) ->
                val f = File(path)
                if (f.isFile && !found.containsKey(path)) found[path] = f
            }
            val list = found.values.toList()
            main.post {
                if (dialogRef?.isShowing != true) return@post
                if (list.isEmpty()) {
                    box.addView(info(context, "未扫描到可用曲库，请放置 song.db 或使用「选择曲库文件」", DIM, 13f))
                }
                for (f in list) {
                    val mark = if (f.absolutePath == active) "✓ " else "+ "
                    box.addView(
                        action(context, "${mark}${f.name}  ${LocalCatalogDb.formatSize(f)}\n${f.absolutePath}",
                            highlight = f.absolutePath == active) {
                            dialogRef?.dismiss()
                            onPicked(f)
                        },
                    )
                }
                box.post {
                    if (dialogRef?.isShowing == true) {
                        // 列表异步填充后把焦点放到首个曲库上；无结果时退回「返回曲库管理」。
                        focusFirstIn(box)
                    }
                }
            }
        }
        dialogRef = AlertDialog.Builder(context)
            .setTitle("扫描结果")
            .setView(scroll)
            .setNegativeButton("关闭", null)
            .create()
        return dialogRef!!
    }

    private fun title(context: Context, text: String, sp: Float = 16f): TextView =
        TextView(context).apply {
            this.text = text
            setTextColor(GOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
            setPadding(0, dp(context, 6), 0, dp(context, 4))
        }

    private fun info(context: Context, text: String, color: Int, sp: Float = 13f): TextView =
        TextView(context).apply {
            this.text = text
            setTextColor(color)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp)
        }

    private fun action(
        context: Context,
        text: String,
        highlight: Boolean = false,
        enabled: Boolean = true,
        color: Int = if (highlight) GOLD else TEXT,
        tag: Any = TAG_ACTION,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        this.text = text
        this.tag = tag
        setTextColor(if (enabled) color else DIM)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10))
        background = GradientDrawable().apply {
            cornerRadius = dp(context, 10).toFloat()
            setColor(if (highlight) Color.rgb(62, 40, 92) else Color.rgb(38, 26, 58))
            setStroke(dp(context, 1), Color.rgb(96, 70, 130))
        }
        isEnabled = enabled
        setOnClickListener { onClick() }
        isClickable = enabled
        isFocusable = enabled
        // 使用全应用统一的遥控焦点填充（红→橙渐变），聚焦状态清晰可见。
        TvFocusStyler.installAction(this)
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()
}
