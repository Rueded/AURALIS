# Changelog / 更新日志

## v15.1

- **音频 DSP 增强**：新增耳机 **Crossfeed 交叉馈电声场**（扬声器角度 30°–180° / BS2B / Chu Moy / Jan Meier，Bit-Perfect/DoP 自动直通）；PEQ 升级支持 **高低频搁架端 (Shelf Ends)** 与真实 Biquad 叠加频响曲线。
- **播放器与系统生态**：新增 **OLED AOD 息屏时钟模式**（全屏一键入口 + 系统 `DreamService`）；新增 **Flyme / SuperLyric 状态栏歌词广播**；支持 **黑胶盘面旋转搓盘调进度**。
- **Smart Mixes & 标签安全**：扩展至 **12 套智能歌单**（含每日灵感混音、随心漫游电台），支持 **「换一批」重抽**与单曲 **「移出/不喜欢」**（可一键恢复）；标签编辑器支持 **「仅改曲库显示（不改原文件）」** 并开放 DSD/CUE 曲库编辑。
- **稳定性与体验修复**：补全 R8 Gson Keep 规则与容错修复 Nearby 闪退；消除 Song Info 弹窗背景回弹；修复手机全屏顶栏设备胶囊与 `<` 展开栏碰撞；Network Sources 返回正确回到连接与同步页；Drive 备份不再同步倍速。

---

## v15.0

### 发烧解码、网络音源与局域网投屏
- **APE & FFmpeg 软解扩展**：集成 `org.jellyfin.media3:media3-ffmpeg-decoder` 与纯 Java Monkey's Audio 解码器（`jmac` + `ApeExtractor`），新增 `.ape` 发现、播放、精确 Seek 与高采样 ALAC 自动 FFmpeg 软解路由，同时完整保留 DSD (DoP)、CUE、PEQ 与 USB Bit-Perfect 链路。
- **网络音源接入**：新增 Subsonic / Navidrome / OpenSubsonic、Jellyfin / Emby 与 WebDAV 服务器配置、目录浏览、搜索及在线直串播放，自动为需要鉴权的流媒体注入请求头并支持断点 Seek。
- **DLNA / UPnP 局域网投屏**：在「音频输出设备」切换面板集成 SSDP 组播扫描与 `AVTransport:1` SOAP 推送控制，支持将本地无损或网络音源直接投屏到电视、数播、功放及音响，并支持 HTTP Range 字节范围跳转与播放/暂停/停止控制。
- **动态智能歌单**：歌单页新增实时规则生成的「最近添加」「无损 / Hi-Res」「最多播放」「尘封佳作」智能混音，并支持一键转存为自定义歌单或导出 M3U8。

### 性能、架构与工程可靠性升级
- **64KB 轻量头文件检查器 & 封面 MD5 去重**：新增 [AudioHeaderInspector](app/src/main/java/com/auralis/app/AudioHeaderInspector.kt) 快速解析 FLAC / WAV / APE / ALAC / MP3 音频头与 Vorbis/ID3 标签，跳过冗余 `jaudiotagger` 扫描；补全后备路径真实位深获取；升级 `CoverArtCache` 按封面内容 MD5 去重存盘，消除同专辑重复写盘。
- **ART Baseline Profile**：内置 `baseline-prof.txt` 与 `androidx.profileinstaller`，对冷启动、5000+ 行大界面滑动与实时音频 DSP 热路径进行 AOT 预编译。
- **全局崩溃日志收集与安全隔离页**：新增 `CrashLogger` + 独立 `:crash` 进程崩溃报告页 `CrashReportActivity`（整合 Android 11+ `ApplicationExitInfo`），支持本地完整堆栈复制、导出与分享。
- **局域网传输鉴权与权限收敛**：`AuralisServer` 全端点接入恒定时间 Token / 6 位配对 PIN 鉴权（DLNA 会话采用独立加密随机会话路由）；`MANAGE_EXTERNAL_STORAGE` 与 `SYSTEM_ALERT_WINDOW` 彻底收敛为可选增强权限，支持持久化 SAF 授权目录补充扫描；`SyncManager` 重试逻辑全面迁移为非阻塞协程 `delay`。
- **代码架构拆解 & Release 优化**：引入 `LibraryViewModel`、退役 `HomeScreenPatches.kt`，将巨型文件模块化拆分为 `HomeComponents`、`HomeDialogs`、`PlayerSupportingComponents` 与 `PlaybackVisualizerSink`；发布版开启 R8 混淆与资源压缩并补齐 Keep 规则；Room 开启 `exportSchema = true`；补齐自定义控件 TalkBack 无障碍调节语义与队列无障碍排序动作。

---

## v14.0

