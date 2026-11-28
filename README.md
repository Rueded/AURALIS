<div align="center">

<img src="app/src/main/ic_launcher-playstore.png" width="128" alt="AURALIS">

# AURALIS 音澜

**Android 上的 USB Bit-perfect 无损播放器。**

绕过系统混音器，把原始 PCM 直送 USB DAC。

Bit-perfect · 原生 DSD (DSF/DFF) · 硬件卸载 Offload · 音频链路自检 · 多源歌词 · 局域网互传 · Android Auto

[![License](https://img.shields.io/github/license/Rueded/AURALIS?style=flat-square&color=blue)](LICENSE)
[![Platform](https://img.shields.io/badge/Android-10%2B-3DDC84?style=flat-square)](https://developer.android.com)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org)
[![Compose](https://img.shields.io/badge/Jetpack_Compose-Material_3-4285F4?style=flat-square)](https://developer.android.com/jetpack/compose)
[![Media3](https://img.shields.io/badge/Media3-1.10-FF0000?style=flat-square)](https://developer.android.com/media/media3)
[![Stars](https://img.shields.io/github/stars/Rueded/AURALIS?style=flat-square)](https://github.com/Rueded/AURALIS/stargazers)

[简体中文](README.md) &nbsp;|&nbsp; [English](README.en.md)

[Bit-perfect](#bit-perfect-无损输出) · [截图](#截图) · [特性](#特性) · [快速开始](#快速开始) · [工作原理](#工作原理) · [构建](#从源码构建) · [常见问题](#常见问题) · [贡献](#参与贡献)

<img src="docs/screenshots/hero.jpg" width="860" alt="AURALIS">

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
2. 读取数据库里该曲目由 `jaudiotagger` / `DsdParser` 解析出的真实采样率与位深；位深未知时优先选择 DAC 支持的高位深
3. 在 Android 14+ 上先通过 `getSupportedMixerAttributes()` 枚举 DAC 实际声明的 `MIXER_BEHAVIOR_BIT_PERFECT` 端点并挑选最佳匹配项，再调用 `AudioManager.setPreferredMixerAttributes()` 发起请求（不再盲目猜测规格）
4. **切歌自动重协商**：每次切换曲目时按当前歌曲的实际采样率/位深动态重新协商（如 44.1k / 88.2k / 96k / 176.4k / 192kHz）；支持在播放 DSD 时为兼容 USB DAC 启用 **DoP v1.1**
5. 关闭开关或移除 USB 设备时会清除偏好设置并恢复系统混音

**要求**

- **USB Bit-perfect**：Android 14（API 34）及以上 + 开放了 `MIXER_BEHAVIOR_BIT_PERFECT` 端点的 USB DAC（普通 Type-C 耳机转接头通常仅支持标准 USB 音频输出）
- **硬件音频卸载 (Offload)**：Android 10（API 29）及以上，与 Bit-perfect 互斥；开启后将支持的格式交由 SoC DSP 硬解，不支持时自动无缝回退软解

**开启后的限制**

| 功能 | USB Bit-perfect | 硬件卸载 (Offload) |
|---|---|---|
| 均衡器 | 旁路（系统音效无挂载点） | 取决于芯片 DSP（多数情况下失效） |
| 变速 | 锁定为 1.0x | 锁定为 1.0x |
| 淡入淡出 | 自动停用 | 自动停用（或不支持） |
| 频谱 / 律动条 | 正常（DoP 模式下归零避让） | DSP 接管时不经过应用 PCM 缓冲区 |

**怎么确认生效了**

可以在 **设置 → 音频质量** 底部的**音频链路实时自检**卡片，或播放页点击音质标签打开的信号链路面板中查看：当前输出设备、硬件上报能力、实时 `AudioSink` 参数、`getSupportedMixerAttributes()` 返回的 Bit-Perfect 端点列表、DSP Offload 真实接管状态（监听 `AudioOffloadListener.onOffloadedPlayback`），以及当前 DSD 渲染路径。DAC 本身带采样率指示灯的也可以直接对照。

## 截图

<table>
<tr><td align="center"><img src="docs/screenshots/player.jpg" width="250" alt="播放页"><br><sub>播放页</sub></td><td align="center"><img src="docs/screenshots/lyrics.jpg" width="250" alt="歌词页"><br><sub>歌词页</sub></td><td align="center"><img src="docs/screenshots/library.jpg" width="250" alt="曲库"><br><sub>曲库</sub></td></tr>
<tr><td align="center"><img src="docs/screenshots/details.jpg" width="250" alt="歌曲详情"><br><sub>歌曲详情</sub></td><td align="center"><img src="docs/screenshots/spectrogram.jpg" width="250" alt="频谱分析"><br><sub>频谱分析</sub></td><td align="center"><img src="docs/screenshots/nearby.jpg" width="250" alt="Nearby 互传"><br><sub>Nearby 互传</sub></td></tr>
</table>

<details>
<summary><b>更多截图（唱片封面、星尘背景、均衡器、横屏）</b></summary>

<br>

<table>
<tr><td align="center"><img src="docs/screenshots/vinyl.jpg" width="200" alt="唱片封面"><br><sub>唱片封面</sub></td><td align="center"><img src="docs/screenshots/starry-cover.jpg" width="200" alt="星尘背景"><br><sub>星尘背景</sub></td><td align="center"><img src="docs/screenshots/equalizer.jpg" width="200" alt="均衡器"><br><sub>均衡器</sub></td></tr>
</table>

<table>
<tr><td align="center"><img src="docs/screenshots/player-land.jpg" width="400" alt="横屏播放页"><br><sub>横屏播放页</sub></td><td align="center"><img src="docs/screenshots/starry-lyrics-land.jpg" width="400" alt="横屏歌词页（星尘背景）"><br><sub>横屏歌词页（星尘背景）</sub></td></tr>
</table>

</details>

## 特性

### 播放

| | |
|---|---|
| **格式** | FLAC、WAV、MP3、AAC 等由 Media3 ExoPlayer 解码；**原生支持 `.dsf` / `.dff` (DSD64/128/256/512)**：纯 Kotlin 解析器 + 自定义 Media3 管线，支持最高 **768-tap Blackman-Harris FIR 低通抽取**转 24-bit PCM（DSD64→88.2kHz，DSD128/256→176.4kHz），或对兼容 DAC 输出 **DoP v1.1** |
| **USB Bit-perfect** | 每曲自适应重协商（见 [上文](#bit-perfect-无损输出)） |
| **硬件卸载 (Offload)** | 可在 设置 → 音频质量 开启；开启后由芯片 DSP 硬解支持的格式，与 Bit-perfect 互斥 |
| **PCM 输出精度** | 支持热切换 `16-bit 安全` / `Auto` / `32-bit Float`，无需重启播放器 |
| **音频链路自检** | 设置 → 音频质量 底部实时展示输出设备、硬件能力、`AudioSink` 规格、DSP Offload 真实接管状态与 USB Bit-Perfect 端点 |
| **外部文件导入 (Open With)** | 支持从文件管理器「打开方式」直接播放或导入 `.dsf` / `.dff` / `.flac` / `.wav` 等音频；设置 → 音乐库支持手动导入及 Android 11+「所有文件访问」全盘发现 DSD |
| **均衡器** | 系统 `Equalizer` / `BassBoost` / `LoudnessEnhancer`，支持 ReplayGain；Bit-perfect 或 DoP 开启时自动旁路 |
| **其他** | 淡入淡出、睡眠定时、变速、A-B 循环、跳过首尾静音、基于电平的音量均衡 |

### 元数据与曲库

- 扫描阶段用 `jaudiotagger` 与 `MediaExtractor` 一次读完规格，并通过 Room（`OnConflictStrategy.IGNORE`）入库，播放时直接读库
- 详情面板：格式、采样率、位深、声道数（含 12 声道空间音频检测）、码率、ReplayGain、文件大小、时长、播放次数、最近播放、修改时间、路径
- **多歌手智能拆分与分页排序**：自动拆分常见合作分隔符（`,`、`/`、`、`、`&`、`feat.` 等）同时保留乐队白名单（可在 **设置 → 音乐库** 开关）；播放页点击多歌手可选择跳转哪位歌手；顶部排序菜单随「全部歌曲 / 专辑 / 歌手 / 歌单」页签动态切换专属排序方式
- 中英双语界面

### 封面与歌词

- **封面**：QQ 音乐、网易云、iTunes、Deezer 并发请求，取最先返回的有效结果
- **歌词**：网易云、QQ 音乐、酷狗、LRCLIB，优先级可在设置中调整；网易云提供逐字歌词时自动使用；有翻译时可在每行下方显示双语歌词
- **严格匹配**：按标题、歌手、时长打分，标题相似度低于 0.85 直接淘汰，总分低于 0.75 不采用
- 结果缓存为本地 `.lrc`，不重复请求
- 悬浮歌词：可拖动的系统级悬浮窗（首次启动默认关闭，可在 **设置 → 歌词** 按需开启）

### 同步与传输

- **PC 音乐同步与 ReplayGain 中枢 ([`pc-hub/`](pc-hub/README.md))**：配套开源 Windows 服务（GitHub Releases 提供免 Python 单文件 `AuralisHub-win64.exe` 与一键配置 FFmpeg 的 `Setup.bat`），支持自动计算多格式 ReplayGain 并通过多线程 Waitress + 256KB 流式块高速传歌到手机（亦支持 `adb reverse` 有线高速传输；首页右上角同步按钮默认隐藏，在 **设置 → 连接与同步** 配妥路径与 IP 后按需打开）
- **局域网互传**：mDNS 发现设备，连通性经 ping 确认后才算在线，支持整批推送
- **Nearby 直连**：不依赖路由器，蓝牙发现，自动升级到 Wi-Fi 直连或热点
- **Google Drive 备份**：增量合并，多设备互不覆盖；除收藏、播放记录、歌单、EQ 预设外，还同步外观、音效、歌词、排序、语言等应用偏好及歌词屏蔽清单；敏感设置（如网易云 Cookie）用 AES-256-GCM 加密，可设备份口令（PBKDF2，60 万次迭代），口令由 Android Keystore 保护，不上传

### 界面

- **纯暗黑美学 + Material 3**：专辑封面实时取色（含 `Cover Glow` 封面光晕）、方形/黑胶搓盘封面、统一 **2dp 细线进度条**（支持叠加实时律动条）、星尘等动态背景（外观/播放设置即时热生效）
- **高颜值分享卡片工作室**：全屏点击分享可生成 1080×1440 PNG 卡片（「封面海报」与「歌词金句」双模式、歌词字号调节、流光/黑曜石底、音质规格徽章、双语译文、`AURALIS` 水印，以及支持全平台聚合 `song.link` / 网易云 / QQ 音乐 / Spotify / Apple Music / YouTube Music 的**免登录单曲直链二维码**，适配唤起 App），也可一键复制曲目信息与链接
- **主界面引导与关于页**：首次打开从主界面启动两页式新手引导（支持随时跳过，可在设置中重新显示）；全新暗黑玻璃风 `关于` 页自动联动 Gradle 版本，连击 `AURALIS` Logo 5 次可解锁「个人声学档案」致敬卡；统一的实时 `RenderEffect` 毛玻璃浮层、设置 Hub + 5 个二级子页面、真实专辑/歌手详情页、字母索引与 MiniPlayer 手势
- 桌面小组件（Glance）
- Android Auto 车机模式
- 播放历史与收听足迹统计（年度/月度排行与播放分布）

### 频谱与无损鉴定（实验性）

取歌曲约 1/3 处 20 秒的 PCM，加汉宁窗，做 2048 点 FFT，找到平均能量高于 -65dB 的最高频率作为截止频率估值，再给出参考判断并绘制频谱热力图。

> 这是基于经验阈值的启发式方法，会被编码器和低通设置影响，**不能**当作音频取证工具。

<br>

## 快速开始

### 安装

从 [Releases](https://github.com/Rueded/AURALIS/releases) 下载最新的 APK，安装即可。

**系统要求**：Android 10（API 29）及以上。USB Bit-perfect 需要 Android 14（API 34）及以上，并且外接支持的 USB DAC。

### 首次使用

1. 授予音频读取权限，AURALIS 会开始扫描曲库；如需扫描被 Android MediaStore 忽略的 `.dsf` / `.dff` 文件，可在 **设置 → 音乐库** 开启「全部文件访问权限」或使用手动导入 / 文件管理器「打开方式」
2. 在 **设置 → 音频质量** 按需开启 USB Bit-perfect（与硬件卸载互斥），或通过页面底部的**音频链路实时自检**确认当前设备能力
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
        C[DsdExtractor / DsdDecoder<br/>768-Tap FIR · DoP v1.1]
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
| UI | Jetpack Compose, Material 3, Glance |
| 播放 | AndroidX Media3 1.10 (ExoPlayer, Session) |
| 音频解析 | jaudiotagger, DsdParser (.dsf/.dff), MediaExtractor, MediaMetadataRetriever |
| 存储 | Room, DataStore |
| 并发 | Kotlin Coroutines, Flow |
| 网络 | OkHttp, Gson, NanoHTTPD, Nearby Connections |
| 信号处理 | 768-Tap Blackman-Harris FIR · DoP v1.1 · 2048 点 FFT + 汉宁窗 |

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
<summary><b>升级后曲库数据没了</b></summary>

<br>

Room 目前使用 `fallbackToDestructiveMigration`，数据库版本升级时会清空重建，不做增量迁移。升级前建议先用 Google Drive 备份。

</details>

<br>

## 已知局限

- Bit-perfect 依赖 Android 14+ 的系统 API 与设备端开放 `MIXER_BEHAVIOR_BIT_PERFECT` 端点的 USB DAC；旧系统及普通 USB 耳机转接头走标准音频输出路径
- Bit-perfect 目前按立体声（双声道）请求，多声道内容不在此范围
- 支持未压缩的 DSF / DSDIFF（`.dsf` / `.dff`），**不支持** DST 压缩帧；原生 DoP v1.1 输出仅在 USB DAC 开放匹配的 Bit-perfect 端点时生效，其余设备统一走 768-tap FIR 转 24-bit PCM
- Android 11+ 自动扫描 `.dsf` / `.dff` 需要「全部文件访问权限」（或使用「打开方式」/ 设置页手动导入）
- 开启硬件卸载 (Offload) 且由 DSP 接管硬解时，均衡器、变速、淡入淡出与频谱可能失效
- 频谱鉴定为启发式估算
- 封面和歌词依赖非官方的第三方接口
- 数据库使用破坏性迁移

## 参与贡献

欢迎提 Issue 和 PR。报告问题时请附上：设备型号、Android 版本、出问题的文件格式，以及是否开启了 Bit-perfect。

## 版权声明

截图中出现的专辑封面、曲名和歌词，版权归各自权利人所有，仅用于展示本软件的界面与功能，与权利人没有隶属、授权或合作关系。本仓库不包含任何音频文件。权利人如认为不妥，请通过 [Issue](https://github.com/Rueded/AURALIS/issues) 联系，我会及时移除相关内容。

## 许可证

[GPL-3.0](LICENSE)

## 致谢

[AndroidX Media3](https://github.com/androidx/media) · [jaudiotagger](https://github.com/ijabz/jaudiotagger) · [NanoHTTPD](https://github.com/NanoHttpd/nanohttpd) · [LRCLIB](https://lrclib.net)
