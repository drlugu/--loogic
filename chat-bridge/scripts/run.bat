@echo off
chcp 65001 >nul
cd /d "%~dp0.."
if defined CHAT_BRIDGE_PYTHON (
  set "PY=%CHAT_BRIDGE_PYTHON%"
) else (
  set "PY=python"
)
"%PY%" -m src.server
pause