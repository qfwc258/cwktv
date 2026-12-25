package com.local.ktv

import android.app.Application
import android.content.Context
import android.os.Build
import android.os.Looper
import android.util.Log
import androidx.appcompat.app.AppCompatDelegate
import com.liulishuo.okdownload.OkDownload
import java.io.File
import java.util.concurrent.ThreadFactory

class KtvApplication : Application() {
    /**
     * 存储根目录必须在**任何** AppPaths 访问之前解析好：
     * 部分定制盒子（极米 H1S / Android 5.1.1）上 `/storage/emulated/0` 不可写，
     * 历史实现直接崩溃。这里用 attachBaseContext 抢在所有业务代码之前完成探测。
     */
    override fun attachBaseContext(base: Context?) {
        super.attachBaseContext(base)
        base?.let {
            runCatching { AppPaths.init(it) }
                .onFailure { error -> Log.e(TAG, "AppPaths.init failed", error) }
            // 老系统(API<24)不读 network_security_config，需要代码补上内置根证书的信任，
            // 否则 Let's Encrypt 新链的接口（曲库同步/点歌登录/JS 热更新）全部握手失败。
            runCatching { TlsCompat.install(it) }
                .onFailure { error -> Log.e(TAG, "TlsCompat.install failed", error) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instanceRef = this
        enableCompatVectorsForLegacy()
        KtvCrashGuard.install(this)
        // 电视盒内存有限，长时播放 + 后台下载 + 多曲库并用容易触发系统低内存回收（表现为闪退）。
        // 收到低内存告警时主动释放非必要内存缓存，保住前台播放进程。
        registerComponentCallbacks(object : android.content.ComponentCallbacks2 {
            override fun onConfigurationChanged(newConfig: android.content.res.Configuration) = Unit
            override fun onLowMemory() = MainActivity.trimMemoryCaches()
            override fun onTrimMemory(level: Int) {
                if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
                    MainActivity.trimMemoryCaches()
                }
            }
        })
        runCatching { OkDownload.setSingletonInstance(OkDownload.Builder(this).build()) }
            .onFailure { Log.e(TAG, "OkDownload init failed", it) }
        // 后台批量下载与前台播放取址共用电视盒子的网络/CPU/磁盘：
        // 全局并行下载数从默认 5 收敛到 2，避免后台下载把前台播放挤到缓冲卡顿。
        runCatching {
            com.liulishuo.okdownload.core.dispatcher.DownloadDispatcher.setMaxParallelRunningCount(2)
        }
        Log.i(TAG, "KTV application initialized without native services")
    }

    /**
     * Android 4.4(API 19)上跑 vector drawable 的第二道保障。
     *
     * 配合 app/build.gradle 里的 `vectorDrawables.useSupportLibrary = true`:
     *   - Gradle 侧:不再把 <vector> 光栅化成各密度 PNG,原 XML 保留在 drawable/,
     *     由 androidx.vectordrawable 在运行时物化成 VectorDrawableCompat;
     *   - 运行时侧:仅靠 AppCompat 自己的控件(AppCompatImageView 的 app:srcCompat、
     *     TintTypedArray 走的 AppCompatResources)还不够 —— 代码里的
     *     `View.setBackgroundResource()` / `ImageView.setImageResource()` /
     *     `ContextCompat.getDrawable()` 以及 <selector>/<layer-list> 里的
     *     `<item android:drawable="@drawable/<vector>">`,在 API<21 上都会走
     *     framework 的 Resources,遇到 <vector> 标签直接抛
     *     NotFoundException("invalid drawable tag vector")。
     *
     * 打开这个开关后,AppCompatDelegateImpl.attachBaseContext2() 会把 Activity 的
     * Resources 换成 VectorEnabledTintResources,它覆写的 getDrawable(int) 会转交给
     * ResourceManagerInternal.onDrawableLoadedFromResources(),于是上述所有框架路径
     * 也能拿到 VectorDrawableCompat。
     *
     * 该开关只在 SDK <= 20 生效(VectorEnabledTintResources.shouldBeUsed()),
     * 且必须在任何 drawable 加载之前调用,故放在 Application.onCreate 最前面。
     */
    private fun enableCompatVectorsForLegacy() {
        if (Build.VERSION.SDK_INT > 20) return
        runCatching { AppCompatDelegate.setCompatVectorFromResourcesEnabled(true) }
            .onSuccess { Log.i(TAG, "compat vector from resources enabled (API ${Build.VERSION.SDK_INT})") }
            .onFailure { error -> Log.e(TAG, "setCompatVectorFromResourcesEnabled failed", error) }
    }

    companion object {
        private const val TAG = "KtvApplication"

        lateinit var instanceRef: KtvApplication
            private set

        @JvmStatic
        fun getInstance(): KtvApplication = instanceRef
    }
}

/**
 * 全局崩溃兜底与后台线程异常隔离。
 *
 * 电视盒上最常见的「闪退」其实来自后台线程池里一个未捕获的 RuntimeException ——
 * Java 线程未捕获异常会直接终止整个进程。这里为后台线程提供独立异常处理器（记录堆栈但不杀进程），
 * 主线程异常仍交还系统默认处理器，同时把所有崩溃堆栈落盘到 cacheDir/crash/last_crash.txt，
 * 便于在无 logcat 的设备上定位真实原因。
 */
object KtvCrashGuard {
    private const val TAG = "KtvCrashGuard"
    private val recordLock = Any()

