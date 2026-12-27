# Changelog / 更新日志

## v16.0

- **旗舰三层 Liquid Glass 视觉系统与全端空间过渡重构**：
  - 全 App 统一三层液态玻璃材质规范（Surface / Modal / Pill）、重构自适应封面光晕与唱片盘中心实景封面设计，补齐所有二级弹窗（定时关闭、语言切换、NFC、队列、歌词设置等）的景深模糊与同步微缩放。
  - **平板与手机横竖屏平滑过渡**：全屏播放器重构为单一持久空间舞台，设置页加入双栏/单栏旋转阻尼过渡并分离标题/副标题动效，主界面横竖屏切换共用持久分页不再闪现重载；修复平板横屏展开无歌词全屏封面斜飞、Mini Player 拖动封面卡滞与横屏队列暂停时律动条误动问题。
  - 精简设置与歌单秩序：支持拖拽手柄自定义主页标签排序与显隐、Smart Mixes 海报墙支持自定义显示或隐藏；全新升级 **3 页 v16.0 新手引导**并同步更新首次授权文案（移除麦克风权限说明）；关于页新增 Ko-fi 赞助支持入口。
- **发烧级音频 DSP 2.0**：
  - **专业工作室级 PEQ 控制台（64-bit Vicanek 匹配 Biquad）**：升级为无奈奎斯特挤压的 **Vicanek 匹配峰值滤波**并校正 10 段高低架拐点（44 Hz / 11.3 kHz）根治高频凹坑；重做全宽液态玻璃 EQ 控制台（204dp 实时 FFT 频谱背景 + 128 点单条真实复合频响曲线 + 单段包络 + 悬浮读数 HUD + A/B 瞬切对比 + 峰值余量防削波 / 一键 Auto-Gain + 10 列竖向推子阵 ↔ 真 N 段参数编辑器自由切换与精确 AutoEQ 可编辑导入），新增 **左右声道平衡（L/R Balance）** 与 **合并单声道（Mono Mix）**。
  - **无爆音微淡入淡出 & 分设备音量记忆**：暂停/恢复启用 140ms 对数微淡入淡出（Bit-Perfect / DoP 自动旁路）；按扬声器、蓝牙、有线耳机与 USB DAC 分别记忆安全音量并支持接入自动续播。
  - **变速不变调（Pitch-Lock）与 432Hz 调音**：支持变速保原调与半音升降调；修复开启 Crossfade 切歌瞬间的初始音量突增。
- **高潮磁吸波形进度条、乐理百科分类墙与歌词搜歌**：
  - **三模式进度条 + 高潮点磁吸微震**：支持 **全曲真实振幅波形**、**Live FFT 律动频谱** 与 **极简细线**；拖动经过在线高潮标记点时触发自动磁吸、触感微震与光晕脉冲。
  - **音乐百科分类墙 & 可点击标签跳转**：歌单页新增 **「按百科分类浏览」** 2×2 拼图分类墙（曲风 / 情绪 / 语种 / 节奏 BPM）；在歌曲详情或平板侧栏点击任意百科标签或 BPM 均可一键直达本机全部同风格曲目；内置三层 BPM 检测兜底（在线百科 → Deezer → 本地快速 DSP 估算）。
  - **热评 / 歌手简介 & 相似推荐**：支持永久离线缓存、后台 O(N) 秒匹配本机曲库（一键播放 / 下一首播放）、同名异歌手精准去重，以及流畅的上拉松手加载更多。
  - **歌词升级**：新增 **歌词片段搜歌**（本地与在线）、**罗马音 / 注音显示**，以及无歌词空状态一键搜索歌词直达。
- **多区域免 Key 国际化元数据与歌词路由（Auto / Global / CN）**：
  - 设置页新增三档区域策略（**跟随语言 / 国际源 / 华语源**，纳入 Google Drive 同步）：
    - **国际源（Global）**：零 API Key 自动切换为 **LRCLIB** 歌词优先、**iTunes / Deezer** 高清封面优先、**Deezer + iTunes + MusicBrainz** 英文乐理百科/曲风/BPM/相似推荐，以及 **Deezer 高清头像 + Wikipedia 本地化歌手简介**（乐评标签自动切换为歌手简介，非本机相似曲目直达 Deezer / YouTube Music）。
    - **华语源（CN）**：保留网易云 / QQ / 酷狗主力链路，冷门欧美曲目自动回退 Deezer 头像/相似推荐与 Wikipedia 简介。
- **稳定性与细节打磨**：
  - 修复设置页定时关闭弹窗无法用系统返回键关闭、全屏多歌手换行后音质标点击误触进度条、搜索展开后顶栏按钮触控偏移、歌手列表滑动头像反复刷新与本地选择译文歌词退出后丢失等问题；单元测试扩展至 **29 Suites / 123 Tests** 全部通过。

