# AURALIS Desktop — 旗舰级架构与全功能施工总方案（Master Plan v3.0 · `phase.md`）

> [!IMPORTANT]
> 本方案基于对 Android 端 `v16.1` 全量 **102 个 Kotlin 源文件**的逐项实盘核查，以及已确认的 **Stitch v4 旗舰视觉体系（项目 `18022656883944753873` 全 6 屏：Luminous Frosted Gallery × Apple Music × FabFilter Pro-Q 4）** 编写。
> 核心铁律：**100% 精准还原并超越 Stitch v4 的光影艺术感、全宽烟熏液态玻璃岛、满屏 FabFilter Pro-Q 4 DSP 画布与右下角 Control Center 弹层（彻底根除 WebView2 透字 Bug）；电脑端 100% 完整覆盖手机端全部音乐能力，并依托桌面多核 CPU + 独立 DAC/ASIO + 大屏/双屏全面超越手机端。**

---

## 一、确认的旗舰视觉体系：Stitch v4 Luminous Frosted Gallery × FabFilter Pro-Q 4

通过多轮对比评审，我们正式锁定 **Stitch v4（项目 `18022656883944753873`）** 作为 AURALIS Desktop 的唯一旗舰视觉北极星，并彻底修复此前实机中因外层 `filter: blur(0px)` 导致 WebView2 模糊失效的透字问题：

| 视觉支柱 | Stitch v4 旗舰规范（实机 1:1 还原并超越） |
|---|---|
| **封面光影氛围画布** | 纯净黑曜石底色（`#0B0B0E`）上铺展双层柔和模糊的当前专辑封面光晕 + 径向暗角与抗色带胶片微粒噪点；切歌时 900ms 丝滑交叉融合，让每一张专辑都拥有专属画廊光线 |
| **精确悬浮几何架构** | 左侧悬浮烟熏玻璃导航栏停在底栏上方（`top: 16px; left: 16px; bottom: 108px; width: 236px`），底部播放岛**全宽横跨窗口（`left: 16px; right: 16px; bottom: 14px; height: 78px`）**，比例庄重对称，滚动内容在烟熏毛玻璃后柔和晕化、绝不锐利透字 |
| **色彩克制与微标体系** | 仅用纯白（`#FFFFFF`）+ 苹果玫瑰红（`#FA2D48`，用于 Play 主按钮、激活图标、红心、**1.5px 细线波形已播段**与选定 EQ 节点）+ 翠绿（`#30D158`，Bit-Perfect 锁定态）；零土豪金、零杂乱灰框、零独立格式列 |
| **全屏级 FabFilter Pro-Q 4 DSP 画布** | 进入 DSP Studio 展开为满幅沉浸式母带工作台：顶部悬浮控条 + **85% 屏占比交互式 20Hz–20kHz 声学画布** + 画布底部悬浮节点参数胶囊（含滤波器类型/Freq/Gain/Q/Solo 耳机）+ 底部单行精密遥测条（Output Trim / Auto Clip-Fix / Crossfeed / L/R / LUFS / CORR / Peak） |
| **右下角 Control Center 弹层** | 点击底栏右下角扬声器图标，从按键正上方弹出 400px 烟熏磨砂 Control Center 浮层，一站式集成输出设备切换、WASAPI Exclusive 开关 + 三段式行内 Signal Path 与 AURALIS Connect 设备直连 |
| **4 列画廊首页 + 电影级全屏舞台** | Home 页呈现大尺寸 4 列 Recently Played、大圆形 Artists 肖像与 3 列 Smart Mixes 海报卡片；全屏沉浸舞台呈现 380×380 装裱封面/物理唱臂黑胶、玫瑰红细线波形与按距离分级景深虚化的电影级双语歌词 |

---

## 二、一眼惊艳的旗舰级动效与空间转场体系（Motion & Transition Spec）

真正大厂级的动效（Apple Keynote / Linear / Arc / Roon）**绝不是到处乱弹的橡皮糖动画**，而是 **极快、临界阻尼、具备真实物理空间连续性** 的编舞：

