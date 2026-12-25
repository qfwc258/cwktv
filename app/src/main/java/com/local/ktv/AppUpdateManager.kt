package com.local.ktv

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException

/**
 * 基于 GitHub Releases 的应用内更新器。
 *
 * 与构建发布流水线（.github/workflows/android-build.yml）使用同一发布源，
 * 按设备 ABI 精准选择 arm64 / armv7a 安装包，支持断点续传与失败重试，
 * 并在安装前校验 APK 签名包名与 versionCode，防止错装或降级。
 */
object AppUpdateManager {
    private const val TAG = "AppUpdateManager"
    private const val LATEST_RELEASE_API =
        "https://api.github.com/repos/qfwc258/cwktv/releases/latest"
    /** GitHub Releases 下载镜像前缀，缓解国内直连 github.com 慢/超时导致更新失败。 */
    private const val GH_PROXY_PREFIX = "https://gh-proxy.com/"
    private const val PREF_NAME = "app_update"
    private const val KEY_LAST_AUTO_CHECK = "last_auto_check_ms"
    private const val KEY_PENDING_APK = "pending_apk"
    private const val KEY_PENDING_VERSION = "pending_version"
    /** 自动检查限频：避免每次启动都请求 GitHub API（未认证 60 次/小时）。 */
    private const val AUTO_CHECK_INTERVAL_MS = 6L * 60 * 60 * 1000L
    private const val DOWNLOAD_RETRIES = 3

    data class Release(
        val version: String,
        val title: String,
        val notes: String,
        val apkUrl: String,
        val apkName: String,
        val sizeBytes: Long = 0L,
        /** 镜像不可用时的原始直连地址。 */
        val fallbackUrl: String = apkUrl,
    )

    /** 启动自动检查限频判断；手动「检查更新」不受此限制。 */
    fun shouldAutoCheck(context: Context): Boolean {
        val last = runCatching {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getLong(KEY_LAST_AUTO_CHECK, 0L)
        }.getOrDefault(0L)
        return System.currentTimeMillis() - last >= AUTO_CHECK_INTERVAL_MS
    }

    fun markAutoChecked(context: Context) {
        runCatching {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putLong(KEY_LAST_AUTO_CHECK, System.currentTimeMillis()).apply()
        }
    }

    /** 记录「后台下载」已完成但尚未安装的包，供下次进入应用时继续安装。 */
    fun setPendingApk(context: Context, apk: File, version: String) {
        runCatching {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .putString(KEY_PENDING_APK, apk.absolutePath)
                .putString(KEY_PENDING_VERSION, version)
                .apply()
        }
    }

    fun pendingApk(context: Context): Pair<File, String>? {
        val path = runCatching {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getString(KEY_PENDING_APK, "").orEmpty()
        }.getOrDefault("")
        val version = runCatching {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getString(KEY_PENDING_VERSION, "").orEmpty()
        }.getOrDefault("")
        if (path.isBlank()) return null
        val file = File(path)
        return if (file.isFile && file.length() > 1_000_000L) file to version else {
            clearPendingApk(context)
            null
        }
    }

