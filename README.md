<p align="center">
  <img src="app/src/main/res/drawable-nodpi/ktv_logo.png" width="132" alt="麦动 KTV Logo">
</p>

<h1 align="center">麦动 KTV · Maidong KTV</h1>

<p align="center"><b>电视大屏当舞台，手机扫码当点歌台 —— 开机即唱的开源 KTV</b></p>

<p align="center">
  <a href="https://github.com/ktv668899/maidong-ktv/releases"><img src="https://img.shields.io/github/v/tag/ktv668899/maidong-ktv?label=release&amp;style=flat-square&amp;color=2f81f7&amp;sort=semver" alt="release"></a>
  <img src="https://img.shields.io/badge/platform-Android%20TV%20%7C%20Mobile-3DDC84?style=flat-square&amp;logo=android&amp;logoColor=white" alt="platform">
  <img src="https://img.shields.io/badge/Android-4.4%2B%20(API%2019)-3DDC84?style=flat-square" alt="minSdk">
  <img src="https://img.shields.io/badge/Kotlin-1.9.22-7F52FF?style=flat-square&amp;logo=kotlin&amp;logoColor=white" alt="kotlin">
  <img src="https://img.shields.io/badge/Gradle-8.13-02303A?style=flat-square&amp;logo=gradle&amp;logoColor=white" alt="gradle">
  <a href="./LICENSE"><img src="https://img.shields.io/badge/license-学习交流%20%2F%20禁止商用-orange?style=flat-square" alt="license"></a>
</p>

<p align="center">
  <a href="https://github.com/ktv668899/maidong-ktv/stargazers"><img src="https://img.shields.io/github/stars/ktv668899/maidong-ktv?style=flat-square&amp;logo=github&amp;label=stars" alt="stars"></a>
  <a href="https://github.com/ktv668899/maidong-ktv/forks"><img src="https://img.shields.io/github/forks/ktv668899/maidong-ktv?style=flat-square&amp;logo=github&amp;label=forks" alt="forks"></a>
  <a href="https://github.com/ktv668899/maidong-ktv/issues"><img src="https://img.shields.io/github/issues/ktv668899/maidong-ktv?style=flat-square&amp;color=e05d44" alt="issues"></a>
  <img src="https://img.shields.io/github/last-commit/ktv668899/maidong-ktv?style=flat-square&amp;color=6f42c1" alt="last commit">
  <a href="https://gitee.com/weishilong/maidong-ktv"><img src="https://img.shields.io/badge/Gitee-weishilong%2Fmaidong--ktv-C71D23?style=flat-square&amp;logo=gitee&amp;logoColor=white" alt="gitee"></a>
</p>

<p align="center"><i>遥控器点歌 · 手机扫码 · 原伴唱切换 · 边下边唱 · 开源无广告</i></p>

---

## 本版改动

本仓库沿用原 `qfwc258/cwktv` 的签名密钥（`signing/kj.keystore`）与 GitHub Actions 自动云编译 / Release 流程，源码为改进后的麦动 KTV：