- **全局核心物理曲线**：
  - 空间容器 / 抽屉 / 舞台展开：`cubic-bezier(0.16, 1, 0.3, 1)`（`300ms–380ms`，瞬间启动、丝滑减速落地，零晃动）
  - 共享元素跃迁（Framer Motion `layoutId`）：`spring(stiffness: 380, damping: 36, mass: 0.9)`（高阻尼贴合，绝不乱颤）
  - 瞬态交互 / 悬停 / 按压：`120ms ease-out`
- **6 大招牌级空间转场与微交互**：
  1. **专辑墙 → 专辑详情 Hero 共享封面跃迁**：点击任意专辑封面，封面直接从网格飞跃放大至详情页左上角 `220×220` 装裱画框，同时顶部 OKLCH 专辑主色瀑如墨韵晕开，曲目列表以 `16ms` 轻交错浮现；点返回时封面原路精准归位。
  2. **底栏控制台 → 全屏沉浸舞台连续展开**：点击底栏封面或按 `F`，底栏专辑封面无闪现连续放大至全屏舞台中央，主工作区平滑退后沉降（`scale: 0.96`），右侧电影级歌词按距离景深浮现；退出时丝滑收回底栏。
  3. **原生推挤式右侧检查器（Reflow Push Drawer）**：打开队列 / 歌词 / 歌曲详情面板时，不是生硬盖住歌单的浮窗，而是像 Linear / Finder 检查器一样平滑挤压主画布宽度，零遮挡。
  4. **物理黑胶唱机 + 阻尼铝制唱臂**：全屏黑胶模式下，播放时唱臂物理落针到唱片纹路，暂停时弹簧抬臂；支持鼠标在唱片盘面上直接**搓盘拖拽定位进度**（复刻并升级手机端手感）。
  5. **桌面王牌 `Ctrl+K` 全局命令面板（Raycast / Linear 范式）**：任意界面按下 `Ctrl+K` 瞬弹居中极速命令面板，同时模糊检索 **歌曲 / 专辑 / 歌手 / 歌词片段 / EQ 预设 / 切换音频输出设备 / 远程控制手机 / 快捷指令**，纯键盘上下回车 0.2 秒直达。
  6. **声学硬件级微交互**：全曲波形进度条支持**高潮点磁吸定位 + 微光脉冲**；切歌时主色瀑 650ms 丝滑交叉融合；DSP 旋钮支持上下拖 / 滚轮 / `Shift` 0.01 精密微调 / 双击归零。

---

## 三、手机端（Android v16.1 全 102 文件）× 电脑端 100% 覆盖与全面超越矩阵

我们逐一盘点了 Android 端全部功能，并明确电脑端如何 **100% 对齐 + 借桌面性能实现降维超越**：

