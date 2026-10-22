@echo off
chcp 65001 >nul
title FitChain Demo Mode
set "PROJECT_ROOT=%~dp0"
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%PROJECT_ROOT%scripts\start-demo.ps1"
if errorlevel 1 (
  echo.
  echo [ERROR] Demo mode failed to start. See the message above.
  pause
  exit /b 1
)