1. **多聚 KTV 本地曲库**：支持「选择曲库文件」（.db/.sqlite）、「下载曲库」（官方接口、断点续传）、「重新扫描曲库」，并接入 `MuseDatabase` 委托与歌曲编号直链解析；点「重置曲库」可恢复官方 Muse 曲库。
2. **首次运行零等待**：Muse 曲库未初始化时不再弹全屏加载遮罩，直接进入主界面；由非阻塞曲库引导卡提供远程下载入口，下载完成后自动选择使用并刷新界面，30 天到期同步改为后台静默进行。
3. **手机点歌端同步适配**：底部导航扩展为 4 宫格并新增「曲库」页，显示曲库状态、歌曲总数与下载进度，可直接从手机端触发电视端下载/重扫，下载完成后自动刷新热歌榜；`/api/v1/state` 增加 `catalog` 字段，新增 `/api/v1/catalog/download` 与 `/rescan` 接口。
4. **屏幕类型自动识别与手机竖屏适配**：新增 `DeviceProfile` 自动区分 TV / 平板 / 手机，TV/平板保持横屏，手机解锁方向并启用竖屏纵向布局，横竖屏切换动态重排；手机点歌页针对横屏矮屏做紧凑适配。
5. **曲库选择持久化与随时更换**：选择结果（路径、名称、最近使用列表）持久化保存，重启自动恢复；「设置 → 数据设置 → 本地曲库管理」与手机端「曲库」页均支持随时选择/更换曲库文件、切换历史曲库、下载与重置，导入按源文件独立命名不再互相覆盖。
6. **按 ABI 分别导出 APK**：云编译同时产出 `cwktv-vX.Y.Z-arm64.apk`（arm64-v8a）与 `cwktv-vX.Y.Z-armv7a.apk`（armeabi-v7a），各自携带完整 IJK SO 集合并单独签名校验。
7. **多曲库合并同时生效**：新增 `CatalogRegistry` 聚合引擎，可同时勾选启用官方 Muse 曲库与多个本地 `.db` 曲库；搜歌、歌星、语种、分类、排行和总数跨全部启用库合并，播放时按歌曲所属库精准解析直链，避免跨库编号冲突。电视端与手机端均支持勾选/取消/移除/切换，配置持久化。
8. **稳定性与 CI 护栏**：统一曲库操作互斥闸门、下载支持取消与版本绑定续传、官方库下载失败不丢失原有选择、重置数据库清除多库状态；引导卡与竖屏布局按屏幕尺寸自适应，目录扫描异步化并支持 SAF 免权限选文件；云编译恢复 `lintVitalRelease` 闸门，并严格校验签名指纹、ABI 纯净性与 versionCode 递增。
9. **v0.3.6 质量与性能优化**：跨库合并去重后统一分页与计数（修复深页空白和总数偏差）；播放直链缓存按「来源库|编号」隔离，杜绝跨库编号串歌；曲库连接加读写锁与增量打开，避免切库时全量重开；官方 Muse 曲库下载（含解压）支持取消，引导卡同步提供取消入口；手机端状态轮询与曲库管理弹窗降载，扫描目录规范去重；在线下载新版自动停用同来源旧版（保留文件可回退），多库并用时官方库仍按 30 天策略静默同步；清理旧单库死代码，签名密码支持 CI Secrets 注入，Release 校验改为比对真实 APK versionCode。
10. **v0.3.7 两库并用点歌修复与手机端直搜**：修复官方 Muse 与本地多聚曲库同时启用时，官方编号被误送多聚内置解析导致「下载失败，未加入已点」的问题——取址全链路传递 `Song.catalogPath`，本地库优先使用库内直链并按来源库隔离缓存，官方库严格走官方通道；手机端隐藏底栏「扫码点歌」、二维码浮层与设置中的二维码入口，顶栏和子页常驻「搜索」按钮，点击调用系统输入法即时搜歌并直接点播，也可进入完整搜索页；同时修复「已点/下载」页沿用上页分页状态导致「第2/1页」的显示残留。
11. **v0.3.7-build 电视端曲库管理遥控焦点与下载互斥修复**：本地曲库管理弹窗、选曲库文件弹窗、扫描结果列表的操作项改为统一遥控焦点填充（红→橙高亮）、打开弹窗自动把焦点移入首个操作项，并让弹窗 ScrollView 不再抢焦点、高度限制在屏幕内可滚动；曲库引导卡显示时自动把遥控焦点移入卡片、按钮具备焦点高亮、下载中/结束后焦点自动转移到可用按钮、隐藏时把焦点还给主界面，目录切换重建列表也会自动复位焦点；同时拆分「界面下载中」与「曲库互斥闸门」两个状态，修复下载/后台同步结束后互斥标志未复位导致「下载了 Muse.db 后另一个曲库无法下载/曲库操作进行中」的问题，下载完成统一复位并给被互斥挡下的操作明确提示。
12. **v0.3.7-build 客户端搜索与多曲库下载修复**：修复本地多聚曲库检索把 LIMIT/OFFSET 误当 WHERE 绑定参数导致 `Too many bind arguments` 被捕获后永远返回空的问题（搜歌、按歌手搜歌、按歌星搜歌、歌星全部歌曲四处均受影响），多曲库合并搜索恢复正常；客户端搜索/已点列表使用带来源库哈希的唯一歌曲标识并在歌曲持久化中保存 `catalogPath`，解决不同曲库同编号歌曲互相覆盖、点歌串库和删除错歌；手机端搜索切换曲库或下载完成后立即清空旧关键词缓存与热歌榜并重新拉取；曲库选库不再整库复制到私有目录，避免重复添加产生副本；曲库下载/切换/扫描/重载统一返回真实启动结果并纳入互斥（重载失败也会释放闸门），解决客户端点了「下载多聚曲库」看似成功却无反应、以及刚下载完立刻操作第二个曲库时互斥卡住的问题。
13. **v0.3.7-build 多曲库搜索内存溢出闪退修复**：多曲库合并检索单库读取上限由 120000 收敛到 2000（搜索/热歌/歌星/语种等多库聚合查询共用），避免搜索恢复返回结果后一次把官方库与本地库十余万首歌曲对象全部载入并缓存在 LRU 中，导致电视盒子堆内存溢出、界面卡死或 APP 直接闪退；常规客户端与电视端翻页检索不受影响。
14. **v0.3.7-build 歌曲搜索增强与手机端分类点歌**：本地多聚曲库歌曲检索改为对歌名及曲库自带拼音/首字母/全拼列做包含匹配（英文歌名中间词、拼音列也可搜到），不再仅按歌名前缀 GLOB；修复多聚虚拟分类歌单 `duoju_cat:*` 实际按热门返回、官方歌单被本地库热门歌曲污染的问题，并让未知官方歌单 ID 在本地库返回空；切库/下载完成后同步清空电视端浏览与搜索分页缓存，避免搜到旧曲库结果；新增手机端「分类」页与 `/api/v1/category/playlists`、`/api/v1/category/songs` 接口，可按官方分类/多聚曲库的热门、最新、语种、曲风分类浏览歌曲，支持分类内搜歌、分页加载与直接点歌。
15. **v0.3.7-build 歌星搜索修复与后台下载前台播放防卡顿**：歌星检索按 `singers` 表实际列动态拼装条件（缺拼音列时优雅回退到 `name`，GLOB 大小写双试），修复沿用歌曲表拼音列导致 SQLite 报 `no such column` 被吞、歌星搜索始终为空的问题；本地多聚曲库歌星搜索同时匹配歌手名与拼音列、拆单一歌多歌手字段，并与官方库按歌手名去重；按数字 id / 歌手名区分跨库取歌路径，避免本地歌星点开无歌或官方编号误命中本地库。下载侧将全局并行下载收敛到 2、单任务单连接、下载线程降优先级，前台点播取址走独立高优先级通道；进度回调按百分比与时间双重节流，状态库写盘与主界面刷新不再被高频回调压满，后台下载期间跳过邻页预热与下载页整页重建。
16. **v0.3.7-build 整体流畅度与遥控响应优化**：将 `persistRuntimeState()` 从主线程 400 次 `Song.toJson()/fromJson()` 深拷贝改为 O(n) 引用浅拷贝 + 低优先级 `stateIo` 异步序列化并合并排队（只保留最新快照），状态快照改为紧凑 JSON 输出，消除点歌/切歌/暂停/设置等遥控高频路径上的主线程长任务；500ms 播放轮询改为变化驱动——歌词行、进度条、时间文本仅在内容变化时写 View，均衡器按参数版本号下发，避免无意义的 View 重排与音频子系统 IPC；首页 3 张海报预解码缓存，消除每 5 秒大图解码引起的掉帧；下载回调中的 SQLite 写盘全部归位 `stateIo`，进度 UI 仅在下载页可见或前台等待该曲时按幅度/时间节流刷新，下载完成不再无条件重建当前页；头像加载与局域网 HTTP 服务线程统一降优先级，让位给遥控主线程与播放器解码。
17. **v0.3.8-build 电视端与手机端歌手搜索改进**：新增「歌名 + 歌手」综合检索 `searchSongsAny` / `searchSongAnyCount`（官方 Muse 库用 `EXISTS` 关联 `song_singer_relations` + `singers` 命中歌手及其拼音列，本地多聚库歌名与歌手/拼音列并列匹配），电视端「搜索点歌」弹窗、主搜索页、快搜页与手机端默认「歌曲」模式统一接入，输入歌手名（如「林俊杰」）即可搜出该歌手的全部歌曲，不再只匹配歌名；歌手拼音列探测扩展至 `name_cap/name_full/name_pinyin/pinyin/spell/initials/py/jp/abbr` 等常见命名并在曲库重载时重置缓存，缺列时优雅回退 `name`，兼容官方库与各类本地导出库；版本号升级至 0.3.8。
18. **v0.3.8-build 修复歌手搜索恒为空**：`singerKeywordCondition` 曾依赖 `PRAGMA table_info(singers)` 探测列，探测失败或返回空集时会拼出 `1=0`，使电视端歌星页、搜索点歌弹窗与手机端歌手搜索三条路径同时恒为空。现官方 Muse 曲库 `singers` 表的 `name/name_cap/name_full/name_trim` 固定列无条件纳入（探测为空才回退，探测成功仍用真实列以免给裁剪库引入不存在的列），并移除 `1=0` 分支、以 `name LIKE ?` 兜底，确保任何情况下按中文名、拼音首字母或全拼搜索歌手均可命中。
19. **v0.3.8-build 本地/多曲库拼音兜底**：本地多聚曲库（单独使用或与官方库混合）此前中文歌名/歌手搜索正常，但拼音简码检索依赖曲库自带拼音列，缺少该列时输「ljj」「yywn」搜不到「林俊杰」「一眼万年」。新增内置 4009 个常用汉字的拼音首字母映射 `PinyinInitials`，当本地库无拼音列时，歌名、歌手与歌星页搜索在拉丁关键词下自动用首字母映射兜底，并保留分页与计数同源；混合模式下由 `CatalogRegistry` 逐库委托后合并，官方库与本地库均生效。
20. **v0.3.9 搜索点歌弹窗歌手检索提速与修复**：定位到逐字搜索「搜索点歌」弹窗输入歌手名不出结果的根因——多曲库合并检索为凑齐 2000 行合并排序，对 71 万首官方库每次输入都做全表扫描（实测 3.5 秒/次，电视盒 ARM 上更久），慢查询在 IO 池堆积，结果迟迟不刷新。新增 `CatalogRegistry.searchSongsAnyQuick` / `hotSongsQuick` 首屏快速路径（逐库只取所需条数后合并，首屏 `offset=0` 自动命中），并将官方库歌手关联检索由相关子查询 `EXISTS` 改为非相关 `IN` 子查询（实测同结果耗时从 3.5s 降到 0.03~0.3s），覆盖综合检索、计数与手机端歌手模式；「搜索点歌」弹窗同时给出「歌星直达」行（点击直接进入该歌手歌曲列表），中文名、拼音首字母、全拼均即时命中；版本号改用三位版本 `0.3.9`，Release 不再附带 build 号。
21. **v0.4.0 应用内更新切换 GitHub Releases 与搜索再次提速**：`AppUpdateManager` 从自建 Gitea 切到 `api.github.com/repos/qfwc258/cwktv/releases/latest`，按设备 ABI 精准选择 `arm64`/`armv7a` 安装包，支持 HTTP Range 断点续传、重试与 1% 粒度进度，安装前校验 PK 头、包名与 versionCode；启动自动检查（6 小时限频）、设置页展示来源与包体积、更新日志、TV 弹窗焦点恢复与后台下载待安装提示一并补齐。搜索侧为中文检索引入 `name_trim` 前缀范围索引两阶段查询（一页未填满才回退包含匹配），官方库「林俊杰」0.33s→0.026s、「爱」0.73s→0.073s；聚合层计数改为逐库原生 `COUNT` 求和，快速检索加 LRU 缓存并缩短输入防抖。
22. **v0.4.1 重复曲库去重与曲库文件删除**：新增 `LocalCatalogDb.contentFingerprint`（文件大小 + 头尾各 1MB 的 MD5，毫秒级采样），在下载、导入、扫描与手动添加四条路径统一按内容指纹去重——相同版本或相同内容的曲库直接启用已有条目，不再重复下载几百 MB 或产生 `song_xxx_98ce46fc.db` 一类换名副本；`CatalogRegistry.deleteCatalog` 先关闭 SQLite 句柄再删除磁盘文件、临时残留、启用记录与历史记录，真正释放存储空间；电视端曲库管理弹窗与手机端「曲库」页均新增「删除文件」入口和二次确认（手机端 `/api/v1/catalog/delete`），同时修复手机端 `official://muse` 路径被误规范化导致无法勾选的问题。
23. **v0.4.2 全链路闪退加固**：新增 `KtvCrashGuard` 全局崩溃兜底，将崩溃堆栈落盘到 `cacheDir/crash/last_crash.txt` 并隔离后台线程未捕获异常（避免单个后台任务失败直接杀掉整个进程）；统一为所有业务线程池配置异常隔离；`AlertDialog.showForTv` / `Toast` 增加 Activity 销毁态与 `BadTokenException` 保护，堵住异步回调弹窗闪退；收敛内存占用（合并查询 LRU 24→8、远程歌曲缓存 500→200、头像 LRU 32MB→16MB、指纹采样块 1MB→256KB，切库/删库即时清空旧代次缓存），消除多曲库并用时的 OOM；消除 `orderQueue!![0]`、榜单数组下标、split 取首元素等空指针/越界隐患，并保护更新包安装调用。
24. **v0.4.3 切歌跳歌/未从头播放修复与首页改版**：修复切歌"跳两首"——`onCompletion` / `onError` 的异步续播回调携带 `playbackGeneration`，用户手动切歌后旧回调自动作废，避免与新歌推进叠加；`removeFromQueueByStableId` 优先按「id#来源库哈希」精确匹配，杜绝多曲库同数字 id 误删队列导致跳歌或重播；边下边播切本地播放一律从 0 秒开始（不再沿用在线流进度），解决"没从头开始播放"甚至一打开即跳歌。电视端首页右侧「新歌榜 / 戏曲 / 广场舞」由 5 秒轮播海报改为 3 张常驻固定推荐卡，各自可遥控聚焦直达并配底部渐变遮罩、圆角描边与副标题，统一 TV 焦点高亮与三列焦点链，整体首页视觉更有层次。
25. **v0.4.4 TV 端播放界面控制焦点默认切歌**：全屏播放控制条首次显示、按 OK/方向键唤起时，默认焦点由第一个按钮「返回点歌」改为「切歌」，避免误触退出播放；TV 端首页顶栏与曲库引导卡关闭后的默认焦点同样优先落到「切歌」，按 OK 即可切下一首。
26. **v0.4.5 首页推荐卡焦点、歌星取歌与拼音首字母检索修复**：① 首页「新歌榜 / 戏曲 / 广场舞」三张推荐卡为 FrameLayout，海报铺满遮住了父卡背景上的焦点高亮，新增随焦点/按下状态显示的半透明前景高亮层并显式锁定焦点归属与边界，遥控上下键可清晰移动聚焦；② 修复官方 Muse 库歌星下无歌曲——官方库 `singers.id` 为 UUID，此前仅按「数字 id」区分官方/本地库，导致 UUID 被当成歌手名做 `name LIKE` 恒空；改为官方库优先按 id 精确取歌、取不到再按名兜底，本地库按歌手名跨库取歌；③ 修复拼音首字母输入「没反应」——拉丁前缀 `GLOB 'L*'` 在 71 万首官方库上无法命中索引、单字母查询耗时约 82 秒阻塞 UI，改为 `>= 前缀 AND < 前缀+Unicode上界` 的索引范围扫描（单字母约 0.01s、兼顾大小写），歌名与歌手检索同步受益。
27. **v0.4.6 手机端点歌导致电视端闪退修复与稳定性加固、更新镜像**：① 手机端每秒轮询 state 且点歌瞬间并发多个请求，TV 端 `orderQueue` / `favoriteIds` / 搜索缓存被多线程同时读写，改为「主线程串行取不可变快照 + 同步集合 + 原子化缓存裁剪」，并给主线程消息分发（Handler.dispatchMessage）和播放器 Prepared/Completion/Error 回调加异常兜底，单点异常只落盘堆栈不终止进程；② 本地点歌 HTTP 服务由无界 cachedThreadPool 改为有界线程池（最多 4 线程 + 16 排队连接，超限回 503），避免请求风暴打爆电视盒内存；③ 裸线程统一纳入 `KtvCrashGuard` 异常隔离，崩溃日志保留最近多次历史；④ 应用内更新下载统一加 `https://gh-proxy.com/` 镜像前缀，镜像失败自动回退 GitHub 直连，兼容断点续传。
28. **v0.4.7 长时播放稳定性与崩溃诊断**：① 崩溃堆栈关键帧自动上报远程日志，同时保留 `cache/crash/last_crash.txt` 与 `crash_history.txt`，并新增局域网诊断接口 `http://<电视IP>:8765/api/v1/crashlog`，手机浏览器可直接查看最近一次崩溃堆栈；② 注册低内存回调，系统内存紧张时主动释放歌曲/歌词/头像/搜索缓存，降低电视盒被 LMK 回收概率；③ 补齐 `onDestroy` 中所有周期 Runnable 的移除与歌词定时器销毁保护，避免长时运行后定时器与内存累积。
29. **v0.4.8 点歌下载失败修复、本地曲库兜底与诊断页**：① 修复官方 Muse 点歌下载全部失败——内置 `ktv_api.js` 的 HOSTS 只剩单一失效源 `zk.ktv1.top:6677`，补齐为实测可用的多源（`w.w345.my:66`/`z.w345.my`/`b.sktv.top`/`desktok.top`）并让旧单源缓存自动失效；原生兜底 `SongUrlResolver` 的 `VER/VN` 与 JS 对齐为 `4 / 4.100.5.11121504`、同步多源动态排序，并识别风控 403 弹换 IP/切本地库提示；② 加固本地多聚曲库独立取址通道（与 Muse 完全解耦）：缓存有效期 10 分钟→60 秒、下载失败重试前强制刷新 `auth_key` 链接、`40002 歌曲已下线` 直接跳过不反复重试；官方源连续取不到地址时弹窗提供「一键切到本地曲库 / 下载本地曲库」降级入口，确保 Muse 不可用时本地库仍可点歌；同时优化多曲库合并为「按库交错轮询」（原按 playCount 全局排序时官方库热度分值远高于本地库，本地歌曲全被挤到队尾），使首页歌星、歌名、排行榜、分类、新歌榜、歌星直达等所有入口从第一页起就均衡包含本地曲库歌曲，即便 Muse 可用本地库也一样能用；③ 新增局域网诊断页 `http://<电视IP>:8765/api/v1/diag`，手机浏览器直接查看最近 25 条取址/下载/校验失败明细（阶段、原因码、歌名编号、来源库、请求源、HTTP 码）、JS 桥与多源状态、已启用曲库状态，定位失败不再盲改；④ `KtvJsBridge` 热更新缩至 5s/8s 短超时，避免不可达源长期占用线程。
30. **v0.4.9 本地曲库全入口可用（排行榜/首页/搜索/分类）**：定位到本地曲库「加载了却用不了」的三处断点并彻底打通——① **搜索与热歌首屏快速路径**（`searchSongsAnyQuick`/`hotSongsQuick`/`searchSongsBySingerKeyword`）此前仍按 `playCount` 全局排序，官方库热度分值可达 21 亿而本地库仅几千，本地歌曲永远沉底搜不到；改为逐库限量后按库 1:1 交错轮询去重，TV 搜索弹窗、快搜页、手机端搜索与热歌、广场舞关键词歌曲首屏即均衡出现本地歌曲。② **官方榜单/歌单注入本地主题歌曲**：新增 `MuseDatabase.playlistNameById` 与 `LocalCatalogDb.themeSongs`/`searchThemeSongs`（按榜单/歌单名解析新歌/热歌/戏曲/广场舞/红歌/民歌/语种/分类等主题），`CatalogRegistry` 在 `rankSongs`/`songsInPlaylist`/`searchSongsInPlaylist` 及对应计数中对官方 ID 反查名称并注入本地同主题歌曲，与官方结果按 1:1 交错，排行榜、新歌榜、戏曲、广场舞及各分类歌单均含本地曲库内容且分页与总数同源。③ **本地主题虚拟歌单与剧种分组**：`LocalCatalogDb` 新增 `duoju_theme:*` 主题歌单（按库内实际有歌才生成卡片）、「戏曲」标签组按黄梅戏/京剧/粤剧等剧种生成等价歌单卡片、分类检索词面未命中时按主题补卡，与官方歌单交错展示；切库/下载后同步清空电视端浏览分页与手机搜索缓存。版本号升至 `0.4.9`。
31. **v0.4.10 按多聚原生库结构重写本地曲库读取（歌名/歌星/分类/排行/语种全可用）**：v0.4.9 仅打通了聚合层的交错合并，但 `LocalCatalogDb` 仍把多聚 `song_V3.3.4.db` 当成「单表通用曲库」读取，忽略了其规范化多表结构，导致歌星、分类、排行、语种实际读不出——① **歌星列表改读 `singer` 表**：多聚 `song_singer` 关联表为空、`song.singer_names` 存的是歌手名字符串，此前从 `song` 表 `DISTINCT singer_names` 且按字面排序（首屏全是 `&TEAM`/`.lanwj` 等符号名），并对「大陆男/港台女/中国组合」等细分分组直接返回空；现改读原生 `singer` 表（27655 位歌手，含 `acronym`/`form_id`/`region_id`）与 `singer_form`/`singer_region` 字典表，按 `singer.id` 热度序展示（周杰伦/凤凰传奇/郑源…），完整支持全部/大陆男/大陆女/港台男/港台女/中国组合/外国组合分组，拼音首字母走 `singer_acronym_index` 索引、中文名走 `singer_name_index`；② **歌名与歌手拼音索引命中**：`song.acronym`（歌名拼音首字母）纳入拉丁检索并命中 `song_acronym_index`，歌曲内歌手拼音检索改由 `singer.acronym` 定位歌手名后在 `song.singer_names` 精确匹配，取代 60000 行内存首字母扫描；③ **分类/曲风/排行打通**：`song.type_id` 是整数外键，此前对整数列 `LIKE '%戏曲%'` 永不命中，现经 `song_type` 名称表映射为 `type_id IN (...)`，戏曲/黄梅戏/舞曲/广场舞等主题歌单与官方榜单注入真正命中本地歌曲；45 个细分曲风生成 `duoju_type:*` 歌单卡片并按 1:1 交错展示；④ **语种与状态过滤**：本地 `song_language` 13 个语种纳入语种入口与 `songsByLanguage`，`song.status=1` 过滤下线/无版权歌曲使列表与计数一致，歌曲分类显示由数字外键转为中文曲风名。版本号升至 `0.4.10`。
32. **v0.4.11 首页字段名随曲库真实字段而变**：歌名、歌星内容已按曲库字段读出后，首页其余栏目名称此前仍写死为官方 Muse 库主题（右侧三张推荐卡 XML 写死「新歌榜/戏曲/广场舞」、歌手分类写死「大陆/港台/外国/中国/男/女/组合」、本地榜单仅「热门排行/最新曲库」两虚拟名、戏曲剧种用硬编码数组），换用本地多聚库时栏目名与曲库自身字段体系对不上。现新增字典抽象层 `CatalogFields`/`CatalogHomeCard`：① **官方库 `MuseDatabase.fields()`** 从 `singer_areas`/`singer_types`/`playlists(type=2)`/`tag_groups`/`song_langs` 及戏曲组真实 tags 生成歌手分组、榜单、标签组、语种、剧种与三张真实主题卡；② **本地库 `LocalCatalogDb.fields()`** 从 `song_category`/`song_type`/`song_language`/`singer_region`/`singer_form` 生成同结构字典，戏曲剧种改由 `song_type` 戏曲大类动态读取（替代硬编码 `OPERA_GENRES`），本地 `rankPlaylists()` 也改用真实大类+曲风名（仅保留库内确有歌曲者）；③ **`CatalogRegistry.fields()`** 按 1:1 交错合并所有启用曲库字典并缓存（`cacheEpoch` 切库即失效），每库只读取一次 `fields()` 避免重复 COUNT；④ **首页数据驱动**：三张推荐卡 TextView 加 ID，曲库就绪后异步刷新标题/副标题/点击目标（`openHomeBannerTarget` 按 `CatalogHomeCard.action/param` 分派 rank/tag_group/keyword，不再写死三分支），`showSingers()` 分组按钮遍历真实字典并兼容「国外/外国」别名，快速入口「语种点歌/热门排行」副标题同步拼真实语种与榜名。纯本地模式完整显示多聚库真实分类/剧种/舞曲主题，官方+本地并用时 1:1 交错各显其名。版本号升至 `0.4.11`。
33. **v0.4.12 本地曲库首页无歌曲根治与云编译更新说明精简**：真机 `song____.db_e57d8b04.db` 显示 36 万首却在首页歌星/排行榜/歌曲列表全空，根因是不同版本多聚库列名与筛选语义不一致——`selectSql()` 找不到标准歌名列会拼成 `'' AS t`、`query()` 逐行跳过空歌名，而 `songCount()` 只数行仍能显示几十万首。① **数据驱动列探测**：`LocalCatalogDb.loadColsLocked()` 在标准别名归一化之外增加真实数据采样（文本列前 30 行非空率），按列类型/名称特征/非空率推断歌名与歌手列并写入规范别名，兼容 `name/song/song_name/歌曲名` 与 `singer_names/artist/歌手` 等异版本命名；② **状态列与歌手表自愈**：`detectStatusUsableLocked()` 用真实数据判定 `status=1` 是否为「可点播」语义，避免异版本库被全表过滤空；`loadSingerMetaLocked()` 不再强制 `singer.acronym`，并对 `singer` 表歌手名/地区/性别列做别名归一化；`orderByHot()` 与 `selectSql()` 热度列对齐并补齐 `local_heat`；③ **首页歌手分类动态化**：新增轻量 `singerGroups()`（只读地区/性别字典、不跑 COUNT，可主线程直读），`MainActivity.loadSingers()`/`singerFilter()` 改为跟随曲库真实字典并兼容旧组合标签，不再写死「大陆男/大陆女/港台男/港台女」；④ **诊断页增强**：`/api/v1/diag` 增加「本地曲库表结构与首屏自检」，输出真实表名、列识别、首行歌名样例与 hotSongs/singers/rankPlaylists 命中数；⑤ **云编译 Release 说明**：workflow 改为只提取当前版本对应的一条更新说明，不再带出 README 中的全部历史版本条目。版本号升至 `0.4.12`。
34. **v0.4.13 首页推荐卡官方保底 / 同名歌曲跨库直链优先兜底 / 去掉 2000 读取上限**：① **首页推荐卡（官方+本地并用）**：官方 3 张推荐卡保底显示，不再被本地卡片按 1:1 交错占位；本地曲库推荐卡另开一行「本地推荐」入口行（点开列出本地推荐卡，选中进对应主题；纯本地模式仍直接用本地 3 张）；② **同名歌曲跨库只留一条**：合并去重时优先能直接播的版本（本地文件 > 本地直链 > 本地库 > 官方需取链），被挤掉的其他库版本记作兜底备选——首选取链/下载失败时自动切换到其他库的同名版本重试；③ **彻底去掉 2000 隐性上限**：跨库合并由「每库一次读 2000 条再合并」改为按页取 + 游标增量合并（翻到哪页取到哪页，逐库 1:1 交错去重顺序保持不变），搜索/榜单/分类/歌星/歌单的计数同步取消 2000 截断，改为逐库真实 COUNT 求和，深页不再空白、总数与实际列表一致。
35. **v0.4.14 多聚本地曲库升为主力 / TV 遥控选歌修复 / 异版本 DB 兼容加固**：① **主次对调（本地 2 : 官方 1）**：用户明确 Muse 源经常抽风，改为多聚本地曲库为主力、官方 Muse 仅作兜底——`CatalogRegistry` 引入 `sourceWeight()`，所有歌曲/歌手/榜单/字典交错（PagedMerge、mergedSongs、mergedRows、quickInterleave、quickSongs、searchSingersQuick、interleaveStringLists）统一按本地 2 条、官方 1 条加权；启用源本地排前、官方排后；首页三张推荐卡改为本地 3 张保底、官方推荐另开备用行；首启引导 `CatalogGuideView` 主推「下载多聚曲库(主力)」；曲库管理摘要标注「多聚本地为主(2:1) · 官方兜底」。② **方案 C·多聚 DB 兼容加固**：`detectTable()` 排除全部辅助/字典表并按列完整度+行数打分选主表；`orderByHot()` 对齐多聚 `CAST(col AS REAL) DESC, rowid ASC` 保证同热度分页稳定；`LANG_FALLBACK` 更正为真实多聚库 ID 映射（1藏语/2国语/3韩语…）；歌手地区/性别按 Core 归一化（内地→大陆、国外/欧美→外国等）并保留原值别名；兼容 `singers` 表、`SINGER_SPLIT` 补 `&+`、条件性识别头像列与 `global_confs.cdn_path`；无字典表时从文本分类列回退；LIKE 关键词转义 `%`/`_` 防全表误命中。③ **方案 D·TV 遥控选歌修复**：子页列表就绪时若焦点悬空则主动落到首行歌曲；移除首页方向键「反向焦点反弹」逻辑，四向导航全交由 `nextFocus*` 焦点链；首页默认焦点由「切歌」改落到选歌入口（歌名→排行榜→本地）。版本号升至 `0.4.14`。
36. **v0.4.15 曲库管理内置真机表结构自检**：针对真机本地曲库「曲库管理显示几十万首、首页歌星/排行榜/歌曲列表全空」的问题，在「本地曲库管理」弹窗内新增「曲库自检诊断」区块（IO 线程读取、可长按复制），直接输出真机库的真实歌曲表名、全部原始列及类型、识别到的编号/歌名/歌手/热度列、status 语义、与首页完全一致的实际查询 SQL 及命中行数/SQL 异常、status=1 计数、singer 表与字典表状态；同步增强 `/api/v1/diag` 输出，便于按真机真实列名一次定位并修复剩余兼容差异。版本号升至 `0.4.15`。
37. **v0.4.16 真机诊断定位列识别假阴性与歌星分组回退修复**：v0.4.15 真机自检显示 `song` 表 `name`/`singer_names`/`temperature`/`status`/`url` 等标准列齐全、`status=1` 达 34 万首、字典表全部存在，但首页仍报「歌名=缺失 / 歌手=缺失 / hotSongs=0」——根因是列识别依赖前 30 行采样与打分，在异版本 `status` 语义或前若干行空值下把标准列误判为缺失。① **结构优先绑定标准列**：`loadColsLocked()` 在 `PRAGMA` 读出真实列后，无条件按真实列名把 `number/id`、`name`、`singer_names`、`temperature`、`url`、`language_id`、`type/type_id`、`acronym`、`local_heat`、`status` 直接写入规范键，不再依赖采样环节，彻底消除「列明明存在却判缺失」的假阴性。② **歌星分组回退**：无 `singer` 表的单表库在带地区/性别分组参数时不再直接返回空列表，改由 `song.singer_names` 去重兜底，避免歌星页全空。③ **自检增强**：诊断首行显示 `版本：v0.4.16` 与「规范列映射」明细，并新增「原始行采样」（直接按真实列名读 `status=1` 前 3 行歌名/歌手），一步区分「列识别失败」与「源数据为空」。版本号升至 `0.4.16`。
38. **v0.4.17 列映射半初始化空状态根治（真机诊断锁定真正根因）**：v0.4.15 真机自检显示 `song` 表 25 列全部可读（含 `name`/`singer_names`/`number`/`temperature`/`status`/`url`）、`status=1` 达 34 万首，但「识别：编号=rowid 歌名=缺失 歌手=缺失」「首页查询SQL」拼成 `'' AS t, '' AS s`，`hotSongs=0`——根因不是列名差异，而是 `cols` 列映射处于**空 HashMap** 的半初始化状态（`tryOpen` 中 `loadColsLocked()` 未完整落盘，而旧 `isOpen()` 仅看数据库句柄就放行了该实例，导致 PRAGMA 能读出列、查询却全判缺失）。① **拒绝半初始化实例**：`tryOpen()` 中列映射/字典加载一旦异常，立即关闭句柄、清空 `cols`/`useStatus` 并返回失败，不再留下「句柄打开但列映射为空」的实例；② **查询时自愈守卫**：`col()` 检测到 `cols` 为空即按当前已打开句柄的 PRAGMA 真实列即时重建（并同步重建歌手表元数据），`diagSchema()` 也先自愈再输出，首行标注「列映射已自愈重建」与 `版本：v0.4.17`，确保任何路径进入首页都能读到歌名歌手；③ **PRAGMA 空返回兜底**：`loadColsLocked()` 在 `PRAGMA table_info` 返回空时改用 `SELECT * LIMIT 1` 的 `Cursor.columnNames` 获取真实列名，排除个别只读/异版本 SQLite 库 PRAGMA 异常。版本号升至 `0.4.17`。
39. **v0.4.18 TV 曲库引导弹窗焦点锁 + 下载后本地库可用性修复**：① **弹窗焦点链**：`CatalogGuideView` 为「收起 / 下载多聚曲库 / 官方曲库 / 选择曲库文件 / 重新扫描曲库 / 取消当前下载」6 个按钮建立封闭的显式 `nextFocus*` 2×2 网格与边界自环，焦点不再跳出浮层跑到背后主界面；`MainActivity.dispatchKeyEvent` 增加守卫，引导卡可见且焦点不在卡内时，方向键/确认键先主动落焦到卡内；`showCatalogGuide()` 每次显示都校验焦点并补焦。② **打开可用性与列映射解耦**：v0.4.17 的「拒绝半初始化实例」把 `loadColsLocked()` 异常误判成「整个库打不开」，与下载时 `validateDb()` 能数出歌曲的结论冲突，导致「多聚本地库下载完仍提示不可用」；现改为只要句柄/表/行数正常即判打开成功，列映射异常时用 `bindMinimalColsLocked()` 直接按 PRAGMA 真实列绑定规范键兜底，并由 `ensureColsUsable()` 自愈重建（加 1 秒节流）；③ **启动/下载重载重试**：`initializeDatabase()` 与 `reloadDuojuCatalog()` 首次打开失败时强制 `CatalogRegistry.reload()` 重建聚合引擎再试一次，避免下载刚落盘或重启瞬间的瞬时失败误报「不可用」。版本号升至 `0.4.18`。