### 音频输出、EQ 与发烧核心体验
- **音频输出设备面板 & 路由切换**：主页侧栏/顶栏及全屏播放器顶栏设备胶囊统一打开专属磨砂玻璃「音频输出设备」面板，展示实时采样率/位深能力与 Bit-Perfect 状态，支持在 `自动（系统默认）` 与已连接的 `USB DAC`、`蓝牙音频`、`有线耳机`、`扬声器` 之间直接切换，并提供 Android 14+ 系统媒体输出切换器入口与 EQ 直达按键。
- **按输出设备自动切换 EQ**：支持为不同耳机/USB DAC/蓝牙设备独立绑定 10 段参数均衡器（PEQ）曲线，切换或接入设备时自动加载并支持随 Google Drive 云备份同步。
- **Signal Path 音频通路拓扑与详情完善**：音质弹窗新增 `音源输入 → DSP 处理 → 硬件输出` 通路拓扑；完整恢复歌曲详情弹窗系统栏自适应高度，确保 Spek 全曲频谱图完整显示；本地换封面与联网重抓封面收拢至统一入口。
- **蓝牙 / 车载实时歌词（AVRCP）**：支持将当前歌词通过媒体会话元数据实时推送至兼容的蓝牙耳机与车载屏幕。
- **通知栏播放模式完整同步**：通知栏播放模式按钮与播放器保持一致，支持 `顺序播放 → 列表循环 → 单曲循环 → 随机播放` 四态循环。

### 曲库、平板横屏适配与 120Hz 流畅度重构
- **平板大屏全高侧栏 & 实时横竖屏过渡**：改用实时容器尺寸检测（摆脱部分设备 `LocalConfiguration` 横竖屏冻结问题），横屏启用 `216dp` 融合式全高侧栏（支持单击「全部歌曲」定位当前播放曲目、双击回到列表顶部）与平滑缩放/展开过渡动画，Mini Player 居中停靠在右侧工作区底部。
- **双栏 Master-Detail 与层级目录**：专辑、歌手、文件夹、歌单在横屏平板下启用左列表 + 右详情双栏布局；「文件夹」新增层级目录树 / 全部展开切换；歌单升级为四宫格封面拼贴；排序后自动回到顶部。
- **统一音质分层筛选与多选批处理**：搜索栏支持按 `DSD / Master / Hi-Res+ / Hi-Res / CD / HQ / Standard` 音质层级筛选、最近搜索历史以及专辑/歌手/歌单直达跳转；主页全部歌曲/收藏/文件夹/详情页支持长按进入底部悬浮多选批处理栏。
- **重度性能与流畅度优化**：
  - 将 `FullScreenPlayer` 的 `currentPosition` 轮询改为局部读取，彻底消除每 300ms 整树重组；
  - 重构列表封面加载与 `AudioCache` 细粒度快照订阅，大曲库滑动切换页面不再重排卡顿；
  - 全部歌曲页点击同一队列内的曲目改用 `seekToDefaultPosition` 零 IPC 瞬切，Mini Player 封面与歌名同步滑动零占位闪烁；
  - Listening History 切换「按次数 / 按最近」改为内存秒切，不再整页重载转圈。

### 播放器手势、队列与歌词升级
- **播放队列彻底打磨**：保留磨砂玻璃质感与横屏切队列平滑过渡，修复长按拖拽排序时的弹跳与文字消失问题，改用左滑移出队列并附带底部「撤销」提示，支持去重与一键存为歌单；切到无歌词曲目且开启平板侧边队列时自动避让，杜绝出现双队列。
- **全屏歌词按距离渐进模糊 & 整屏滑动**：非当前句按与正在演唱行的距离渐进景深模糊；横/竖屏进入全屏歌词后，在歌词外空白处上下滑动可直接滚动歌词，仅在明确轻点空白处时才退出全屏。
- **视觉与动效精修**：恢复星云微粒（Stardust）自然随机轨迹与播放器「更多工具栏」双向平滑展开收起动效；优化 Mini Player 上拉跟手展开物理过渡、历史页月份渐变与胶囊排布；桌面小组件（Glance）视觉与交互同步升级。

---

## v13.6

- **10 段参数均衡器（PEQ）与 AutoEQ**：基于 Android `DynamicsProcessing` 构建 10 段 PEQ 引擎，提供可拖拽频响曲线画布、Preamp 增益调节及 AutoEQ `.txt` 预设导入。
- **内置音频标签编辑器**：集成 `TagEditorDialog`，支持在 App 内直接修改曲目标题、歌手、专辑、流派与年份并回写音频标签。
- **Last.fm Scrobble & 云备份完善**：新增 `ScrobbleManager` 听歌记录同步，Google Drive 备份扩展至 EQ 预设、歌词偏好、排序规则等全量设置。

---

## English Summary (v13.6 → v15.1)

