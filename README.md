<div align="center">

<img src="app/src/main/ic_launcher-playstore.png" width="128" alt="AURALIS">

# AURALIS 音澜

**Android 上的 USB Bit-perfect 无损播放器。**

绕过系统混音器，把原始 PCM 直送 USB DAC。

Bit-perfect · DSD (DoP) · 音频链路自检 · 多源歌词 · 局域网互传 · Android Auto

[![License](https://img.shields.io/github/license/Rueded/AURALIS?style=flat-square&color=blue)](LICENSE)
[![Platform](https://img.shields.io/badge/Android-10%2B-3DDC84?style=flat-square)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Compose](https://img.shields.io/badge/Jetpack_Compose-Material_3-4285F4?style=flat-square)](https://developer.android.com/jetpack/compose)
[![Media3](https://img.shields.io/badge/Media3-1.10-FF0000?style=flat-square)](https://developer.android.com/media/media3)
[![Stars](https://img.shields.io/github/stars/Rueded/AURALIS?style=flat-square)](https://github.com/Rueded/AURALIS/stargazers)
[![Downloads](https://img.shields.io/github/downloads/Rueded/AURALIS/total?style=flat-square&color=brightgreen)](https://github.com/Rueded/AURALIS/releases)

[简体中文](README.md) &nbsp;|&nbsp; [English](README.en.md)

[Bit-perfect](#bit-perfect-无损输出) · [截图](#截图) · [特性](#特性) · [v16.1 更新](#更新日志) · [快速开始](#快速开始) · [工作原理](#工作原理) · [构建](#从源码构建) · [常见问题](#常见问题) · [贡献](#参与贡献)

<img src="docs/screenshots/new/landscape.jpeg" width="860" alt="AURALIS">

</div>

<br>

## 为什么做这个

Android 默认的音频路径要先经过系统混音器：多个应用的声音在这里混合，并且通常被重采样到一个固定的采样率，再送给硬件。听 96kHz、192kHz 的文件时，就算接着很好的 USB DAC，数据在到达 DAC 之前也已经被改动过。

Android 14 开放了 `AudioMixerAttributes`，应用可以主动请求 Bit-perfect 输出。关键在于**应用必须自己去请求**。走默认路径的播放器不会触发它，所以接上 DAC 并不等于 Bit-perfect。

AURALIS 做的就是这件事：检测到 USB DAC 后，主动向系统请求 Bit-perfect 混音模式，同时把代价讲清楚，比如均衡器和变速在这个模式下不可用。

另外一个小问题：`MediaMetadataRetriever` 在部分机型上会把高采样率文件误报为 48kHz，界面上显示的数字和文件本身对不上。AURALIS 在扫描时用 jaudiotagger 直接解析文件头，把真实的采样率和位深写入数据库。

## Bit-perfect 无损输出

```mermaid
flowchart LR
    subgraph dp[默认路径]
        direction LR
        A1[播放器] --> M[系统混音器<br/>混音 / 重采样 / 音效] --> D1[USB DAC]
    end
    subgraph bp[AURALIS 开启 Bit-perfect]
        direction LR
        A2[AURALIS] -->|绕过混音器| D2[USB DAC]
    end
```

**怎么做的**

1. 检测已连接的 USB 音频设备（`TYPE_USB_DEVICE` / `TYPE_USB_HEADSET`）
2. 读取这首歌的真实采样率和位深（扫描时由 jaudiotagger 或 DSD 解析器写入数据库）
3. 用 `getSupportedMixerAttributes()` 列出 DAC 声明支持的 Bit-perfect 规格，选最接近的一档；位深未知时优先选高位深
4. 调用 `AudioManager.setPreferredMixerAttributes()`，请求 `MIXER_BEHAVIOR_BIT_PERFECT`
5. 每次切歌按新歌曲的规格重新协商；DAC 插拔时也会重新协商
6. 关闭开关或拔掉 DAC 时，恢复系统混音

**要求**

- Android 14（API 34）及以上
- 一个开放了 Bit-perfect 端点的 USB DAC。普通的 Type-C 耳机转接头通常只支持标准 USB 音频输出，不在其中

硬件卸载（Offload）与 Bit-perfect 互斥，开启一个会自动关闭另一个。

**开启后的限制**

| 功能 | Bit-perfect | 硬件卸载 |
|---|---|---|
| 均衡器 | 旁路，系统音效没有地方可以挂 | 取决于芯片，多数情况下失效 |
| 变速 | 锁定为 1.0x | 锁定为 1.0x |
| 淡入淡出 | 自动停用 | 自动停用，或不支持 |
| 频谱 / 律动条 | 正常（DoP 播放时不显示） | DSP 接管后，应用拿不到 PCM 数据 |

**怎么确认生效了**

设置 → 音频质量 的底部有「音频链路自检」，播放页点音质标签也能打开信号链路面板。里面有输出设备、硬件能力、当前 AudioSink 参数、DAC 声明的 Bit-perfect 规格、硬件卸载是否真的被 DSP 接管，以及当前的 DSD 路径。DAC 带采样率指示灯的话，也可以直接对照。

## DSD 播放

支持未压缩的 DSF 和 DFF（DSDIFF），从 DSD64 到 DSD512，由内置的解析器和解码器处理。不支持 DST 压缩的 DFF。设置里的「DSD 输出模式」有三档：

| 模式 | 行为 |
|---|---|
| 自动 | 满足条件时用 DoP v1.1，否则转成 24-bit PCM |
| DoP v1.1 | 同上，优先 DoP，条件不满足时同样退回 PCM |
| 24-bit PCM | 始终转成 PCM |

**DoP 的条件**：Bit-perfect 已经生效，并且 DAC 支持对应的 DoP 格式（DSD64 对应 176.4kHz / 24-bit）。DoP 播放时会自动关闭均衡器等音效并把音量设为 1.0，因为任何处理都会破坏 DoP 数据。

**转 PCM**：经过 FIR 抽取滤波输出 24-bit PCM。DSD64 输出 88.2kHz，DSD128 及以上输出 176.4kHz，设备不支持时退回其他格式。界面里的「DSD 路径」会显示当前走的是哪一条。

**找到文件**：Android 的系统媒体库不收录 `.dsf` / `.dff`。需要在 设置 → 音乐库 授予「所有文件访问」权限才能自动发现；也可以用「导入音频 / DSD 文件」，或在文件管理器里用「打开方式」。

## 截图

<table>
<tr><td align="center"><img src="docs/screenshots/new/potrait.jpeg" width="250" alt="播放页"><br><sub>播放页</sub></td><td align="center"><img src="docs/screenshots/new/lyrics.jpeg" width="250" alt="歌词页"><br><sub>歌词页</sub></td><td align="center"><img src="docs/screenshots/new/main.jpeg" width="250" alt="曲库"><br><sub>曲库</sub></td></tr>
<tr><td align="center"><img src="docs/screenshots/new/songInfo.jpeg" width="250" alt="歌曲详情与信号链路"><br><sub>歌曲详情与信号链路</sub></td><td align="center"><img src="docs/screenshots/new/eq.jpeg" width="250" alt="Audio DSP Console"><br><sub>Audio DSP Console</sub></td><td align="center"><img src="docs/screenshots/new/shareCard.jpeg" width="250" alt="音乐分享卡片"><br><sub>音乐分享卡片</sub></td></tr>
</table>

<details>
<summary><b>更多截图（全屏 Studio EQ、Crossfeed、唱片封面、歌手与统计、横屏多种背景）</b></summary>

<br>

<table>
<tr><td align="center"><img src="docs/screenshots/new/vinylPotrait.jpeg" width="240" alt="唱片封面"><br><sub>唱片封面</sub></td><td align="center"><img src="docs/screenshots/new/artist.jpeg" width="240" alt="歌手详情"><br><sub>歌手详情</sub></td><td align="center"><img src="docs/screenshots/new/ListeningHistory.jpeg" width="240" alt="年度听歌统计"><br><sub>年度听歌统计</sub></td></tr>
</table>

<table>
<tr><td align="center"><img src="docs/screenshots/new/dspConsole10band.jpeg" width="400" alt="全屏 Studio EQ（10 段母带台）"><br><sub>全屏 Studio EQ（10 段母带台）</sub></td><td align="center"><img src="docs/screenshots/new/dspConsoleParametric.jpeg" width="400" alt="全屏 Studio EQ（N 段参量）"><br><sub>全屏 Studio EQ（N 段参量）</sub></td></tr>
<tr><td align="center"><img src="docs/screenshots/new/crossfeed.jpeg" width="400" alt="耳机交叉馈电（Crossfeed）"><br><sub>耳机交叉馈电（Crossfeed）</sub></td><td align="center"><img src="docs/screenshots/new/vinylLandscape.jpeg" width="400" alt="横屏唱片封面"><br><sub>横屏唱片封面</sub></td></tr>
</table>

<table>
<tr><td align="center"><img src="docs/screenshots/new/albumMesh.jpeg" width="400" alt="横屏歌词页（专辑流体光晕）"><br><sub>横屏歌词页（专辑流体光晕）</sub></td><td align="center"><img src="docs/screenshots/new/reactiveHorizon.jpeg" width="400" alt="横屏歌词页（律动地平线）"><br><sub>横屏歌词页（律动地平线）</sub></td></tr>
<tr><td align="center"><img src="docs/screenshots/new/stardust.jpeg" width="400" alt="横屏歌词页（星云微粒）"><br><sub>横屏歌词页（星云微粒）</sub></td><td align="center"><img src="docs/screenshots/new/oled.jpeg" width="400" alt="横屏纯黑 OLED"><br><sub>横屏纯黑 OLED</sub></td></tr>
</table>

<table>
<tr><td align="center"><img src="docs/screenshots/audiochain.jpg" width="240" alt="音频链路自检"><br><sub>音频链路自检</sub></td><td align="center"><img src="docs/screenshots/spek.jpg" width="240" alt="全曲频谱分析"><br><sub>全曲频谱分析</sub></td><td align="center"><img src="docs/screenshots/nearby.jpg" width="240" alt="Nearby 互传"><br><sub>Nearby 互传</sub></td></tr>
</table>

</details>

## 特性

### 播放

| | |
|---|---|
| **格式** | FLAC、WAV、MP3、AAC 与 `.cue` 分轨镜像（支持 UTF-8 / GB18030），由 Media3 ExoPlayer 解码；DSF / DFF 见 [DSD 播放](#dsd-播放) |
| **USB Bit-perfect** | 见 [上文](#bit-perfect-无损输出) |
| **硬件卸载** | 可选，默认关闭（设置 → 音频质量）。把解码交给音频 DSP 以省电，只对芯片支持的格式有效，不支持时自动退回普通播放；与 Bit-perfect 互斥 |
| **PCM 输出精度** | 16-bit 安全、自动（USB DAC 时用 32-bit float，开着 Bit-perfect 时用整数输出）、32-bit float，切换时不用重启播放器 |
| **输出路由与切换** | 主页与播放器顶栏设备胶囊一键打开音频输出面板，支持在 USB DAC / 蓝牙 / 有线耳机 / 扬声器之间切换路由，并可呼出系统媒体输出面板（Android 14+）；内置音频通路拓扑（Signal Path）与硬件规格展示 |
| **均衡器** | 10 段参数均衡器（PEQ）+ 可交互频响曲线（DynamicsProcessing），支持 Preamp 调节与 AutoEQ `.txt` 导入，并支持按输出设备自动记忆与切换 EQ 曲线；Bit-perfect、DoP 或硬件卸载开启时旁路 |
| **队列与其他** | 支持长按拖拽排序、横滑移出队列（支持撤销）与一键存为新歌单；淡入淡出、睡眠定时、变速、A-B 循环、跳过首尾静音、ReplayGain 与手机端响度扫描 |
| **打开方式** | 在文件管理器里用「打开方式」可直接播放或导入 `.dsf`、`.dff`、`.flac`、`.wav` 等；设置 → 音乐库 也可以手动导入 |

### 元数据与曲库

- 扫描阶段用 `jaudiotagger` 与 `MediaExtractor` 一次读完规格，并通过 Room（`OnConflictStrategy.IGNORE`）入库，播放时直接读库
- 详情面板与内嵌修改：格式、采样率、位深、声道数（含 12 声道空间音频检测）、码率、ReplayGain、文件大小、时长、播放次数、最近播放、路径，以及内置 Tag 编辑器与全曲频谱分析
- **文件夹浏览与分轨**：独立的「文件夹」页签支持**层级目录树 / 全部展开**切换，支持 `.cue` 整轨镜像按音轨区间裁剪播放；支持主页多选批量操作（下一首、加入歌单、邻近发送、删除）
- **音质分层筛选与搜索**：支持按 `DSD` / `Master` / `Hi-Res+` / `Hi-Res` / `CD` / `HQ` / `Standard` 分级过滤、最近搜索历史以及专辑/歌手/歌单直达跳转
- 多歌手拆分：按 `,`、`/`、`、`、`&`、`feat.` 等分隔符拆开，并保留乐队名白名单（设置 → 音乐库 可开关）。点击多位歌手时可选跳转到哪一位；排序菜单随当前页签切换，并在专辑、歌手、文件夹详情页内提供独立曲目排序
- 跟随系统语言的中英双语界面（非中文系统默认使用英文）

### 封面与歌词

- **封面**：QQ 音乐、网易云、iTunes、Deezer 并发请求，取最先返回的有效结果；支持更换本地自定义封面与重新联网抓图
- **歌词**：网易云、QQ 音乐、酷狗、LRCLIB，优先级可在设置中调整；网易云提供逐字歌词时自动使用；有翻译时可在每行下方显示双语歌词
- **视觉与交互**：支持**按行距渐进景深模糊**，横屏全屏歌词支持整屏滑动滚动歌词（仅轻点空白处退出）
- **蓝牙 / 车载实时歌词（AVRCP）**：可选开启通过媒体元数据向支持的蓝牙耳机或车机实时推送当前歌词
- **严格匹配**：按标题、歌手、时长打分，标题相似度低于 0.85 直接淘汰，总分低于 0.75 不采用；结果缓存为本地 `.lrc`
- 悬浮歌词：可拖动的系统级悬浮窗，默认关闭，在 设置 → 歌词 里开启

### 同步与传输

- **PC Hub**（[`pc-hub/`](pc-hub/README.md)）：配套的 Windows 小工具。监视电脑上的音乐文件夹，用 FFmpeg 测量响度并写入 ReplayGain 标签（只写标签，不重新编码），同时在局域网提供 HTTP 服务，手机增量同步缺少的曲目和 `.lrc` 歌词。也可以用 `adb reverse` 走 USB。在 设置 → 连接与同步 里填好保存目录和电脑 IP 后，主页右上角会出现同步按钮
- **局域网互传**：mDNS 发现设备，连通性经 ping 确认后才算在线，支持整批推送
- **Nearby 直连**：不依赖路由器，蓝牙发现，自动升级到 Wi-Fi 直连或热点
- **Google Drive 备份**：增量合并，多设备互不覆盖。除了收藏、播放记录、歌单、EQ 预设，也同步外观、音效、歌词、排序、语言等偏好。敏感设置（如网易云 Cookie）用 AES-256-GCM 加密，可设备份口令（PBKDF2，60 万次迭代），口令由 Android Keystore 保护，不上传

### 界面

- Jetpack Compose + Material 3，4 款播放器背景：Android 13+ AGSL 封面流体光晕（含防色带胶片噪点与低版本回退）、律动地平线、星云微粒与极简纯黑，切到歌词页或队列时背景自动降暗；统一透明玻璃按钮与带等级色圆点的音质徽章、可叠加实时律动条
- **平板与大屏自适应**：基于实时容器尺寸响应横竖屏平滑过渡，横屏启用全高融合式侧栏（单击定位当前曲目 / 双击返回顶部）、迷你播放器居中停靠，以及专辑 / 歌手 / 文件夹 / 歌单双栏 Master-Detail 视图
- **迷你播放器**：支持左右滑切歌与跟手连续上拉展开全屏播放器，封面与曲名同步平滑切换
- 分享卡片 & **NFC 碰一碰传歌**：在全屏播放器或主页长按任意歌曲即可生成 1080×1440 PNG 卡片（封面海报 / 歌词金句 + 音质与双语译文 + 各平台单曲直达二维码），并可通过 **NFC 碰一碰（动态 HCE / 实体 NTAG 贴纸）** 直接面对面分享卡片配方与播放链接；接收端若曲库已收录该曲会自动匹配本地封面并一键起播
- 首次打开有两页的操作引导，可在设置里重新显示
- 桌面小组件（Glance）升级黑曜石自适应氛围框与 **Bit-Perfect `DIRECT`** / Hi-Res 徽章联动，通知栏支持四态播放模式同步与完整专辑元数据
- Android Auto 车机模式，关于页提供完整的 **权限详情与用途透明清单**（彻底移除录音权限）
- 播放历史与统计：年度、月度排行和播放分布（支持按播放次数 / 最近播放瞬时切换）与 Last.fm Scrobble

## 更新日志

完整的 `v13.6`、`v14.0`、`v15.0`、`v15.1`、`v15.3`、`v16.0` 与 `v16.1` 更新记录见 **[CHANGELOG.md](CHANGELOG.md)**。

> **`v16.1` 核心亮点**：专业母带级 **Pro DSP Studio 全屏横屏 EQ**（64-bit Vicanek 匹配 Biquad + 10 段级联去耦、真实双轨 Pre+Post 实时频谱 RTA、统一 ±18 dB 母带纵轴、A/B 盲测、Auto-Gain、窄屏自适应）；**AURALIS Connect v2 三合一互联中心 + AURALIS Cloud Relay 跨公网加密互控**（内置 `cloud-relay/` Cloudflare Workers 一键免费部署、AES-256-GCM 端到端加密、LAN 优先/5G 自动接管、LAN 对端/本机双向曲库 6 维排序与整列无损串流、硬件档位吸附百分比音量条）；**Listen Along v2**（支持 LAN 无损串流 + 异地 Cloud 本机曲库同步、持久化记忆与静默刷新）；**4 路并发高速传歌 + NFC 碰一碰 `IsoDep` 跨品牌直读与 0ms 响应式双向绑定**；**自定义全屏底栏**、**跨设备听歌历史精准累加 + 0ms 实时云恢复**，以及 `%`/`#`/`?` 特殊字符文件名播放修复。

> **`v16.0` 核心亮点**：全新 **三层 Liquid Glass 视觉体系与平板/手机横竖屏平滑空间过渡**；发烧 DSP 2.0（真 N 段设备绑定 PEQ / 精确 AutoEQ、左右声道平衡与单声道混音、140ms 无爆音微淡入淡出、分设备安全音量记忆、变速不变调与 432Hz 调音）；新增 **全曲波形进度条与高潮标记点磁吸微震**、**乐理百科分类墙（曲风/情绪/语种/BPM）与可点击标签直达**、**歌词搜歌与罗马音注音**、**热评/简介与相似歌曲推荐**；上线 **多区域免 Key 国际化元数据与歌词路由（Auto / Global / CN：LRCLIB · Deezer · iTunes · MusicBrainz · Wikipedia）**。

> **`v15.3` 核心亮点**：新增 **NFC 碰一碰音乐名片 & 歌词配方直传**（动态 HCE、全时被动收歌、NTAG 贴纸写入与本地库封面匹配）、**Bit-Perfect `DIRECT` 点亮灯与三段式链路拓扑**、**1080×1440 听音报告长图与歌曲 Bit-Perfect 印章**、独立注册的 **Glance 2.0 `2×2` 海报与横幅小组件**、**Smart Mixes 多列 Bento 网格 & 主页标签排序/显隐**，统一弹窗头部/背景虚化、收敛常驻歌词设置（无歌词可用且自动置灰显示项）、修复全屏频谱图展开与滑动边界，并上线关于页 **权限透明清单**（移除 `RECORD_AUDIO`）。

> **`v15.1` 核心亮点**：新增 **Headphone Crossfeed 交叉馈电**、**PEQ Shelf-Ends 搁架频响曲线**、**OLED AOD 息屏时钟 (`DreamService`)**、**状态栏歌词广播 (Flyme / SuperLyric)**、**黑胶盘面搓盘调进度**、**12 套可换一批/移出单曲的 Smart Mixes**、**仅改曲库标签编辑**，并修复 Nearby R8 闪退与全屏顶栏排版冲突。

> **`v15.0` 核心亮点**：新增 **APE / FFmpeg 软解扩展**、**Subsonic / Navidrome / Jellyfin / WebDAV 网络音源**、**DLNA / UPnP 局域网投屏**、**动态智能歌单**、**64KB 轻量音频头解析与封面 MD5 去重**、**ART Baseline Profile**、**独立 `:crash` 崩溃报告页**、**局域网 Token/PIN 鉴权**、**ViewModel 与大文件模块化拆分**、**Release R8 混淆压缩** 以及 **TalkBack 无障碍增强**。

### 频谱与无损鉴定（实验性）

取歌曲约 1/3 处 20 秒的 PCM，加汉宁窗，做 2048 点 FFT，找到平均能量高于 -65dB 的最高频率作为截止频率估值，再给出参考判断并绘制频谱热力图。

> 这是基于经验阈值的启发式方法，会被编码器和低通设置影响，**不能**当作音频取证工具。

<br>

## 快速开始

### 安装

前往 [Releases](https://github.com/Rueded/AURALIS/releases) 页面，按设备与用途选择对应文件下载：

| 文件 | 用途说明 |
|---|---|
| `AURALIS_v*-release.apk` | **日常使用推荐（Android 正式签名版）**，体积更小、运行性能最佳，普通手机/平板下载安装这个即可 |
| `AuralisHub-win64.zip` | **Windows 电脑配套端（Auralis PC Hub）**，用于跨设备传歌、ReplayGain 写入与局域网管理；解压后双击 `AuralisHub-win64.exe` 即可，`Setup.bat` 用于一键下载 FFmpeg |
| `Source code` | 源码归档，普通用户无需下载 |

> **从旧版 `debug.apk` 换装正式版（`release.apk`）提示**：  
> 因为 `debug` 测试版与已签名的 `release` 正式版使用不同签名密钥，无法直接覆盖升级（安装会提示“签名冲突 / 应用未安装”）。  
> 如你此前安装过旧版 `debug.apk` 并想切换到正式版，请务必先在 **设置 → 云备份** 点击「**立即备份**」（保留红心收藏、歌单、收听历史、EQ 预设与偏好设置；若设置过备份口令请记住口令），再**卸载原 `debug` 版**、重新下载并安装 `AURALIS_v*-release.apk`，装好后在 **设置 → 云备份** 点「**从云端恢复**」即可。

**系统要求**：Android 10（API 29）及以上。USB Bit-perfect 需要 Android 14（API 34）及以上，并且外接支持的 USB DAC。

### 首次使用

1. 授予音频读取权限，AURALIS 会开始扫描曲库。`.dsf` / `.dff` 不会被系统媒体库收录，需要在 设置 → 音乐库 开启「所有文件访问」，或使用手动导入、文件管理器的「打开方式」
2. 想用 Bit-perfect，在 设置 → 音频质量 打开开关并插上 USB DAC；「音频链路自检」可以确认当前设备的能力
3. 想让歌词悬浮在其他应用上方，需要授予"显示在其他应用上层"权限

<br>

## 工作原理

```mermaid
flowchart LR
    subgraph UI
        A[Jetpack Compose]
    end
    subgraph Playback
        B[PlaybackService<br/>Media3 ExoPlayer · Offload]
        C[DsdExtractor / DsdDecoder<br/>FIR 抽取 · DoP v1.1]
        D2[AudioMixerAttributes<br/>Bit-perfect]
    end
    subgraph Data
        D[(Room)]
        E[jaudiotagger<br/>DsdParser · MediaExtractor]
    end
    subgraph Network
        F[封面 / 歌词<br/>OkHttp]
        G[LAN · Nearby<br/>NanoHTTPD]
        H[Google Drive]
    end
    A --> B --> D2
    B --> C
    A --> D
    E --> D
    A --> F
    A --> G
    D --> H
```

**一次扫描，一次写入。** 以前读规格、取缩略图、写库是三趟磁盘 IO。现在 `jaudiotagger` 与 `MediaExtractor` 的结果合并后一次入库。列表里的音质标先由数据库字段和文件大小/时长估算，不等文件也不等网络；封面分三级加载（内存 `LruCache`，磁盘缩略图，联网抓取，最多同时 2 个），位图用 `RGB_565`，内存占用约减半。

**切歌不串数据。** `LaunchedEffect` 以 `audioPath` 为 key，切歌时上一首未完成的请求直接被取消；再加 500ms 防抖，写入处用 `Mutex`，保证延迟回包不会落到已经不是当前播放的歌曲上。

**后台分析只解码小窗口。** 结尾静音和电平估算只解码开头 12 秒、中段 20 秒、结尾 30 秒，按"路径、大小、修改时间、阈值"缓存，每首歌只分析一次，在单线程低优先级队列里跑。从后往前找结尾，有隐藏曲目时不会被误切。

**局域网要自己绑网络。** 手机连着"已连接但无法上网"的 Wi-Fi 时，系统会把默认网络切到移动数据，访问 `192.168.x.x` 的请求反而从蜂窝发出。`LanNet` 在目标确实位于当前 Wi-Fi 子网时才把 Socket 绑到 Wi-Fi 上。

### 技术栈

| 层 | 选型 |
|---|---|
| UI | Jetpack Compose, Material 3, Glance, AGSL RuntimeShader |
| 播放 | AndroidX Media3 1.10 (ExoPlayer, Session) |
| 音频解析 | jaudiotagger, DsdParser (.dsf/.dff), CueSheetParser (.cue), MediaExtractor, MediaMetadataRetriever |
| 存储 | Room (增量 Migration), DataStore |
| 并发 | Kotlin Coroutines, Flow |
| 网络 | OkHttp, Gson, NanoHTTPD, Nearby Connections |
| 信号处理 | FIR 抽取滤波 · DoP v1.1 · K 加权响度 (-18 LUFS) · 2048 点 FFT + 汉宁窗 |

<br>

## 从源码构建

需要 Android Studio（支持 AGP 8.13）和 JDK 11 以上。

```bash
git clone https://github.com/Rueded/AURALIS.git
cd AURALIS
./gradlew assembleDebug
```

产物在 `app/build/outputs/apk/debug/`。

<details>
<summary><b>依赖版本说明</b></summary>

<br>

`play-services-nearby` 固定在 **19.3.0**。19.5.x 的 `.kotlin_module` 由 Kotlin 2.4 编译，而项目使用 Kotlin 2.0.21，KSP 阶段会报 `Module was compiled with an incompatible version of Kotlin`。19.3.0 需要开启 core library desugaring，已在 `app/build.gradle.kts` 中配置。

</details>

<br>

## 常见问题

<details>
<summary><b>接上 Type-C 转接头 / DAC 后显示 Bit-Perfect 不支持？</b></summary>

<br>

- 检查系统是否为 Android 14（API 34）及以上
- 多数普通 Type-C 耳机转接头（`TYPE_USB_HEADSET`）或部分手机的 USB HAL 不会向系统开放 `MIXER_BEHAVIOR_BIT_PERFECT` 独占端点，因此 `getSupportedMixerAttributes()` 返回空列表，出现"设备不支持该规格"提示属正常现象，播放器会自动回退标准高质量 USB 输出
- 可在 **设置 → 音频质量 → 音频链路实时自检** 查看系统实际识别到的 Bit-Perfect 端点配置

</details>

<details>
<summary><b>为什么曲库扫不到 .dsf / .dff 文件？</b></summary>

<br>

Android 系统的 `MediaStore` 默认不会将 `.dsf` / `.dff` 索引为音频类型。在 **设置 → 音乐库** 中开启「全部文件访问权限」（Android 11+）后再点扫描，或者直接点击「导入音频 / DSD 文件」并在文件管理器中使用「打开方式 → Auralis」即可导入播放。

</details>

<details>
<summary><b>用别的播放器就不是 Bit-perfect 吗？</b></summary>

<br>

取决于它有没有主动向系统请求。Android 14 提供了接口，但需要应用自己调用；走默认路径的播放器，音频仍会经过系统混音器。

</details>

<details>
<summary><b>DSD 为什么没有走 DoP？</b></summary>

<br>

DoP 需要同时满足：Bit-perfect 已生效、DAC 支持对应的 DoP 采样率（DSD64 需要 176.4kHz，DSD128 需要 352.8kHz）。不满足时会自动转成 24-bit PCM。界面里的「DSD 路径」会显示实际走的路径。

</details>

<details>
<summary><b>硬件卸载和 Bit-perfect 能同时开吗？</b></summary>

<br>

不能，开启一个会自动关闭另一个。卸载是为了省电，只对芯片支持的格式有效；Bit-perfect 是为了不改动数据，目标相反。

</details>

<details>
<summary><b>为什么均衡器在 Bit-perfect 下不起作用？</b></summary>

<br>

Bit-perfect 让音频绕过系统混音器直达 USB DAC，系统级音效没有地方可以挂。这是预期行为，界面会显示"均衡器已旁路"，同时变速也会被锁定。

</details>

<details>
<summary><b>频谱鉴定说我的文件是转码的，可信吗？</b></summary>

<br>

只能当参考。判断依据是一个固定的 -65dB 阈值，部分编码器本身就有低通，会造成误判，反过来也可能漏判。

</details>

<details>
<summary><b>封面和歌词突然拿不到了</b></summary>

<br>

这些都是第三方的公开接口，不是官方授权，对方改接口就会失效。可以在设置里调整歌词源顺序，换一个来源试试。

</details>

<details>
<summary><b>升级后曲库数据还会被清空吗？</b></summary>

<br>

不再会。数据库（`AppDatabase`）已从破坏性迁移升级为正式增量 Migration，版本升级时会自动新增字段并保留原有的收藏、播放记录、歌单和 EQ 预设。跨设备或重装前仍建议配合 Google Drive 备份。

</details>

<br>

## 权限与隐私透明清单

AURALIS 无统计 SDK、无广告，**已彻底移除 `RECORD_AUDIO` 麦克风录音权限**（频谱与律动直接从 ExoPlayer 内部 PCM 流读取）。所有核心本地播放、64-bit DSP 均衡与标签索引均在本地完成：

| 权限 | 用途说明 | 不给/关闭的影响 |
|---|---|---|
| `READ_MEDIA_AUDIO` / `READ_EXTERNAL_STORAGE` | 扫描与播放本地音乐文件及内嵌标签 | 仍可通过文件管理器单首打开 |
| `MANAGE_EXTERNAL_STORAGE` | 仅用于同目录 `.lrc` 歌词读写、CUE 分轨及 DSD512 原生句柄（可选） | 不授权仍可正常听歌 |
| `POST_NOTIFICATIONS` / 前台服务 | 显示锁屏与通知栏媒体控制、保持后台播放稳定 | 仅影响通知控制显示 |
| `INTERNET` / Wi-Fi 多播 | 仅在开启在线歌词/封面、WebDAV/SMB/Subsonic NAS、DLNA 投屏、局域网一起听/传歌或 Drive 备份时使用 | 本地听歌完全离线可用 |
| `NEARBY_WIFI_DEVICES` / `BLUETOOTH*` | 仅用于主动点开「附近传歌」时点对点发现身边设备（声明 `neverForLocation`，Android 12 及以下按系统要求附带定位） | 不点附近传歌不采集也不触发 |
| `SYSTEM_ALERT_WINDOW` | 仅在手动开启「桌面悬浮歌词」时申请（可选） | 不开即不请求 |
| `REQUEST_INSTALL_PACKAGES` | 仅在你手动点击 GitHub Releases 应用内下载安装包时调起系统安装器 | 可手动浏览器下载安装 |
| `NFC` | 仅用于分享歌曲页「NFC 碰一碰传歌」与写实体 NFC 贴纸，绝不读取银行卡或门禁卡 | 无 NFC 硬件也可正常安装 |

## USB DAC 兼容性反馈

可以在 **设置 → 音频质量 → 音频链路自检 → 复制诊断报告** 一键导出硬件接口与 Bit-Perfect / DoP 实际表现，并通过仓库的 [USB DAC 兼容性 Issue 模板](https://github.com/Rueded/AURALIS/issues/new/choose) 提交实测型号。

## 已知局限

- Bit-perfect 依赖 Android 14+ 的系统 API，并且需要开放了对应端点的 USB DAC；旧系统和普通的 USB 耳机转接头走标准音频输出
- Bit-perfect 目前按立体声（双声道）请求，多声道内容不在此范围
- DSD：不支持 DST 压缩的 DFF；DoP 需要 DAC 支持对应的采样率，否则转 PCM；转 PCM 是实时滤波，不是原生 DSD 输出
- 开启硬件卸载且由 DSP 接管时，均衡器、变速、淡入淡出和频谱可能失效
- 频谱鉴定为启发式估算
- 封面和歌词依赖非官方的第三方接口

## 参与贡献

欢迎提 Issue 和 PR。报告问题时请附上：设备型号、Android 版本、出问题的文件格式，以及是否开启了 Bit-perfect。

## 版权声明

截图中出现的专辑封面、曲名和歌词，版权归各自权利人所有，仅用于展示本软件的界面与功能，与权利人没有隶属、授权或合作关系。本仓库不包含任何音频文件。权利人如认为不妥，请通过 [Issue](https://github.com/Rueded/AURALIS/issues) 联系，我会及时移除相关内容。

## 许可证

[GPL-3.0](LICENSE)

## 致谢

[AndroidX Media3](https://github.com/androidx/media) · [jaudiotagger](https://github.com/ijabz/jaudiotagger) · [NanoHTTPD](https://github.com/NanoHttpd/nanohttpd) · [LRCLIB](https://lrclib.net)
