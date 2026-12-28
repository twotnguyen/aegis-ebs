#!/usr/bin/env bash
# Package AEGIS-EBS app release binaries into `updates/` and generate SHA-256 verified
# `updates/latest.json` + `updates/checksums-sha256.txt` served by `aegis-server :9447/updates/`.
#
# Usage:
#   ./run publish-update [--version 2.2.0] [--build 2] [--notes "..."] [--out-dir updates]
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$REPO"

PUBSPEC="$REPO/aegis-app/pubspec.yaml"
DEFAULT_RAW_VER="$(grep -E '^version:' "$PUBSPEC" | head -n 1 | awk '{print $2}' | tr -d '\r' || echo '2.1.0+1')"
DEFAULT_VER="${DEFAULT_RAW_VER%%+*}"
DEFAULT_BUILD="1"
if [[ "$DEFAULT_RAW_VER" == *"+"* ]]; then
  DEFAULT_BUILD="${DEFAULT_RAW_VER#*+}"
fi

VERSION="$DEFAULT_VER"
BUILD_NUM="$DEFAULT_BUILD"
NOTES="Bản cập nhật nội bộ AEGIS-EBS qua LAN Server (:9447)."
OUT_DIR="$REPO/updates"
APP_BUNDLE="$REPO/aegis-app/build/macos/Build/Products/Release/AEGIS-EBS.app"
SKIP_MACOS_ZIP=0

usage() {
  cat <<'EOF'
Usage: bash scripts/publish-lan-update.sh [options]

Options:
  --version <X.Y.Z>      Semantic version written to latest.json (default: from pubspec.yaml)
  --build <N>            Numeric buildNumber (default: from pubspec.yaml)
  --notes "<text>"       Release notes displayed in the app Update Dialog
  --out-dir <dir>        Output directory served by aegis-server (default: ./updates)
  --app-bundle <path>    Path to built AEGIS-EBS.app (default: aegis-app/build/macos/.../AEGIS-EBS.app)
  --skip-macos-zip       Do not re-zip AEGIS-EBS.app; only index existing files in --out-dir
  -h, --help             Show this help and exit
EOF
}

while [ $# -gt 0 ]; do
  case "$1" in
    --version) VERSION="${2:?--version requires a value}"; shift 2 ;;
    --build) BUILD_NUM="${2:?--build requires a value}"; shift 2 ;;
    --notes) NOTES="${2:?--notes requires a value}"; shift 2 ;;
    --out-dir) OUT_DIR="${2:?--out-dir requires a value}"; shift 2 ;;
    --app-bundle) APP_BUNDLE="${2:?--app-bundle requires a value}"; shift 2 ;;
    --skip-macos-zip) SKIP_MACOS_ZIP=1; shift ;;
    -h|--help) usage; exit 0 ;;
    *) echo "Unknown argument: $1" >&2; usage >&2; exit 2 ;;
  esac
done

# Strip optional leading 'v'
VERSION="${VERSION#v}"
VERSION="${VERSION#V}"

mkdir -p "$OUT_DIR"

# 1. Package macOS AEGIS-EBS.app if present
if [ "$SKIP_MACOS_ZIP" = "0" ] && [ -d "$APP_BUNDLE" ]; then
  if command -v ditto >/dev/null 2>&1; then
    echo "Packaging macOS bundle: $APP_BUNDLE -> $OUT_DIR/AEGIS-EBS-macOS.zip"
    rm -f "$OUT_DIR/AEGIS-EBS-macOS.zip"
    ditto -c -k --sequesterRsrc --keepParent "$APP_BUNDLE" "$OUT_DIR/AEGIS-EBS-macOS.zip"
  else
    echo "Warning: ditto not available on this OS; skipping macOS .app zip." >&2
  fi
fi

# 2. Pick up optional Windows ZIP / Android APK placed in repo root if not newer in OUT_DIR
for asset in AEGIS-EBS-Windows-x64.zip AEGIS-EBS-Android.apk; do
  if [ -f "$REPO/$asset" ]; then
    if [ ! -f "$OUT_DIR/$asset" ] || [ "$REPO/$asset" -nt "$OUT_DIR/$asset" ]; then
      echo "Copying $asset from repo root into $OUT_DIR/"
      cp -f "$REPO/$asset" "$OUT_DIR/$asset"
    fi
  fi
done

# 3. Also pick up local Flutter-built Android APK if present and not already copied
BUILT_APK="$REPO/aegis-app/build/app/outputs/flutter-apk/app-release.apk"
if [ -f "$BUILT_APK" ]; then
  if [ ! -f "$OUT_DIR/AEGIS-EBS-Android.apk" ] || [ "$BUILT_APK" -nt "$OUT_DIR/AEGIS-EBS-Android.apk" ]; then
    echo "Copying built Android APK into $OUT_DIR/AEGIS-EBS-Android.apk"
    cp -f "$BUILT_APK" "$OUT_DIR/AEGIS-EBS-Android.apk"
  fi
fi

# 4. Compute SHA-256 checksums and generate latest.json + checksums-sha256.txt
python3 - "$OUT_DIR" "$VERSION" "$BUILD_NUM" "$NOTES" <<'PY'
import datetime
import hashlib
import json
import os
import sys

out_dir, version, build_str, notes = sys.argv[1:5]
try:
    build_num = int(build_str)
except ValueError:
    build_num = 1

candidates = [
    ("macos", "AEGIS-EBS-macOS.zip"),
    ("windows", "AEGIS-EBS-Windows-x64.zip"),
    ("android", "AEGIS-EBS-Android.apk"),
]

platforms = {
    "ios": {
        "url": "https://github.com/twotnguyen/aegis-ebs/releases/latest"
    }
}
checksum_lines = []

for key, filename in candidates:
    fpath = os.path.join(out_dir, filename)
    if not os.path.isfile(fpath):
        continue
    h = hashlib.sha256()
    with open(fpath, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    digest = h.hexdigest()
    size = os.path.getsize(fpath)
    platforms[key] = {
        "file": filename,
        "sha256": digest,
        "sizeBytes": size,
    }
    checksum_lines.append(f"{digest}  {filename}")
    print(f"  [{key}] {filename} ({size / (1024 * 1024):.2f} MB) sha256={digest[:16]}...")

manifest = {
    "version": version,
    "buildNumber": build_num,
    "notes": notes,
    "publishedAt": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    "releaseUrl": "https://github.com/twotnguyen/aegis-ebs/releases/latest",
    "platforms": platforms,
}

manifest_path = os.path.join(out_dir, "latest.json")
with open(manifest_path, "w", encoding="utf-8") as f:
    json.dump(manifest, f, ensure_ascii=False, indent=2)
    f.write("\n")

checksums_path = os.path.join(out_dir, "checksums-sha256.txt")
with open(checksums_path, "w", encoding="utf-8") as f:
    f.write("\n".join(checksum_lines) + ("\n" if checksum_lines else ""))

print(f"Wrote {manifest_path} (v{version}+{build_num}, {len(checksum_lines)} binary asset(s))")
PY

echo "LAN update directory ready: $OUT_DIR"
echo "Start server with '--lan-status' so LAN/Hotspot devices can reach: http://<Mac-IP>:9447/updates/latest.json"