### v15.1 Highlights
- **Audio DSP**: Added **Headphone Crossfeed** (`Speaker Angle 30°–180°` / `BS2B` / `Chu Moy` / `Jan Meier`, auto-bypassed in Bit-Perfect/DoP) and PEQ **Shelf-Ends** mode with live combined biquad response curve.
- **Player & System Integration**: Added **OLED AOD / Nightstand Mode** (`DreamService` + in-player toggle), **Status Bar Lyrics** (`Flyme` / `SuperLyric` / `LyricGetter`), and **Vinyl Turntable Spin Seek**.
- **Smart Mixes & Safe Tagging**: Expanded to **12 Smart Mixes** with **Re-roll Mix**, per-mix track hide/dislike & restore; added **Library-only Tag Editing** (preserves source audio files, unlocked for DSD/CUE).
- **Fixes**: Fixed R8 Gson crash in Nearby, removed Song Info backdrop bounce, resolved phone portrait output-pill vs `<` toolbar overlap, fixed Network Sources back navigation to Connectivity & Sync, and excluded `playback_speed` from Drive Backup.

### v15.0 Highlights
- **APE & FFmpeg Decoder Extension**: Added Monkey's Audio (`.ape`) scanning, seeking, and PCM playback via `ApeExtractor` + `jmac`, alongside `org.jellyfin.media3:media3-ffmpeg-decoder` with automatic ALAC software routing (`EXTENSION_RENDERER_MODE_ON`), preserving DSD (DoP), PEQ, and USB Bit-Perfect paths.
- **Network Media Sources**: Connect and browse Subsonic / Navidrome, Jellyfin / Emby, and WebDAV (`PROPFIND`) servers with direct HTTP streaming and automatic auth-header injection on playback and seek ranges.
- **DLNA / UPnP Network Cast**: SSDP `MediaRenderer` discovery and SOAP `AVTransport:1` casting directly from the Output Device Sheet, backed by nonce-scoped HTTP `Range` streaming for local tracks.
- **Dynamic Smart Mixes**: Rule-driven playlists (Recently Added, Lossless & Hi-Res, Most Played, Forgotten Gems) with one-tap save as custom playlist.
- **64KB Header Inspector & MD5 Cover Deduplication**: Fast 64KB binary inspection (`FLAC`, `WAV`, `APE`, `ALAC`, `MP3`) avoids unnecessary `jaudiotagger` overhead, fills fallback `bitDepth` accurately, and deduplicates shared album covers on disk by content MD5.
- **Architecture, R8, Crash Reporter & Accessibility**: Added `LibraryViewModel`, retired `HomeScreenPatches.kt`, split large files (`HomeComponents`, `HomeDialogs`, `PlayerSupportingComponents`, `PlaybackVisualizerSink`), added curated `baseline-prof.txt` + `ProfileInstaller`, isolated `:crash` `CrashReportActivity`, LAN token/PIN authentication on `AuralisServer`, Room schema export (`v7`) & migration tests, optional storage/overlay permission convergence via persisted SAF trees, and full TalkBack progress/queue custom actions.

### v14.0 Highlights
- **Audio Output Device Sheet & Route Switching**: Tapping the output device pill on Home or the Full-Screen Player opens a frosted-glass output switcher listing connected USB DAC, Bluetooth, Wired, and Speaker endpoints with sample-rate/bit-depth caps, direct route switching (`ExoPlayer.setPreferredAudioDevice`), Android 14+ System Media Output Switcher integration, and one-tap EQ access.
- **Per-Device EQ Auto-Switching**: Automatically binds and switches 10-band PEQ presets per output device, synced with Google Drive backup.
- **Bluetooth / Car Live Lyrics (AVRCP)** & **4-State Notification Play Mode** (`Sequence → Repeat All → Repeat One → Shuffle`).
- **Tablet Sidebar & Live Orientation Transitions**: Container-measured Portrait ↔ Landscape transitions with smooth animations, an integrated `216dp` full-height sidebar (tap All Songs to locate playing track, double-tap to scroll to top), dual-pane Master-Detail browsing, hierarchical Folder Tree view, and 4-tile Playlist Mosaic covers.
- **120Hz Smoothness & Mini Player Refinements**: Isolated `positionState` updates in `FullScreenPlayer`, fine-grained `AudioCache` cover snapshot updates, zero-IPC `seekToDefaultPosition` switching in large All-Songs queues for smooth Mini Player horizontal cover/title transitions, and instant in-memory `By plays` / `Recent` switching in Listening History.
- **Queue & Lyrics Overhaul**: Zero-bounce drag-to-reorder, swipe-to-remove with Undo pill, single-queue guard in tablet no-lyrics mode, progressive distance-based depth-of-field lyric blur, and full-screen swipe scrolling in fullscreen lyrics without accidental tap exit.
- **Tiered Quality Filters & Multi-Select**: `DSD` through `Standard` tiered quality filters, recent searches, global match chips, and batch multi-select action bar.

### v13.6 Highlights
- **10-Band Parametric EQ & AutoEQ Import**: Interactive curve editor backed by `DynamicsProcessing`, plus GraphicEQ/ParametricEQ `.txt` import.
- **In-App Tag Editor**: Direct ID3/Vorbis/FLAC tag editing (`TagEditorDialog`).
- **Last.fm Scrobbling & Expanded Drive Backup**.
