# 多聚K歌 v0.2.29 源码包（含签名密钥）

影视+（VodPlus）原生 Java KTV 插件源码，供二次开发使用。

## 本版更新

- 版本号：`0.2.29` / `versionCode 229`
- 修复点击点歌后列表跳回顶部：
  - 列表重新渲染时记录并恢复原来的滚动位置
  - 异步刷新的歌名/歌手列表渲染完成后也会恢复滚动位置
  - 触摸模式下不再主动把焦点移回列表第一项
- 保留 MP2 页面内解码、单音轨显式选轨等此前修复
- 诊断日志：`/sdcard/Download/DSH-Go/ktv-audio.log`

## 构建

需要 JDK 17、Android SDK 36（android.jar 与 build-tools 的 lib/d8.jar）以及 `vodplus-module-dev` 参考包（SDK 11）。依赖（ZXing、ijkplayer-java、JLayer、Gson）会在构建时自动下载到 `deps/`。

```sh
export VODPLUS_SDK_DIR=/path/to/vodplus-module-dev
export ANDROID_HOME=/path/to/android-sdk
./build-vpm.sh
```

输出默认为当前目录的 `多聚K歌-v0.2.29.vpm`。