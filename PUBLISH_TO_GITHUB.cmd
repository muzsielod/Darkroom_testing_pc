@echo off
setlocal
cd /d "%~dp0"
where git >nul 2>nul || (echo Git for Windows is required. & pause & exit /b 1)

git init -b main || exit /b 1
git add . || exit /b 1
git commit -m "Add Darkroom Windows standalone application v0.3.0"
if errorlevel 1 (
  echo Commit failed. Check that git user.name and user.email are configured.
  pause
  exit /b 1
)
git remote remove origin >nul 2>nul
git remote add origin https://github.com/muzsielod/Darkroom_testing_pc.git || exit /b 1
git push -u origin main
if errorlevel 1 (
  echo Push failed. Confirm that the repository exists and your GitHub account has write access.
  pause
  exit /b 1
)
echo Darkroom_testing_pc has been pushed successfully.
pause
