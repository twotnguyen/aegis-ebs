#!/usr/bin/env bash
# Launcher 1 lệnh cho 1 device JavaFX nhận cảnh báo theo zone.
# Keep this launcher executable in the repository.
# SIMULATION/TRAINING ONLY — không phải hệ thống báo động thật.
#
#   bash scripts/demo-zone-client.sh [--no-build] [DEVICE_CODE] [SERVER_HOST] [TLS_PORT] [TRUSTSTORE] [TRUSTSTORE_PASSWORD] [INBOX]
#
# Mặc định: DEV-A-F05-A-01, 127.0.0.1, 9443, certs/aegis-truststore.p12,
# aegis-demo, client-inbox-<DEVICE_CODE>.db.
# Chạy từ bất cứ đâu: script luôn cd về gốc repo trước khi gọi Java/Maven.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$REPO"

usage() {
  cat <<'EOF'
Usage: bash scripts/demo-zone-client.sh [--no-build|--build] [DEVICE_CODE] [SERVER_HOST] [TLS_PORT] [TRUSTSTORE] [TRUSTSTORE_PASSWORD] [INBOX]

Khởi động aegis-client (JavaFX desktop) cho MỘT device, kết nối TLS tới aegis-server.
Server phải đang chạy và máy này cần màn hình thật (JavaFX không headless).
Tự động bỏ qua bước mvn install khi aegis-client/target/classes và aegis-client/cp.txt
đã sẵn sàng & mới hơn mã nguồn/POM (tránh file-lock JAR khi chạy 2 cửa sổ song song trên Windows).

Cờ tùy chọn:
  --no-build             Bỏ qua bước biên dịch Maven (dùng thẳng classes + cp.txt đã có)
  --build                Ép biên dịch lại bằng mvn install trước khi chạy

Tham số (có thể bỏ qua từ trái sang phải để dùng mặc định):
  1  DEVICE_CODE          mặc định DEV-A-F05-A-01 (phải là device có thật trong server seed)
  2  SERVER_HOST          mặc định 127.0.0.1; "auto" = tìm server qua UDP discovery trong LAN
                         (Tailscale: IP tailnet của máy server — Tailscale không chuyển broadcast/multicast)
  3  TLS_PORT             mặc định 9443
  4  TRUSTSTORE           mặc định certs/aegis-truststore.p12 (đường dẫn tương đối tính từ gốc repo)
  5  TRUSTSTORE_PASSWORD  mặc định aegis-demo
  6  INBOX                mặc định client-inbox-<DEVICE_CODE>.db (SQLite, tương đối tính từ gốc repo)

Biến môi trường:
  DEVICE_SECRET          mặc định device-demo-secret (credential seed demo của server)
  USER_ID                UUID user enabled cho ACK_USER (tự lấy từ aegis.db khi server là 127.0.0.1/localhost; bỏ trống = ACK theo device)
  AEGIS_CLIENT_KEYSTORE  PKCS12 client keystore cho chế độ mTLS (vd: certs/client-dev01.p12; bỏ trống = server-auth TLS)
  AEGIS_CLIENT_KEYPASS   Mật khẩu client keystore cho mTLS (mặc định bằng TRUSTSTORE_PASSWORD khi AEGIS_CLIENT_KEYSTORE được đặt)

Ví dụ:
  bash scripts/demo-zone-client.sh
  bash scripts/demo-zone-client.sh --no-build DEV-A-F05-B-01 auto
  bash scripts/demo-zone-client.sh DEV-A-F05-B-02 127.0.0.1 9443
  bash scripts/demo-zone-client.sh DEV-A-F05-A-01 100.x.y.z 9443
  AEGIS_CLIENT_KEYSTORE=certs/client-dev01.p12 bash scripts/demo-zone-client.sh DEV-A-F05-A-01 auto

SIMULATION/TRAINING ONLY. Nhấn Ctrl+C để đóng cửa sổ client.
EOF
}

