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
SIGN_KEY="${AEGIS_UPDATE_SIGN_KEY:-}"
PREFER_HTTPS="${AEGIS_UPDATE_HTTPS:-0}"

usage() {
  cat <<'EOF'
Usage: bash scripts/publish-lan-update.sh [options]

Options:
  --version <X.Y.Z>      Semantic version written to latest.json (default: from pubspec.yaml)
  --build <N>            Numeric buildNumber (default: from pubspec.yaml)
  --notes "<text>"       Release notes displayed in the app Update Dialog
  --out-dir <dir>        Output directory served by aegis-server (default: ./updates)
  --app-bundle <path>    Path to built AEGIS-EBS.app (default: aegis-app/build/macos/.../AEGIS-EBS.app)
  --sign-key <pem>       Optional Ed25519 private key PEM to sign checksums-sha256.txt & latest.json
  --tls                  Prefer https:// URL guidance when TLS is configured on :9447 / reverse proxy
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
    --sign-key) SIGN_KEY="${2:?--sign-key requires a value}"; shift 2 ;;
    --tls|--https) PREFER_HTTPS=1; shift ;;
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

# 4. Compute SHA-256 checksums, optionally sign with Ed25519, and verify consistency
python3 - "$OUT_DIR" "$VERSION" "$BUILD_NUM" "$NOTES" "$SIGN_KEY" "$PREFER_HTTPS" <<'PY'
import base64
import datetime
import hashlib
import json
import os
import subprocess
import sys
import tempfile

out_dir, version, build_str, notes, sign_key, prefer_https = sys.argv[1:7]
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


def sha256_file(path: str) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def build_manifest_signing_payload(ver: str, bnum: int, plats: dict) -> str:
    """Byte-for-byte match to AppUpdateService.buildManifestSigningPayload."""
    norm_ver = ver.strip().lstrip("vV").split("+", 1)[0].strip()
    parts = ["AEGIS_UPDATE_MANIFEST_V1", norm_ver, str(bnum)]
    for key in sorted(str(k) for k in plats.keys()):
        entry = plats[key]
        if not isinstance(entry, dict):
            continue
        fname = str(entry.get("file") or "").strip()
        raw_sha = str(entry.get("sha256") or "").strip().lower()
        sha = raw_sha if len(raw_sha) == 64 and all(c in "0123456789abcdef" for c in raw_sha) else ""
        parts.append(f"{key}:{fname}:{sha}")
    return "|".join(parts)


for key, filename in candidates:
    fpath = os.path.join(out_dir, filename)
    if not os.path.isfile(fpath):
        continue
    size = os.path.getsize(fpath)
    if size <= 0:
        sys.exit(f"publish-lan-update: refusing empty release asset: {fpath}")
    digest = sha256_file(fpath)
    platforms[key] = {
        "file": filename,
        "sha256": digest,
        "sizeBytes": size,
    }
    checksum_lines.append(f"{digest}  {filename}")
    print(f"  [{key}] {filename} ({size / (1024 * 1024):.2f} MB) sha256={digest[:16]}...")

checksums_path = os.path.join(out_dir, "checksums-sha256.txt")
with open(checksums_path, "w", encoding="utf-8") as f:
    f.write("\n".join(checksum_lines) + ("\n" if checksum_lines else ""))

# Strict checksum consistency verification: re-hash every recorded file to ensure
# nothing changed on disk and checksums-sha256.txt matches all manifest entries.
for line in checksum_lines:
    expected_digest, fname = line.split("  ", 1)
    fpath = os.path.join(out_dir, fname)
    actual_digest = sha256_file(fpath)
    if actual_digest != expected_digest:
        sys.exit(f"publish-lan-update: checksum consistency check failed for {fname}")

manifest = {
    "version": version,
    "buildNumber": build_num,
    "notes": notes,
    "publishedAt": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
    "releaseUrl": "https://github.com/twotnguyen/aegis-ebs/releases/latest",
    "transportScheme": "https" if prefer_https == "1" else "http",
    "platforms": platforms,
}

if sign_key:
    if not os.path.isfile(sign_key):
        sys.exit(f"publish-lan-update: Ed25519 signing key not found: {sign_key}")
    canonical = build_manifest_signing_payload(version, build_num, platforms)
    with tempfile.TemporaryDirectory(prefix="aegis-sign-") as tmpdir:
        canon_path = os.path.join(tmpdir, "manifest.canon")
        sig_path = os.path.join(tmpdir, "manifest.sig")
        with open(canon_path, "wb") as cf:
            cf.write(canonical.encode("utf-8"))
        subprocess.run(
            ["openssl", "pkeyutl", "-sign", "-inkey", sign_key, "-rawin",
             "-in", canon_path, "-out", sig_path],
            check=True,
        )
        with open(sig_path, "rb") as sf:
            sig_bytes = sf.read()
        if len(sig_bytes) != 64:
            sys.exit(f"publish-lan-update: expected 64-byte Ed25519 signature, got {len(sig_bytes)}")
        sig_b64 = base64.b64encode(sig_bytes).decode("ascii")

    # Raw base64 Ed25519 signature matching AppUpdateService.verifyManifestSignature()
    manifest["signature"] = sig_b64
    manifest["signatureAlg"] = "Ed25519"

    # Secondary CLI verification artifacts (checksums-sha256.txt.sig + public key PEM)
    checksums_sig = os.path.join(out_dir, "checksums-sha256.txt.sig")
    subprocess.run(
        ["openssl", "pkeyutl", "-sign", "-inkey", sign_key, "-rawin",
         "-in", checksums_path, "-out", checksums_sig],
        check=True,
    )
    pub_pem = subprocess.check_output(
        ["openssl", "pkey", "-in", sign_key, "-pubout"], text=True
    ).strip()
    pub_path = os.path.join(out_dir, "release-signing.pub.pem")
    with open(pub_path, "w", encoding="utf-8") as pf:
        pf.write(pub_pem + "\n")
    print(f"  [sign] Ed25519 signed canonical manifest ({len(canonical)} B) + {checksums_sig}")

manifest_path = os.path.join(out_dir, "latest.json")
with open(manifest_path, "w", encoding="utf-8") as f:
    json.dump(manifest, f, ensure_ascii=False, indent=2)
    f.write("\n")

print(f"Wrote {manifest_path} (v{version}+{build_num}, {len(checksum_lines)} binary asset(s), verified)")
PY

echo "LAN update directory ready: $OUT_DIR"
if [ "$PREFER_HTTPS" = "1" ]; then
  echo "Serve over pinned TLS (recommended): https://<Server-IP>:${AEGIS_HTTP_PORT:-9447}/updates/latest.json"
else
  echo "WARNING: Serving updates over plaintext HTTP (:9447) is vulnerable to LAN MITM; pass --sign-key <ed25519.pem> --tls for signed HTTPS distribution."
  echo "Dev LAN URL: http://<Mac-IP>:${AEGIS_HTTP_PORT:-9447}/updates/latest.json"
fi