---

## v15.3

- **NFC 碰一碰传歌与完整音乐名片配方直传**：
  - 采用 **按需动态 HCE 发卡 + 前台全时被动只读收歌** 架构：打开 AURALIS 即静默待机，仅在分享弹窗点「NFC 碰一碰」时激活 Type 4 HCE 并支持写入实体 NTAG213/215/216 贴纸，退出应用彻底关闭；开启系统 NFC 返回分享页自动刷新状态。
  - 完整传输名片配方（封面/歌词金句模式、黑曜石/极光风格、双语精选歌词与音质标签），接收端支持 **本地曲库智能识别**（已收录即显真实封面并置顶「立即播放」）与 1080×1440 高清图导出；主界面各列表长按/更多菜单均支持「分享歌曲」并统一黑曜石 + 钛银色板。
- **核心卖点可视化 & 声学报告海报**：
  - 全屏音质弹窗升级 `音源输入 → 处理链路 → 硬件输出` 三段式链路拓扑图，接入 USB DAC 激活 Bit-Perfect 时自动点亮 **BIT-PERFECT · DIRECT ACTIVE** 呼吸徽章与锁定采样率标签。
  - 听歌历史页新增 **「分享听音档案」**（1080×1440 年度/月度统计长图），歌曲分享卡支持附带 **Bit-Perfect 印章**。
- **Glance 桌面小组件 2.0 & 隐私权限透明**：
  - 新增独立注册进系统选择器中的 **2×2 方形黑胶海报小组件**（`AuralisSquareWidgetReceiver`：满幅封面 + `DIRECT` 徽章 + 底部磨砂控键）与自适应横幅小组件；通知栏封面限制 768px 防 Binder 掉帧并完整同步 `albumTitle`。
  - 关于页上线 **「权限详情与用途透明清单」**，彻底移除未使用的 `RECORD_AUDIO` 权限。
- **旗舰界面减负、交互打磨与核心稳定性**：
  - 抽取统一 `AuralisSheetHeader` 与全弹窗景深模糊 + 微缩放过渡，修复多处英文长标题挤压 `Cancel` 竖排的问题，移除冗杂的主页快捷推荐条并升级切换输出设备后的路由与 PEQ 自动重校验稳定性。
  - **歌单与主页秩序重构**：Smart Mixes 升级为自适应 **2 列（平板 3 列）图标 Bento 网格**（支持展开/收起）；设置页去除重复 PEQ 状态条与冗余开关，新增 **「主页标签页排序与显隐」**（支持置顶歌单或隐藏未用标签）。
  - **全屏操控与歌词体验收敛**：精简全屏 `<` 顶栏至 4 枚核心按钮并常驻显示「歌词设置」（无歌词曲目亦可打开，仅显示类调节项自动置灰禁用）；「导入 `.lrc`」与「屏幕常亮」唯一收敛进歌词设置面板，「换封面」整合进歌曲详情标题栏。
  - **Crossfade 交叉淡入淡出重构**：升级为标准 **等功率正/余弦 (`sin`/`cos`)** 交叉渐变曲线，实现双播放器独立 ReplayGain 槽位与独立音效会话隔离，并在淡出结束后再平滑交接 AudioFocus，彻底解决第 10 秒切歌瞬间的音量突降与第二首初始偏小问题。
  - **全屏频谱图体验重修**：修复全曲频谱图被强行压成一页的问题与无限左滑越界，按曲长真正横向展开并严格钳位缩放/滑动边界，同步更新纵向频率标尺与底部时间刻度轴。

---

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

## English Summary (v13.6 → v16.0)