### 1. 音频解码、输出引擎与播放控制
| 能力项 | Android v16.1 已有 | Desktop 现状 | Desktop 升级超越目标 |
|---|---|---|---|
| **全格式无损解码** | FLAC / WAV / ALAC / AIFF / MP3 / AAC / OGG / **APE** / **`.cue` 分轨（UTF-8/GB18030）** | Symphonia 基础格式（缺 APE / CUE） | 完整补齐 **`.cue` 整轨镜像分轨**、**`.ape` / `.wv`** 与可选 FFmpeg 兜底 |
| **原生 DSD64–DSD512** | DSF / DFF 解析器 + **DoP v1.1** + FIR 抽取 24-bit PCM | 未实现 | 原生 Rust **DSF/DFF 解析器 + DoP v1.1 直通 + 64-bit 高阶多相 FIR DSD→PCM**（桌面算力可开更高阶滤波器，阻带衰减 >140dB） |
| **独占 Bit-Perfect 输出** | Android 14 USB `AudioMixerAttributes` | 基础 WASAPI Exclusive | **Windows WASAPI Exclusive（事件驱动零轮询）+ Windows ASIO 原生驱动直通 + macOS CoreAudio Hog Mode**，支持 44.1k–768kHz / 32-bit 硬件时钟锁定 |
| **真 Gapless & Crossfade** | ExoPlayer 无缝 + 等功率 `sin/cos` Crossfade + 140ms 无爆音微淡入淡出 | 单解码器切歌有间隙 | **双解码器预读真 0ms Gapless** + **等功率 `sin/cos` Crossfade** + **140ms 对数防爆音微淡入淡出** |
| **高精度重采样** | 系统混音器重采样 | 简单插值 | **`rubato` 64-bit Sinc/Polyphase 母带级重采样**（可选 2x/4x 整数倍升频，SNR >145dB） |
| **EBU R128 ReplayGain** | 读取 RG 标签 + 手机端离线响度扫描 | 未实现 | 读取 RG 标签 + **Rust `rayon` 多核离线 EBU R128 响度扫描（全库几千首数秒扫完，支持写入标签 + Track/Album 模式 + 防削波）** |
| **高级播放工具** | 变速不变调（Pitch-Lock）、半音移调、**432 Hz 调音**、**首尾静音跳过 (`TailSilence`)**、**A-B 循环**、睡眠定时、分设备安全音量记忆 | 未实现 | **100% 全部实现**，且桌面端时间拉伸与移调采用高精度 Phase Vocoder / WSOLA |
| **Spek 频谱鉴真仪** | 取 20s 片段 2048pt FFT 估算截止频率并绘热力图 | 未实现 | **全曲完整多核极速渲染高清频谱热力图**（支持 0–24kHz / 0–48kHz / 0–96kHz 切换、鼠标悬停精确读数 Hz/dB/时间、自由缩放平移、一键导出 PNG） |

### 2. 母带级 Pro DSP Studio 2.0（桌面算力彻底拉爆手机端）
| 能力项 | Android v16.1 已有 | Desktop 现状 | Desktop 升级超越目标 |
|---|---|---|---|
| **参量与动态 EQ** | 10 段级联去耦 + N 段 64-bit Vicanek PEQ + Shelf Ends + AutoEQ `.txt` + A/B 盲测 + Auto-Gain | 基础 10 段 + 参量框架 | **FabFilter Pro-Q 4 级 24 段自由动态 M/S 参数 EQ**：8 种滤波拓扑（Bell / Low&High Shelf / **6–48 dB/oct 陡峭 HPF & LPF** / Notch / Band Pass / **Tilt Shelf**）+ **真 Mid/Side 与 L/R 分声道独立处理** + **Dynamic EQ 动态阈值压缩/扩展** + **Solo Band 耳机独听** |
| **相位模式与卷积 FIR** | 最小相位 Biquad | 最小相位 Biquad | **Zero-Latency 最小相位 ↔ Linear Phase 线性相位 FIR 一键切换** + **真 `.wav` 脉冲响应卷积引擎**（支持 AutoEQ FIR 耳机校正 & 房间声学校正！） |
| **声场与限幅** | Crossfeed（BS2B / Chu Moy / Jan Meier / 30°–180°）、L/R 平衡、Mono Mix | 基础 BS2B + Balance + Mono | 全套 Crossfeed 模型 + **立体声宽度（Stereo Width）** + **4× 超采样 True-Peak 砖墙限幅器（dBTP）** |
| **专业计量分析仪** | 双轨 Pre+Post RTA | 基础 Pre+Post RTA | **4096pt Tilt (+4.5dB/oct) RTA + Peak Hold 峰值保持 + Freeze 曲线冻结** + **EBU R128 LUFS 表（M/S/I/True Peak）** + **相位相关仪（-1~+1）+ 李萨如矢量示波器（Goniometer）** |
| **设备绑定与双屏工作台** | 按输出设备自动记忆切换 EQ | 未实现 | **每台 DAC / 耳机 / 蓝牙设备自动绑定独立 EQ + 音量档案** + **一键弹出独立 DSP 副屏窗口** |