21. **v0.4.0 应用内更新切换 GitHub Releases + 全链路搜索提速**：`AppUpdateManager` 更新源由自建 Gitea 切到本仓库 GitHub Releases API，按设备 ABI 精准匹配 `arm64`/`armv7a` 安装包，支持 HTTP Range 断点续传、失败重试（3 次）、安装包包名与 versionCode 校验（防错装/降级）及友好网络错误提示；应用内更新功能同步完善：启动自动检查（6 小时限频）、设置页「应用更新」显示 GitHub 来源与体积、更新日志摘要展示、下载进度与「后台下载」（下载完成后记为待安装包，下次进入应用继续提示安装）、弹窗 TV 焦点与关闭后焦点恢复。搜索提速方面：官方 Muse 库中文检索由 `LIKE '%..%'` 全表扫描改为「`name_trim` 前缀范围索引 + 歌手 `IN` 子查询」两阶段快速路径（实测 0.0002~0.04s，比全表扫描快 5~10 倍，一页不足再回退包含匹配不漏结果）；`CatalogRegistry` 计数改为逐库原生 COUNT 求和（取代构造 2000 个 Song 对象合并），歌星/歌手关键词首屏走逐库限量快速路径并为快速检索与拼音兜底加 LRU 缓存，键盘搜索防抖 350ms→200ms、手机端 280ms→180ms。版本号按三位版本升至 `0.4.0`。

