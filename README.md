# 多聚K歌 v0.3.1 独立版（Arm64 / Armv7a）

把 VodPlus 的 VPM 插件源码（`org.jmwpower.duojuktv.*`）包装成可单独安装的安卓 App。
本仓库已从自研 Kotlin 曲库线（cwktv v0.4.x）整体回退到多聚K歌原生 v0.3.1 独立版源码，
原生读取多聚本地曲库 DB，并迁移了 GitHub Actions 云编译、签名、三位版本号、Release 与应用内更新。

## 本版改动

1. **v0.3.9 依据真机诊断日志修复本地文件曲库播放（1004 Malformed URL + 点歌被拦）**：真机 `ktv-audio.log` 显示两项与之前假设完全不同的根因——① 真机曲库为 `songs` 表（31 列），`id` 是 UUID、`path/filename` 为 `7352627.ts`/`7570216.ls` 等本地媒体文件名，属本地文件型曲库而非在线数字编号曲库；② v0.3.5 切 Media3 时 `DefaultMediaSourceFactory` 只挂了 `RetryHttpDataSourceFactory`（OkHttp），丢失 `file://` 支持，导致所有 `file://` 本地歌曲被当作 http 打开报 `Malformed URL host=local` → 1004（日志 19:52–20:28）；同时 `canPlay()` 仅认数字编号或直链，UUID 编号 + 裸文件名被判负直接拦下点歌（日志 20:52）。本版：① 数据源改为 `DefaultDataSource.Factory(c, RetryHttpDataSourceFactory)`，本地 `file://` 走 FileDataSource、网络流走 OkHttp+重试，根治 1004；② `Song`/`query()` 读取 `path`/`disk_id`/`filename_prefix`，`directUrl()` 按这些列组合拼路径，并纳入外接 U 盘/SD 卡目录与按文件名定向递归查找（带缓存与 4 万节点扫描预算）；③ 曲库自检日志与诊断面板补充 `path/disk_id/prefix/filename` 样本与媒体目录探测；④ 点歌失败文案区分「本地媒体文件未找到」与「编号无法解析」。版本号升至 `0.3.9`。
2. **v0.3.8 曲库编号兼容与自检（修复「编号不是数字，点不了歌」）**：真机加载的曲库与内置 36 万首样本库并非同一份，其编号列可能带前后缀或小数形态，原 `builtinNumber()` 只接受纯数字，导致 `canPlay()` 判负、点歌被直接拦下。本版：① `builtinNumberOf()` 兼容纯数字、`HD_10012544`/`10012544-HD` 等带固定前后缀的单段数字编号，以及 REAL 列导出的 `10012544.0` 形态，样本库 365383 首全量回归零误判；② 打开曲库时 `logCatalogDiag()` 将真实表名、列清单、编号列、前 5 首编号/歌名/可解析判定写入 `/sdcard/Download/DSH-Go/ktv-audio.log`，设置页诊断面板同步显示一行曲库自检摘要；③ 点歌失败提示改为带上真实编号值，截图即可定位根因，并引导到设置页导出诊断日志。播放内核（Media3/ExoPlayer + FFmpeg 扩展）、原/伴唱切换、升降调、均衡器与 v0.3.7 全部容错逻辑不变。版本号升至 `0.3.8`。
2. **v0.3.7 整体稳定性与体验优化（根治 1004 + 分级容错 + 界面反馈 + 检索提速 + CI 冒烟）**：① **根治 1004 运行时错误**：移除 `forceEnableMediaCodecAsynchronousQueueing()`（老电视盒子 MediaCodec 异步队列兼容差），`selectAudioTrack()` 增加轨道归属校验（`MappedTrackInfo.getTrackSupport`）与异常捕获避免 `IllegalArgumentException` 触发 1004；`onPlayerError` 对 1004 / 4001–4006 解码器类错误做分级恢复——先销毁重建 ExoPlayer 实例，仍失败则降级关闭 FFmpeg 扩展仅用系统 MediaCodec，并记录完整 cause 链；② **分级容错与保留当前歌重试**：`handlePlayerError` 不再盲目立即切歌，保留当前歌并在画面区显示中文原因卡片，提供「重试当前」与「下一首」入口；「重试当前」会清空 URL 缓存重新解析避免 auth_key 过期；公播/有队列时 5 秒后自动推进避免无人值守卡死，连续 3 首失败停下；③ **界面反馈与诊断日志**：画面区新增加载/失败卡片，Toast 将错误码翻译为中文（1004/2001/2002/2004/4001–4005/5001 等）；`KtvLog` 增加环形行数控制与导出，设置页新增「查看/导出/清空诊断日志」与内核状态，日志路径 `/sdcard/Download/DSH-Go/ktv-audio.log`；④ **检索效率与 URL 预取**：排行榜新增 A–Z 首字母快捷条（基于 `acronym/pinyin/initial/py` 列，避免翻数百页）并支持语种+首字母组合筛选；起播后后台预热队列前 4 首播放地址到缓存，降低轮到时 auth_key 过期；⑤ **CI 冒烟**：新增 `scripts/smoke_url.py`，每次构建前复现内置解析协议抽样 3 首真实歌曲并验证 CDN 206 取流，提前拦截解析回归。版本号升至 `0.3.7`。
2. **v0.3.6 修复大部分播放失败（2001 网络取流错误），加固网络栈与自动恢复**：v0.3.5 切到 Media3 后，播放器改用 Android `HttpURLConnection`（`DefaultHttpDataSource`），CDN 偶发连接抖动/重置即直接上抛 `PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED(2001)` 并触发连续切歌，真机表现为「大部分播放失败」；原版 IJK 走的是 native FFmpeg 网络栈，抗抖动能力更强。本版：① 网络栈换为 **OkHttp + `OkHttpDataSource`**（`media3-datasource-okhttp:1.4.1`），启用 `retryOnConnectionFailure(true)`、多路 DNS 轮换与连接池，15s 连接超时 / 60s 读取超时；② 再加一层 `RetryHttpDataSource` 包装，`open()` 阶段连接失败自动重建请求退避重试 3 次，仅 403/404 交给上层；③ `onPlayerError` 对 2001/2002/2004/2008 做最多 3 次播放器内自动重播（不触发切歌），HTTP 403 鉴权过期时自动调用 `Core.refreshPlayUrl()` 清缓存重新解析带新 `auth_key` 的地址后重试；④ 所有网络错误与重试明细写入 `/sdcard/Download/DSH-Go/ktv-audio.log`（含 errorCode、异常 cause、CDN host），便于后续定位。解码架构、原/伴唱切换、升降调、均衡器与音量逻辑不变。版本号升至 `0.3.6`。
2. **v0.3.5 Media3/ExoPlayer + FFmpeg 全解码扩展单轨重构，彻底根治无声**：此前 IJK+侧车双轨（主播放器静音 + 另起 MediaExtractor/JLayer/MediaCodec + AudioTrack 独立取流 seek 对齐）需同时维护双重取流、音画同步、静音切换、超时、卡死、失败恢复六个状态机，反复修补仍无法稳定覆盖真机全部编码；查实 `libijkffmpeg.so` 用 `--disable-decoders` 只编入 `aac/aac_latm/mp3*/flac` 四种解码器（`ff_mp2_decoder` 符号根本不存在），而真机抽样 40 首实测 MP3 45%/MP2 30%/FLAC 22.5%/AAC 7.5% 且多为 MKV 双音轨。本版改用工业级单轨架构：① 主播放器换为 **AndroidX Media3 ExoPlayer 1.4.1**，`DefaultRenderersFactory` 设 `EXTENSION_RENDERER_MODE_ON`（MediaCodec 优先，系统不支持的音轨自动回退 FFmpeg 软解），内置预编译的 `media3-decoder-ffmpeg.aar`（4 个 ABI 均含 `mp2/mp3/aac/flac/ac3/eac3/dca/truehd/mlp/alac` 解码器且已做 16KB 页对齐），音画同步、缓冲、seek 全部由 ExoPlayer 统一保证，不再有任何侧车双轨、静音切换与二次取流；② 保留 KTV 全部能力：升降调用 `PlaybackParameters(1, 2^(tone/12))`、原/伴唱用 `TrackSelectionOverride` 精确切换音轨、均衡器用 `getAudioSessionId()`、网络流 `User-Agent: okhttp/3.8.0`、音频焦点与系统媒体音量兜底不变；③ 删除 `KtvMp2Audio`/`KtvCodecAudio`/`KtvMpegStream`/`KtvExo` 及 `KtvPage` 中探测/判活/兜底整套状态机（共删 2600+ 行）；④ 构建升级为 Gradle 8.9 + AGP 8.7.3，沿用 `signing/kj.keystore` 与 ABI 独立编号，签名指纹、ABI 纯净性、versionCode 递增校验全部保持。版本号升至 `0.3.5`。
2. **v0.3.4 回归 IJK+JLayer 侧车架构，确定性根治大部分歌曲无声**：真机抽样 40 首真实多聚曲库并 ffprobe 实测，音频编码分布为 MP3 45%、MP2 30%、FLAC 22.5%、AAC 7.5%，且绝大多数是 MKV 双音轨（原唱+伴唱）。Android 系统 MediaCodec 从来不支持 MP2 解码，且对 MKV 多音轨 `selectTrack` 支持不稳，因此 v0.3.3 的系统 MediaPlayer 单轨方案必然导致至少 30% MP2 歌曲无声、叠加多音轨兼容问题形成「大部分无声」，方向错误；用 JLayer 对真实 MP2 音轨解码验证成功（80 帧 / 184320 PCM 采样）。本版回退到唯一能覆盖全部编码的 IJK（解 MP3/FLAC/AAC）+ JLayer 侧车（解 MP2）+ MediaCodec 侧车（解其余）架构，并做确定性加固：① **移除 codec 字符串误判门**：`onAudioPlanReady()` 不再凭 IJK `audioCodecInfo()` 非空就认定「能解码」（该字符串只是音轨描述、非空不代表有解码器，正是 MP2 漏挂侧车的根源），改为完全由逐轨真实编码探测结果驱动；② **起播前确定性挂侧车**：探测可能早于 `prepared` 返回，改为等 `prepared` 后在 `onPlayerPrepared()` 补调一次决策，确保需要侧车的音轨在起播前即挂上、不再出现「探测已判 MP2 却因当时未 prepared 而漏挂」的窗口；③ 保留 v0.3.2 的 `KtvCodecAudio` 16bit PCM / 多声道下混加固与 7s 就绪超时；恢复打包 IJK/JLayer 原生 so 与云编译 ABI 校验。版本号升至 `0.3.4`。
2. **v0.3.3 系统 MediaPlayer 单轨重构，彻底根治无声**：查实此前无声的结构性根因——`libijkffmpeg.so` 编译参数用 `--disable-decoders` 只保留了 `aac/aac_latm/mp3*/flac` 四种音频解码器，而多聚曲库大量歌曲为 MP2（MPEG-1 Layer II）及少量 AC3/DTS，IJK 根本解不了；为补 MP2 而设计的「音频侧车」双轨机制（主播放器静音 + 另起 MediaExtractor/JLayer/MediaCodec + AudioTrack 独立取流 seek 对齐）本身脆弱，且 v0.3.2 用 `audioCachedDuration()/audioCachedBytes()`（解码前 packet 缓存，非真实 PCM 输出）判活造成双向误判，把本可出声的歌也静音，无声面反而扩大。本版改为**系统 MediaPlayer 统一解码主轨**：① 由系统 MediaCodec 一次解出 MP2/MP3/AAC/FLAC/AC3/DTS 等音轨，音画同步由系统保证，彻底移除 IJK 与整套侧车代码（`KtvExo`/`KtvCodecAudio`/`KtvMp2Audio`/`KtvMpegStream` 及 `KtvPage` 中探测/判活/兜底状态机），构建脚本同步不再打包 IJK/JLayer 原生 so，APK 体积大幅缩小；② 保留 KTV 全部能力：升降调用 `PlaybackParams.setPitch`、原伴唱切换用 `selectTrack`、均衡器用 `getAudioSessionId`、音频焦点与首启系统媒体音量兜底不变；③ 网络流带 `User-Agent` 请求头，首次 prepared 未选中音轨时轻量补选（最多 3 次）避免有画面没声音。
2. **v0.3.2 部分歌曲无声的解码根治**：① **真实音频输出判定**：主播放器能否出声不再只看 `audioCodecInfo()`（IJK 即使无解码器也返回音轨描述，导致「有描述无声音」误判），改用 `audioCachedDuration()`/`audioCachedBytes()` 真实解码缓存；`onAudioPlanReady()` 等 prepared 后再决策，并在 `onPlayerPrepared()` 补判，确保 MP2/AC3 等需侧车音轨不被误跳过；② **无声自愈**：`healAudioIfNeeded()` 播放超 1.5s 后若音频缓存始终为空即启动侧车兜底（MPEG 软解 / 系统解码器）；③ **系统解码器侧车加固**：`KtvCodecAudio` 强制输出 16bit PCM（避免 24/32bit 无声/杂音）、不再拒绝 `audio/mpeg`（JLayer 失败后 MediaCodec 补位）、5.1/7.1 多声道下混为立体声（修复用双声道掩码写多声道 PCM 导致的无声/错位）；④ 侧车就绪超时 4.5s→7s，降低弱网首帧慢被误判失败。
2. **v0.3.1 回退到多聚K歌原生独立版 + 迁移云编译与应用内更新**：将 `qfwc258/cwktv` 仓库整体替换为多聚K歌 v0.3.1 原生源码（包名 `org.jmwpower.duojuktv`，原生读取多聚本地曲库 DB），作为最后一个版本。① 构建迁移到 GitHub Actions：沿用 `build-app.sh` 与 `signing/kj.keystore`（签名指纹 `339b254f…` 不变），从 `version.txt` 读取三位版本号 `0.3.1` 与 versionCode 基线，按 ABI 独立编号（arm64=base×10+2、armv7a=base×10+1），校验签名指纹、ABI 纯净性与版本递增，Release 说明只显示当前版本并保留最近 3 个；② 迁移应用内更新：新增原生 `AppUpdateManager`（无 androidx 依赖）、`UpdateFileProvider` 与 `REQUEST_INSTALL_PACKAGES` 权限，基于 GitHub Releases 按 ABI 选包、走 `https://gh-proxy.com` 镜像、支持断点续传与失败重试、安装前校验包名与 versionCode，启动后自动限频检查、遥控菜单键手动检查；③ 注意包名由 `com.local.ktv` 变为 `org.jmwpower.duojuktv`，为独立应用，升级安装前需卸载旧版麦动 KTV。

## 原版 0.3.1 改动说明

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
app/src/main/java/com/fongmi/vodplus/host/  独立宿主（MainActivity、HostView、HostEnvironment、AppUpdateManager、UpdateFileProvider）
app/src/main/assets/                  原模块 assets
app/src/main/res/                     图标、横幅与主题
deps/                                 编译期依赖
signing/kj.keystore                   签名密钥（storePass/keyPass 均为 duojuktv2026，alias duojuktv，指纹 339b254f…）
original/                             原 VPM 的 module.json 与 README
version.txt                           三位版本号与 versionCode 基线
build-app.sh                          一键构建脚本
.github/workflows/android-build.yml   GitHub Actions 云编译与发布
```

## 构建

需要 JDK 17、Android SDK（platform android-35、build-tools 35.0.0）：

```sh
ANDROID_HOME=/path/to/android-sdk ./build-app.sh
```

推送到 `main` 分支后由 GitHub Actions 自动构建、签名校验并发布到 Releases。
应用内更新：启动后自动限频检查（6 小时），或按遥控菜单键手动检查；发现新版本后按提示下载安装。
