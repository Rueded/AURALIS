@echo off
chcp 65001 >nul
cd /d "%~dp0"

echo [1/3] Installing runtime and PyInstaller dependencies...
python -m pip install --upgrade pip
python -m pip install -r requirements.txt pyinstaller
if errorlevel 1 (
    echo Failed to install dependencies.
    pause
    exit /b 1
)

echo [2/3] Building AuralisHub-win64.exe...
python -m PyInstaller ^
    --noconfirm ^
    --clean ^
    --onefile ^
    --console ^
    --name AuralisHub-win64 ^
    --hidden-import=waitress ^
    --hidden-import=mutagen.flac ^
    --hidden-import=mutagen.mp3 ^
    --hidden-import=mutagen.mp4 ^
    --hidden-import=mutagen.oggvorbis ^
    --hidden-import=mutagen.oggopus ^
    --hidden-import=mutagen.wave ^
    --hidden-import=mutagen.aiff ^
    --hidden-import=tkinter ^
    --hidden-import=tkinter.filedialog ^
    auralis_hub.py

if errorlevel 1 (
    echo Build failed.
    pause
    exit /b 1
)

echo [3/3] Done! Output: pc-hub\dist\AuralisHub-win64.exe
pause
