@echo off
setlocal
cd /d "%~dp0"
if not exist ".venv\Scripts\python.exe" (
  py -3.11 -m venv .venv
  if errorlevel 1 goto failed
)
call ".venv\Scripts\activate.bat"
python -m pip install --upgrade pip
if errorlevel 1 goto failed
python -m pip install -r requirements-dev.txt
if errorlevel 1 goto failed
python -m pytest -q
if errorlevel 1 goto failed
python -m PyInstaller --noconfirm --clean DarkroomPC.spec
if errorlevel 1 goto failed
echo.
echo Build complete: dist\DarkroomPC\DarkroomPC.exe
pause
exit /b 0
:failed
echo.
echo Build failed. Review the error above.
pause
exit /b 1
