@echo off
rem Double-clickable / cmd-friendly wrapper for start.ps1.
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0start.ps1" %*