### 3. 曲库引擎、网络音源与发现组织
| 能力项 | Android v16.1 已有 | Desktop 现状 | Desktop 升级超越目标 |
|---|---|---|---|
| **曲库数据库与性能** | Room SQLite + 64KB 轻量头解析 + 封面 MD5 去重 | JSON 整库序列化 | **SQLite + FTS5 全文秒搜** + 增量扫描 + `notify` 实时目录监控 + **虚拟滚动列表**（10 万首曲库冷启动 <200ms，滚动恒定 120fps） |
| **多维度浏览与筛选** | 7 级音质过滤（DSD/Master/Hi-Res+/Hi-Res/CD/HQ/Standard）、层级文件夹树/平铺切换、多歌手智能拆分（乐队白名单）、歌单四宫格拼贴、多选批量操作、最近搜索历史 | 基础列表 + 简单 Hi-Res/Lossless 过滤 | **100% 全量覆盖** + 拖拽排序队列/歌单 + 自定义右键菜单 + 原生文件/目录拖拽导入 |
| **智能发现与分类** | **12 套动态 Smart Mixes**（换一批 / 移出单曲 / 一键存歌单 / 导出 M3U8）+ **按百科分类墙浏览（曲风/情绪/语种/BPM）** | 仅最近添加专辑 | **100% 完整实现**，结合大屏升级为杂志级发现画廊 |
| **网络音源直串** | **Subsonic / Navidrome / OpenSubsonic / Jellyfin / Emby / WebDAV** 直串与鉴权 Seek | 未实现 | **桌面端原生支持 NAS / Navidrome / Jellyfin / WebDAV 统一挂载进侧栏**，与本地曲库无缝混合播放、共享 Pro DSP 与歌词百科！ |
| **标签与封面编辑器** | 内置 Tag 编辑器（支持写回原文件 / 仅改曲库双模式）+ 4 源并发换封面 | 未实现 | **支持批量多选同时修改整张专辑标签**、从 iTunes/Deezer/网易云/QQ 一键拉取 1400px 高清封面写入文件 |

### 4. 歌词、乐理百科、互动与全屏舞台
| 能力项 | Android v16.1 已有 | Desktop 现状 | Desktop 升级超越目标 |
|---|---|---|---|
| **多区域免 Key 歌词** | `Auto / Global / CN` 路由（网易云/QQ/酷狗/LRCLIB）、严格打分匹配、**逐字卡拉 OK + 双语译文 + 罗马音**、偏移微调、手动搜歌词、`.lrc` 导入、**歌词片段搜歌** | 仅本地 `.lrc` + LRCLIB | **100% 完整移植全部歌词源与严格打分器**，支持逐字平滑高亮、双语、罗马音、偏移微调与歌词片段秒搜全库 |
| **百科、热评、高潮磁吸** | 乐理百科标签（点击跳转同风格本机曲库）、3 层 BPM 检测、**全曲波形 + 高潮标记点磁吸**、热评 / 歌手简介（Wikipedia/Deezer）、O(N) 相似歌曲匹配本机库 | 基础波形进度条（无高潮点/无百科/无热评） | **100% 完整覆盖**，大屏端以 Roon 杂志风格并排呈现歌手简介、乐理标签、热评与本机相似曲目推荐 |
| **桌面悬浮歌词** | 系统级悬浮歌词窗 | 未实现 | **独立无边框透明置顶桌面歌词小窗**：支持字体/双行/单行/配色自定义 + **一键鼠标穿透锁定**（打游戏/写代码完全不挡操作） |
| **沉浸全屏舞台 & 分享海报** | 4 款背景（流体光晕/律动地平线/星云微粒/纯黑 OLED）+ 黑胶搓盘 + **1080×1440 歌曲分享卡 & 年度听音档案长图** | 封面/黑胶 2 种 | **4 款全屏艺术舞台 + 物理唱臂黑胶搓盘 + 桌面端高清分享卡片 & 年度听音档案 PNG 一键导出/复制到剪贴板** |

