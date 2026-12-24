@echo off
setlocal
chcp 65001 >nul
set "BASH="
if exist "%ProgramFiles%\Git\bin\bash.exe" set "BASH=%ProgramFiles%\Git\bin\bash.exe"
if not defined BASH if exist "%ProgramFiles%\Git\usr\bin\bash.exe" set "BASH=%ProgramFiles%\Git\usr\bin\bash.exe"
if not defined BASH if exist "%ProgramFiles(x86)%\Git\bin\bash.exe" set "BASH=%ProgramFiles(x86)%\Git\bin\bash.exe"
if not defined BASH if exist "%LOCALAPPDATA%\Programs\Git\bin\bash.exe" set "BASH=%LOCALAPPDATA%\Programs\Git\bin\bash.exe"
if not defined BASH (
  for /f "delims=" %%I in ('where bash 2^>nul') do (
    if not defined BASH (
      echo %%I | findstr /i "\\System32\\bash.exe" >nul
      if errorlevel 1 set "BASH=%%I"
    )
  )
)
if not defined BASH (
  for /f "delims=" %%I in ('where bash 2^>nul') do (
    if not defined BASH set "BASH=%%I"
  )
)
if not defined BASH (
  echo Git Bash not found. Install Git for Windows, or run from Git Bash: ./run
  exit /b 1
)
"%BASH%" "%~dp0run" %*
