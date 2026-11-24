@echo off
powershell.exe -NoProfile -ExecutionPolicy Bypass -File "%~dp0Create desktop shortcut.ps1"
if errorlevel 1 pause
