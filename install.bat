@echo off
rem Double-clickable / cmd-friendly wrapper for install.ps1.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0install.ps1" %*
