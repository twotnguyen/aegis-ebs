@echo off
setlocal
chcp 65001 >nul
if /i "%~1"=="--help" goto :help
if /i "%~1"=="-h" goto :help
if /i "%~1"=="help" goto :help
if "%~1"=="/?" goto :help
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
exit /b %ERRORLEVEL%

:help
echo AEGIS-EBS Launcher (SIMULATION / TRAINING ONLY)
echo.
echo Usage: run.cmd ^<command^> [args...]   (macOS/Linux: ./run ^<command^> [args...])
echo.
echo Commands:
echo   (no args) [flags...]         Start Edge server (SQLite WAL) + Web 3D Dashboard
echo                                Flags: --build, --ws-tls, --require-mtls, --lan-status,
echo                                       --unique-device-secrets, --db-type, --pg-*, --ha-*
echo   client [args...]             JavaFX employee device client (scripts/demo-zone-client.sh)
echo   operator-ui [args...]        JavaFX desktop Operator ^& Admin Console (e.g. run.cmd operator-ui auto)
echo   operator ^<cmd^> [args...]     Java CLI operator: publish ^| cancel ^| status
echo   demo ^<cmd^> [args...]         Demo helpers: reset ^| revoke ^| audit (scripts/demo_core.py)
echo   rmi [args...]                Read-only RMI stats of running server (TLS truststore default)
echo   verify-audit [args...]       Verify SHA-256 tamper-evident audit hash-chain (AuditVerifyMain)
echo   archive [args...]            Fetch/inspect JEP 290 TLS serialized alert archive (AlertArchiveMain)
echo   ha-primary [flags...]        Start Primary HA server + Dashboard (--ha-role primary, port 9448)
echo   ha-standby ^<host[:9448]^>     Start Standby HA server replicating from Primary (ServerMain)
echo   postgres [flags...]          Start server + Dashboard backed by PostgreSQL (--db-type postgres)
echo   -h, --help, help, /?         Print this help and exit
exit /b 0