    fun install(context: Context) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            record(thread.name, error, context)
            if (Looper.getMainLooper().thread == thread) {
                if (previous != null) previous.uncaughtException(thread, error)
                else {
                    android.os.Process.killProcess(android.os.Process.myPid())
                    kotlin.system.exitProcess(10)
                }
            }
            // 后台线程异常仅记录，不终止进程，避免单点任务失败导致整机闪退。
        }
    }

    /**
     * 主线程消息兜底上报：由自定义 Handler.dispatchMessage 捕获后调用，
     * 仅落盘堆栈并上报，不重抛、不终止主线程 Looper，从而避免手机端并发点歌
     * 触发的偶发 UI 异常直接导致电视端闪退。
     */
    fun reportMain(origin: String, error: Throwable, context: Context? = null) {
        record("main:$origin", error, context)
    }

    /** 统一线程池工厂：低优先级、守护线程、异常隔离不杀进程。 */
    fun factory(name: String, priority: Int = Thread.NORM_PRIORITY - 1): ThreadFactory =
        ThreadFactory { runnable ->
            newThread(name, priority) { runnable.run() }
        }

    /** 创建带异常隔离的后台线程，替代裸 Thread({ ... })，避免单点异常杀死进程。 */
    fun newThread(
        name: String,
        priority: Int = Thread.NORM_PRIORITY - 1,
        block: () -> Unit,
    ): Thread = Thread({
        try {
            block()
        } catch (error: Throwable) {
            record(name, error)
        }
    }, name).apply {
        isDaemon = true
        this.priority = priority
        setUncaughtExceptionHandler { thread, error -> record(thread.name, error) }
    }

    private fun record(threadName: String, error: Throwable, context: Context? = null) {
        val text = buildString {
            append("time=").append(System.currentTimeMillis())
            append(" thread=").append(threadName)
            append(" pid=").append(android.os.Process.myPid()).append('\n')
            append(Log.getStackTraceString(error))
        }
        Log.e(TAG, "UNCAUGHT on $threadName: ${error.message}", error)
        var saved = ""
        runCatching {
            val app = context ?: runCatching { KtvApplication.getInstance() }.getOrNull()
            val dir = File(app?.cacheDir ?: return@runCatching, "crash")
            dir.mkdirs()
            // 多线程可能同时崩溃，串行化写盘避免互相覆盖或半截文件。
            synchronized(recordLock) {
                val last = File(dir, "last_crash.txt")
                last.writeText(text.take(64 * 1024))
                saved = text.take(64 * 1024)
                val history = File(dir, "crash_history.txt")
                val previous = if (history.isFile) history.readText() else ""
                val entry = text.lines().take(14).joinToString("\n") + "\n---\n"
                history.writeText((entry + previous).take(16 * 1024))
            }
        }
        // 远程日志同步上报关键堆栈（MiliLog 单条上限 900 字符）：
        // 仅报异常类型、消息与关键帧，便于在无设备 logcat 时直接定位长时播放闪退根因。
        runCatching {
            val keyFrames = (saved.ifBlank { Log.getStackTraceString(error) }).lines()
                .filter { it.trimStart().startsWith("at com.local.ktv") || it.trimStart().startsWith("Caused by") }
                .take(4)
                .joinToString(" | ") { it.trim() }
            val report = "CRASH $threadName: ${error.javaClass.simpleName}: ${error.message} $keyFrames"
            MiliLog.error(report.take(880))
        }
    }

    /** 读取最近一次崩溃堆栈，供局域网诊断接口返回给手机端。 */
    fun lastCrashText(): String = runCatching {
        val app = runCatching { KtvApplication.getInstance() }.getOrNull() ?: return@runCatching ""
        val file = File(app.cacheDir, "crash/last_crash.txt")
        if (file.isFile) file.readText().take(32 * 1024) else ""
    }.getOrDefault("")
}
