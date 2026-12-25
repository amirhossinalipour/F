@echo off
setlocal EnableExtensions EnableDelayedExpansion
set GRADLE_VERSION=8.13
set CACHE_ROOT=%USERPROFILE%\.gradle\masir-wrapper
set GRADLE_HOME=!CACHE_ROOT!\gradle-!GRADLE_VERSION!
if not exist "!GRADLE_HOME!\bin\gradle.bat" (
  if not exist "!CACHE_ROOT!" mkdir "!CACHE_ROOT!"
  set ZIP=!CACHE_ROOT!\gradle-!GRADLE_VERSION!-bin.zip
  powershell -NoProfile -ExecutionPolicy Bypass -Command "Invoke-WebRequest -UseBasicParsing 'https://services.gradle.org/distributions/gradle-!GRADLE_VERSION!-bin.zip' -OutFile '!ZIP!'; Expand-Archive -Path '!ZIP!' -DestinationPath '!CACHE_ROOT!' -Force; Remove-Item '!ZIP!' -Force"
)
call "!GRADLE_HOME!\bin\gradle.bat" %*
exit /b %ERRORLEVEL%
