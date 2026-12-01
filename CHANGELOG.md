# Changelog / 更新日志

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

## English Summary (v13.6 → v14.0)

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
