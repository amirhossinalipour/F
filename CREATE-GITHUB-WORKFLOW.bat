@echo off
setlocal
chcp 65001 >nul
set "ROOT=%~dp0"
set "SOURCE=%ROOT%build-apk.yml"
set "TARGET_DIR=%ROOT%.github\workflows"
set "TARGET=%TARGET_DIR%\build-apk.yml"

echo Creating GitHub Actions workflow folder...
if not exist "%SOURCE%" (
  echo ERROR: build-apk.yml was not found next to this file.
  echo Keep this BAT file and build-apk.yml in the same project folder.
  pause
  exit /b 1
)
if not exist "%TARGET_DIR%" mkdir "%TARGET_DIR%"
copy /Y "%SOURCE%" "%TARGET%" >nul
if errorlevel 1 (
  echo ERROR: Could not create the workflow file.
  pause
  exit /b 1
)
echo.
echo SUCCESS: .github\workflows\build-apk.yml is ready.
echo Now upload the project contents to your private GitHub repository.
echo If your file picker hides dot-folders, create the workflow on GitHub using build-apk.yml at the repository path:
echo .github/workflows/build-apk.yml
pause