### v16.0 Highlights
- **Flagship 3-Layer Liquid Glass Design System & Smooth Orientation Transitions**: Unified 3-tier Liquid Glass surfaces (Surface / Modal / Pill), refined adaptive album-art backgrounds and real artwork vinyl center labels, synchronized backdrop blur/zoom across all dialogs, rebuilt the Full-Screen Player onto a single persistent spatial stage with smooth Portrait ↔ Landscape gliding for both Player and Settings, fixed Home rotation flicker, tablet landscape no-lyrics cover flight, Mini Player cover drag-freeze, and paused Queue EQ bars; upgraded the onboarding experience to a **3-page v16.0 guide** (removing outdated microphone permission copy) and added a Ko-fi sponsor link in About.
- **Audiophile DSP 2.0**: Rebuilt EQ with **64-bit Vicanek Matched Biquads** (eliminating 48 kHz high-frequency Nyquist cramping & 11–14 kHz shelf dip) and a full-width studio **Pro EQ Console** (204dp live FFT RTA spectrum backdrop, single 128-point real response curve + solo band envelope + floating telemetry HUD, A/B instant compare, Headroom Clip-Guard + 1-tap Auto-Gain, 10-column Vertical Fader Bank ↔ editable True N-Band Parametric PEQ with PK/LS/HS & AutoEQ import, **L/R Channel Balance**, and **Mono Mix**); added **Click-Free 140ms Micro-Fades** (auto-bypassed in Bit-Perfect/DoP), **Per-Device Safe Volume Memory**, **Auto-Resume on Connect**, and **Pitch-Lock / Semitone Shift / 432 Hz Tuning**; eliminated Crossfade initial volume spikes on track change.
- **Chorus Magnetic Seekbar, Wiki Category Wall & Lyrics Search**: Added **Full-Track Waveform / Live FFT / Classic Line** seekbar styles with **magnetic chorus-dot snapping, haptic tick, and glow pulse**; introduced a **Browse by Wiki Category Wall** (Genre, Mood, Language, BPM) in Playlists plus **clickable Wiki & BPM tags** in Song Details / tablet side panel to jump straight to all matching local tracks; added **Lyrics Snippet Search**, **Romanization lyrics**, **Hot Reviews / Artist Bio & Similar Songs** with fast O(N) local matching (`Play Local` / `Play Next`), strict self-dedup, and pull-up-to-load-more.
- **Zero-Key International Multi-Region Metadata & Lyrics Routing (`Auto` / `Global` / `CN`)**: Added a 3-mode Region Strategy in Settings (synced via Google Drive). **Global mode** automatically prioritizes **LRCLIB** lyrics, **iTunes / Deezer** HD covers, **Deezer + iTunes + MusicBrainz** Wiki genres/moods/BPM/similar tracks, and **Deezer HD artist avatars + localized Wikipedia artist biographies** (adapting the Reviews tab into **Artist Bio** and routing external similar tracks to Deezer / YouTube Music); **CN mode** preserves NetEase / QQ / KuGou primary routing with automatic Deezer & Wikipedia fallbacks for Western/indie tracks.
- **Reliability & Polish**: Fixed system Back handling on Settings Sleep Timer, multi-artist wrapped quality-badge vs seekbar overlap, expanded search header button hit-area shift, Artist list avatar flicker on scroll, and manual translated lyrics persistence; expanded JVM unit tests to **29 Suites / 123 Tests (0 failures)**.

### v15.3 Highlights
- **NFC Tap-to-Share & Full Song Card Recipes**: Dynamic share-scoped Type 4 HCE + always-on passive foreground reader & NTAG213/215/216 sticker writer (strictly active only when appropriate, auto-disabled on exit, auto-refreshing status upon returning from system NFC settings). Transfers full card recipes (`COVER`/`LYRICS` mode, Obsidian/Aurora theme, bilingual lyric quotes, audio spec), auto-matches your local library with **"Play from Library"** CTA on receipt, and adds **"Share Song"** to Home/detail menus with unified obsidian-platinum styling.
- **Bit-Perfect Visualization & Acoustic Share Cards**: Upgraded the Quality Sheet with a 3-stage `Source → Engine → Hardware` topology chain and illuminated **BIT-PERFECT · DIRECT ACTIVE** badges/breathing route indicators when USB Bit-Perfect is active; added **1080×1440 Share Digest** posters in Listening History and an optional **Bit-Perfect Seal** on song share cards.
- **Glance Widget 2.0 & Privacy Transparency**: Registered an independent **2×2 Square Album Poster Widget** (`AuralisSquareWidgetReceiver`) in the system widget picker alongside adaptive banner cards with live **DIRECT** & audio-spec pills; capped MediaNotification cover bitmaps cleanly at 768px with consistent `albumTitle` metadata; added an inspectable **Permissions & Privacy Transparency** checklist in About (`RECORD_AUDIO` removed).
- **Flagship UI Decluttering, Organization & Playback Polish**: Unified `AuralisSheetHeader` + backdrop blur/zoom polish (fixing vertical `Cancel` squeezing), removed the redundant Home quick-launch strip, hardened EQ re-attach across output route switches, overhauled **Crossfade** with an equal-power `sin/cos` curve, per-player ReplayGain & effect slots, and deferred AudioFocus handover (eliminating the sudden volume dip at transition start and low incoming track volume), upgraded **Smart Mixes** to an adaptive **2/3-column Bento icon grid**, decluttered Settings and added **Home Tabs Order & Visibility** (pin/reorder Playlists or hide unused tabs), streamlined `<` player controls with **always-accessible Lyric Settings** (holding **Import .LRC** & **Keep Screen On** uniquely while dimming lyric-only sliders when empty) + **Change Cover** cleanly inside Song Details, and fixed **Fullscreen Spectrogram** horizontal track expansion with strict viewport pan/zoom clamping and live synced frequency/time axes.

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
