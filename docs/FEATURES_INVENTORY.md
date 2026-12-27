# AURALIS 完整功能清单与代码能力台账（v15.3 / code 28）

> 本文档基于对 `app/src/main/java/com/auralis/app/` 全部 **91 个 Kotlin 源文件** 的逐模块实读梳理，仅记录代码中真实存在且可验证的能力、参数约束、持久化键与已确认缺口，用于产品规划与后续迭代参考。

---

## 目录
1. [音频播放引擎、解码、Bit-Perfect 与硬件输出](#1-音频播放引擎解码bit-perfect-与硬件输出)
2. [DSP 音效链路与声学分析](#2-dsp-音效链路与声学分析)
3. [主界面、曲库扫描、排序、检索与平板适配](#3-主界面曲库扫描排序检索与平板适配)
4. [全屏播放器、交互手势、队列与 A-B 循环](#4-全屏播放器交互手势队列与-a-b-循环)
5. [歌词系统（本地 / 多源匹配 / 逐字 / 悬浮 / 状态栏 / 蓝牙）](#5-歌词系统本地--多源匹配--逐字--悬浮--状态栏--蓝牙)
6. [封面、取色、视觉主题、AOD 息屏与桌面小组件](#6-封面取色视觉主题aod-息屏与桌面小组件)
7. [分享名片与 NFC 碰一碰传歌](#7-分享名片与-nfc-碰一碰传歌)
8. [智能歌单（Smart Mixes）与标签编辑器](#8-智能歌单smart-mixes与标签编辑器)
9. [网络音源、DLNA 投屏、局域网互传、PC 同步与一起听](#9-网络音源dlna-投屏局域网互传pc-同步与一起听)
10. [云同步、听歌历史统计、Scrobble、设置与工程基础](#10-云同步听歌历史统计scrobble设置与工程基础)
11. [已确认的功能缺口与待修复边界台账](#11-已确认的功能缺口与待修复边界台账)

---

## 1. 音频播放引擎、解码、Bit-Perfect 与硬件输出

### 1.1 双播放器与核心架构 (`PlaybackService.kt`)
- **双 `ExoPlayer` 无缝切换架构**：`player`（slot 0）与 `player2`（slot 1）共享 `DefaultLoadControl(50000, 100000, 2500, 5000)`、`AUDIO_CONTENT_TYPE_MUSIC`、`USAGE_MEDIA`、`SPATIALIZATION_BEHAVIOR_AUTO`、`handleAudioBecomingNoisy = true`、`C.WAKE_MODE_LOCAL`。
- **自定义提取与软解扩展**：
  - `createExtractorsFactory`：`DefaultExtractorsFactory` + `DsdExtractor` + `ApeExtractor`。
  - **APE 解码** (`ApeExtractor.kt`)：基于 `jmac`（`IAPEDecompress`），每次读取 `4096` blocks，支持 `PCM_8BIT / 16BIT / 24BIT / 32BIT` 与精确块级 `SeekMap`，支持 `file://`、MediaStore `_data` 及 SAF `content://` `ParcelFileDescriptor`。
  - **FFmpeg ALAC 优先路由** (`PlaybackService.kt`)：`EXTENSION_RENDERER_MODE_ON`，检测到 `FfmpegLibrary.isAvailable()` 时为 `AUDIO_ALAC` 优先使用内置 FFmpeg 软解，规避部分硬件 MediaCodec 在高采样 ALAC 上的静音/失败问题。
  - **DSD 引擎** (`DsdParser.kt`, `DsdAudioEngine.kt`)：
    - 支持 `.dsf` 与 `.dff`（DSDIFF，非 DST 压缩），覆盖 DSD64–DSD512、LSB/MSB 位序与嵌入式 ID3v2.3/v2.4 `TIT2`/`TPE1`/`TALB`/`APIC` 解析。
    - `DsdOutputMode`（`auto` / `pcm` / `dop`）：
      - **DoP v1.1** (`decodeDoP`)：每通道 2 字节 DSD + `0x05`/`0xFA` 交替头打包进 24-bit PCM，在开启 USB Bit-Perfect、非 float 输出且硬件混音器支持精确 `dopRate` 及 24/32-bit 时激活，并自动触发 `ensureUnityGainForDoP`（临时切为 1.0 增益、旁路 EQ/Crossfeed/BassBoost/LoudnessEnhancer）。
      - **Blackman-Harris FIR 降采样转 PCM** (`decodeFirPcm`)：512–1536 tap（DSD64→88.2k 为 768 taps）四项 Blackman-Harris 窗 sinc 滤波并预留 `-3dB` (`0.70/gainSum`) 余量，按 44.1k/48k 家族导出 `PCM_24BIT` / `PCM_FLOAT` / `PCM_16BIT`。
  - **CUE 分轨支持** (`CueSheetParser.kt`)：虚拟路径格式 `<path>#cue=<track>`，通过 `MediaItem.ClippingConfiguration` 实现精确时间切片；字符编码自动兼容 UTF-8 / UTF-16 BOM / strict UTF-8 / GB18030 / ISO-8859-1；支持按后缀模糊回查音频文件。
  - **Crossfade 交叉淡入淡出** (`PlaybackService.kt`)：
    - `FadePhase` 状态机（`IDLE -> PENDING -> RUNNING`）与 `fadeGeneration` 取消保护。
    - 在剩余 `crossfadeMs + 15000ms` 时预加载影子播放器并设为无焦点静音待命；采用等功率 $\cos(\frac{\pi}{2}t)$ / $\sin(\frac{\pi}{2}t)$ 曲线每 `16ms` 渐变，双槽位独立 `ReplayGain` 与 `SessionEffects`，待完全淡出暂停后再平滑交接 AudioFocus；中途暂停或外部抢占焦点时双端同步暂停。
  - **Smart Cut 智能跳过首尾静音** (`TailSilence.kt`, `PlaybackService.kt`)：独立后台线程池（`Auralis-AudioAnalysis`）三窗解码检测首尾静音与 RMS；跳过 `>= 700ms` 开头静音，在可听尾音后 `+250ms` 触发下一首或 Crossfade（默认阈值 `-60f dB`，最短尾部静音 `1500ms`；开启 Gapless 或单曲循环时自动让位）。
  - **Gapless 无缝连接**：开启 `enable_gapless` 时强制关闭 Crossfade 与 Smart Cut，保留 ExoPlayer 原生无缝衔接。

### 1.2 USB Bit-Perfect、Offload、PCM 精度与路由切换
- **USB Bit-Perfect（Android 14+ / API 34+）** (`BitPerfectSelector.kt`, `PlaybackService.kt`)：与 `enable_offload` 互斥；通过 `getSupportedMixerAttributes()` 枚举 USB DAC 支持的 `MIXER_BEHAVIOR_BIT_PERFECT` 档位并按精确采样率/整倍数/高位深优先级打分选择，调用 `setPreferredMixerAttributes()`，并将 AudioSink 实际配置与目标格式比对后实时上报 `bitPerfectStatus`（`formatMatched`）。
- **Hardware Offload**：为可卸载编码（MP3/AAC/OPUS 等）启用 `AUDIO_OFFLOAD_MODE_ENABLED`（`setIsGaplessSupportRequired = false`），自动锁定倍速 `1.0x` 并旁路软件 DSP。
- **PCM 输出精度切换** (`pcm_output_precision`: `safe16` / `auto` / `float32`)：变更时通过 `rebuildPlayersForPrecision` 热重建双 `ExoPlayer` 实例并无感恢复播放队列、索引与位置。
- **输出设备管理** (`DeviceEqProfileStore.kt`, `PlaybackService.kt`)：
  - 注册 `AudioDeviceCallback` 与 `AudioPlaybackCallback`（API 26+）以及 `AudioRouting.OnRoutingChangedListener`。
  - 支持在 App 内 `setPreferredAudioDevice` 直连切换 Auto / USB DAC / Bluetooth / Wired / Speaker；650ms 后校验实际 OS 路由，若被系统策略拦截则发出 `outputSwitchFallbackEvents` 提示并回退 pin。
  - 支持 Android 14+ `MediaRouter2.showSystemOutputSwitcher()` 或 `MEDIA_OUTPUT` 系统面板跳转，并在跳转前自动解除 App 内设备锁定。

### 1.3 MediaSession、通知栏与 Android Auto
- **自定义控制指令**：`CMD_TOGGLE_FAVORITE`、`CMD_TOGGLE_SHUFFLE`（四态循环：顺序 → 列表循环 → 单曲循环 → 随机+循环）、`CMD_ENSURE_PLAY`。
- **通知栏与封面加载** (`LocalOnlyBitmapLoader`)：移除多余的快进/快退按钮；支持 `content://`、`auralis://cover?path=...`、`http(s)://` 异步取图并限制最高 `768px` 避免 Binder 卡顿。
- **Android Auto 浏览与语音检索** (`MediaLibrarySession.Callback`)：
  - 根目录节点：`NODE_ALL`、`NODE_FAVORITES`、`NODE_RECENT`、`NODE_MOST_PLAYED`、`NODE_ALBUMS`、`NODE_ARTISTS`、`NODE_PLAYLISTS`（分页上限 `200`）。
  - 支持 `onSearch` / `onGetSearchResult`（匹配 title/artist/album，上限 `100`）、单曲起播自动展开所属目录/歌单队列 (`onSetMediaItems`)，以及关机恢复/唤醒续播 (`onPlaybackResumption`)。
  - 队列状态持久化到 `PlaybackStatePrefs`（路径列表、索引、进度 ms、随机/循环状态）。

---

## 2. DSP 音效链路与声学分析

- **10 段参数均衡器 PEQ** (`ParametricEqEngine.kt`, `MainActivity.kt`):
  - **64-bit 浮点软件 DSP** (`ParametricEqAudioProcessor`)：运行在 ExoPlayer `DefaultAudioSink` 内部解码线程，杜绝部分 USB DAC 上系统 `DynamicsProcessing` 断流爆音；支持 `PCM_16BIT` / `PCM_24BIT` / `PCM_32BIT` / `PCM_FLOAT`。
  - **固定 10 频段**：`31, 62, 125, 250, 500, 1k, 2k, 4k, 8k, 16k Hz`（`-15..+15 dB`，步进 `0.5 dB`），支持 Preamp（`-12..+6 dB`）、`Shelf Ends`（31Hz Low-Shelf / 16kHz High-Shelf vs 全 Peaking）、35Hz 增益平滑与 stereo-linked `0.985` 峰值限幅器（120ms 释放）。
  - **按输出设备自动记忆与切换 EQ** (`DeviceEqProfileStore.kt`)：以 `usb:<name>` / `bt:<name>` / `wired:<name>` / `speaker:default` 绑定独立曲线、开关与 Preamp。
  - **AutoEQ 导入与自定义预设**：支持解析 `.txt` 中的 `GraphicEQ:`（对数频率插值映射）与 `ParametricEQ:`（`Preamp:` + `Filter N: ON PK|LS|HS|LSC|HSC ...`），内置 7 套预设并支持 Room `EqPreset` 增删与 5 段旧版毫贝预设兼容插值。
  - **备用系统 AudioEffect** (`PlaybackService.kt`)：支持按播放器槽位独立管理 `BassBoost`（`0..1000`）与 `LoudnessEnhancer`（mB）。
- **耳机 Crossfeed 交叉馈电声场** (`CrossfeedAudioProcessor.kt`, `MainActivity.kt`)：
  - 4 套模式：`BS2B` (700Hz / -4.5dB / 260µs)、`Chu Moy` (700Hz / -6.0dB / 260µs)、`Jan Meier` (650Hz / -9.5dB / 280µs)、`Speaker Angle` (`30°–180°` 可调虚拟扬声器张角与一阶耳道延迟模型)。仅支持 `PCM_16BIT` / `PCM_FLOAT` 双声道；Bit-Perfect/DoP/Offload 时自动旁路。
- **ReplayGain 响度均衡** (`AudioHeaderInspector.kt`, `LocalReplayGainScanner.kt`, `MusicAppScreen.kt`, `TailSilence.kt`)：
  - 扫描读取内嵌 `REPLAYGAIN_TRACK_GAIN` / `REPLAYGAIN_ALBUM_GAIN`；支持单曲/专辑模式切换。
  - 优先通过 `ParametricEqAudioProcessor` 槽位 `replayGainBySlot` 施加 `-15..+6 dB` 双向软件增益（与 DoP 冲突时保持 unity gain）；未挂载 PEQ 时降级到线性音轨音量衰减（`0.1f..1.0f`）。
  - 无标签曲目由 `TailSilence` 临时估算衰减量，或由 `LocalReplayGainScanner`（基于 ITU-R BS.1770 / EBU R128 两级 K 加权滤波器，目标 `-18.0 LUFS`）批量计算写入数据库。
- **实时音频可视化分析 Sink** (`PlaybackVisualizerSink.kt`, `RhythmBar.kt`)：
  - 后台单线程计算 `4096-pt` Hann 窗 FFT，映射为 128 个对数频带（20Hz–Nyquist，`fftBands` / `fftBandsDb`）及单声道 RMS 振幅，供流体背景与 `RhythmBars` / `RhythmProgressBar` 60fps 驱动（灵敏度 `reactive_sensitivity` 可调）。
- **On-Demand 频谱鉴伪图（Spectrogram）** (`SpectrogramGenerator.kt`, `PlayerSupportingComponents.kt`)：
  - `2048-pt` Hann FFT 6 色热力图（`-100..0 dB`），支持「前 20 秒快速抽样」与「全曲深度分析」（约 `2000` 列，优先选择 Android 软解 Codec）。
  - 自动探测频率截断崖与 16–20kHz 能量比，区分有损格式、伪 Hi-Res（22kHz± 截断）、疑似有损转制与真实无损；内置 `spek_cache_v2` 磁盘缓存（150 条 / 150MB 上限）与 LRU 内存缓存。
  - `FullscreenSpectrogramViewer`：支持 `wrapContentWidth` 真实横向全曲长展开、`TransformOrigin(0f,0f)` 边界钳位平移动画、双指 `1x..5x` 缩放与双击聚焦缩放、联动时间/频率刻度尺、Cutoff 标记线及底部滚动位置条。

---

## 3. 主界面、曲库扫描、排序、检索与平板适配

### 3.1 曲库扫描、去重与 M3U8 歌单 (`MusicUtils.kt`, `AudioHeaderInspector.kt`, `LibraryViewModel.kt`, `AppDatabase.kt`)
- **64KB 头文件快速解析器** (`AudioHeaderInspector.kt`)：直接二进制读取前 `64KB` 解析 `FLAC`、`WAV`（含 `WAVE_FORMAT_EXTENSIBLE`）、`APE`（新旧版头）、`ALAC` 与 `MP3`（ID3v2.2/2.3/2.4 + Xing/Info/CBR 时长），命中则跳过耗时 `jaudiotagger`，仅必要时回退 `MediaMetadataRetriever` / `MediaExtractor`。
- **混合扫描权限兼容** (`MusicUtils.kt`)：结合 `MediaStore.Audio.Media`、`MediaStore.Files`（补抓 `.dsf`/`.dff`/`.ape`）、“所有文件访问”直接遍历、以及可持久化的 **SAF 授权目录树**（`scanPersistedSafTrees`）递归扫描，自动清理失效幽灵记录及文件夹白名单外曲目。
- **外部文件直开** (`resolveOrImportExternalUri`)：支持外部 App 点击音频文件唤醒 AURALIS 播放，无法直接读路径时自动复制进 `filesDir/external_imports`。
- **多歌手智能拆分** (`ArtistSplitter`)：支持分隔符与 27 组内置复合艺人名白名单保护（如 `Earth, Wind & Fire`、`Yoasobi` 括号附带等）。
- **重复曲目清理与深扫保留统计** (`LibraryViewModel.kt`, `HomeDialogs.kt`)：按归一化 `title_artist` 检出重复曲目（可展开音质/路径对比删除）；深度重扫会先快照收藏、播放次数与最后播放时间并在建库后精确还原。
- **M3U8 歌单导出/导入** (`MusicUtils.kt`)：导出至 `Download/Auralis/Playlists/*.m3u8`；导入支持完整路径与文件名回退匹配。
- **音质 11 级分类** (`AudioCache.kt`)：`LQ` / `STANDARD` / `HQ` / `CD` / `LOSSLESS` / `SQ` / `HI_RES` / `HI_RES_PLUS` / `MASTER` / `DXD` / `DSD` + 空间声道标识（如 `5.1`、`7.1.4`）。

### 3.2 主界面、标签分页、检索与批处理 (`MusicAppScreen.kt`, `HomeAdaptiveViews.kt`, `HomeComponents.kt`, `FolderTreeView.kt`)
- **自定义分页排序与显隐** (`HomeTabPrefs`, `SettingsScreen.kt`)：支持对 `ALL_SONGS`（固定首位不可隐藏）、`FAVORITES`、`RECENT`、`ALBUMS`、`ARTISTS`、`FOLDERS`、`PLAYLISTS`、`HISTORY` 8 个分页上下排序、显示/隐藏与一键恢复默认；通过全局搜索或点击歌手跳转隐藏分页时会自动恢复显示并跳转。
- **列表浏览、索引条与排序** (`MusicAppScreen.kt`, `LibrarySorting`)：
  - 支持 10 种歌曲排序维度（Track/Artist/Album/Duration/Quality/PlayCount/Recent/Date/Size/Name）以及专辑、歌手、文件夹、歌单列表及详情各自的独立排序持久化。
  - A–Z/`#` 快速字母悬浮索引条 (`FastIndexScroller`，`>=25` 首且 `>=3` 分组时显示)。
  - **文件夹层级树模式** (`FolderTreeView.kt`) vs 平铺折叠列表切换；**歌单四宫格拼贴封面** (`PlaylistMosaicCover.kt`)。
- **检索、筛选与直达**：
  - 搜索栏支持最近 `8` 条历史胶囊（`RecentSearchStore`）、音质关键词检索（如 `flac` / `dsd` / `24bit` / `hi-res`）及 `AudioLevel` 音质等级胶囊筛选条。
  - 匹配结果顶部展示 `GlobalSearchMatchStrip` 直达对应的专辑、歌手或歌单详情。
- **多选批处理与上下文菜单** (`BatchSelectionFloatingBar`, `SongItemUI`)：
  - 长按曲目或通过操作栏进入多选模式，支持全选、批量「下一首播放」、批量加入歌单、批量附近传歌、批量删除。
  - 单曲三点菜单与长按菜单均包含播放、下一首播放、收藏、加入歌单、歌曲详情、分享歌曲、删除等入口。
- **自适应横竖屏与平板大屏布局** (`MusicAppScreen.kt`, `HomeAdaptiveViews.kt`)：
  - 动态测量实时窗口宽高（避免厂商 `LocalConfiguration` 旋转延迟）：横屏宽度 `>= 760dp`（且非高度 `< 500dp` 的手机横屏）自动切换到 `216dp` 融合式左侧 `HomeNavigationRail`（单击「全部歌曲」定位当前播放曲目、双击回顶）；宽度 `>= 720dp` 在专辑/歌手/平铺文件夹/歌单启用 `42% / 58%` 双栏 Master-Detail 视图；宽度 `>= 600dp` 切换为网格卡片与 3 列 Bento Smart Mixes。

---

## 4. 全屏播放器、交互手势、队列与 A-B 循环

### 4.1 全局与 Mini Player 手势 (`UiComponents.kt`, `MusicAppScreen.kt`)
- **Mini Player (`PremiumMiniPlayerBar`)**：
  - **左滑 / 右滑**（`±72px`）：直接切换下一首 / 上一首。
  - **上拉**（`-54px`）：跟手平滑放大 Mini Player 并微缩主页背景展开全屏播放器。
  - 横屏侧栏模式下自动居中停靠在工作区底部（`maxWidth = 680dp`），附带横向滑动切换预览效果及顶部细进度条。
- **系统预测性返回手势** (`PredictiveBackHandler` on `MusicAppScreen.kt`)：展开全屏播放器时从屏幕边缘返回支持跟手缩放下推退回主页。

### 4.2 全屏播放器布局与交互 (`FullScreenPlayer.kt`, `PlayerUi.kt`)
- **三套响应式播放器形态**：
  - 手机竖屏（顶栏折叠工具条 `<`、`4` 个核心功能图标：歌词设置 / AOD 息屏 / 分享歌曲 / 歌曲详情、封面↔歌词切换胶囊）。
  - 手机横屏（`height < 500dp`）：左 `42%` 封面与进度条、右 `58%` 歌名 + 歌词/队列，切入全屏歌词时采用 GPU `graphicsLayer` 平移避免逐帧文本重排。
  - 平板横屏：支持 `minimal` / `queue` / `full` 三种侧边栏面板；无歌词时居中主控、左驻留队列、右展示音质链路面板 `SongInfoPanel`。
- **封面手势与黑胶交互**：
  - **黑胶唱片匀速旋转 + 搓盘调进度** (`vinyl_touch_scrub` 开启且封面为 `VINYL` 样式时)：按圆心极角角度拖动，旋转 `360°` 对应精确推演 `24 秒`，通过 `CoverScrubState` 在图形层直接驱动旋转零闪烁重组。
  - **封面左右滑动切歌**（未开启搓盘时）：带预览邻曲封面缩放透明度与队列边界橡皮筋阻尼。
  - **双击封面**：触发心形爆发动画并收藏当前曲目；单击封面（有歌词时）切至歌词页。
  - **顶栏下滑关闭**：下拉超过 `150px` 退出全屏歌词或关闭全屏播放器；右侧之外空白区域水平滑动切换封面 ↔ 歌词。
- **实用控制工具与 A-B 循环**：
  - 左侧竖向音量滑动控制条（含一键静音切换）。
  - **常驻「歌词设置」面板**（无歌词时亦可在顶栏打开并保持「屏幕常亮 / 搜索歌词 / 导入 `.lrc`」可用，显示调节项自动置灰禁用）。
  - **倍速芯片 & 磨砂面板**：支持 `0.5x..2.0x` 滑动调节并持久化 `playback_speed`，在 Bit-Perfect 或 Offload 时自动锁定 `1.0x`；采用 `PlaybackParameters(speed, speed)` 联动调速。
  - **A-B 段落循环**：一键依次设置 A 点、B 点及取消（支持播放进度条下方的 A-B 区间文本提示，每 `300ms` 检查回跳）。
  - **睡眠定时**：`15/30/45/60/90` 分钟预设、自定义分钟及「听完当前曲目后停止」。
  - **音频输出胶囊** (`CollapsibleOutputDevicePill`)：实时显示当前路线与 Bit-Perfect 绿灯呼吸指示；**音质详情弹窗**渲染三段式 `音源输入 → DSP 处理 → 硬件输出` 链路拓扑图与 **BIT-PERFECT · DIRECT ACTIVE** 徽章。
  - **歌曲详情弹窗**：标题栏右侧集成「换封面」，正文卡片展示通路拓扑、音频规格、基础标签与文件统计（含实体/虚拟路径）及内置 `Spectrogram` 鉴伪。

### 4.3 播放队列管理 (`PlayerQueuePanel.kt`)
- 与 `MediaController` 实时同步；高亮当前曲目（跳动频谱图标 + 跑马灯标题）；点击秒切播放。
- 打开时自动滚近当前正在播放的曲目；竖屏队列头部 (`showHeader = true`) 提供 **一键定位当前播放**（`MyLocation`）与 **存为歌单**（默认名 `Queue MM-dd HH:mm`）。
- **零弹跳长按拖拽排序**（`detectDragGesturesAfterLongPress` -> `moveMediaItem`）+ **左滑移出队列**（当前曲目或仅剩 1 首时保护禁止，移除后底部弹出 `4 秒`「撤销」悬浮条）。
- 全面接入 TalkBack 无障碍上移/下移/移除自定义操作。

---

## 5. 歌词系统（本地 / 多源匹配 / 逐字 / 悬浮 / 状态栏 / 蓝牙）

- **格式解析与双语配对** (`LrcParser.kt`)：支持标准 `[mm:ss.xx]` / `[mm:ss:xxx]`、逐字 `<mm:ss.xx>`、JSON 行格式与网易云 **YRC** 逐字转换；`<=50ms` 邻行智能配对原文与译文（`5` 种 Unicode 文字脚本统计与作者制作信息行过滤）；导入外部译文支持 `±400ms` 对齐合并。
- **模糊匹配评分与防错配** (`LyricsMatcher.kt`)：基于 NFKC、繁转简（ICU `Hant-Hans`）、括号与后缀清洗、加权书名 (`0.55`) / 歌手 (`0.25`) / 时长 (`0.20`) 综合评分（最低标题阈值 `0.85`，总分门槛 `0.745`，时长差 `>10s` 直接淘汰）；校验末行时间戳覆盖率及纯音乐占位符识别。
- **多源在线获取、逐字补全与黑名单** (`OnlineLyricsRepository.kt`, `NeteaseLyricsFetcher.kt`, `QQMusicLyricsFetcher.kt`, `KuGouLyricsFetcher.kt`, `LrcLibLyricsFetcher.kt`)：
  - 优先级：`本地同路径 .lrc` -> `音频内嵌 SYLT/USLT (jaudiotagger)` -> `磁盘持久化缓存 (lyrics_v1)` -> `12 小时防重复空缓存` -> `在线聚合检索`（支持自定义优先源：`Auto / 网易云 WEAPI 加密 / QQ 音乐 / 酷狗 / LRCLIB`）。
  - 支持非网易云渠道命中后二次探测网易云 YRC 逐字歌词并提示状态（`LyricsSourceChip`）。
  - 支持删除/拉黑错误歌词并持久化指纹，不再自动下载该版本；支持一键导入外部 `.lrc`。
- **播放器内歌词渲染** (`FullScreenPlayer.kt`, `PlayerUi.kt`)：
  - **60fps 逐字卡拉OK渐进渲染** (`WordSyncText`)；支持原文+译文同时显示、仅原文/仅译文/双语模式切换、独立单曲时间偏移 (`±10s`，`0.5s` 步进)、字号 (`12–36sp`) 及三种渐进景深模糊策略 (`off` / `next` / `focus`)。
  - **互动与防误触**：手动滑动暂停自动居中 `2800ms`；点击歌词句直接 Seek；全屏歌词空白区域任意上下滑动不退出，仅清晰轻点退出；长按任意歌词行直接生成分享卡片并自动选中该句。
- **系统级生态歌词** (`SystemLyricsOverlay.kt`, `LyricsOverlaySettings.kt`, `StatusBarLyricsHelper.kt`, `PlaybackService.kt`)：
  - **系统桌面悬浮歌词**：后台切出 App 自动显现（可单独锁死防止误触、调节字号 `12–32sp`、宽度 `50–100%`、背景透明、描边、专辑取色/7 种颜色与拖拽记忆坐标；即使锁定仍可长按解锁）。
  - **状态栏歌词广播**：同时发送 `SuperLyric`、`LyricGetter` 与 `Flyme` 滚动通知广播（含一键测试广播与状态流）。
  - **蓝牙/车载 AVRCP 实时歌词**：启用 `bluetooth_lyrics_enabled` 时自动将当前演唱行写入媒体会话元数据随歌推送至耳机与车载屏幕。

---

## 6. 封面、取色、视觉主题、AOD 息屏与桌面小组件

- **三级封面缓存与去重体系** (`CoverArtCache.kt`, `CoverFetcher.kt`, `AudioCache.kt`)：
  - 解析顺序：内存 LRU (`18` 帧高清 + `40MB` 缩略图与音质缓存) -> 内嵌封面（含 DSD `APIC` 与普通媒体） -> MD5 磁盘缓存 -> 同目录封面图（`cover/folder/front/album/artwork`） -> 4 源联网高清检索（Netease / QQ / iTunes / Deezer） -> MediaStore AlbumArt；按内容 **MD5 去重存盘**，消除同专辑多首歌重复写盘，`7 天`无匹配负缓存免重复耗流。
- **自适应视觉配色与多态主题** (`CoverColorExtractor.kt`, `ThemeManager.kt`, `ReactiveBackground.kt`, `BlurUtils.kt`)：
  - 96×96 36 色相桶圆形加权提取封面主/次/三色（黑白灰色调采用确定性优雅色相回退）并做 WCAG 对比度保底。
  - 11 套主题预设（含 `DYNAMIC` 动态封面色、`MATERIAL_YOU` 与自定义色相 `0..360°`）；4 种声学响应背景（Android 13+ AGSL 着色器 `FLUID_AURORA`、`HORIZON` 波形、`STARDUST` 100 颗随音频能量加速的星尘、以及纯黑 `OLED_MINIMAL`）；Android 12+ 支持底层 Root 与悬浮卡片联动实景模糊（`ApplyDialogBlur`）。
- **OLED AOD 息屏模式** (`AuralisAodOverlay.kt`, `AuralisAodDreamService.kt`)：
  - 全黑防烧屏布局，内置每 `45 秒` 平滑 8 方位菱形位移像素防烧屏保护；兼容竖屏、紧凑横屏与超矮屏；既支持全屏播放器内一键开启，也可设为系统屏保 `DreamService`。
- **Glance 桌面小组件 2.0** (`AuralisWidget.kt`, `auralis_widget_info.xml`, `auralis_widget_square_info.xml`)：
  - 系统小组件选择器独立暴露两套入口：**横幅播控卡片**（随桌面拉大自动切换成 10 档自适应布局，大尺寸展示喜欢、随机、音频规格与 `DIRECT` 徽章）与 **2×2 方形黑胶海报小组件**（满幅封面 + 底部磨砂控制栏）。
  - 自动适应专辑封面主题色/黑曜石默认底色，桌面进程被回收重启后可凭磁盘缓存封面无闪白自愈还原。

---

## 7. 分享名片与 NFC 碰一碰传歌

- **音乐分享名片工作室** (`ShareCardSheet.kt`, `CoverFetcher.kt`)：
  - 支持主界面曲库/专辑/歌手/文件夹/歌单及全屏播放器呼出；支持 **封面海报 (`COVER`)** 与 **金句歌词 (`LYRICS`, 1–4 句自由勾选与字号缩放 + 双语切换)** 两种板式，以及「封面极光」/「深空黑曜石」两种主题。
  - 输出固定 `1080×1440`（3:4）无损 PNG 分享图与文本摘要；支持在 USB Bit-Perfect 生效时加盖 **Bit-Perfect 印章**；支持基于 Odesli (`song.link`) / 网易云 / QQ / Spotify / Apple Music / YouTube Music 解析平台直达链接并渲染 `220×220` 二维码。
- **NFC 碰一碰传歌** (`NfcSongShareManager.kt`, `AuralisNfcHostApduService.kt`)：
  - **按需动态 Type 4 HCE 发卡**：仅在分享名片页激活时通过 `CardEmulation` 动态挂载 AID `D2760000850101`（`E103` CC + `E104` NDEF），退出分享或关闭 App 自动返回 `6A82` 拒卡，绝不误触发系统浏览器链接。
  - **完整配方 JSON + URI 双 NDEF 记录**：携带歌名、歌手、专辑、平台、链接、音质标签、板式、背景主题与最多 3 句精选双语歌词；容量不足的实体贴纸自动降级为纯 URI 记录写入（支持 NTAG213/215/216 格式化与写入）。
  - **前台全时被动只读接收**：日常打开 App 期间以白名单音乐域名 + 自定义 MIME 静默监听触碰，弹出黑曜石黑胶接收卡片并自动匹配本机曲库封面置顶「立即播放」或直跳对应第三方音乐 App。

---

## 8. 智能歌单（Smart Mixes）与标签编辑器

- **12 套纯函数动态混音歌单** (`SmartPlaylists.kt`)：
  - 规则涵盖：`RECENTLY_ADDED`、`DISCOVERY_MIX`（每日种子 2:1 挖掘冷门曲）、`RANDOM_RADIO`（每小时轮换）、`RECENT_ROTATION`、`FAVORITES_MIX`、`LOSSLESS_HIRES`、`STUDIO_MASTERS`、`MOST_PLAYED`、`FORGOTTEN_GEMS`、`UNPLAYED_LOSSLESS`、`LONG_SESSIONS`（`>=5m`）、`QUICK_HITS`（`<3m`）。
  - UI 采用手机 2 列 / 平板 3 列 Bento 图标网格；支持 per-rule「换一批」持久化种子、隐藏/移出不喜欢的单曲与一键恢复、排序切换、另存为 Room 自定义歌单与导出 M3U8。
- **内置元数据标签编辑器** (`TagEditorDialog.kt`)：
  - 编辑 Title / Artist / Album / Track# / Disc# / Genre / Year。
  - 提供 **「仅改曲库显示（不改原文件）」** 开关；检测到 **DSD（`.dsf/.dff`）、虚拟 CUE 分轨或只读文件** 时自动锁定为仅改库模式防止损坏音频文件；修改后自动清理 `AudioCache` / `CoverArtCache` 并通知媒体库刷新。

---

## 9. 网络音源、DLNA 投屏、局域网互传、PC 同步与一起听

- **网络媒体服务器直串播放** (`NetworkMediaSources.kt`, `NetworkSourcesScreen.kt`)：
  - 支持 **Subsonic / Navidrome / OpenSubsonic**（MD5 salted auth）、**Jellyfin / Emby**（`AuthenticateByName` + 401 自动重登 + Token 请求头）、**WebDAV**（`PROPFIND` 多层目录浏览 + Basic Auth），通过 `NetworkAuthRegistry` 在线播放与 Seek 时自动注入鉴权头部。
- **DLNA / UPnP 局域网投屏** (`DlnaCastManager.kt`, `AuralisServer.kt`)：
  - SSDP 组播发现局域网 `MediaRenderer` 设备并发送 SOAP `AVTransport:1` (`SetAVTransportURI` + `Play` + `Pause` + `Stop`)；本地文件通过 16 字节随机会话 `nonce` 路由暴露给渲染器且支持 HTTP `206 Partial Content` 分块点播（`Range`）。
- **局域网发现、配对鉴权与传歌 / 一起听** (`AuralisServer.kt`, `NsdHelper.kt`, `LanNet.kt`, `BoundDeviceStore.kt`, `RoomManager.kt`, `NearbyScreen.kt`)：
  - 嵌入式 `NanoHTTPD` 服务（`5001` 端口，`NoReverseDnsServerSocket` 防无网蜂窝 DNS 阻塞），配备 16 字节 Token 与 6 位 PIN（`MessageDigest.isEqual` 恒定时间校验），支持绑定设备管理、在线曲目推送、3 并发下载（自动保存 `.lrc`）与 `/24../30` 子网扫描回退、以及「一起听（Listen Together）」主/从进度同步。
- **免路由 Nearby Connections P2P** (`NearbyConnectionsTransport.kt`, `NearbyConnectionsUi.kt`)：基于 Google Play Services Nearby `P2P_POINT_TO_POINT` 与 4 位验证码交互认证直传音频与 `.lrc` 并自动扫描入库。
- **PC 无线曲库差分同步 & PC 实时扬声器模式** (`SyncManager.kt`, `SyncService.kt`, `PcAudioReceiver.kt`, `TransferLocks.kt`)：
  - 通过 `:5000/api/sync` 对比本机 SAF 目录差异后由 `FOREGROUND_SERVICE_TYPE_DATA_SYNC` 前台服务 + `TransferLocks`（Wi-Fi/Wake 锁）并发拉取并重试。
  - TCP `8899..8908` 接收电脑端原始 `44.1kHz 16-bit Stereo PCM` 低延迟流直推播放（支持 `adb reverse`）。

---

## 10. 云同步、听歌历史统计、Scrobble、设置与工程基础

- **Google Drive 云同步与本地加密备份** (`DriveSyncManager.kt`, `Settingsencryptionhelper.kt`, `BackupPassphraseStore.kt`, `BackupPassphraseDialog.kt`)：
  - 接入 Google Drive `appDataFolder`（`auralis_backup.json`），支持自动/手动双向同步及离线 JSON 导出导入。
  - 支持基于 Android Keystore 本地托管的用户口令 + `PBKDF2WithHmacSHA256`（60 万次迭代）+ `AES-256-GCM` 端到端加密保护敏感凭证（如网易云 Cookie）。
  - Room `InvalidationTracker` + SharedPreferences 监听驱动 `WorkManager` 3 分钟防抖自动备份；刻意隔离本地设备专用项（PC IP、USB Bit-Perfect、Offload、本地目录授权、`playback_speed`）。
- **听歌统计海报与 ListenBrainz Scrobble** (`HistoryScreen.kt`, `ScrobbleManager.kt`, `AboutScreen.kt`)：
  - 按年份/月份钻取的月度与日度互动柱状图、Top 15 按播放次数/最近播放时间实时切换，内置 **1080×1440「分享听音档案」** 统计长图导出，以及关于页 5 连击解锁 `AcousticArchiveDialog` 生涯声学档案彩蛋。
  - 支持 **ListenBrainz**（Token 鉴权，`playing_now` 与满 30 秒/半首上报 `single`）。
- **多语言、全局权限透明清单、崩溃隔离页与自检更新** (`LocalizationManager.kt`, `AboutScreen.kt`, `CrashLogger.kt`, `CrashReportActivity.kt`, `UpdateManager.kt`, `SettingsScreen.kt`)：
  - 支持 **跟随系统 / 简体中文 / English** 热切换（Activity + Service 上下文同步包装）；关于页内置 8 项运行时权限用途及授予状态实时透明清单（彻底无麦克风权限）。
  - `:crash` 独立进程 `CrashReportActivity` 捕获未处理异常及 Android 11+ `ApplicationExitInfo` 历史退出原因（ANR/Native 崩溃/OOM），支持一键复制、导出与分享 `.log`。
  - GitHub Release SemVer 更新检测，下载 APK 前校验资产 `sha256` 摘要、包名与递增 `versionCode`。

---

## 11. 已确认的功能缺口与待修复边界台账

> 以下缺口/边界均经对应源文件实读确认，适合直接纳入后续迭代：

### A. 播放与 DSP 层
1. **`PlaybackService` P1 监听缺失 `onRepeatModeChanged`**（[PlaybackService.kt:1841-1879](file:///d:/MyMusic%20-%20Copy%20(3)/app/src/main/java/com/auralis/app/PlaybackService.kt#L1841-L1879)）：P2 (`player2`) 实现了 `onRepeatModeChanged`，但 P1 (`player`) 未监听该回调；若外部控制器直接对 P1 调整循环模式，状态保存与通知栏同步将滞后。
2. **Crossfeed 暂不支持 `24-bit` / `32-bit` 整型 PCM**（[CrossfeedAudioProcessor.kt:121](file:///d:/MyMusic%20-%20Copy%20(3)/app/src/main/java/com/auralis/app/CrossfeedAudioProcessor.kt#L121)）：`onConfigure` 仅接受 `ENCODING_PCM_16BIT` 与 `ENCODING_PCM_FLOAT`，当音频流为 `24BIT` / `32BIT` 整型时 Crossfeed 会返回 `NOT_SET` 自动失效。
3. **缺少独立声道与音高 DSP 控制**：
   - 未实现 **L/R 左右声道平衡（Balance）**、**真单声道混音（Mono Downmix）**。
   - 倍速耦合调音高 `PlaybackParameters(speed, speed)`（[FullScreenPlayer.kt:2888](file:///d:/MyMusic%20-%20Copy%20(3)/app/src/main/java/com/auralis/app/FullScreenPlayer.kt#L2888)），无 **保持原调开关（Pitch Lock）**、独立升降调及常用倍速快捷按钮。
4. **`EqDialog` 预编辑门槛与参数限制**：
   - 当 `audioSessionId == 0`（尚未起播）或开启 `Bit-Perfect` / `Offload` 时 [MainActivity.kt](file:///d:/MyMusic%20-%20Copy%20(3)/app/src/main/java/com/auralis/app/MainActivity.kt) 直接阻断弹出，导致无法离线预设 EQ 也不便在直通模式下预览/关闭 Crossfeed。
   - PEQ 10 个频点固定（AutoEQ 导入也是插值/投影到固定 10 段），无自定义频点/Q 值编辑；`DeviceEqProfileStore` 仅记忆 PEQ，不联动保存每设备的 Crossfeed 或 ReplayGain 偏好。
5. **ReplayGain / Silence / Spectrogram 的解码器覆盖限制**：
   - `LocalReplayGainScanner` 与 `TailSilence` 均只处理 `16BIT` 与 `FLOAT`、不支持 `content://` URI、跳过 DSD/APE、且未对 CUE 分轨做按区间计算；`LocalReplayGainScanner` 不计算 `albumReplayGain` 与 True Peak。
   - `SpectrogramGenerator` 直接调用系统 `MediaExtractor`，无法分析 `.ape` / `.dsf` / `.dff`，且对 CUE 虚轨分析整个物理音轨而非单分轨时段。
6. **DLNA 投屏缺少进阶控制**（[DlnaCastManager.kt](file:///d:/MyMusic%20-%20Copy%20(3)/app/src/main/java/com/auralis/app/DlnaCastManager.kt)）：仅支持推送与播放/暂停/停止，尚无进度 `Seek`、投屏端音量（`RenderingControl:1`）、播放位置轮询及下一曲预推送 (`SetNextAVTransportURI`)；CUE 分轨投屏为整文件。

### B. 播放器、队列与主页交互层
7. **部分 UI 注释/定义存在失效或半成品代码**：
   - [ControlStyle.kt:46](file:///d:/MyMusic%20-%20Copy%20(3)/app/src/main/java/com/auralis/app/ControlStyle.kt#L46) `controlStyleFromKey` 忽略参数始终返回 `ControlStyle.GLASS`，使已编写好的 `ControlStyle.SOLID` 主题样式无法被启用。
   - `FullScreenPlayer.kt`（[L2612-L2621](file:///d:/MyMusic%20-%20Copy%20(3)/app/src/main/java/com/auralis/app/FullScreenPlayer.kt#L2612-L2621) 与队列弹窗）中注释提及「歌词切换方向可反转」与「队列去重」，对应开关与去重逻辑未实现。
   - [PlaybackService.kt:1089](file:///d:/MyMusic%20-%20Copy%20(3)/app/src/main/java/com/auralis/app/PlaybackService.kt#L1089) `stripParentExtra` 为空桩函数，原样返回 `MediaItem`。
8. **队列面板体验缺口**（[PlayerQueuePanel.kt](file:///d:/MyMusic%20-%20Copy%20(3)/app/src/main/java/com/auralis/app/PlayerQueuePanel.kt)）：
   - 缺乏 **队列内搜索/过滤**、队列去重、清空队列及列表行封面/时长显示。
   - 平板大屏侧边队列面板因传入 `showHeader = false`，隐藏了「定位到当前播放 (`MyLocation`)」按钮。
9. **自定义歌单手动排序缺失**（[Song.kt](file:///d:/MyMusic%20-%20Copy%20(3)/app/src/main/java/com/auralis/app/Song.kt), [SongDao.kt](file:///d:/MyMusic%20-%20Copy%20(3)/app/src/main/java/com/auralis/app/SongDao.kt)）：`PlaylistSong` 联合表只有 `(playlistId, songPath)`，无 `orderIndex` 字段，用户歌单不支持手工拖拽调序。
10. **检索、筛选与删歌残留一致性**：
    - `searchQuery` 尚未过滤 `Smart Mixes`、`RECENT` 与 `HISTORY` 分页；`AudioLevel` 音质胶囊目前仅作用于「全部歌曲」与「收藏」。
    - `MusicAppScreen` / `HomeDuplicateFinderDialog` 删除曲目时直接删 `songs` 行而未顺便清理 `playlist_songs` 孤儿引用；`TagEditorDialog` 写入 Room `updateSongTags` 时未同步落库 `genre` 与 `year`（DB `songs` 表无此两列，仅写回原音频文件）。
11. **平板文件夹树未分栏**（[MusicAppScreen.kt](file:///d:/MyMusic%20-%20Copy%20(3)/app/src/main/java/com/auralis/app/MusicAppScreen.kt)）：平板双栏模式 (`isDualPane`) 仅支持平铺文件夹列表，默认的 `FolderTreeBrowser` 树状浏览仍为单栏全宽。
12. **其他生态细项**：
    - Android Auto `buildRootChildren()` 尚无 `Smart Mixes` 与 `Folders` 入口。
    - Scrobble 仅支持 **ListenBrainz**，尚未接入 **Last.fm**（注：旧版 README/更新日志中如仍有相关提及可按现状校准）。
    - `AuralisAodOverlay` 暂无播放进度细条与设备电量显示。
    - 大文件工程健康度：`FullScreenPlayer.kt`（~4566 行）、`MusicAppScreen.kt`（~3847 行）、`PlaybackService.kt`（~2982 行）体量偏大，且存在若干 `Icons.Filled.*`（`QueueMusic`/`PlaylistAdd`/`ArrowBack` 等）弃用图标编译告警。
