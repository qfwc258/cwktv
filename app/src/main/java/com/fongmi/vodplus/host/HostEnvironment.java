package com.fongmi.vodplus.host;

import android.content.Context;
import com.fongmi.vodplus.module.ModuleEnvironment;
import java.io.File;

final class HostEnvironment implements ModuleEnvironment {
    private final Context ctx;
    private final File archive;
    private final File nativeDir;

    HostEnvironment(Context ctx) {
        this.ctx = ctx;
        this.archive = new File(ctx.getApplicationInfo().sourceDir);
        String nd = ctx.getApplicationInfo().nativeLibraryDir;
        this.nativeDir = nd == null ? null : new File(nd);
    }

    @Override public Context context() { return ctx; }

    /** 模块资源直接从 APK 的 assets/ 读取，不单独解包目录。 */
    @Override public File assetsDirectory() { return null; }

    @Override public File archive() { return archive; }

    @Override public File nativeDirectory() { return nativeDir; }
}
