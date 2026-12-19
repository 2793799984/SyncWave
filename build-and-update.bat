@echo off
setlocal
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0build-and-update.ps1" %*
set "ERR=%ERRORLEVEL%"
if not "%ERR%"=="0" (
    echo.
    echo Build/update failed with exit code %ERR%.
    pause
    exit /b %ERR%
)
echo.
pause
