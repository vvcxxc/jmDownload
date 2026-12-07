@echo off
setlocal
cd /d "%~dp0"

if not exist "gradlew.bat" (
    echo [ERROR] gradlew.bat not found. Run this script from the project root.
    pause
    exit /b 1
)

set "DEBUG_APK=app\build\outputs\apk\debug\app-debug.apk"
set "RELEASE_APK=app\build\outputs\apk\release\app-release.apk"

echo ============================================================
echo  JM Downloader - One-click Build
echo ============================================================
echo.

echo [1/2] Building Debug APK...
echo ------------------------------------------------------------
rem Gradle may skip packageDebug when nothing changed. Move the old APK
rem away first so this build always produces a fresh file.
if exist "%DEBUG_APK%" move /y "%DEBUG_APK%" "%DEBUG_APK%.prev" >nul
call gradlew.bat :app:assembleDebug
if errorlevel 1 (
    if exist "%DEBUG_APK%.prev" move /y "%DEBUG_APK%.prev" "%DEBUG_APK%" >nul
    echo.
    echo [ERROR] Debug build failed.
    pause
    exit /b 1
)
if not exist "%DEBUG_APK%" (
    echo.
    echo [ERROR] Debug build succeeded but the APK was not found.
    pause
    exit /b 1
)
if exist "%DEBUG_APK%.prev" del /q "%DEBUG_APK%.prev" >nul

echo.
echo [2/2] Building Release APK...
echo ------------------------------------------------------------
if exist "%RELEASE_APK%" move /y "%RELEASE_APK%" "%RELEASE_APK%.prev" >nul
call gradlew.bat :app:assembleRelease
if errorlevel 1 (
    if exist "%RELEASE_APK%.prev" move /y "%RELEASE_APK%.prev" "%RELEASE_APK%" >nul
    echo.
    echo [ERROR] Release build failed.
    pause
    exit /b 1
)
if not exist "%RELEASE_APK%" (
    echo.
    echo [ERROR] Release build succeeded but the APK was not found.
    pause
    exit /b 1
)
if exist "%RELEASE_APK%.prev" del /q "%RELEASE_APK%.prev" >nul

echo.
echo ============================================================
echo  Build completed successfully.
echo ============================================================
echo.
for %%F in ("%DEBUG_APK%") do (
    echo [OK] Debug APK:   %%~fF
    echo      Modified: %%~tF  Size: %%~zF bytes
)
for %%F in ("%RELEASE_APK%") do (
    echo [OK] Release APK: %%~fF
    echo      Modified: %%~tF  Size: %%~zF bytes
)
echo.
echo Press any key to open the output directory...
pause >nul

start "" explorer.exe "app\build\outputs\apk"

endlocal
exit /b 0