NO_BUILD="${AEGIS_NO_BUILD:-0}"
FORCE_BUILD=0
POSITIONAL=()
for arg in "$@"; do
  case "$arg" in
    -h|--help) usage; exit 0 ;;
    --no-build) NO_BUILD=1 ;;
    --build) FORCE_BUILD=1; NO_BUILD=0 ;;
    *) POSITIONAL+=("$arg") ;;
  esac
done

DEVICE_CODE="${POSITIONAL[0]:-DEV-A-F05-A-01}"
SERVER_HOST="${POSITIONAL[1]:-127.0.0.1}"
TLS_PORT="${POSITIONAL[2]:-9443}"
TRUSTSTORE="${POSITIONAL[3]:-certs/aegis-truststore.p12}"
TS_PASSWORD="${POSITIONAL[4]:-aegis-demo}"
INBOX="${POSITIONAL[5]:-client-inbox-${DEVICE_CODE}.db}"
DEVICE_SECRET="${DEVICE_SECRET:-device-demo-secret}"
USER_ID="${USER_ID:-}"
CLIENT_KEYSTORE="${AEGIS_CLIENT_KEYSTORE:-}"
CLIENT_KEYPASS="${AEGIS_CLIENT_KEYPASS:-}"
# the local aegis.db only matches the server when the server runs on this machine: a remote
# server has its own user UUIDs and rejects a foreign one (FORBIDDEN "unknown or disabled user")
case "$SERVER_HOST" in 127.0.0.1|localhost) LOCAL_SERVER=1 ;; *) LOCAL_SERVER=0 ;; esac
if [ -z "$USER_ID" ] && [ "$LOCAL_SERVER" = 1 ] && [ -f "$REPO/aegis.db" ] && command -v sqlite3 >/dev/null 2>&1; then
  USER_ID="$(sqlite3 "$REPO/aegis.db" \
    "SELECT id FROM users WHERE username='employee' LIMIT 1" 2>/dev/null || true)"
fi
if [ -z "$USER_ID" ]; then
  # remote server or no local aegis.db (Mac<->PC demo): ACK_USER is device-level
  echo "demo-zone-client: no USER_ID — ACK_USER will be recorded per device (no user UUID)"
fi

if [ -z "$DEVICE_CODE" ] || [ -z "$SERVER_HOST" ]; then
  echo "demo-zone-client: DEVICE_CODE và SERVER_HOST không được rỗng (xem --help)" >&2
  exit 2
fi
case "$TLS_PORT" in
  ''|*[!0-9]*) echo "demo-zone-client: TLS_PORT phải là số: $TLS_PORT" >&2; exit 2 ;;
esac

