# 多聚K歌 v0.3.1 独立版（Arm64 / Armv7a）

把 VodPlus 的 VPM 插件源码（`org.jmwpower.duojuktv.*`）包装成可单独安装的安卓 App。

## 本版改动（0.3.1）

### 1. 音频解不了的歌，不再整首卡死 / 被跳过
0.2.30 的做法是：音频侧车解不出来就等 7 秒超时 → 重连两次 → 还不行就切下一首。
结果很多歌表现为「画面不出来、卡很久、直接被跳掉」。

现在改成：
- **画面立刻起播**，主播放器不再等音频侧车；侧车就绪后接管声音，侧车失败立刻恢复主播放器音量，画面继续。
- **音频失败不再切歌、不再卡住**：两种解码方式都试过还不行，只提示一次「音轨本机解不了（仅画面）」，歌照常放完。
- 侧车就绪超时从 7 秒缩到 4.5 秒；起播前的音轨探测从「阻塞主流程」改成后台跑，不再拖住起播。

### 2. 补上真正的 MP2 解码兜底（重点）
实测曲库抽样 30 首：MKV 容器，音轨为 mp2 / mp3 / flac / aac。
IJK 自带的 ffmpeg 只编了 `aac / aac_latm / flac / mp3*` 解码器，**没有 MP2**，
所以 MP2 的歌全靠 JLayer 侧车；而很多机型上的系统 MediaExtractor **认不出 MKV 里的 MP2 音轨（A_MPEG/L2）**，
侧车取不到数据 → 之前就是「很多歌本机解不了」。

本版新增 `KtvMpegStream`：自己按 MPEG 帧头同步 + 帧长校验，从原始字节流里挑出 MP2/MP3 帧，
完全不依赖系统解封装器。侧车先走 MediaExtractor，取不到帧就自动切原始流扫描，
所以 MP2 的歌（含 MKV / MP4 / MPEG-PS 容器）都能出声。
- 支持按字节定位（HTTP Range / 本地文件 seek），拖动进度、切原唱/伴唱都会从当前位置重开侧车。
- 实测：真实 MKV 样本抽帧 200 帧全部解码成功，RMS 正常（有声音），扫描 20MB 约 80ms。

### 3. 再补一层系统解码器兜底（AC3 / EAC3 / Opus / Vorbis / WMA / PCM 等）
新增 `KtvCodecAudio`：用系统 MediaCodec 解 IJK 没有解码器的音轨，
设备支持就能出声；不支持就按上面第 1 条处理，只放画面。

三层兜底顺序：IJK 原生解码 → MPEG 软解（JLayer + 自扫描）→ 系统 MediaCodec。

### 4. 手机点歌页：已在「已点列表」里的歌，点歌按钮置灰
- 扫码点歌网页：歌曲一旦在已点队列里，「点歌」按钮变灰并显示「已点」，不能重复点；
  队列变化（点歌 / 删除 / 播完）后自动刷新，不用手动刷页面。
- App 内的歌单列表：同样把「已点」按钮改成灰色。

### 5. 正在播放界面右上角的二维码已去掉
全屏播放控制层右上角的扫码二维码整块移除（设置里的扫码点歌入口仍在）。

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