> **发布源说明**：本仓库（`qfwc258/cwktv`）为改进版的唯一发布源，沿用原 `signing/kj.keystore` 签名与自动云编译；`/workspace/maidong-ktv` 仅为本地改造工作副本，每次发版前单向同步并做 `diff -rq` 一致性校验。

## 🎤 这是什么

**麦动 KTV** 是一套跑在 Android TV / 电视盒子 / 横屏一体机上的**本地 KTV 点歌应用**：电视负责出画面与声音，手机扫一下屏幕上的二维码就变成点歌台 —— 不用机顶盒、不用点歌机、不用另买曲库硬盘。

- **电视端**：遥控器方向键 + 确认键走完全程，点歌 → 排队 → 下载 → 播放 → 切歌，全程不碰鼠标。
- **手机端**：同一局域网内打开内置网页，搜歌、点歌、置顶、切原伴唱、调均衡器，比遥控器打字快十倍。
- **曲库**：接官方 Muse 曲库同步，歌名、歌手、语种、分类、热门榜都是现成的，落地到本地 SQLite，断网也能翻。
- **播放**：IJK 内核优先硬解，边下边唱不卡顿，片头、原伴唱、音轨切换按 KTV 习惯做全。

一句话：**把「KTV 包厢」搬回客厅，只花一台电视的钱。**

