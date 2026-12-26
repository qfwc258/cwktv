package com.local.ktv

import android.content.Context
import androidx.core.content.ContextCompat
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/**
 * 非阻塞曲库引导浮层。
 *
 * 首次运行（官方 Muse 曲库尚未初始化）时，App 直接进入主界面，由本浮层提供
 * 「下载官方曲库 / 下载多聚曲库 / 选择曲库文件 / 重新扫描」入口；下载完成后
 * 自动启用曲库并隐藏浮层。整个过程不铺满全屏、不拦截背后页面交互、不抢焦点。
 */
class CatalogGuideView(
    context: Context,
    private val actions: Actions,
    private val compact: Boolean = false,
) : FrameLayout(context) {

    interface Actions {
        fun onDownloadMuse()
        fun onDownloadDuoju()
        fun onPickFile()
        fun onRescan()
        fun onDismiss()
        fun onCancelDownload()
    }

    private val statusText: TextView
    private val progressBar: ProgressBar
    private val progressText: TextView
    private val btnMuse: Button
    private val btnDuoju: Button
    private val btnPick: Button
    private val btnRescan: Button
    private val btnCancel: Button
    private val dismissButton: TextView
    private var lastStatus = ""

    init {
        TvFocusStyler.suppressFill(this)
        isClickable = false
        isFocusable = false

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.START
            setPadding(dp(18), dp(16), dp(18), dp(16))
            background = GradientDrawable().apply {
                setColor(Color.rgb(30, 16, 52))
                cornerRadius = dp(18).toFloat()
                setStroke(dp(1), Color.rgb(255, 204, 92))
            }
            UiCompat.setElevation(this, dp(10).toFloat())
        }
        addView(
            card,
            FrameLayout.LayoutParams(
                if (compact) resources.displayMetrics.widthPixels - dp(24)
                else minOf(dp(580), resources.displayMetrics.widthPixels - dp(32)),
                FrameLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                bottomMargin = dp(if (compact) 56 else 76)
            },
        )

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            TextView(context).apply {
                text = "♫  曲库引导"
                setTextColor(Color.rgb(255, 213, 106))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        dismissButton = TextView(context).apply {
            text = "收起 ×"
            setTextColor(Color.rgb(205, 188, 224))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { actions.onDismiss() }
            TvFocusStyler.installAction(this)
        }
        header.addView(dismissButton, LinearLayout.LayoutParams(-2, -2))
        card.addView(header, LinearLayout.LayoutParams(-1, -2))

        statusText = TextView(context).apply {
            text = "曲库未初始化：可先浏览界面，选择下载曲库后自动启用"
            setTextColor(Color.rgb(235, 224, 245))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, dp(8), 0, dp(6))
        }
        card.addView(statusText, LinearLayout.LayoutParams(-1, -2))

        progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            visibility = View.GONE
            progressDrawable = runCatching {
                ContextCompat.getDrawable(context, R.drawable.bg_download_progress)
            }.getOrNull()
        }
        card.addView(progressBar, LinearLayout.LayoutParams(-1, dp(8)))
        progressText = TextView(context).apply {
            setTextColor(Color.rgb(255, 213, 106))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            visibility = View.GONE
            setPadding(0, dp(3), 0, 0)
        }
        card.addView(progressText, LinearLayout.LayoutParams(-1, -2))

        val actionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12), 0, 0)
        }
        // 多聚本地曲库为主力，首启引导主推多聚；官方 Muse 仅作兜底补充。
        btnDuoju = guideButton(if (compact) "多聚曲库" else "下载多聚曲库(主力)", primary = true) { actions.onDownloadDuoju() }
        btnMuse = guideButton(if (compact) "官方曲库" else "官方曲库(备用)", primary = false) { actions.onDownloadMuse() }
        actionsRow.addView(btnDuoju, LinearLayout.LayoutParams(0, dp(44), 1f).apply { rightMargin = dp(8) })
        actionsRow.addView(btnMuse, LinearLayout.LayoutParams(0, dp(44), 1f))
        card.addView(actionsRow, LinearLayout.LayoutParams(-1, -2))

        val moreRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        btnPick = guideButton(if (compact) "选曲库文件" else "选择曲库文件", primary = false) { actions.onPickFile() }
        btnRescan = guideButton(if (compact) "重扫曲库" else "重新扫描曲库", primary = false) { actions.onRescan() }
        moreRow.addView(btnPick, LinearLayout.LayoutParams(0, dp(40), 1f).apply { rightMargin = dp(8) })
        moreRow.addView(btnRescan, LinearLayout.LayoutParams(0, dp(40), 1f))
        card.addView(moreRow, LinearLayout.LayoutParams(-1, -2))

        btnCancel = guideButton("取消当前下载", primary = false) { actions.onCancelDownload() }.apply {
            visibility = View.GONE
            setTextColor(Color.rgb(255, 150, 150))
        }
        card.addView(btnCancel, LinearLayout.LayoutParams(-1, dp(38)).apply { topMargin = dp(8) })
        // TV 遥控焦点链：弹窗是铺满 root 的浮层，背后主界面有大量可聚焦控件，
        // 若只靠系统几何搜索，方向键极易跳出卡片跑到背后「按了没反应」。
        // 这里给卡内按钮建立封闭的 2×2 网格 + 收起键 + 取消键显式 nextFocus*，
        // 边界一律自环，把遥控焦点完整锁在弹窗内。
        buildFocusChain()
    }

    private fun buildFocusChain() {
        for (v in arrayOf(dismissButton, btnDuoju, btnMuse, btnPick, btnRescan, btnCancel)) {
            if (v.id == View.NO_ID) v.id = View.generateViewId()
        }
        val self = { v: View -> v.id }
        // 顶部「收起 ×」：只向下进入主按钮，其余方向自环
        dismissButton.nextFocusDownId = btnDuoju.id
        dismissButton.nextFocusUpId = self(dismissButton)
        dismissButton.nextFocusLeftId = self(dismissButton)
        dismissButton.nextFocusRightId = self(dismissButton)

        // 第一行：下载多聚曲库(左) ↔ 官方曲库(右)
        btnDuoju.nextFocusUpId = dismissButton.id
        btnDuoju.nextFocusRightId = btnMuse.id
        btnDuoju.nextFocusLeftId = self(btnDuoju)
        btnDuoju.nextFocusDownId = btnPick.id

        btnMuse.nextFocusUpId = dismissButton.id
        btnMuse.nextFocusLeftId = btnDuoju.id
        btnMuse.nextFocusRightId = self(btnMuse)
        btnMuse.nextFocusDownId = btnRescan.id

        // 第二行：选择曲库文件(左) ↔ 重新扫描曲库(右)
        btnPick.nextFocusUpId = btnDuoju.id
        btnPick.nextFocusRightId = btnRescan.id
        btnPick.nextFocusLeftId = self(btnPick)
        btnPick.nextFocusDownId = btnCancel.id

        btnRescan.nextFocusUpId = btnMuse.id
        btnRescan.nextFocusLeftId = btnPick.id
        btnRescan.nextFocusRightId = self(btnRescan)
        btnRescan.nextFocusDownId = btnCancel.id

        // 下载中的「取消当前下载」：向上回到第二行，其余自环
        btnCancel.nextFocusUpId = btnPick.id
        btnCancel.nextFocusLeftId = self(btnCancel)
        btnCancel.nextFocusRightId = self(btnCancel)
        btnCancel.nextFocusDownId = self(btnCancel)
    }

    private fun guideButton(text: String, primary: Boolean, onClick: () -> Unit): Button =
        Button(context).apply {
            this.text = text
            isClickable = true
            isFocusable = true
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (compact) 12f else 13f)
            setTextColor(if (primary) Color.rgb(45, 20, 65) else Color.rgb(242, 232, 252))
            background = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(if (primary) Color.rgb(255, 204, 92) else Color.rgb(74, 46, 106))
                setStroke(dp(1), if (primary) Color.rgb(255, 204, 92) else Color.rgb(128, 92, 166))
            }
            // 遥控焦点必须有可见反馈，否则「聚焦了也看不出来」。
            TvFocusStyler.installAction(this)
            setOnClickListener { onClick() }
        }

    /**
     * 把遥控焦点放到卡内第一个可用按钮（下载中优先「取消当前下载」）。
     * 返回是否成功拿到焦点；窗口还没获焦时调用方会稍后重试。
     */
    fun focusDefault(): Boolean {
        val order = listOf(btnCancel, btnDuoju, btnMuse, btnPick, btnRescan, dismissButton)
        for (v in order) {
            if (v.visibility == View.VISIBLE && v.isEnabled && v.isFocusable) {
                if (v.requestFocus() || v.requestFocusFromTouch()) {
                    v.refreshDrawableState()
                    v.jumpDrawablesToCurrentState()
                    return true
                }
            }
        }
        return false
    }

    /** 当前焦点是否落在本弹窗的某个可聚焦控件上。 */
    fun hasCardFocus(): Boolean {
        val f = findFocus() ?: return false
        return f === btnCancel || f === btnDuoju || f === btnMuse ||
            f === btnPick || f === btnRescan || f === dismissButton
    }

    /** 更新状态；进度为空表示隐藏进度条。 */
    fun update(message: String, progress: Int?, downloading: Boolean) {
        val focusedBefore = findFocus()
        if (message != lastStatus) {
            lastStatus = message
            statusText.text = message
        }
        val showProgress = progress != null
        progressBar.visibility = if (showProgress) View.VISIBLE else View.GONE
        progressText.visibility = if (showProgress) View.VISIBLE else View.GONE
        if (progress != null) {
            val percent = progress.coerceIn(0, 100)
            if (progressBar.progress != percent) progressBar.progress = percent
            val label = if (downloading) "下载中 $percent%" else "处理中 $percent%"
            if (progressText.text?.toString() != label) progressText.text = label
        }
        btnMuse.isEnabled = !downloading
        btnDuoju.isEnabled = !downloading
        btnPick.isEnabled = !downloading
        btnRescan.isEnabled = !downloading
        dismissButton.isEnabled = !downloading
        btnMuse.text = if (downloading) "下载中…" else if (compact) "官方曲库" else "官方曲库(备用)"
        btnDuoju.text = if (downloading) "下载中…" else if (compact) "多聚曲库" else "下载多聚曲库(主力)"
        btnCancel.visibility = if (downloading) View.VISIBLE else View.GONE
        // 取消按钮隐藏时，第二行按钮的向下焦点改为自环，避免落到隐藏控件后由系统
        // 几何搜索跳出卡片跑到背后主界面。
        val downTarget = if (downloading) btnCancel.id else btnPick.id
        btnPick.nextFocusDownId = downTarget
        btnRescan.nextFocusDownId = if (downloading) btnCancel.id else btnRescan.id
        // 当前焦点所在的按钮被禁用/隐藏（例如开始下载、下载结束取消按钮收起）时，
        // 焦点会被系统清空 → 在卡内补一个可用目标，遥控器焦点不会悬空。
        val focusedNow = findFocus()
        val lost = focusedBefore != null && (focusedNow == null
            || focusedNow.visibility != View.VISIBLE || !focusedNow.isEnabled)
        if (lost) {
            focusedNow?.clearFocus()
            post { if (visibility == View.VISIBLE && findFocus() == null) focusDefault() }
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density + 0.5f).toInt()
}
