package com.fongmi.vodplus.module;

import android.content.Context;
import java.io.File;

/** 独立宿主提供的模块运行环境。 */
public interface ModuleEnvironment {
    Context context();
    File assetsDirectory();
    File archive();
    File nativeDirectory();
}