### 5. 听歌统计、Last.fm 与三端 Google Drive 实时云同步
| 能力项 | Android v16.1 已有 | Desktop 现状 | Desktop 升级超越目标 |
|---|---|---|---|
| **深度听歌历史 & 统计** | 年度/月度排行、播放分布、按次数/最近瞬切、**Last.fm Scrobble** | 未实现 | 完整年度/月度听歌热力图（GitHub 贡献图风格）、曲风/音质分布图表 + **Last.fm Scrobble** |
| **Google Drive 全端云同步** | `appDataFolder` 内 `auralis_backup.json` 增量合并（收藏、播放历史按 `(归一化文件名, 时间戳)` 精准累加、歌单、EQ 预设、偏好设置）+ **PBKDF2 (60万次) + AES-256-GCM 加密** | 未实现 | **桌面端 OAuth 登录并 100% 兼容 Android `auralis_backup.json` 协议**，手机 ↔ 平板 ↔ 电脑三端收藏、歌单、听歌次数/时长、EQ 曲线实时合并永不覆盖 |

### 6. 跨设备互联与投屏生态
| 能力项 | Android v16.1 已有 | Desktop 现状 | Desktop 升级超越目标 |
|---|---|---|---|
| **AURALIS Connect v2** | LAN mDNS 发现 + 6 位 PIN/一键配对 + **双向整列推送/拉回（HTTP Range 无损串流）** + 对端/本机双向 6 维排序曲库 + **Cloud Relay AES-256-GCM 跨公网互控** | 已有基础 LAN + Cloud Relay 遥控框架 | 补齐 **Play on Device / Pull Here 双向无损串流接力** + 双向 6 维排序曲库浏览 + 极速零延迟状态同步 |
| **Listen Along v2（一起听）** | LAN 无损串流一起听 + Cloud 异地本机匹配 RTT/2 补偿一起听 | 未实现 | **桌面端可当房主（把电脑的无损大曲库实时同步播给手机）或当听众加入手机房间** |
| **4 路并发高速互传（内置替代 PC Hub）** | 4 路并发 256KB 直写 + HTTP Range 断点续传 | 未实现 | **电脑端直接内置高速双向传歌站**，拖拽曲目直接 4 路并发推送到手机，彻底取代独立简陋的 `pc-hub` 小工具 |
| **DLNA / UPnP 投屏** | SSDP 发现 + `AVTransport:1` SOAP 推流到电视/数播/功放 | 未实现 | 桌面端音频输出面板原生集成 **DLNA / UPnP 局域网无损投屏** |

### 7. 桌面端专属系统集成（手机没有的桌面特权）
- **Windows SMTC & macOS Now Playing**：完美响应键盘多媒体键、蓝牙耳机双击切歌、锁屏与任务栏缩略图封面控制。
- **系统托盘迷你控制器 + 常驻后台**：关闭窗口可选择最小化到托盘，托盘右键秒切歌/切输出设备。
- **全局热键（Global Hotkeys）**：后台任意应用下自定义全局快捷键控制播停、切歌、红心收藏、显隐悬浮歌词。
- **系统文件关联（「用 AURALIS 打开」）**：资源管理器双击 `.flac` / `.dsf` / `.cue` / `.wav` 直接唤起并秒播。
- **内置版本更新检测 & 崩溃日志诊断**。

---

## 四、7 阶段精准施工路线图（按阶段交付、每阶段实机验收）

```mermaid
flowchart LR
    P1["Phase 1<br/>Stitch v4 旗舰视觉 1:1 落地<br/>修复透字 + 空间转场"] --> P2["Phase 2<br/>母带级音频引擎<br/>Gapless / DSD / ASIO / Spek"]
    P2 --> P3["Phase 3<br/>Pro DSP Studio 2.0<br/>24段动态M/S + FIR + 双屏"]
    P3 --> P4["Phase 4<br/>全能歌词·百科·高潮磁吸<br/>悬浮穿透歌词 + SMTC/托盘"]
    P4 --> P5["Phase 5<br/>SQLite万首曲库 + Smart Mix<br/>网络音源 + 标签编辑器"]
    P5 --> P6["Phase 6<br/>听歌统计 + Last.fm<br/>Google Drive 三端云同步"]
    P6 --> P7["Phase 7<br/>Connect v2 双向串流/一起听<br/>高速传歌 + DLNA + 正式发版"]
```

