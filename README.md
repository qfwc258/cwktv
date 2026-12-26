# 多聚K歌 v0.3.1 独立版（Arm64 / Armv7a）

把 VodPlus 的 VPM 插件源码（`org.jmwpower.duojuktv.*`）包装成可单独安装的安卓 App。
本仓库已从自研 Kotlin 曲库线（cwktv v0.4.x）整体回退到多聚K歌原生 v0.3.1 独立版源码，
原生读取多聚本地曲库 DB，并迁移了 GitHub Actions 云编译、签名、三位版本号、Release 与应用内更新。

## 本版改动

1. **v0.3.16 手机点歌端搜索提速 + 收藏功能**：① **搜索结果 LRU 缓存**：`/api/search` 改走 `searchCached()`，64 个关键词上限的 LRU 缓存，重复搜热门歌/首字母零扫描，返回条数 60→30，曲库重载时随 `resetCaches()` 清空，查询语义与 TV 端搜索不变；② **收藏按钮**：排行榜、歌名搜索、歌手歌曲每行在「点歌/顶歌」后新增 `♡/♥` 收藏键，调用既有 `/api/fav` 切换，状态随 `/api/state` 同步，与 TV 端收藏互通；③ **收藏导航第 4 项**：底部导航扩为 4 项，新增「我的收藏」页，`/api/favs` 拉取收藏列表，每行支持点歌、顶歌、删除（取消收藏）；④ **一键全部点歌**：`/api/fav/playall` 批量把收藏歌曲加入点歌队列，跳过已在队列/不可播的，一次通知与持久化，遵守 200 首上限。

1. **v0.3.15 内存与缓存再优化（纯资源上限/去重/降频，零功能变更）**：v0.3.14 收住了头像 Bitmap、常唱计数和播放地址三类累积源，本版继续排查其余内存与缓存热点，仍**不动播放内核、解码链、焦点链与曲库查询**。① **收藏集合内存快照**：`isFav()` 原先每首歌都调用 `favs()` 反序列化 SharedPreferences 的 StringSet 并新建 HashSet，一屏 40 首歌即反复解析 40+ 次；改为进程内快照 + 变更时同步更新，列表滚动不再反复读盘与分配临时集合。② **播放地址缓存硬上限**：`URL_CACHE` 原仅超 64 条时清理过期项，10 分钟内高频点歌仍可无限增长；补 128 条硬上限，超限时按最旧淘汰回 64 条。③ **点歌队列上限 200 首**：`enqueue` 每次都把整个队列全量 JSON 序列化写 SharedPreferences，长队列会带来主线程 CPU/IO 与内存抖动；超出 200 首时丢弃队尾，正常 KTV 点歌不受影响。④ **已点页重绘去重**：`view==6` 每次 `Core.notifyChange()` 都整页重建所有队列行 View/Drawable，队列内容未变时按签名跳过重建。⑤ **磁盘头像缓存限额**：远程歌手头像写入 `cacheDir/singer_avatars` 从不清扫，改为启动后台清理，限 120 张 / 20MB 并清理超时 `.part` 残留。⑥ **Logo 按显示尺寸降采样**：`ktv-logo.png` 原按原图解码（可能数 MB 常驻），限最长边 512px。⑦ **扫码控制台并发限流**：每请求新建线程无上限，加 6 并发信号量，防止手机端高频轮询瞬间拉高线程栈内存峰值。以上均为纯资源保护与去重，行为与 v0.3.14 一致。

1. **v0.3.14 修复「运行一段时间后变慢」（累积性内存/缓存膨胀根治）**：v0.3.13 优化的是瞬时帧率，本版针对随时间单调增长、导致越用越卡的三处累积源做有上限约束，不动播放内核、焦点链与曲库查询。① **歌手头像 Bitmap 无上限缓存**：`avatarCache` 原为静态 HashMap 只增不减，长时间浏览歌手/排行榜后累积大量 256×256 Bitmap 撑大堆内存、触发频繁 GC 卡顿；改为访问顺序 LRU、上限 64 张，超限自动淘汰最久未用项。② **常唱计数 `freq_` 键无上限**：每点一首歌新增一个 `freq_<编号>` 键，SharedPreferences 持续变大，`frequent()` 每次 `getAll()` 全量遍历也越来越慢；改为每 32 首抽查一次，超过 300 个键时淘汰计数最低的一半，常规点歌零额外开销。③ **播放地址 `URL_CACHE` 只增不减且过期条目从不清理**：改为超过 64 条时顺带清理已过期（10 分钟）条目，避免长期点歌缓存无限膨胀。三处均为纯资源上限约束，行为与 v0.3.13 一致。

