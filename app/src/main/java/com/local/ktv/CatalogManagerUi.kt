package com.local.ktv

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.File
import java.util.Locale

/**
 * 持久化的曲库管理与更换界面。
 *
 * 用户首次通过引导卡选择曲库后，仍可随时从「设置 → 数据设置 → 本地曲库管理」
 * 重新选择任意 .db 文件、切换历史曲库、重新扫描或切回官方 Muse 曲库；
 * 选择结果由 [LocalCatalogDb] 持久化，重启后自动恢复。
 */
object CatalogManagerUi {

    private val GOLD = Color.rgb(255, 213, 106)
    private val TEXT = Color.rgb(240, 232, 250)
    private val DIM = Color.rgb(180, 165, 200)

    fun buildManagerDialog(
        context: Context,
        onSwitch: (String) -> Unit,
        onPickFile: () -> Unit,
        onScanList: () -> Unit,
        onDownloadMuse: () -> Unit,
        onDownloadDuoju: () -> Unit,
        onRescan: () -> Unit,
        onReset: () -> Unit,
    ): AlertDialog {
        val scroll = ScrollView(context)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 18), dp(context, 14), dp(context, 18), dp(context, 10))
        }
        scroll.addView(box)

        box.addView(title(context, "曲库管理 · 选择 / 更换"))
        box.addView(
            info(context, LocalCatalogDb.selectionSummary(), GOLD).apply {
                setPadding(0, dp(context, 6), 0, dp(context, 4))
            },
        )
        box.addView(
            info(
                context,
                "选择结果会自动保存，重启后继续使用；随时可更换为其他曲库。",
                DIM,
                12f,
            ),
        )

        val recent = LocalCatalogDb.recentCatalogs()
        if (recent.isNotEmpty()) {
            box.addView(title(context, "最近使用（点击切换）", 14f))
            val active = LocalCatalogDb.activePath()
            for ((name, path) in recent) {
                val mark = if (path == active) "✓ " else ""
                box.addView(
                    action(context, "${mark}$name\n$path", highlight = path == active) {
                        onSwitch(path)
                    },
                )
            }
        }

        box.addView(title(context, "曲库操作", 14f))
        box.addView(action(context, "选择曲库文件（.db / .sqlite）") { onPickFile() })
        box.addView(action(context, "扫描结果列表（选择其他曲库）") { onScanList() })
        box.addView(action(context, "下载官方曲库（Muse）") { onDownloadMuse() })
        box.addView(action(context, "下载多聚曲库") { onDownloadDuoju() })
        box.addView(action(context, "重新扫描曲库") { onRescan() })
        box.addView(action(context, "重置为官方 Muse 曲库") { onReset() })

        return AlertDialog.Builder(context)
            .setTitle("本地曲库管理")
            .setView(scroll)
            .setNegativeButton("关闭", null)
            .create()
    }

    /** 弹窗式文件浏览器：不依赖已废弃的 buildShell 页面容器。 */
    fun buildFilePickerDialog(
        context: Context,
        startDir: String,
        onPicked: (File) -> Unit,
        onBack: () -> Unit,
    ): AlertDialog {
        val scroll = ScrollView(context)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 8))
        }
        scroll.addView(box)
        var dir = File(startDir).takeIf { it.isDirectory } ?: File("/storage/emulated/0")
        var dialogRef: AlertDialog? = null

        fun render() {
            box.removeAllViews()
            box.addView(title(context, "选择曲库文件", 15f))
            val pathText = info(context, dir.absolutePath, DIM, 12f)
            pathText.ellipsize = TextUtils.TruncateAt.MIDDLE
            pathText.maxLines = 1
            box.addView(pathText)

            val parent = dir.parentFile
            if (parent != null && parent.isDirectory) {
                box.addView(action(context, "⬆ 上一级  ${parent.name}") {
                    dir = parent
                    render()
                })
            }
            box.addView(action(context, "↩ 返回曲库管理") { onBack() })

            val entries = runCatching { dir.listFiles() }.getOrDefault(emptyArray())
                .filter { it.isDirectory || LocalCatalogDb.isDbFile(it) }
                .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase(Locale.ROOT) })
            if (entries.isEmpty()) {
                box.addView(info(context, "当前目录没有可选曲库文件", DIM, 13f))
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
                        render()
                    } else {
                        dialogRef?.dismiss()
                        onPicked(f)
                    }
                })
            }
        }
        render()
        dialogRef = AlertDialog.Builder(context)
            .setTitle("选择曲库文件")
            .setView(scroll)
            .setNegativeButton("关闭", null)
            .create()
        return dialogRef
    }

    /** 扫描结果列表：列出所有可识别曲库与历史曲库，点击即切换并持久化。 */
    fun buildScanListDialog(
        context: Context,
        onPicked: (File) -> Unit,
        onBack: () -> Unit,
    ): AlertDialog {
        val scroll = ScrollView(context)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 8))
        }
        scroll.addView(box)
        box.addView(title(context, "可用曲库列表", 15f))
        box.addView(action(context, "↩ 返回曲库管理") { onBack() })

        val found = LinkedHashMap<String, File>()
        runCatching { LocalCatalogDb.scanCandidates() }
            .getOrDefault(emptyList())
            .forEach { found[it.absolutePath] = it }
        LocalCatalogDb.recentCatalogs().forEach { (_, path) ->
            val f = File(path)
            if (f.isFile && !found.containsKey(path)) found[path] = f
        }
        val active = LocalCatalogDb.activePath()
        var dialogRef: AlertDialog? = null
        if (found.isEmpty()) {
            box.addView(info(context, "未扫描到可用曲库，请放置 song.db 或使用「选择曲库文件」", DIM, 13f))
        }
        for (f in found.values) {
            val mark = if (f.absolutePath == active) "✓ " else ""
            box.addView(
                action(context, "${mark}${f.name}  ${LocalCatalogDb.formatSize(f)}\n${f.absolutePath}",
                    highlight = f.absolutePath == active) {
                    dialogRef?.dismiss()
                    onPicked(f)
                },
            )
        }
        dialogRef = AlertDialog.Builder(context)
            .setTitle("扫描结果")
            .setView(scroll)
            .setNegativeButton("关闭", null)
            .create()
        return dialogRef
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
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        this.text = text
        setTextColor(if (highlight) GOLD else TEXT)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setPadding(dp(context, 12), dp(context, 10), dp(context, 12), dp(context, 10))
        background = GradientDrawable().apply {
            cornerRadius = dp(context, 10).toFloat()
            setColor(if (highlight) Color.rgb(62, 40, 92) else Color.rgb(38, 26, 58))
            setStroke(dp(context, 1), Color.rgb(96, 70, 130))
        }
        setOnClickListener { onClick() }
        isClickable = true
        isFocusable = true
        TvFocusStyler.suppressFill(this)
    }

    private fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()
}
