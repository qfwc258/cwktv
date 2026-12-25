package com.local.ktv

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build

/**
 * 屏幕类型自动识别。
 *
 * 麦动 KTV 同时面向 TV 盒子、平板与手机：
 * - TV / 平板：保持横屏（遥控器与大屏横版布局）；
 * - 手机：不锁方向，允许竖屏/横屏跟随系统，并启用竖屏专用布局重排。
 *
 * 识别顺序：UiMode(leanback) → FEATURE_TELEVISION → 最小宽度(smallestScreenWidthDp) → 手机。
 */
object DeviceProfile {
    enum class ScreenType { TV, TABLET, PHONE }

    @Volatile private var cachedType: ScreenType? = null

    fun detect(context: Context): ScreenType {
        cachedType?.let { return it }
        val uiMode = runCatching {
            context.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager
        }.getOrNull()
        if (uiMode != null) {
            val mode = runCatching { uiMode.currentModeType }.getOrDefault(0)
            if ((mode and Configuration.UI_MODE_TYPE_MASK) == Configuration.UI_MODE_TYPE_TELEVISION) {
                return ScreenType.TV.also { cachedType = it }
            }
        }
        if (Build.VERSION.SDK_INT >= 21 &&
            runCatching { context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEVISION) }
                .getOrDefault(false)
        ) {
            return ScreenType.TV.also { cachedType = it }
        }
        val smallestDp = context.resources.configuration.smallestScreenWidthDp
        val type = if (smallestDp >= 600) ScreenType.TABLET else ScreenType.PHONE
        return type.also { cachedType = it }
    }

    /** 配置变化（横竖屏/显示模式切换）时清除缓存，重新识别屏幕类型。 */
    fun invalidate() {
        cachedType = null
    }

    fun isPhone(context: Context): Boolean = detect(context) == ScreenType.PHONE
    fun isTv(context: Context): Boolean = detect(context) == ScreenType.TV

    fun isPortrait(context: Context): Boolean =
        context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT

    fun isPhonePortrait(context: Context): Boolean = isPhone(context) && isPortrait(context)

    /** 运行时设置屏幕方向：手机不锁横屏，TV/平板锁定横屏。 */
    fun applyOrientation(activity: Activity) {
        val requested = if (isPhone(activity)) {
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        } else {
            ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        }
        runCatching { activity.requestedOrientation = requested }
    }

    fun summary(context: Context): String = when (detect(context)) {
        ScreenType.TV -> "电视"
        ScreenType.TABLET -> "平板"
        ScreenType.PHONE -> if (isPortrait(context)) "手机竖屏" else "手机横屏"
    }
}
