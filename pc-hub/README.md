# AURALIS PC Sync & ReplayGain Hub (`pc-hub`)

[简体中文](README.md) &nbsp;|&nbsp; [English](README.en.md)

**AURALIS PC Hub**（`AuralisHub-win64.exe`）是配合 **Android 版 AURALIS** 使用的 Windows 桌面伴侣服务（并非独立音乐播放器）。它负责在电脑端监控曲库、写入 ReplayGain 响度标签，并通过高速局域网 HTTP 服务把歌曲与 `.lrc` 歌词增量同步到手机。

- **EBU R128 动态增益自动化**：自动扫描电脑音乐目录，支持 `FLAC / MP3 / M4A / OGG / OPUS / WAV / AIFF`，使用 FFmpeg 分析真实响度与真峰值并写入标准 ReplayGain 标签（只写元数据标签，**不重编码、不破坏原始音频**），配合手机端「音量标准化」即可开箱即用。
- **高速局域网同步服务**：内置多线程 Waitress WSGI + 256 KB 大块流式传输 + HTTP `Range` 断点续传（默认监听 `5000` 端口），手机端并发对比本地文件后仅拉取缺失曲目与 `.lrc` 歌词。
- **Web 控制台（中英双语）**：启动后自动在浏览器打开控制面板，支持图形弹窗选择监控目录、调节参考响度（默认 `-18.0 LUFS`）、一键整理/重新扫描及查看实时队列日志。

> **分发声明**：本仓库及 GitHub Release 构建产物**不包含** `ffmpeg.exe` 或任何第三方加密音频转换工具（如 `ncm-mp3.exe`）。

---

## 快速开始（普通用户推荐）

### 1. 下载程序
前往本仓库 [**GitHub Releases**](https://github.com/Rueded/AURALIS/releases) 页面下载 `AuralisHub-win64.exe`（免安装 Python 环境，单文件运行；也可一并下载 `Setup.bat`）。

### 2. 配置 FFmpeg（用于 EBU R128 响度分析，三选一）
- **方式 A（最简 · 终端命令）**：在 PowerShell / CMD 中执行：
  ```powershell
  winget install Gyan.FFmpeg
  ```
  安装完成后重启一次 `AuralisHub-win64.exe` 即可通过系统 `PATH` 自动识别（可在命令行输入 `where ffmpeg` 验证）。
- **方式 B（一键脚本）**：将仓库的 [`Setup.bat`](Setup.bat) 放到 `AuralisHub-win64.exe` 同级目录并双击运行，脚本会自动从 Gyan.dev 下载 FFmpeg Release Essentials 并解压到 `tools\ffmpeg\bin\`，随后启动 Hub。
- **方式 C（手动放置）**：前往 [ffmpeg.org](https://ffmpeg.org/download.html) 或 [gyan.dev/ffmpeg/builds](https://www.gyan.dev/ffmpeg/builds/) 下载 Windows 构建版，将 `ffmpeg.exe` 放到以下任意位置：
  ```text
  AuralisHub-win64.exe 同级目录\
  ├─ AuralisHub-win64.exe
  └─ tools\
     └─ ffmpeg\
        └─ bin\
           ├─ ffmpeg.exe
           └─ ffprobe.exe   (可选)
  ```
  > 注：同样支持直接放到 `tools\ffmpeg.exe` 或与 EXE 同级的根目录。

### 3. 启动电脑端并连接手机
1. 确保电脑与手机处于**同一局域网（同一 Wi-Fi）**，且 Windows 防火墙允许 `AuralisHub-win64.exe`（端口 `5000`）进行本地网络通信。
2. 双击运行 `AuralisHub-win64.exe`，等待浏览器打开 Web 控制台：
   - 添加你要同步的本地音乐文件夹；
   - 记下页面顶部显示的 **局域网 IP**（例如 `192.168.1.25`）。
3. 在手机端 AURALIS 打开 **设置 → 连接与同步**：
   - 设置 **同步保存路径**；
   - 填入电脑的 **局域网 IP**；
   - 配置完成后，打开 **「在主界面显示 PC 同步快捷按钮」**，即可从首页右上角一键触发增量同步。

> **隐私提示**：首次运行会在程序同级目录生成 `config.json` 与 `date_added_index.json`。分享压缩包给他人时请勿携带你自己的 `config.json`（其中包含本机绝对路径配置）。

---

## 可选：USB + ADB 高速稳定传输

如果 Wi-Fi 速率波动或路由器开启了 AP 隔离，可以通过 USB 数据线 + ADB 端口转发稳定跑满有线带宽：

1. 在电脑安装 [Android SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools)（包含 `adb.exe`）。
2. 手机开启「开发者选项」与「USB 调试」，用数据线连接电脑并授权调试。
3. 在终端运行：
   ```bat
   adb reverse tcp:5000 tcp:5000
   ```
4. 在手机端 AURALIS **设置 → 连接与同步** 中将电脑 IP 填写为 `127.0.0.1` 即可通过 USB 隧道同步。使用完毕后可执行 `adb reverse --remove tcp:5000` 取消转发。

---

## 可选：外部 NCM 转换工具说明

出于授权、分发合规及版权考虑，本仓库与 Release **不会包含 `ncm-mp3.exe` 等任何解密/转码第三方可执行文件**。

- 如果你的曲库已经是标准音频格式（`FLAC / MP3 / M4A / OGG / OPUS / WAV / AIFF`），**完全无需配置此项**，所有 ReplayGain 与传输功能均可正常使用。
- 如你持有合法获取的外部转换工具，可在 Web 控制台展开 **可选：外部转换工具配置**，自行指定可执行文件路径；请确保仅处理你有权访问和转换的音频文件并遵守对应许可证。

---

## 本地从源码运行 / 打包 `.exe`

需要 **Python 3.10+**（Windows 建议 Python 3.11）：

```powershell
cd pc-hub
pip install -r requirements.txt
python auralis_hub.py
```

如需本地重新生成单文件 `AuralisHub-win64.exe`，直接运行：

```powershell
pc-hub\build_exe.bat
```

打包产物输出至 `pc-hub\dist\AuralisHub-win64.exe`。也可使用 GitHub Actions 工作流 [`.github/workflows/pc-hub.yml`](../.github/workflows/pc-hub.yml) 在云端自动构建并附带到 Release。

---

## 常见问题排查

- **程序提示找不到 FFmpeg**：在 CMD 运行 `where ffmpeg` 确认是否在系统 `PATH`；或通过上文 `Setup.bat` / 手动放置至 `tools\ffmpeg\bin\ffmpeg.exe`，之后在 Web 控制台点保存或重启程序。
- **手机端连不上电脑 IP**：确认手机与电脑未连接访客网络或路由器未开启客户端隔离（AP Isolation）；检查 Windows 防火墙是否拦截 `5000` 端口入站连接；或尝试上方的 USB + ADB 方案（`127.0.0.1`）。
- **传输完毕但手机曲库没显示新歌**：确认手机端 **设置 → 连接与同步 → 同步保存路径** 位于可扫描目录内，并在 AURALIS 曲库触发一次重新扫描。