### Phase 1：Stitch v4 旗舰视觉 1:1 精修落地 + 6 大电影级空间转场（✅ 已完成待实机验收）
- **1:1 对齐 Stitch v4 全 6 屏架构**：重构为侧栏停在底栏上方（`bottom: 108px`）+ **全宽悬浮烟熏液态玻璃底栏（`left: 16px; right: 16px`）**；彻底修复 WebView2 `backdrop-filter` 透字 Bug，还原 Stitch v4 柔润烟熏毛玻璃折射质感。
- **核心界面全面升级**：
  1. **Pro DSP Studio (v4)**：推倒旧右侧栏布局，重构为满屏 FabFilter Pro-Q 4 级交互画布 + 底部悬浮节点参数胶囊 + 底部单行母带遥测条；
  2. **Audio Output & Connect (v4)**：改为从底栏右下角扬声器按钮上方优雅弹出的 400px macOS Control Center 磨砂浮层（含三段式行内 Signal Path）；
  3. **Home & Discovery Gallery (v4)**：升级为大尺寸 4 列 Recently Played + 4 列圆形 Artists + 3 列动态 Smart Mixes 海报墙；
  4. **Seekbar & Fullscreen Stage (v4)**：升级为 Stitch v4 标志性 `#FA2D48` 玫瑰红细线波形 + 电影级左右分栏全屏舞台（含黑胶物理落针唱臂与分级景深歌词）；
  5. **全局 `Ctrl+K` 极速搜索与 6 大物理弹簧转场**。

### Phase 2：母带级多后端音频引擎（✅ 已完成待实机验收）
- **真 Gapless 双解码器预缓冲** + **等功率 `sin/cos` Crossfade** + **140ms 防爆音微淡入淡出**。
- **`rubato` 64-bit Sinc/Polyphase 重采样器**（可选整数倍升频）。
- **原生 DSD（DSF/DFF, DSD64–DSD512）**：DoP v1.1 直通 + 64-bit 多相 FIR DSD→PCM 转换。
- **完整格式补齐**：`.cue` 整轨镜像分轨（UTF-8 / GB18030）、`.ape` / `.wv`、WASAPI Exclusive 事件驱动强化 + **Windows ASIO** 探测接入。
- **发烧播放工具套件**：多核离线 **EBU R128 ReplayGain** 扫描与防削波归一化、**变速不变调（Pitch-Lock）+ 432Hz 调音**、**首尾静音跳过（TailSilence）**、**A-B 循环**、睡眠定时、分设备安全音量记忆。
- **内置 Spek 频谱鉴真仪**：Rust 多核高速生成整曲高清频谱热力图（0–24/48/96kHz、缩放平移、鼠标悬停精确读数、导出 PNG）。

### Phase 3：FabFilter Pro-Q 4 级 Pro DSP Studio 2.0
- 升级至 **24 段自由动态 M/S 参数 EQ**：Bell / Low & High Shelf / 6–48 dB/oct HPF & LPF / Notch / Band Pass / Tilt Shelf、每段独立 `Stereo / Mid / Side / L / R` 作用域、**Dynamic EQ 动态包络**、**Solo Band 耳机独听**。
- **双相位引擎**：`Zero-Latency` ↔ `Linear Phase` 线性相位 FIR + **`.wav` 脉冲响应卷积引擎** + AutoEQ `.txt` 一键导入。
- **专业声学计量台**：4096pt Tilt (+4.5 dB/oct) RTA + Peak Hold + Freeze、**EBU R128 LUFS 表**、相位相关仪 + **李萨如矢量示波器（Goniometer）**、4× 超采样 True-Peak 限幅器、完整 Headphone Crossfeed 模型。
- **分设备自动绑定 EQ 档案** + **一键弹出独立副屏 DSP 窗口**。

