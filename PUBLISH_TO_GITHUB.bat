@echo off
setlocal EnableExtensions
cd /d "%~dp0"
set "REPO=muzsielod/Darkroom_testing_pc"

where git >nul 2>nul
if errorlevel 1 (
  echo Git is required. Install Git for Windows first.
  pause
  exit /b 1
)
where gh >nul 2>nul
if errorlevel 1 (
  echo GitHub CLI is required. Install it from https://cli.github.com/ and run gh auth login.
  pause
  exit /b 1
)

gh auth status >nul 2>nul
if errorlevel 1 (
  echo Sign in to the GitHub account that owns the muzsielod namespace:
  gh auth login
  if errorlevel 1 exit /b 1
)

if not exist ".git" git init
if errorlevel 1 exit /b 1
git branch -M main
if errorlevel 1 exit /b 1

for /f "delims=" %%N in ('git config user.name 2^>nul') do set "GIT_NAME=%%N"
if not defined GIT_NAME (
  set /p GIT_NAME=Enter the name to use for the initial Git commit: 
  git config user.name "%GIT_NAME%"
)
for /f "delims=" %%E in ('git config user.email 2^>nul') do set "GIT_EMAIL=%%E"
if not defined GIT_EMAIL (
  set /p GIT_EMAIL=Enter the email to use for the initial Git commit: 
  git config user.email "%GIT_EMAIL%"
)

git add .
if errorlevel 1 exit /b 1
git diff --cached --quiet
if errorlevel 1 (
  git commit -m "Initial Darkroom PC desktop application"
  if errorlevel 1 exit /b 1
)

echo.
echo Creating private repository %REPO% and pushing main...
gh repo create %REPO% --private --source . --remote origin --push
if errorlevel 1 (
  echo.
  echo The GitHub repository could not be created or pushed.
  echo Check that you are authenticated as an account with access to muzsielod.
  pause
  exit /b 1
)
echo.
echo Repository created and pushed: https://github.com/%REPO%
pause
