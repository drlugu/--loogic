@echo off
rem Local build entry point for Windows (avoids PowerShell execution-policy issues).
rem
rem This machine keeps JDK / Android SDK / Gradle inside .toolchain instead of the
rem system environment, so the setup stays removable. This script wires the env
rem vars and then calls the Gradle wrapper.
rem
rem Usage:
rem   tools\gradle.cmd                    -> test + lintDebug + assembleDebug
rem   tools\gradle.cmd :core:test         -> unit tests only
rem   tools\gradle.cmd :app:assembleDebug -> APK only
rem
rem Note: keep this file ASCII-only. cmd.exe reads it with the OEM code page, so
rem non-ASCII comments get mangled and break parsing.

setlocal enabledelayedexpansion

set "ROOT=%~dp0.."

if exist "%ROOT%\.toolchain\jdk" (
    for /d %%J in ("%ROOT%\.toolchain\jdk\*") do set "JAVA_HOME=%%~fJ"
    set "ANDROID_HOME=%ROOT%\.toolchain\android-sdk"
    set "ANDROID_SDK_ROOT=%ROOT%\.toolchain\android-sdk"
    set "ANDROID_USER_HOME=%ROOT%\.toolchain\android-home"
    set "GRADLE_USER_HOME=%ROOT%\.toolchain\gradle-home"

    if not exist "%ROOT%\.toolchain\tmp" mkdir "%ROOT%\.toolchain\tmp"
    set "TEMP=%ROOT%\.toolchain\tmp"
    set "TMP=%ROOT%\.toolchain\tmp"

    set "PATH=%JAVA_HOME%\bin;%PATH%"
    echo [toolchain] using workspace .toolchain
) else (
    echo [toolchain] .toolchain not found, falling back to system JDK and Android SDK
)

set "TASKS=%*"
if "%TASKS%"=="" set "TASKS=test lintDebug assembleDebug"

call "%ROOT%\gradlew.bat" %TASKS% --console=plain
exit /b %ERRORLEVEL%
