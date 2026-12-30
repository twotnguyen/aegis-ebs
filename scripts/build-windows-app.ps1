<#
.SYNOPSIS
    1-click local Windows x64 Release builder for AEGIS-EBS Flutter Desktop App.

.DESCRIPTION
    Builds `aegis-app` in Release mode on Windows (requires Flutter SDK + Visual Studio 2022
    "Desktop development with C++"), bundles `aegis-ca.crt` alongside `aegis_app.exe`, and
    archives the portable package to `dist\AEGIS-EBS-Windows-x64.zip`.

.PARAMETER CaCertPath
    Optional path to the Mac Host Server's `aegis-ca.crt` Internal Root CA PEM certificate.
    When omitted, uses `certs\aegis-ca.crt` if present, or existing `aegis-app\assets\certs\aegis-ca.crt`.

.PARAMETER SkipTests
    Skip `flutter analyze` and `flutter test` before building.

.PARAMETER OutputDir
    Output directory for `AEGIS-EBS-Windows-x64.zip` (default: `<repo>\dist`).

.EXAMPLE
    .\scripts\build-windows-app.ps1
    .\scripts\build-windows-app.ps1 -CaCertPath "C:\Users\team\Downloads\aegis-ca.crt"
#>
[CmdletBinding()]
param(
    [string]$CaCertPath = "",
    [switch]$SkipTests,
    [string]$OutputDir = ""
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

$RepoRoot = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$AppDir = Join-Path $RepoRoot "aegis-app"
$AssetCa = Join-Path $AppDir "assets\certs\aegis-ca.crt"
if ([string]::IsNullOrWhiteSpace($OutputDir)) {
    $OutputDir = Join-Path $RepoRoot "dist"
}

Write-Host "=== AEGIS-EBS Windows x64 Local Release Builder ===" -ForegroundColor Cyan
Write-Host "Repo: $RepoRoot"

# 1. Verify Flutter CLI is available
$flutterCmd = Get-Command flutter -ErrorAction SilentlyContinue
if (-not $flutterCmd) {
    throw "Khong tim thay lenh 'flutter' trong PATH. Hay cai dat Flutter SDK (stable) roi thu lai."
}
& flutter --version

# 2. Ensure Internal Root CA PEM (`aegis-ca.crt`) is bundled into Flutter assets
$assetCertDir = Split-Path $AssetCa -Parent
if (-not (Test-Path $assetCertDir)) {
    New-Item -ItemType Directory -Path $assetCertDir -Force | Out-Null
}

if (-not [string]::IsNullOrWhiteSpace($CaCertPath)) {
    if (-not (Test-Path $CaCertPath)) {
        throw "Khong tim thay tep chung chi CA tai: $CaCertPath"
    }
    Copy-Item -Path $CaCertPath -Destination $AssetCa -Force
    Write-Host "[CA] Da nhung Root CA tu: $CaCertPath" -ForegroundColor Green
} elseif (Test-Path (Join-Path $RepoRoot "certs\aegis-ca.crt")) {
    Copy-Item -Path (Join-Path $RepoRoot "certs\aegis-ca.crt") -Destination $AssetCa -Force
    Write-Host "[CA] Da dong bo Root CA tu certs\aegis-ca.crt" -ForegroundColor Green
} elseif (Test-Path $AssetCa) {
    Write-Host "[CA] Giu nguyen Root CA co san tai $AssetCa" -ForegroundColor Yellow
} else {
    throw "Thieu tep aegis-ca.crt! Hay chep certs/aegis-ca.crt tu may Mac va chay lai voi -CaCertPath <duong-dan>."
}

# 3. Fetch dependencies, analyze, test, and build Windows Release
Push-Location $AppDir
try {
    & flutter config --enable-windows-desktop
    & flutter pub get
    if ($LASTEXITCODE -ne 0) { throw "flutter pub get failed ($LASTEXITCODE)" }

    if (-not $SkipTests) {
        Write-Host "[CHECK] Running flutter analyze & flutter test..." -ForegroundColor Cyan
        & flutter analyze
        if ($LASTEXITCODE -ne 0) { throw "flutter analyze failed ($LASTEXITCODE)" }
        & flutter test
        if ($LASTEXITCODE -ne 0) { throw "flutter test failed ($LASTEXITCODE)" }
    }

    Write-Host "[BUILD] Running flutter build windows --release..." -ForegroundColor Cyan
    & flutter build windows --release
    if ($LASTEXITCODE -ne 0) { throw "flutter build windows --release failed ($LASTEXITCODE)" }
} finally {
    Pop-Location
}

# 4. Stage sidecar Root CA & README and create portable ZIP
$ReleaseDir = Join-Path $AppDir "build\windows\x64\runner\Release"
$ExePath = Join-Path $ReleaseDir "aegis_app.exe"
if (-not (Test-Path $ExePath)) {
    throw "Khong tim thay tep thuc thi sau build: $ExePath"
}

Copy-Item -Path $AssetCa -Destination (Join-Path $ReleaseDir "aegis-ca.crt") -Force
@"
AEGIS-EBS Windows x64 Client (EBSP/2.0 TLS 1.3)
===============================================
1. Giai nen toan bo thu muc nay (giu nguyen aegis_app.exe, cac tep .dll va thu muc data/).
2. App da nhung san Internal Root CA ben trong. Neu doi may chu Mac dung Root CA khac,
   dat bien moi truong AEGIS_EXTERNAL_CA_PATH tro toi tep certs/aegis-ca.crt
   (app khong tu dong nap tep sidecar de chong thay the CA trai phep).
3. Bam dup aegis_app.exe -> chon "Doi IP Server" -> nhap IP LAN/Hotspot cua Mac (:9443) -> bam Test 4 buoc.
"@ | Set-Content -Path (Join-Path $ReleaseDir "README-WINDOWS.txt") -Encoding UTF8

if (-not (Test-Path $OutputDir)) {
    New-Item -ItemType Directory -Path $OutputDir -Force | Out-Null
}
$ZipPath = Join-Path $OutputDir "AEGIS-EBS-Windows-x64.zip"
if (Test-Path $ZipPath) {
    Remove-Item $ZipPath -Force
}
Compress-Archive -Path (Join-Path $ReleaseDir "*") -DestinationPath $ZipPath -Force

$zipInfo = Get-Item $ZipPath
Write-Host ""
Write-Host "=== THANH CONG! ===" -ForegroundColor Green
Write-Host "Thu muc chay truc tiep : $ReleaseDir"
Write-Host "Goi nen portable ZIP   : $($zipInfo.FullName) ($([Math]::Round($zipInfo.Length / 1MB, 2)) MB)"
