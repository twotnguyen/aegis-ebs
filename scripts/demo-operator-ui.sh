#!/usr/bin/env bash
# Launcher 1 lệnh cho JavaFX Desktop Operator & Admin Console (100% Java qua TLS :9443).
# Keep this launcher executable in the repository.
# SIMULATION/TRAINING ONLY — không phải hệ thống báo động thật.
#
#   bash scripts/demo-operator-ui.sh [--no-build] [SERVER_HOST|auto] [TLS_PORT] [TRUSTSTORE] [TRUSTSTORE_PASSWORD] [USERNAME]
#
# Mặc định: 127.0.0.1, 9443, certs/aegis-truststore.p12, aegis-demo, admin.
# Dùng trên máy thứ 2 (Windows): run.cmd operator-ui auto
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$REPO"

usage() {
  cat <<'EOF'
Usage: bash scripts/demo-operator-ui.sh [--no-build|--build] [SERVER_HOST|auto] [TLS_PORT] [TRUSTSTORE] [TRUSTSTORE_PASSWORD] [USERNAME]

Khởi động JavaFX Operator & Admin Console (100% Java qua EBSP/2.0 TLS).
Tự động bỏ qua bước mvn install khi aegis-client/target/classes và aegis-client/cp.txt
đã sẵn sàng & mới hơn mã nguồn/POM (an toàn khi mở song song nhiều cửa sổ trên Windows).

Cờ tùy chọn:
  --no-build    Bỏ qua bước biên dịch Maven (dùng thẳng classes + cp.txt đã có)
  --build       Ép biên dịch lại bằng mvn install trước khi chạy
  -h, --help    Hiển thị hướng dẫn này

Biến môi trường tùy chọn (mTLS):
  AEGIS_CLIENT_KEYSTORE  PKCS12 client keystore cho chế độ mTLS (vd: certs/client-admin.p12)
  AEGIS_CLIENT_KEYPASS   Mật khẩu client keystore (mặc định bằng TRUSTSTORE_PASSWORD)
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

SERVER_HOST="${POSITIONAL[0]:-127.0.0.1}"
TLS_PORT="${POSITIONAL[1]:-9443}"
TRUSTSTORE="${POSITIONAL[2]:-certs/aegis-truststore.p12}"
TS_PASSWORD="${POSITIONAL[3]:-aegis-demo}"
USERNAME="${POSITIONAL[4]:-admin}"
CLIENT_KEYSTORE="${AEGIS_CLIENT_KEYSTORE:-}"
CLIENT_KEYPASS="${AEGIS_CLIENT_KEYPASS:-}"

case "$TRUSTSTORE" in
  /*|[A-Za-z]:/*|[A-Za-z]:\\*) ;;
  *) TRUSTSTORE="$REPO/$TRUSTSTORE" ;;
esac

if [ ! -f "$TRUSTSTORE" ]; then
  echo "demo-operator-ui: không thấy truststore: $TRUSTSTORE" >&2
  echo "demo-operator-ui: chép certs/aegis-truststore.p12 từ máy server (hoặc chạy bash scripts/gen-server-cert.sh)" >&2
  exit 1
fi

if [ -n "$CLIENT_KEYSTORE" ]; then
  case "$CLIENT_KEYSTORE" in
    /*|[A-Za-z]:/*|[A-Za-z]:\\*) ;;
    *) CLIENT_KEYSTORE="$REPO/$CLIENT_KEYSTORE" ;;
  esac
  if [ ! -f "$CLIENT_KEYSTORE" ]; then
    echo "demo-operator-ui: không thấy client keystore (mTLS): $CLIENT_KEYSTORE" >&2
    echo "demo-operator-ui: sinh cert client bằng: bash scripts/gen-server-cert.sh certs aegis-demo --client-cert <name>" >&2
    exit 1
  fi
  if [ -z "$CLIENT_KEYPASS" ]; then
    CLIENT_KEYPASS="$TS_PASSWORD"
  fi
fi

CLIENT_KEYSTORE_JAVA=""
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*|Windows_NT)
    CP_SEP=';'
    JREPO="$(cygpath -m "$REPO")"
    TRUSTSTORE_JAVA="$(cygpath -m "$TRUSTSTORE")"
    [ -n "$CLIENT_KEYSTORE" ] && CLIENT_KEYSTORE_JAVA="$(cygpath -m "$CLIENT_KEYSTORE")"
    ;;
  *)
    CP_SEP=':'
    JREPO="$REPO"
    TRUSTSTORE_JAVA="$TRUSTSTORE"
    CLIENT_KEYSTORE_JAVA="$CLIENT_KEYSTORE"
    ;;
esac

CLASS_MARKER="$REPO/aegis-client/target/classes/aegis/client/OperatorApp.class"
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
    echo "demo-operator-ui: --no-build yêu cầu aegis-client đã build sẵn (chạy 1 lần không kèm --no-build trước)." >&2
    exit 1
  fi
  echo "demo-operator-ui: --no-build enabled — skipping Maven build."
elif [ "$FORCE_BUILD" = "1" ] || \
     [ ! -f "$CLASS_MARKER" ] || \
     [ ! -d "$REPO/aegis-protocol/target/classes" ] || \
     [ ! -d "$REPO/aegis-core/target/classes" ] || \
     [ ! -d "$REPO/aegis-network-lab/target/classes" ] || \
     sources_newer_than "$CLASS_MARKER"; then
  echo "demo-operator-ui: building aegis-client + dependencies..."
  mvn -q -pl aegis-client -am -Dmaven.test.skip=true install
  rm -f "$CP_FILE"
  mvn -q -pl aegis-client dependency:build-classpath -Dmdep.outputFile=cp.txt -Dmdep.includeScope=runtime
elif ! cp_file_valid || poms_newer_than "$CP_FILE"; then
  echo "demo-operator-ui: refreshing aegis-client/cp.txt (classes up-to-date)..."
  rm -f "$CP_FILE"
  mvn -q -pl aegis-client dependency:build-classpath -Dmdep.outputFile=cp.txt -Dmdep.includeScope=runtime
else
  echo "demo-operator-ui: build up-to-date (classes + cp.txt) — skipping mvn install."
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

echo "demo-operator-ui: launching JavaFX OperatorApp -> tls://$SERVER_HOST:$TLS_PORT (user=$USERNAME)"
if [ -n "$CLIENT_KEYSTORE_JAVA" ]; then
  echo "demo-operator-ui: mTLS client keystore=$CLIENT_KEYSTORE_JAVA"
  export AEGIS_CLIENT_KEYSTORE="$CLIENT_KEYSTORE_JAVA"
  export AEGIS_CLIENT_KEYPASS="$CLIENT_KEYPASS"
fi

ARGS=(
  --host "$SERVER_HOST"
  --port "$TLS_PORT"
  --truststore "$TRUSTSTORE_JAVA"
  --truststore-password "$TS_PASSWORD"
  --user "$USERNAME"
)
# mTLS client keystore + keypass are exported via AEGIS_CLIENT_KEYSTORE / AEGIS_CLIENT_KEYPASS
# (read natively by OperatorApp.parseLaunchArgs) instead of exposing --client-keypass in ps.

if [ -n "$FX_MP" ]; then
  exec java --module-path "$FX_MP" --add-modules javafx.controls,javafx.graphics \
    -cp "$APP_CP" aegis.client.OperatorApp "${ARGS[@]}"
fi

join_javafx_args() {
  local out="" a esc
  for a in "$@"; do
    case "$a" in
      *$'\n'*|*$'\r'*)
        echo "demo-operator-ui: refusing control characters in launch argument" >&2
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
exec mvn -pl aegis-client javafx:run -Daegis.fx.main=aegis.client.OperatorApp \
  "-Djavafx.args=$FX_ARGS_QUOTED"
