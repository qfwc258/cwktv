# 多聚K歌 v0.3.2 独立版（Arm64 / Armv7a）

把 VodPlus 的 VPM 插件源码（`org.jmwpower.duojuktv.*`）包装成可单独安装的安卓 App。

## 本版改动（0.3.2）

### 1. 弹窗在 TV 端丢失焦点 → 修好
- 「重新下载曲库」确认框（以及其它弹窗）打开后焦点不再丢：弹窗打开即把焦点落到第一个按钮，布局完成后补一次；
  部分盒子/手机处在 touch mode 时普通 focusable 拿不到焦点，现在允许弹窗控件在触摸模式下也能聚焦。
- 遮罩层改为「优先子控件聚焦」，不再抢按钮的焦点；弹窗开着时方向键不会把焦点跑回背景页，
  背景列表重绘也不会再把焦点抢走；关闭弹窗后焦点回到打开它的那个按钮上。

### 2. 弹窗自动适配手机 UI
- 弹窗按设备自动切换尺寸：手机上用标准触屏尺寸（按钮高 44dp、标准字号、弹窗宽度最多占屏宽 86%），
  电视保持原来的等比放大样式；窄屏（竖屏/小屏）按钮自动改竖排，宽屏横排。

### 3. 音频兜底再加两层
- **硬解失败自动换软解**：`KtvCodecAudio` 先用系统默认解码器（多数设备是硬件解码），
  失败后自动挑系统里的纯软件解码器（`c2.android.*` / `OMX.google.*` 等）再解一遍；
  MP1/MP2/MP3 仍然是 JLayer 纯 Java 软解（不受影响）。
- **IJK 播放失败 → 换 Exo 内核**：APK 内置 ExoPlayer 2.19.1（`deps/exo2-bundle-2.19.1.jar`，含依赖库），
  IJK 报错时自动切换到 Exo 重新加载同一首歌并从原进度继续，`setEnableDecoderFallback(true)` 开启解码器回退；
  Exo 再失败则换系统 MediaPlayer，三者都失败才切下一首。
- 音频侧车（MPEG 软解、系统解码器）都失败时，也会自动切到 Exo 内核再试一次（Exo 自带解码器回退）。

## 目录结构

```
app/src/main/AndroidManifest.xml      清单（minSdk 26 / targetSdk 35）
app/src/main/java/org/jmwpower/duojuktv/   插件模块代码
app/src/main/java/com/fongmi/vodplus/module/  SDK 接口占位
app/src/main/java/com/fongmi/vodplus/host/  独立宿主（MainActivity、HostView、HostEnvironment）
app/src/main/assets/                  原模块 assets
app/src/main/res/                     图标、横幅与主题
deps/                                 编译期依赖
signing/kj.keystore                   签名密钥（storePass/keyPass 均为 duojuktv2026，alias duojuktv）
original/                             原 VPM 的 module.json 与 README
build-app.sh                          一键构建脚本
```

## 构建

需要 JDK 17、Android SDK（platform android-35、build-tools 35.0.0）。

```sh
ANDROID_HOME=/path/to/android-sdk ./build-app.sh
```

## 自动云编译（GitHub Actions）

推送到 `main` 分支或在 Actions 页面手动触发，都会自动构建并发布 Release：

- 工作流：`.github/workflows/android-build.yml`
- 构建内容：`arm64-v8a` 与 `armeabi-v7a` 两个签名 APK
- 发布：自动创建 Release，标签形如 `v0.3.1-build.N`
- 保留策略：只保留最近 3 个 Release，更早的自动删除（含 tag）
- 版本号：版本名来自 `version.txt` 的 `VERSION_NAME_BASE`，`versionCode = VERSION_CODE + run_number`

发布需要 `Contents: Read and write` 权限（工作流已声明 `permissions: contents: write`）。