> **仓库说明**：主仓在 [Gitee](https://gitee.com/weishilong/maidong-ktv)，本仓库为 GitHub 同步镜像，代码与标签保持对象级一致。
> **内容框架来源**：[gitee.com/yangyachao-X/maidong-ktv](https://gitee.com/yangyachao-X/maidong-ktv) —— 本项目在其界面与功能框架基础上，用 **DSH（DeepSeek Harness）** 重写了内核与数据源（曲库同步、歌曲源接入、设备认证、风控应对、远程日志、广告拦截）。

## ✨ 为什么值得一试

| | |
|---|---|
| 🖥 **双端联动** | 电视出画面，手机点歌；已点 / 已唱 / 正在唱实时同步，多人抢麦不打架 |
| 🎮 **遥控器优先** | 焦点环、方向键导航、长按快捷操作全链路适配，老人小孩都会用 |
| ⏱ **边下边唱** | 已下载直接入队；未下载的后台下载，完成后自动接上队列，不打断当前这首歌 |
| 🎚 **原唱 / 伴唱** | 一键切音轨，切换时保留播放进度与暂停状态，不用从头再来 |
| 📚 **官方曲库** | Muse 增量同步 + 本地 SQLite，断网也能翻歌单、看收藏 |
| 🧩 **按 ABI 双包发布** | 分别导出 `arm64-v8a` 与 `armeabi-v7a` 独立 APK，老盒子新电视都能装 |

## 🕹 功能总览

### 点歌与检索
- 首页聚合**热门排行、新歌、歌名、歌星、常唱、收藏、分类、本地歌曲**入口。
- 全网检索 + 本地过滤，支持语种筛选、分页浏览、首字母键盘快搜。
- 歌星页按头像标签分类，进歌手主页直接看 TA 的全部曲目。
- 支持**批量点歌、置顶、收藏 / 取消收藏**，已点列表可调整顺序。

### 播放与演唱
- IJK 播放器负责本地与下载歌曲，小窗与全屏无缝切换，翻页点歌不断流。
- 播放 / 暂停 / 切歌 / 重唱 / 进度拖动，全部遥控器可达。
- **原唱 ↔ 伴唱**实时切换，音轨状态跟随暂停恢复。
- 片头信息、播放提示、暂停常驻提示按大屏观看距离重新排版。
- 内置均衡器，以及画面比例、自动全屏、音画同步等偏好设置。

### 手机点歌（局域网）
- 电视端启动本地 HTTP 服务并生成二维码，手机扫码即用，**无需安装 App**。
- 手机端可搜歌、点歌、切歌、切原伴唱、调均衡器、查看已点队列。
- 与服务端同源，操作结果与电视端界面**实时互相同步**。

### 曲库、更新与运维
- **曲库**：官方 Muse 同步（RSA 登录 + 增量文件校验），不再依赖代码仓库托管数据库文件。
- **应用更新**：以 Release 标签作为版本号，发现更高版本时提示下载安装。
- **接口热更新**：歌曲接口逻辑独立在 `assets/mobile/ktv_api.js`，可不重新打包下发兼容版本。
- **远程日志**：异常可上报，便于定位线上设备问题（设置中可关闭）。

## 🧱 架构一览

```
┌──────────────────────── 电视端 (Android TV) ────────────────────────┐
│  MainActivity ── 焦点 / 导航 / 播放编排                              │
│      ├── SongLibrary · MuseDatabase ── 本地曲库 (SQLite)             │
│      ├── SongOkDownloadManager ── 下载队列 · 断点续传 · 边下边唱      │
│      ├── KtvVideoView (IJK) ── 解码 / 渲染 / 音轨切换                │
│      └── LocalRemoteServer ── 局域网 HTTP 服务 + 二维码              │
└──────────────┬──────────────────────────────────┬──────────────────┘
               │ Muse 曲库同步 (RSA)               │ 局域网扫码
        ┌──────▼────────┐                  ┌──────▼─────────┐
        │ 官方曲库服务   │                  │ 手机浏览器      │
        └───────────────┘                  │ (点歌台 / 遥控) │
               │                           └────────────────┘
               │ 取播放地址（签名 + token）
        ┌──────▼────────┐
        │ 歌曲源 / CDN   │──→ .ts 视频流 ──→ 下载 → 校验 → 播放
        └───────────────┘
```

## 📥 下载与安装

**方式一：装现成 APK**

到 [Releases](https://github.com/ktv668899/maidong-ktv/releases)（或 [Gitee Releases](https://gitee.com/weishilong/maidong-ktv/releases)）下载最新 `.apk`，U 盘拷到电视安装，或用 adb：

```bash
adb connect 192.168.1.x:5555            # 电视需先开启「网络调试」
adb install -r maidong-ktv-release.apk
```

**方式二：自己编译源码** —— 见下一节。

> 首次启动需联网完成曲库初始化（视网络数十秒到数分钟）；之后断网也能浏览已同步的歌单。

## 🔧 从源码编译

### 环境要求

| 项目 | 要求 |
|---|---|
| JDK | OpenJDK **17** |
| Android SDK | `compileSdk 35` · `minSdk 21` · `targetSdk 25` |
| Gradle | 使用仓库自带 wrapper（**8.13**），无需单独安装 |
| 系统 | Linux / macOS / Windows 命令行均可 |

```bash
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_SDK_ROOT=$ANDROID_HOME
yes | sdkmanager --licenses > /dev/null
sdkmanager "platforms;android-35" "build-tools;35.0.0" "platform-tools"
```

### 配置签名

`app/build.gradle` 默认读取**仓库上一级目录**的密钥文件：

```groovy
storeFile file("../../ktv_keystore.jks")
storePassword "123456"
keyAlias "ktv"
keyPassword "123456"
```

没有密钥就自己生成一份，或临时把 `signingConfigs.release` 换成 `signingConfigs.debug`：

```bash
keytool -genkeypair -v -keystore ../ktv_keystore.jks \
  -alias ktv -keyalg RSA -keysize 2048 -validity 10000 \
  -storepass 123456 -keypass 123456 \
  -dname "CN=Maidong KTV, OU=Dev, O=Maidong, L=Beijing, ST=Beijing, C=CN"
```

### 编译与安装

```bash
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64   # 按本机实际路径调整
./gradlew assembleRelease
adb install -r app/build/outputs/apk/release/app-release.apk
```

产物为已签名 release APK，内含 `armeabi-v7a` 与 `arm64-v8a` 双 ABI。

## 📁 目录结构

```
maidong-ktv/
├── app/
│   ├── src/main/java/com/local/ktv/
│   │   ├── MainActivity.kt            # 主界面 / 播放 / 下载编排
│   │   ├── MuseDbSync.kt              # 官方曲库同步
│   │   ├── MuseDatabase.kt            # 曲库访问（SQLite）
│   │   ├── SongOkDownloadManager.kt   # 下载队列 · 断点续传
│   │   ├── LocalRemoteServer.kt       # 手机点歌 HTTP 服务
│   │   ├── KtvJsBridge.kt             # JS 桥（HTTP / RSA / 热更新）
│   │   └── player/                    # IJK 播放器封装 · 音轨切换
│   ├── src/main/assets/mobile/        # 手机点歌页（HTML / CSS / JS）
│   ├── src/main/jniLibs/              # IJK 双 ABI so
│   └── src/main/res/                  # 资源 / 证书
├── tools/                             # 辅助脚本
└── build.gradle / settings.gradle / gradlew
```

## ❓ 常见问题

| 现象 | 处理 |
|---|---|
| 曲库初始化失败 | 确认电视能访问 `mconn.cherryonline.cn`；设置页提供「重置数据库」 |
| 点歌提示 403 / 拿不到播放地址 | 多为歌曲源对陌生出口 IP 的试用窗口到期，重启光猫更换公网 IP 后恢复 |
| 热更新脚本不生效 | 远端 `ktv_api.js` 必须保留 `KTV_BRIDGE_API: 8` 标记，否则内置版本优先 |
| 安装报 `NO_MATCHING_ABIS` | 用的是裁剪过 ABI 的包；本项目已同时打包 v7a 与 arm64 |
| 想改签名 / 精简 ABI | 编辑 `app/build.gradle` 的 `signingConfigs` 与 `ndk.abiFilters` 后重编 |

## 📜 许可与声明

本项目**完全免费、公开源码**，仅供个人学习与技术交流。完整条款见 [LICENSE](./LICENSE)，要点：

- **禁止任何形式的营利性使用**：不得打包售卖、硬件预装、收费技术支持，或以本软件承接商业 KTV 运营。
- **二次分发须保留本协议与原作者信息**，衍生版本同样必须免费、开源、禁止商用。
- **如果您是付费买到的本软件，说明您被骗了**，请立即向平台举报并申请退款。
- 本项目基于上游「[麦动 KTV](https://gitee.com/yangyachao-X/maidong-ktv)」的界面与功能框架改造，内核与数据源部分重写；上游框架版权归原作者所有。
- 歌曲、MV 及曲库内容版权归各版权方所有，请遵守所在地区法律法规。

## 🙏 致谢

- 上游框架作者 [yangyachao-X](https://gitee.com/yangyachao-X) 提供的界面与交互基础
- [IJKPlayer](https://github.com/bilibili/ijkplayer) 提供的播放内核
- 所有提交 Issue、反馈机型兼容问题的使用者

<p align="center"><sub>如果这个项目帮你在客厅唱上了歌，欢迎点个 ⭐ Star</sub></p>