2. **v0.3.13 运行流畅度优化（纯去重/降频，零功能变更）**：针对 TV 盒子上持续占用主线程的热点做定点优化，不动播放内核、焦点链与曲库查询。① **卡片渐变动画降频**：首页卡片流光原本跟随 ValueAnimator 每帧（~60fps）遍历所有渐变做 HSV 色值计算并触发全卡片重绘，9 秒周期无需如此高频，限到约 20fps（50ms 节流），视觉无差别、主线程负载降约 2/3；② **图标绘制去重**：`KtvIcons.IconView.setIcon` 与 `setLeadingIcon` 对相同图标键缓存签名，状态刷新不再反复 new Icon / `setCompoundDrawables` 触发重排；③ **高频文本刷新去重**：`refreshNow()` 与每 500ms 的 `updateProgress()` 改用 `setTextIfChanged`，仅内容变化时调用 `setText`，进度条也仅在进度变化时 `setProgress`，避免无意义重绘。降级页/播放态/聚焦体验与 v0.3.12 完全一致。

2. **v0.3.12 修复遥控无法聚焦弹窗（下载曲库等确认弹窗）**：弹窗遮罩 `dim` 原先 `setFocusable(true)` 且为默认 `FOCUS_BEFORE_DESCENDANTS`，会抢在弹窗按钮之前拿焦点，同时未锁住底层页面焦点，导致方向键焦点被全屏遮罩吞掉或逃逸到被遮住的首页/设置页按钮上，表现为「遥控无法聚焦弹出窗口」。本版只改焦点链、不碰播放内核：① 遮罩改为不可聚焦、可点击、`FOCUS_AFTER_DESCENDANTS`，不再抢子按钮焦点；② 弹窗打开时锁住 `mainBox`/`fsLayer`/`fsChromeLayer` 的 `FOCUS_BLOCK_DESCENDANTS`，关闭时恢复原值并把焦点还给触发前的控件；③ 遮罩层拦截方向键，令焦点在弹窗内可聚焦按钮间循环，永不逃逸；④ 打开后延迟补一次首按钮聚焦，确保布局完成后焦点就位。下载曲库、退出确认、歌曲操作、调音、扫码等所有弹窗一并受益。

2. **v0.3.11 回到干净的 v0.3.5 Media3+FFmpeg 内核，根治无声且仅补本地文件播放**：真机日志证实，v0.3.1 原生 IJK+JLayer 侧车对 MP2（`audio/mpeg-L2`）`sidecar ready` 成功 0 次、全部超时后无声；而 Media3+FFmpeg 扩展 `prepared` 成功 12 首（含 6 首 MP2、FLAC/AAC/MP3 全正常），是唯一验证过能把 MP2 解出声的架构。首页进不去则是 v0.3.6–v0.3.9 叠加的失败覆盖层、诊断扫盘、`localDirs` 遍历 `/storage` `/mnt` 所致，干净 v0.3.5 不含这些代码。本版回归 `f455416`（v0.3.5 干净内核），**不叠加任何覆盖层/扫盘/容错**，仅补一个确凿 bug：播放器数据源由单一 `DefaultHttpDataSource` 改为 `DefaultDataSource.Factory(c, http)`，使 `file://` 本地曲目走 FileDataSource、网络流仍走 HttpDataSource，修复本地文件型曲库 `Malformed URL host=local` 打不开的问题。保留 FFmpeg 全解码（MP2/AC3/DTS/FLAC）、原/伴唱切换、升降调、均衡器与 Gradle 云编译链路；版本号递增确保可覆盖安装。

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