case "$TRUSTSTORE" in
  /*|[A-Za-z]:/*|[A-Za-z]:\\*) ;;
  *) TRUSTSTORE="$REPO/$TRUSTSTORE" ;;
esac
case "$INBOX" in
  /*|[A-Za-z]:/*|[A-Za-z]:\\*) ;;
  *) INBOX="$REPO/$INBOX" ;;
esac
if [ -n "$CLIENT_KEYSTORE" ]; then
  case "$CLIENT_KEYSTORE" in
    /*|[A-Za-z]:/*|[A-Za-z]:\\*) ;;
    *) CLIENT_KEYSTORE="$REPO/$CLIENT_KEYSTORE" ;;
  esac
  if [ ! -f "$CLIENT_KEYSTORE" ]; then
    echo "demo-zone-client: không thấy client keystore (mTLS): $CLIENT_KEYSTORE" >&2
    echo "demo-zone-client: sinh cert client bằng: bash scripts/gen-server-cert.sh certs aegis-demo --client-cert <name>" >&2
    exit 1
  fi
  if [ -z "$CLIENT_KEYPASS" ]; then
    CLIENT_KEYPASS="$TS_PASSWORD"
  fi
fi

if [ ! -f "$TRUSTSTORE" ]; then
  echo "demo-zone-client: không thấy truststore: $TRUSTSTORE" >&2
  echo "demo-zone-client: sinh cert demo bằng: bash scripts/gen-server-cert.sh" >&2
  exit 1
fi

# Git Bash paths (/c/...) mean nothing to a Windows JVM: hand Java C:/... paths.
CLIENT_KEYSTORE_JAVA=""
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*|Windows_NT)
    CP_SEP=';'
    JREPO="$(cygpath -m "$REPO")"
    TRUSTSTORE_JAVA="$(cygpath -m "$TRUSTSTORE")"
    INBOX_JAVA="$(cygpath -m "$INBOX")"
    [ -n "$CLIENT_KEYSTORE" ] && CLIENT_KEYSTORE_JAVA="$(cygpath -m "$CLIENT_KEYSTORE")"
    ;;
  *)
    CP_SEP=':'
    JREPO="$REPO"
    TRUSTSTORE_JAVA="$TRUSTSTORE"
    INBOX_JAVA="$INBOX"
    CLIENT_KEYSTORE_JAVA="$CLIENT_KEYSTORE"
    ;;
esac

CLASS_MARKER="$REPO/aegis-client/target/classes/aegis/client/ClientApp.class"
CP_FILE="$REPO/aegis-client/cp.txt"

cp_file_valid() {
  [ -s "$CP_FILE" ] || return 1
  local raw first_jar has_fx=0 entry
  raw="$(tr -d '\r\n' < "$CP_FILE")"
  [ -n "$raw" ] || return 1
  local -a entries=()
  IFS="$CP_SEP" read -r -a entries <<< "$raw" || true
  [ "${#entries[@]}" -gt 0 ] || return 1
  first_jar="${entries[0]}"
  if [ ! -f "$first_jar" ]; then
    if command -v cygpath >/dev/null 2>&1; then
      [ -f "$(cygpath -u "$first_jar" 2>/dev/null || true)" ] || return 1
    else
      return 1
    fi
  fi
  for entry in "${entries[@]+"${entries[@]}"}"; do
    case "$entry" in
      *javafx*) has_fx=1; break ;;
    esac
  done
  [ "$has_fx" = "1" ]
}

sources_newer_than() {
  local marker="$1" changed
  changed="$(find \
    "$REPO/pom.xml" \
    "$REPO/aegis-protocol/pom.xml" \
    "$REPO/aegis-core/pom.xml" \
    "$REPO/aegis-network-lab/pom.xml" \
    "$REPO/aegis-client/pom.xml" \
    "$REPO/aegis-protocol/src/main" \
    "$REPO/aegis-core/src/main" \
    "$REPO/aegis-network-lab/src/main" \
    "$REPO/aegis-client/src/main" \
    -type f -newer "$marker" 2>/dev/null | head -n 1 || true)"
  [ -n "$changed" ]
}

poms_newer_than() {
  local marker="$1" changed
  changed="$(find \
    "$REPO/pom.xml" \
    "$REPO/aegis-protocol/pom.xml" \
    "$REPO/aegis-core/pom.xml" \
    "$REPO/aegis-network-lab/pom.xml" \
    "$REPO/aegis-client/pom.xml" \
    -type f -newer "$marker" 2>/dev/null | head -n 1 || true)"
  [ -n "$changed" ]
}

if [ "$NO_BUILD" = "1" ]; then
  if [ ! -f "$CLASS_MARKER" ] || ! cp_file_valid; then
    echo "demo-zone-client: --no-build yêu cầu aegis-client đã build sẵn (chạy 1 lần không kèm --no-build trước)." >&2
    exit 1
  fi
  echo "demo-zone-client: --no-build enabled — skipping Maven build."
elif [ "$FORCE_BUILD" = "1" ] || \
     [ ! -f "$CLASS_MARKER" ] || \
     [ ! -d "$REPO/aegis-protocol/target/classes" ] || \
     [ ! -d "$REPO/aegis-core/target/classes" ] || \
     [ ! -d "$REPO/aegis-network-lab/target/classes" ] || \
     sources_newer_than "$CLASS_MARKER"; then
  echo "demo-zone-client: building aegis-client + dependencies (first run takes a minute)..."
  mvn -q -pl aegis-client -am -Dmaven.test.skip=true install
  rm -f "$CP_FILE"
  mvn -q -pl aegis-client dependency:build-classpath -Dmdep.outputFile=cp.txt -Dmdep.includeScope=runtime
elif ! cp_file_valid || poms_newer_than "$CP_FILE"; then
  echo "demo-zone-client: refreshing aegis-client/cp.txt (classes up-to-date)..."
  rm -f "$CP_FILE"
  mvn -q -pl aegis-client dependency:build-classpath -Dmdep.outputFile=cp.txt -Dmdep.includeScope=runtime
else
  echo "demo-zone-client: build up-to-date (classes + cp.txt) — skipping mvn install."
fi

CP_RAW="$(tr -d '\r\n' < "$CP_FILE")"
FX_MP=""
APP_CP="$JREPO/aegis-client/target/classes"
for m in protocol core network-lab; do
  APP_CP="$APP_CP$CP_SEP$JREPO/aegis-$m/target/classes"
done
_cp_entries=()
IFS="$CP_SEP" read -r -a _cp_entries <<< "$CP_RAW" || true
for entry in "${_cp_entries[@]+"${_cp_entries[@]}"}"; do
  [ -z "$entry" ] && continue
  case "$entry" in
    *javafx*) FX_MP="${FX_MP:+$FX_MP$CP_SEP}$entry" ;;
    *) APP_CP="$APP_CP$CP_SEP$entry" ;;
  esac
done

echo "demo-zone-client: device=$DEVICE_CODE -> tls://$SERVER_HOST:$TLS_PORT"
echo "demo-zone-client: truststore=$TRUSTSTORE_JAVA inbox=$INBOX_JAVA"
if [ -n "$CLIENT_KEYSTORE_JAVA" ]; then
  echo "demo-zone-client: mTLS client keystore=$CLIENT_KEYSTORE_JAVA"
  export AEGIS_CLIENT_KEYSTORE="$CLIENT_KEYSTORE_JAVA"
  export AEGIS_CLIENT_KEYPASS="$CLIENT_KEYPASS"
fi
echo "demo-zone-client: SIMULATION/TRAINING ONLY — không phải báo động thật"

ARGS=(
  --host "$SERVER_HOST"
  --port "$TLS_PORT"
  --device-id "$DEVICE_CODE"
  --device-secret "$DEVICE_SECRET"
  --truststore "$TRUSTSTORE_JAVA"
  --truststore-password "$TS_PASSWORD"
  --inbox "$INBOX_JAVA"
)
if [ -n "$USER_ID" ]; then
  ARGS+=(--user-id "$USER_ID")
fi
# mTLS client keystore + keypass are exported via AEGIS_CLIENT_KEYSTORE / AEGIS_CLIENT_KEYPASS
# (read natively by ClientConfig.fromArgs) instead of exposing --client-keypass in ps.

if [ -n "$FX_MP" ]; then
  exec java --module-path "$FX_MP" --add-modules javafx.controls,javafx.graphics \
    -cp "$APP_CP" aegis.client.ClientApp "${ARGS[@]}"
fi

join_javafx_args() {
  local out="" a esc
  for a in "$@"; do
    case "$a" in
      *$'\n'*|*$'\r'*)
        echo "demo-zone-client: refusing control characters in launch argument" >&2
        exit 2
        ;;
    esac
    esc="${a//\\/\\\\}"
    esc="${esc//\"/\\\"}"
    out="${out:+$out }\"$esc\""
  done
  printf '%s' "$out"
}

FX_ARGS_QUOTED="$(join_javafx_args "${ARGS[@]}")"
exec mvn -pl aegis-client javafx:run "-Djavafx.args=$FX_ARGS_QUOTED"