### Phase 4：全能歌词、乐理百科、高潮磁吸 & 桌面原生系统集成
- **多区域免 Key 歌词与封面引擎（`Auto / Global / CN`）**：网易云 / QQ / 酷狗 / LRCLIB 严格打分匹配（逐字卡拉 OK + 双语译文 + 罗马音 + 偏移微调 + 手动搜歌词 + `.lrc` 导入 + **歌词片段搜歌**）+ 4 源并发高清封面抓取。
- **百科、高潮与推荐**：全曲波形进度条叠加**高潮点磁吸微光**、乐理百科标签（可点击跳转同风格本机曲库）+ 3 层 BPM 检测、热评 / 歌手简介（Wikipedia/Deezer）+ O(N) 本机相似歌曲推荐。
- **4 款全屏艺术舞台**：Editorial Cover / 物理黑胶唱盘（可搓盘）/ 律动地平线（Reactive Horizon）/ 纯黑 OLED。
- **桌面专属系统体验**：**独立无边框桌面悬浮歌词（支持鼠标穿透锁定）**、**Windows SMTC / macOS Now Playing 媒体键与锁屏封面**、系统托盘迷你控制器与全局快捷键。

### Phase 5：SQLite + FTS5 万首极速曲库、网络音源、Smart Mixes 与标签编辑
- 持久化迁移至 **SQLite + FTS5** + 虚拟滚动列表（万首/十万首曲库毫秒启动与搜索）。
- 完整曲库管理：7 级音质过滤、多歌手智能拆分（乐队白名单）、层级文件夹树/平铺切换、歌单四宫格封面拼贴、多选批处理、**12 套动态 Smart Mixes**（换一批/移出/转歌单/M3U8 导出）、**按百科分类墙浏览**。
- **网络音源直串**：原生接入 **Subsonic / Navidrome / Jellyfin / Emby / WebDAV**。
- **批量音频标签 & 高清封面编辑器**（写原文件 / 仅改曲库双模式）+ **1080×1440 歌曲分享海报导出**。

### Phase 6：深度听歌统计、Last.fm 与三端 Google Drive 实时云同步
- 年度 / 月度听歌排行、热力图、音质/曲风分布统计 + **1080×1440 年度听音档案长图导出** + **Last.fm Scrobble**。
- **Google Drive 全端云同步**：桌面端 OAuth 授权读写 `appDataFolder/auralis_backup.json`，100% 兼容 Android `v16.1` 增量合并与 **PBKDF2 (60万次) + AES-256-GCM** 加密协议，手机 ↔ 平板 ↔ 电脑零冲突同步。

### Phase 7：AURALIS Connect v2 终极互通、DLNA 投屏与正式发版
- 补齐 **Play on Device / Pull Here 双向无损串流接力** + 对端/本机双向 6 维排序曲库。
- 补齐 **Listen Along v2（LAN 无损串流 + Cloud 异地本机同步一起听）**。
- 内置 **4 路并发高速局域网双向传歌站**（直接取代旧版 PC Hub）+ **DLNA / UPnP 局域网无损投屏**。
- 系统文件关联、自动更新检查、全链路测试 + GitHub Actions 正式打包 **Windows `.msi`/`.exe`** 与 **macOS `.dmg`**。

---

## 五、当前里程碑与下一步推进

1. **Phase 1 & Phase 2 已全部完成落地**：Phase 1（Stitch v4 旗舰视觉 + 流体极光 + 黑胶 + Live FFT + Pro EQ）与 Phase 2（真 0ms Gapless + 等功率 Crossfade + `rubato` 64-bit 重采样 + 原生 DSD64–512 DoP v1.1/64-bit FIR + `.cue`/`.ape` + 多核 EBU R128 ReplayGain + WSOLA 变速变调/432 Hz/静音跳过/A-B 循环/睡眠定时/分设备安全音量 + 全曲 Spek 频谱鉴真仪）均已通过 Rust 单元测试与 TypeScript 生产构建校验。
2. **下一步**：请在实机运行 `npm run tauri dev` 验收 Phase 2；验收满意后即刻进入 **Phase 3（Pro DSP Studio 2.0：24 段动态 M/S EQ + Linear Phase 线性相位 + `.wav` 卷积 + LUFS/相位矢量示波器 + 独立副屏 DSP 窗口）**！
