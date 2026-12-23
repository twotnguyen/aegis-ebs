#!/usr/bin/env bash
# Launcher 1 lệnh cho JavaFX Desktop Operator & Admin Console (100% Java qua TLS :9443).
# Keep this launcher executable in the repository.
# SIMULATION/TRAINING ONLY — không phải hệ thống báo động thật.
#
#   bash scripts/demo-operator-ui.sh [SERVER_HOST|auto] [TLS_PORT] [TRUSTSTORE] [TRUSTSTORE_PASSWORD] [USERNAME]
#
# Mặc định: 127.0.0.1, 9443, certs/aegis-truststore.p12, aegis-demo, admin.
# Dùng trên máy thứ 2 (Windows): run.cmd operator-ui auto
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$REPO"

SERVER_HOST="${1:-127.0.0.1}"
TLS_PORT="${2:-9443}"
TRUSTSTORE="${3:-certs/aegis-truststore.p12}"
TS_PASSWORD="${4:-aegis-demo}"
USERNAME="${5:-admin}"

case "$TRUSTSTORE" in
  /*) ;;
  *) TRUSTSTORE="$REPO/$TRUSTSTORE" ;;
esac

if [ ! -f "$TRUSTSTORE" ]; then
  echo "demo-operator-ui: không thấy truststore: $TRUSTSTORE" >&2
  echo "demo-operator-ui: chép certs/aegis-truststore.p12 từ máy server (hoặc chạy bash scripts/gen-server-cert.sh)" >&2
  exit 1
fi

case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*) TRUSTSTORE="$(cygpath -m "$TRUSTSTORE")" ;;
esac

echo "demo-operator-ui: building aegis-client + dependencies..."
mvn -q -pl aegis-client -am -Dmaven.test.skip=true install

echo "demo-operator-ui: launching JavaFX OperatorApp -> tls://$SERVER_HOST:$TLS_PORT (user=$USERNAME)"
exec mvn -pl aegis-client javafx:run -Daegis.fx.main=aegis.client.OperatorApp \
  -Djavafx.args="--host $SERVER_HOST --port $TLS_PORT --truststore $TRUSTSTORE --truststore-password $TS_PASSWORD --user $USERNAME"