    fun clearPendingApk(context: Context) {
        runCatching {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE).edit()
                .remove(KEY_PENDING_APK).remove(KEY_PENDING_VERSION).apply()
        }
    }

    /** 给 GitHub 发布资源地址加镜像前缀；已是其他域名则原样返回。 */
    private fun mirrorUrl(url: String): String =
        if (url.startsWith("https://github.com/", ignoreCase = true)) GH_PROXY_PREFIX + url else url

    fun check(currentVersion: String, result: (Result<Release?>) -> Unit) {
        KtvCrashGuard.newThread("github-update-check") {
            result(runCatching {
                // 优先直连官方 API，失败后尝试镜像 API；下载链接统一走 gh-proxy 镜像。
                val payload = runCatching { getText(LATEST_RELEASE_API) }
                    .recoverCatching { getText(GH_PROXY_PREFIX + LATEST_RELEASE_API) }
                    .getOrThrow()
                val root = JSONObject(payload)
                val version = root.optString("tag_name").trim().removePrefix("v")
                val assets = root.optJSONArray("assets")
                val picked = selectApk(assets)
                if (version.isBlank() || picked == null ||
                    compareVersions(version, currentVersion) <= 0
                ) {
                    null
                } else {
                    Release(
                        version = version,
                        title = root.optString("name").ifBlank { "麦动 KTV $version" },
                        notes = root.optString("body"),
                        apkUrl = mirrorUrl(picked.second),
                        apkName = picked.first,
                        sizeBytes = picked.third,
                        fallbackUrl = picked.second,
                    )
                }
            })
        }.start()
    }

    /**
     * 按当前设备 ABI 从 Release 附件中挑选正确的 APK：
     * 64 位设备优先 arm64，32 位设备优先 armv7a，均缺失时回退任意 APK。
     * 返回 Triple(文件名, 下载地址, 字节数)。
     */
    private fun selectApk(assets: org.json.JSONArray?): Triple<String, String, Long>? {
        if (assets == null || assets.length() == 0) return null
        // 兼容 minSdk 19：Build.SUPPORTED_ABIS 自 API 21 才有，低版本一律按 32 位处理
        val preferArm64 = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            Build.SUPPORTED_ABIS.any { it.equals("arm64-v8a", ignoreCase = true) }
        } else {
            false
        }
        val candidates = ArrayList<Triple<String, String, Long>>()
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name")
            val url = asset.optString("browser_download_url")
            if (!name.endsWith(".apk", ignoreCase = true) && !url.contains(".apk", ignoreCase = true)) continue
            candidates += Triple(name.ifBlank { "maidong-ktv.apk" }, url, asset.optLong("size", 0L))
        }
        if (candidates.isEmpty()) return null
        val primary = if (preferArm64) "-arm64.apk" else "-armv7a.apk"
        val fallback = if (preferArm64) "-armv7a.apk" else "-arm64.apk"
        return candidates.firstOrNull { it.first.endsWith(primary, ignoreCase = true) }
            ?: candidates.firstOrNull { it.first.endsWith(fallback, ignoreCase = true) }
            ?: candidates.first()
    }

    fun download(
        activity: Activity,
        release: Release,
        progress: (Int) -> Unit,
        result: (Result<File>) -> Unit,
    ) {
        KtvCrashGuard.newThread("github-update-download") {
            result(runCatching {
                val directory = File(activity.externalCacheDir ?: activity.cacheDir, "updates").apply { mkdirs() }
                val target = File(directory, "cwktv-v${release.version}.apk")
                val partial = File(directory, "${target.name}.download")
                // 镜像优先，全部失败时回退 GitHub 直连；镜像与直连内容一致，可共用断点文件。
                val urls = LinkedHashSet<String>().apply {
                    add(release.apkUrl)
                    if (release.fallbackUrl.isNotBlank()) add(release.fallbackUrl)
                }.toList()
                var lastError: Throwable? = null
                for (attempt in 1..DOWNLOAD_RETRIES) {
                    val url = urls[(attempt - 1) % urls.size]
                    try {
                        downloadOnce(url, release.sizeBytes, partial, progress)
                        lastError = null
                        break
                    } catch (error: Throwable) {
                        lastError = error
                        Log.w(TAG, "下载第 $attempt 次失败（$url）", error)
                        if (attempt < DOWNLOAD_RETRIES) {
                            // 断点文件保留，短暂等待后重试
                            Thread.sleep(600L * attempt)
                        }
                    }
                }
                lastError?.let { throw it }
                require(partial.length() > 1_000_000L) { "下载的安装包不完整" }
                partial.inputStream().use { input ->
                    require(input.read() == 'P'.code && input.read() == 'K'.code) { "下载内容不是 APK" }
                }
                val info = activity.packageManager.getPackageArchiveInfo(partial.absolutePath, 0)
                require(info?.packageName == activity.packageName) { "安装包应用标识不匹配" }
                // 防止误装旧包：安装包 versionCode 必须高于当前运行版本
                val installedCode = try {
                    @Suppress("DEPRECATION")
                    activity.packageManager.getPackageInfo(activity.packageName, 0).versionCode
                } catch (_: Throwable) {
                    0
                }
                @Suppress("DEPRECATION")
                val incomingCode = info?.versionCode ?: 0
                require(incomingCode > installedCode) {
                    "安装包版本低于当前版本（$incomingCode <= $installedCode）"
                }
                target.delete()
                require(partial.renameTo(target)) { "无法保存安装包" }
                target
            })
        }.start()
    }

    /** 单次下载：支持 HTTP Range 断点续传，失败保留 .download 文件供下次续传。 */
    private fun downloadOnce(
        url: String,
        expectedSize: Long,
        partial: File,
        progress: (Int) -> Unit,
    ) {
        val existing = if (partial.isFile) partial.length() else 0L
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "MaidongKTV/${BuildConfig.VERSION_NAME}")
            // 仅当服务端明确支持范围请求且断点 < 预期大小时才续传
            if (existing > 0L && (expectedSize <= 0L || existing < expectedSize)) {
                setRequestProperty("Range", "bytes=$existing-")
            }
        }
        try {
            val code = connection.responseCode
            require(code in 200..299) { "下载失败：HTTP $code" }
            val append = code == HttpURLConnection.HTTP_PARTIAL && existing > 0L
            val total = if (append) existing + connection.contentLengthLongCompat()
                else connection.contentLengthCompat()
            val startAt = if (append) existing else 0L
            if (!append) partial.delete()
            connection.inputStream.use { input ->
                FileOutputStream(partial, append).use { output ->
                    val buffer = ByteArray(128 * 1024)
                    var downloaded = startAt
                    var lastReported = -1
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        if (total > 0) {
                            val percent = (downloaded * 100 / total).toInt().coerceIn(0, 100)
                            // 进度变化超过 1% 才回调，避免高频刷新 UI
                            if (percent != lastReported) {
                                lastReported = percent
                                progress(percent)
                            }
                        }
                    }
                    output.fd.sync()
                }
            }
        } finally {
            connection.disconnect()
        }
    }

    /**
     * 直接启动系统 Package Installer 安装 APK。
     *
     * Android 8+ 不再手动跳转 Settings 权限列表 (TV 遥控器难以操作)，
     * 而是把 APK URI 交给系统安装器；若缺少"允许安装未知应用"权限，
     * 系统安装器会自动弹出授权对话框，用户确认后即可继续安装。
     */
    fun install(activity: Activity, apk: File) {
        // 文件被移走、FileProvider 未配置或系统无安装器时直接抛异常会闪退，统一兜底。
        runCatching {
            val uri = FileProvider.getUriForFile(activity, "${activity.packageName}.fileprovider", apk)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            }
            activity.startActivity(intent)
        }.onFailure { Log.e(TAG, "安装更新失败", it) }
    }

    /** 把网络异常转换成 TV 端易读的提示。 */
    fun friendlyMessage(error: Throwable): String = when (error) {
        is SocketTimeoutException -> "连接更新服务器超时，请检查网络后重试"
        is UnknownHostException -> "无法连接更新服务器，请检查网络"
        is IOException -> "网络异常：${error.message ?: "请稍后重试"}"
        else -> error.message ?: "检查更新失败"
    }

    internal fun compareVersions(left: String, right: String): Int {
        fun parts(value: String) = value.removePrefix("v").split(Regex("[^0-9]+"))
            .filter(String::isNotEmpty).map { it.toIntOrNull() ?: 0 }
        val a = parts(left)
        val b = parts(right)
        for (index in 0 until maxOf(a.size, b.size)) {
            val compared = (a.getOrNull(index) ?: 0).compareTo(b.getOrNull(index) ?: 0)
            if (compared != 0) return compared
        }
        return 0
    }

    private fun getText(url: String): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "MaidongKTV/${BuildConfig.VERSION_NAME}")
        }
        return try {
            val code = connection.responseCode
            require(code == HttpURLConnection.HTTP_OK) {
                if (code == 403) "更新服务访问频次已达上限，请稍后重试"
                else "检查更新失败：HTTP $code"
            }
            connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            connection.disconnect()
        }
    }
}

private fun HttpURLConnection.contentLengthCompat(): Long =
    getHeaderField("Content-Length")?.toLongOrNull() ?: -1L

private fun HttpURLConnection.contentLengthLongCompat(): Long = contentLengthCompat()
