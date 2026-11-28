<div align="center">

<img src="app/src/main/ic_launcher-playstore.png" width="128" alt="AURALIS">

# AURALIS 音澜

**Android 上的 USB Bit-perfect 无损播放器。**

绕过系统混音器，把原始 PCM 直送 USB DAC。

Bit-perfect · Hi-Res FLAC / WAV · 真实音频参数 · 多源歌词 · 局域网互传 · Android Auto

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
2. 读取 DAC 支持的采样率和 PCM 编码，选定输出格式
3. 调用 `AudioManager.setPreferredMixerAttributes()`，请求 `MIXER_BEHAVIOR_BIT_PERFECT`
4. 成功时提示"DAC 独占模式已启用"并显示采样率；设备不支持所选规格时提示失败，并保持系统默认混音
5. 关闭开关会清除这项设置，恢复系统混音

**要求**

- Android 14（API 34）及以上
- USB DAC，或带 USB 接口的耳放、耳机
- 在 设置 中打开 Bit-perfect，然后插上 DAC

**开启后的限制**

| 功能 | 状态 |
|---|---|
| 均衡器 | 旁路，系统音效没有地方可以挂，界面会提示 |
| 变速 | 锁定为 1.0x |
| 淡入淡出 | 自动停用 |

**怎么确认生效了**

启用时会弹出提示并显示采样率，设置里该项的副标题也会显示是否已绕过系统混音器。DAC 本身带采样率指示灯的话，可以直接对照。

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
| **格式** | FLAC、WAV 等，由 Media3 ExoPlayer 解码；DSF / DFF 会被识别并标注为 DSD |
| **USB Bit-perfect** | 见 [上文](#bit-perfect-无损输出) |
| **均衡器** | 系统 `Equalizer` / `BassBoost` / `LoudnessEnhancer`，支持 ReplayGain；直通开启时被旁路，界面会提示 |
| **其他** | 淡入淡出、睡眠定时、变速、A-B 循环、跳过首尾静音、基于电平的音量均衡 |

### 元数据

- 扫描阶段用 `jaudiotagger` 与 `MediaExtractor` 一次读完规格，并通过 Room（`OnConflictStrategy.IGNORE`）入库，播放时直接读库
- 详情面板：格式、采样率、位深、声道数（含 12 声道空间音频检测）、码率、ReplayGain、文件大小、时长、播放次数、最近播放、修改时间、路径
- 中英双语界面

### 封面与歌词

- **封面**：QQ 音乐、网易云、iTunes、Deezer 并发请求，取最先返回的有效结果
- **歌词**：网易云、QQ 音乐、酷狗、LRCLIB，优先级可在设置中调整；网易云提供逐字歌词时自动使用；有翻译时可在每行下方显示双语歌词
- **严格匹配**：按标题、歌手、时长打分，标题相似度低于 0.85 直接淘汰，总分低于 0.75 不采用
- 结果缓存为本地 `.lrc`，不重复请求
- 悬浮歌词：可拖动的系统级悬浮窗

### 同步与传输

- **局域网互传**：mDNS 发现设备，连通性经 ping 确认后才算在线，支持整批推送
- **Nearby 直连**：不依赖路由器，蓝牙发现，自动升级到 Wi-Fi 直连或热点
- **Google Drive 备份**：增量合并，多设备互不覆盖；敏感设置（如网易云 Cookie）用 AES-256-GCM 加密，可设备份口令（PBKDF2，60 万次迭代），口令由 Android Keystore 保护，不上传

### 界面

- Jetpack Compose + Material 3，封面取色动态主题，可选方形或唱片封面、星尘等动态背景
- 桌面小组件（Glance）
- Android Auto 车机模式
- 播放历史与统计

### 频谱与无损鉴定（实验性）

取歌曲约 1/3 处 20 秒的 PCM，加汉宁窗，做 2048 点 FFT，找到平均能量高于 -65dB 的最高频率作为截止频率估值，再给出参考判断并绘制频谱热力图。

> 这是基于经验阈值的启发式方法，会被编码器和低通设置影响，**不能**当作音频取证工具。

<br>

## 快速开始

### 安装

<!-- 发布后把链接换成真实地址 -->
从 [Releases](https://github.com/Rueded/AURALIS/releases) 下载最新的 APK，安装即可。

**系统要求**：Android 10（API 29）及以上。USB Bit-perfect 需要 Android 14（API 34）及以上，并且外接支持的 USB DAC。

### 首次使用

1. 授予音频读取权限，AURALIS 会开始扫描曲库
2. 在 设置 中开启 Bit-perfect，并插上 USB DAC；按需设置悬浮歌词和歌词源顺序
3. 想让歌词悬浮在其他应用上方，需要授予"显示在其他应用上层"权限

<br>

## 工作原理

```mermaid
flowchart LR
    subgraph UI
        A[Jetpack Compose]
    end
    subgraph Playback
        B[PlaybackService<br/>Media3 ExoPlayer]
        C[AudioMixerAttributes<br/>Bit-perfect]
    end
    subgraph Data
        D[(Room)]
        E[jaudiotagger<br/>MediaExtractor]
    end
    subgraph Network
        F[封面 / 歌词<br/>OkHttp]
        G[LAN · Nearby<br/>NanoHTTPD]
        H[Google Drive]
    end
    A --> B --> C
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
| 音频解析 | jaudiotagger, MediaExtractor, MediaMetadataRetriever |
| 存储 | Room, DataStore |
| 并发 | Kotlin Coroutines, Flow |
| 网络 | OkHttp, Gson, NanoHTTPD, Nearby Connections |
| 信号处理 | 自实现 2048 点 FFT + 汉宁窗 |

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
<summary><b>接上 DAC 了，为什么没有进入 Bit-perfect？</b></summary>

<br>

依次检查：系统是否为 Android 14 及以上；是不是 USB 连接的 DAC；设置里的开关是否已打开；DAC 是否支持所请求的规格（不支持时会弹出提示）。开关关了再开一次，可以重新发起请求。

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

- Bit-perfect 依赖 Android 14+ 的系统 API，并且需要 USB DAC；旧系统走默认混音路径
- Bit-perfect 目前按立体声（双声道）请求，多声道内容不在此范围
- DSD 文件只做识别和标注，没有专门的 DSD 处理（如 DoP）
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
