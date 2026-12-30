@echo off
setlocal
cd /d "%~dp0"

set "MODE=%~1"
if "%MODE%"=="" set "MODE=--catalog"
if /I "%MODE%"=="catalog" set "MODE=--catalog"
if /I "%MODE%"=="live" set "MODE=--live"
if /I "%MODE%"=="vod" set "MODE=--vod"

if /I "%MODE%"=="--help" goto :usage
if /I "%MODE%"=="-h" goto :usage

set "PACKAGED_EXE=composeApp\build\compose\binaries\main\app\IVIDS\IVIDS.exe"
if /I "%~2"=="--exe" (
    if exist "%PACKAGED_EXE%" (
        echo Launching packaged Kotlin IVIDS [%MODE%]...
        "%PACKAGED_EXE%" %MODE% %3 %4
        exit /b %errorlevel%
    )
    echo Packaged executable not found at %PACKAGED_EXE%.
    exit /b 1
)

echo Launching Kotlin Desktop IVIDS from source [%MODE%]...
set "RUN_ARGS=%MODE%"
if not "%~2"=="" if /I not "%~2"=="--source" set "RUN_ARGS=%RUN_ARGS% %~2"
if not "%~3"=="" set "RUN_ARGS=%RUN_ARGS% %~3"
call .\gradlew.bat --max-workers=2 :composeApp:run --args="%RUN_ARGS%"
exit /b %errorlevel%

:usage
echo Usage: run_kotlin.bat [catalog^|live^|vod] [--exe]
exit /b 0
