@echo off
setlocal
cd /d "%~dp0"
title AURALIS PC Hub Setup

echo ========================================
echo    AURALIS PC Hub First-time Setup
echo ========================================
echo.

set "TARGET_EXE="
if exist "AuralisHub-win64.exe" set "TARGET_EXE=AuralisHub-win64.exe"
if not defined TARGET_EXE if exist "AURALIS.exe" set "TARGET_EXE=AURALIS.exe"

if not defined TARGET_EXE (
    echo [ERROR] AuralisHub-win64.exe not found.
    echo Please place Setup.bat in the same folder as AuralisHub-win64.exe.
    pause
    exit /b 1
)

if exist "tools\ffmpeg\bin\ffmpeg.exe" (
    echo [OK] FFmpeg already installed in tools\ffmpeg\bin\.
    goto :launch
)
if exist "tools\ffmpeg.exe" (
    echo [OK] FFmpeg already installed in tools\.
    goto :launch
)
if exist "ffmpeg.exe" (
    echo [OK] FFmpeg already installed alongside %TARGET_EXE%.
    goto :launch
)
where ffmpeg >nul 2>&1
if not errorlevel 1 (
    echo [OK] FFmpeg detected on system PATH.
    goto :launch
)

echo [INFO] Downloading FFmpeg release essentials from gyan.dev...
echo Please wait. This may take a few minutes depending on your network.
echo.

powershell -NoProfile -ExecutionPolicy Bypass -Command ^
 "$ErrorActionPreference='Stop';" ^
 "$url='https://www.gyan.dev/ffmpeg/builds/ffmpeg-release-essentials.zip';" ^
 "$zip=Join-Path $env:TEMP 'auralis-ffmpeg.zip';" ^
 "$dest=Join-Path $env:TEMP 'auralis-ffmpeg-extract';" ^
 "Invoke-WebRequest -Uri $url -OutFile $zip;" ^
 "if(Test-Path $dest){Remove-Item $dest -Recurse -Force};" ^
 "Expand-Archive -Path $zip -DestinationPath $dest -Force;" ^
 "$exe=Get-ChildItem $dest -Filter ffmpeg.exe -Recurse | Select-Object -First 1;" ^
 "if(-not $exe){throw 'ffmpeg.exe not found in archive.'};" ^
 "$bin=$exe.Directory.FullName;" ^
 "New-Item -ItemType Directory -Force 'tools\ffmpeg\bin' | Out-Null;" ^
 "Copy-Item (Join-Path $bin 'ffmpeg.exe') 'tools\ffmpeg\bin\ffmpeg.exe' -Force;" ^
 "$probe=Join-Path $bin 'ffprobe.exe'; if(Test-Path $probe){Copy-Item $probe 'tools\ffmpeg\bin\ffprobe.exe' -Force};" ^
 "& 'tools\ffmpeg\bin\ffmpeg.exe' -version | Select-Object -First 1;" ^
 "Remove-Item $zip -Force; Remove-Item $dest -Recurse -Force;"

if errorlevel 1 (
    echo.
    echo [ERROR] FFmpeg download or extraction failed.
    echo You can install it manually via: winget install Gyan.FFmpeg
    echo Or place ffmpeg.exe inside tools\ffmpeg\bin\.
    pause
    exit /b 1
)

echo.
echo [OK] FFmpeg setup completed.

:launch
echo.
echo Starting %TARGET_EXE%...
start "" "%~dp0%TARGET_EXE%"
exit /b 0
