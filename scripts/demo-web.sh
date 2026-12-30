#!/usr/bin/env bash
# One-command, web-only AEGIS-EBS demo launcher (SIMULATION/TRAINING ONLY).
# Keep this launcher executable in the repository.
#
#   bash scripts/demo-web.sh [--build] [ServerMain flags...]
#
# Builds only if needed (missing/stale classes or cp.txt; --build or
# AEGIS_FORCE_BUILD=1 forces a rebuild), initialises aegis.db / TLS certs if missing, starts the real
# aegis-server JVM, the loopback web-operator bridge and the Vite dashboard,
# then prints the dashboard URL. Nothing is committed; Ctrl-C stops all
# three processes and leaves the logs under docs/evidence/demo-web/.
#
# Supported forwarded ServerMain flags (also via AEGIS_SERVER_EXTRA_ARGS):
#   --ws-tls, --require-mtls, --unique-device-secrets, --lan-status,
#   --db-type <sqlite|postgres>, --pg-url <url>, --pg-user <u>, --pg-pass <p>,
#   --ha-role <primary|standby>, --ha-port <port>, --ha-primary <host:port>,
#   --ha-secret <secret>, --ha-failover-ms <ms>,
#   --tls-port <p>, --ws-port <p>, --bridge-port <p>, --keystore <p>, --storepass <p>, etc.
#
# Env: AEGIS_TLS_PORT (9443), AEGIS_WS_PORT (9444), WEB_BRIDGE_PORT (9445),
#      AEGIS_DASH_PORT (5173), AEGIS_SERVER_EXTRA_ARGS, AEGIS_FORCE_BUILD.
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$REPO"
export AEGIS_REPO="$REPO"

usage() {
  cat <<'EOF'
Usage: bash scripts/demo-web.sh [--build] [ServerMain flags...]

Options:
  --build                    Force Maven reactor rebuild before launching
  --loopback-only            Bind WS/HTTP/Bridge strictly to 127.0.0.1 (disable default --lan-status)
  --ws-tls                   Enable WSS (TLS) on status WebSocket feed
  --require-mtls             Require client certificates (mTLS) on EBSP TLS gateway
  --unique-device-secrets    Generate unique per-device secrets when seeding demo DB
  --db-type <sqlite|postgres> Database backend (default: sqlite)
  --pg-url / --pg-user / --pg-pass  PostgreSQL connection settings
  --ha-role <primary|standby> High-Availability cluster role
  --ha-port / --ha-primary / --ha-secret / --ha-failover-ms  HA settings
  -h, --help                 Show this help and exit

Any additional --* flags (and AEGIS_SERVER_EXTRA_ARGS) are forwarded to ServerMain.
EOF
}

export AEGIS_TLS_PORT="${AEGIS_TLS_PORT:-9443}"
export AEGIS_WS_PORT="${AEGIS_WS_PORT:-9444}"
export WEB_BRIDGE_PORT="${WEB_BRIDGE_PORT:-9445}"
export AEGIS_HTTP_PORT="${AEGIS_HTTP_PORT:-9447}"
export AEGIS_DASH_PORT="${AEGIS_DASH_PORT:-5173}"
TLS_PORT="$AEGIS_TLS_PORT"
WS_PORT="$AEGIS_WS_PORT"
BRIDGE_PORT="$WEB_BRIDGE_PORT"
HTTP_PORT="$AEGIS_HTTP_PORT"
DASH_PORT="$AEGIS_DASH_PORT"

FORCE_BUILD="${AEGIS_FORCE_BUILD:-0}"
DB_TYPE="sqlite"
WS_TLS=0
REQUIRE_MTLS=0
NO_BRIDGE=0
NO_HTTP=0
LOOPBACK_ONLY=0
HAS_LAN_STATUS=0
HA_ROLE=""
HAS_DB_FLAG=0
HAS_KEYSTORE_FLAG=0
HAS_STOREPASS_FLAG=0
HAS_TRUSTSTORE_FLAG=0
HAS_TRUSTPASS_FLAG=0
EXTRA_SERVER_ARGS=()

# Incorporate optional AEGIS_SERVER_EXTRA_ARGS first so CLI flags can override them.
if [ -n "${AEGIS_SERVER_EXTRA_ARGS:-}" ]; then
  # Intentional word-splitting for space-separated extra CLI flags.
  read -r -a _env_extra <<< "$AEGIS_SERVER_EXTRA_ARGS"
  for _ea in "${_env_extra[@]+"${_env_extra[@]}"}"; do
    EXTRA_SERVER_ARGS+=("$_ea")
  done
fi

while [ $# -gt 0 ]; do
  case "$1" in
    -h|--help)
      usage
      exit 0
      ;;
    --build)
      FORCE_BUILD=1
      shift
      ;;
    --tls-port)
      TLS_PORT="${2:?--tls-port requires a value}"
      EXTRA_SERVER_ARGS+=("$1" "$2")
      shift 2
      ;;
    --ws-port)
      WS_PORT="${2:?--ws-port requires a value}"
      EXTRA_SERVER_ARGS+=("$1" "$2")
      shift 2
      ;;
    --bridge-port)
      BRIDGE_PORT="${2:?--bridge-port requires a value}"
      [ "$BRIDGE_PORT" = "-1" ] && NO_BRIDGE=1
      EXTRA_SERVER_ARGS+=("$1" "$2")
      shift 2
      ;;
    --http-port)
      HTTP_PORT="${2:?--http-port requires a value}"
      [ "$HTTP_PORT" = "-1" ] && NO_HTTP=1
      EXTRA_SERVER_ARGS+=("$1" "$2")
      shift 2
      ;;
    --no-bridge)
      NO_BRIDGE=1
      EXTRA_SERVER_ARGS+=("$1")
      shift
      ;;
    --no-http)
      NO_HTTP=1
      EXTRA_SERVER_ARGS+=("$1")
      shift
      ;;
    --db)
      HAS_DB_FLAG=1
      EXTRA_SERVER_ARGS+=("$1" "${2:?--db requires a value}")
      shift 2
      ;;
    --keystore)
      HAS_KEYSTORE_FLAG=1
      EXTRA_SERVER_ARGS+=("$1" "${2:?--keystore requires a value}")
      shift 2
      ;;
    --storepass)
      HAS_STOREPASS_FLAG=1
      EXTRA_SERVER_ARGS+=("$1" "${2:?--storepass requires a value}")
      shift 2
      ;;
    --db-type)
      DB_TYPE="${2:?--db-type requires a value}"
      EXTRA_SERVER_ARGS+=("$1" "$2")
      shift 2
      ;;
    --ws-tls)
      WS_TLS=1
      EXTRA_SERVER_ARGS+=("$1")
      shift
      ;;
    --ha-role)
      HA_ROLE="${2:?--ha-role requires a value}"
      EXTRA_SERVER_ARGS+=("$1" "$2")
      shift 2
      ;;
    --require-mtls)
      REQUIRE_MTLS=1
      EXTRA_SERVER_ARGS+=("$1")
      shift
      ;;
    --loopback-only)
      LOOPBACK_ONLY=1
      shift
      ;;
    --lan-status)
      HAS_LAN_STATUS=1
      EXTRA_SERVER_ARGS+=("$1")
      shift
      ;;
    --unique-device-secrets|--no-seed|--no-multicast|--no-discovery|--no-rmi|--no-archive)
      EXTRA_SERVER_ARGS+=("$1")
      shift
      ;;
    --truststore)
      HAS_TRUSTSTORE_FLAG=1
      EXTRA_SERVER_ARGS+=("$1" "${2:?--truststore requires a value}")
      shift 2
      ;;
    --trustpass)
      HAS_TRUSTPASS_FLAG=1
      EXTRA_SERVER_ARGS+=("$1" "${2:?--trustpass requires a value}")
      shift 2
      ;;
    --pg-pass)
      export AEGIS_PG_PASS="${2:?--pg-pass requires a value}"
      shift 2
      ;;
    --ha-secret)
      export AEGIS_HA_SECRET="${2:?--ha-secret requires a value}"
      shift 2
      ;;
    --rmi-token)
      export AEGIS_RMI_TOKEN="${2:?--rmi-token requires a value}"
      shift 2
      ;;
    --pg-url|--pg-user|--pg-pool-size|--ha-port|--ha-primary|--ha-failover-ms|--archive-port|--fanout-workers|--operator-ttl-ms)
      EXTRA_SERVER_ARGS+=("$1" "${2:?$1 requires a value}")
      shift 2
      ;;
    *)
      EXTRA_SERVER_ARGS+=("$1")
      shift
      ;;
  esac
done

# Inspect EXTRA_SERVER_ARGS for env-provided --db-type / ports / ws-tls / ha-role as well
_i=0
while [ "$_i" -lt "${#EXTRA_SERVER_ARGS[@]}" ]; do
  _cur="${EXTRA_SERVER_ARGS[$_i]}"
  _nxt=""
  if [ $((_i + 1)) -lt "${#EXTRA_SERVER_ARGS[@]}" ]; then
    _nxt="${EXTRA_SERVER_ARGS[$((_i + 1))]}"
  fi
  case "$_cur" in
    --db-type) [ -n "$_nxt" ] && DB_TYPE="$_nxt" ;;
    --tls-port) [ -n "$_nxt" ] && TLS_PORT="$_nxt" ;;
    --ws-port) [ -n "$_nxt" ] && WS_PORT="$_nxt" ;;
    --bridge-port)
      if [ -n "$_nxt" ]; then
        BRIDGE_PORT="$_nxt"
        [ "$BRIDGE_PORT" = "-1" ] && NO_BRIDGE=1
      fi
      ;;
    --http-port)
      if [ -n "$_nxt" ]; then
        HTTP_PORT="$_nxt"
        [ "$HTTP_PORT" = "-1" ] && NO_HTTP=1
      fi
      ;;
    --no-bridge) NO_BRIDGE=1 ;;
    --no-http) NO_HTTP=1 ;;
    --ws-tls) WS_TLS=1 ;;
    --require-mtls) REQUIRE_MTLS=1 ;;
    --lan-status) HAS_LAN_STATUS=1 ;;
    --ha-role) [ -n "$_nxt" ] && HA_ROLE="$_nxt" ;;
    --db) HAS_DB_FLAG=1 ;;
    --keystore) HAS_KEYSTORE_FLAG=1 ;;
    --storepass) HAS_STOREPASS_FLAG=1 ;;
    --truststore) HAS_TRUSTSTORE_FLAG=1 ;;
    --trustpass) HAS_TRUSTPASS_FLAG=1 ;;
  esac
  _i=$((_i + 1))
done

export AEGIS_TLS_PORT="$TLS_PORT"
export AEGIS_WS_PORT="$WS_PORT"
export WEB_BRIDGE_PORT="$BRIDGE_PORT"
export AEGIS_HTTP_PORT="$HTTP_PORT"

DB_TYPE_LC="$(printf '%s' "$DB_TYPE" | tr '[:upper:]' '[:lower:]')"
HA_ROLE_LC="$(printf '%s' "$HA_ROLE" | tr '[:upper:]' '[:lower:]')"

is_postgres_db() {
  case "$DB_TYPE_LC" in
    postgres|postgresql|pg) return 0 ;;
    *) return 1 ;;
  esac
}

EVIDENCE="$REPO/docs/evidence/demo-web"
mkdir -p "$EVIDENCE"

SERVER_PID=""
DASH_PID=""
CLEANED=0

kill_tree() {
  # Recurse first so npm -> sh -> vite children never survive the launcher.
  local pid="$1" signal="$2" child
  for child in $(pgrep -P "$pid" 2>/dev/null || true); do
    kill_tree "$child" "$signal"
  done
  kill -s "$signal" "$pid" 2>/dev/null || true
}

alive() {
  local pid="$1"
  [ -n "$pid" ] && kill -0 "$pid" 2>/dev/null
}

cleanup() {
  [ "$CLEANED" = "1" ] && return 0
  CLEANED=1
  trap - EXIT INT TERM
  local pid
  for pid in "$DASH_PID" "$SERVER_PID"; do
    alive "$pid" && kill_tree "$pid" TERM
  done
  sleep 1
  for pid in "$DASH_PID" "$SERVER_PID"; do
    alive "$pid" && kill_tree "$pid" KILL
  done
  echo "demo-web: stopped all processes; logs in $EVIDENCE"
}
trap 'cleanup' EXIT
trap 'cleanup; exit 130' INT
trap 'cleanup; exit 143' TERM

wait_port() {
  # wait_port <port> <label> <seconds> [comma-separated pids to watch]
  python3 - "$1" "$2" "$3" "${4:-}" <<'PY'
import os, socket, sys, time
port, label, limit = int(sys.argv[1]), sys.argv[2], float(sys.argv[3])
pids = [int(p) for p in sys.argv[4].split(",") if p]
def alive(pid):
    try:
        os.kill(pid, 0)
        return True
    except OSError:
        return False
# On Windows/Git Bash `$!` can be a short-lived launcher wrapper whose real
# child is the JVM. Only watch PIDs that were alive at the first check.
observed = [p for p in pids if alive(p)]
deadline = time.time() + limit
while time.time() < deadline:
    if observed and not all(alive(p) for p in observed):
        print("demo-web: %s process exited early" % label, file=sys.stderr)
        sys.exit(2)
    for host in ("127.0.0.1", "::1"):
        try:
            with socket.create_connection((host, port), timeout=0.5):
                sys.exit(0)
        except OSError:
            pass
    time.sleep(0.25)
print("demo-web: timeout waiting for %s on port %d" % (label, port), file=sys.stderr)
sys.exit(1)
PY
}

# ---- 1. build (only when needed) -------------------------------------------
# Fast restart: skip the 15-20s reactor install when server classes + cp.txt are
# already newer than every src/main file and POM of the server's module chain.
# Force with `./run --build` / `bash scripts/demo-web.sh --build` or AEGIS_FORCE_BUILD=1.
case "$(uname -s)" in
  MINGW*|MSYS*|CYGWIN*|Windows_NT) CP_SEP=';'; JREPO="$(cygpath -m "$REPO")" ;;
  *) CP_SEP=':'; JREPO="$REPO" ;;
esac

SERVER_CLASS="$REPO/aegis-server/target/classes/aegis/server/ServerMain.class"
# Written after every successful build: resources-only changes do not rewrite
# ServerMain.class, so comparing against it alone would rebuild on every run.
BUILD_STAMP="$REPO/aegis-server/target/.demo-web-build.stamp"
CP_FILE="$REPO/aegis-server/cp.txt"
SERVER_MODULES="protocol core persistence network-lab server"

server_cp_valid() {
  # A stale/copied cp.txt can point at another machine's ~/.m2: check first entry.
  [ -s "$CP_FILE" ] || return 1
  local raw first
  raw="$(tr -d '\r\n' < "$CP_FILE")"
  first="${raw%%"$CP_SEP"*}"
  [ -n "$first" ] || return 1
  [ -f "$first" ] && return 0
  command -v cygpath >/dev/null 2>&1 && [ -f "$(cygpath -u "$first" 2>/dev/null || true)" ]
}

newer_than() {
  # newer_than <marker> <paths...>: true if any regular file under paths is newer
  local marker="$1" changed
  shift
  changed="$(find "$@" -type f -newer "$marker" 2>/dev/null | head -n 1 || true)"
  [ -n "$changed" ]
}

server_inputs=("$REPO/pom.xml")
server_poms=("$REPO/pom.xml")
for module in $SERVER_MODULES; do
  server_inputs+=("$REPO/aegis-$module/pom.xml" "$REPO/aegis-$module/src/main")
  server_poms+=("$REPO/aegis-$module/pom.xml")
done

need_build=0
build_reason=""
if [ "$FORCE_BUILD" = "1" ]; then
  need_build=1; build_reason="forced (--build / AEGIS_FORCE_BUILD=1)"
elif [ ! -f "$SERVER_CLASS" ]; then
  need_build=1; build_reason="first run (no compiled classes)"
else
  for module in $SERVER_MODULES; do
    if [ ! -d "$REPO/aegis-$module/target/classes" ]; then
      need_build=1; build_reason="aegis-$module not compiled"
    fi
  done
fi
if [ "$need_build" = "0" ]; then
  BUILD_REF="$SERVER_CLASS"
  [ -f "$BUILD_STAMP" ] && [ "$BUILD_STAMP" -nt "$SERVER_CLASS" ] && BUILD_REF="$BUILD_STAMP"
  if newer_than "$BUILD_REF" "${server_inputs[@]}"; then
    need_build=1; build_reason="sources/POM changed since last build"
  elif ! server_cp_valid; then
    need_build=1; build_reason="aegis-server/cp.txt missing or stale"
  elif newer_than "$CP_FILE" "${server_poms[@]}"; then
    need_build=1; build_reason="POM newer than aegis-server/cp.txt"
  fi
fi

if [ "$need_build" = "1" ]; then
  # mdep.outputFile is resolved relative to the aegis-server module dir,
  # so this writes aegis-server/cp.txt (NOT ./cp.txt at the repo root).
  echo "demo-web: $build_reason — installing reactor artifacts + generating aegis-server/cp.txt..."
  mvn -q -DskipTests install
  rm -f "$CP_FILE"
  mvn -q -pl aegis-server dependency:build-classpath -Dmdep.outputFile=cp.txt
  mkdir -p "$(dirname "$BUILD_STAMP")"
  touch "$BUILD_STAMP"
else
  echo "demo-web: build up-to-date (classes + aegis-server/cp.txt) — skipping mvn install (force: --build or AEGIS_FORCE_BUILD=1)."
fi
CP="$JREPO/aegis-server/target/classes"
for module in persistence core protocol network-lab; do
  CP="$CP$CP_SEP$JREPO/aegis-$module/target/classes"
done
CP="$CP$CP_SEP$(tr -d '\r\n' < "$REPO/aegis-server/cp.txt")"

# ---- 2. database + TLS identity --------------------------------------------
if ! is_postgres_db && [ "$HAS_DB_FLAG" = "0" ] && [ ! -f aegis.db ]; then
  echo "demo-web: initialising aegis.db..."
  bash scripts/initdb.sh aegis.db
fi
if [ "$HAS_KEYSTORE_FLAG" = "0" ]; then
  if [ ! -f certs/aegis-server.p12 ] || [ ! -f certs/aegis-server.crt ] || \
     [ ! -f certs/aegis-truststore.p12 ]; then
    echo "demo-web: generating demo TLS certs..."
    bash scripts/gen-server-cert.sh
  fi
fi

# ---- 3. real Java server (TLS :9443 + WS :9444 + built-in Java bridge :9445)
if [ -z "${WEB_BRIDGE_ORIGINS:-}" ]; then
  export WEB_BRIDGE_ORIGINS="http://localhost:$DASH_PORT,http://127.0.0.1:$DASH_PORT"
fi

SERVER_ARGS=()
if [ "$HAS_DB_FLAG" = "0" ]; then
  SERVER_ARGS+=(--db "$JREPO/aegis.db")
fi
if [ "$HAS_KEYSTORE_FLAG" = "0" ]; then
  SERVER_ARGS+=(--keystore "$JREPO/certs/aegis-server.p12")
fi
if [ "$HAS_STOREPASS_FLAG" = "0" ]; then
  SERVER_ARGS+=(--storepass "${AEGIS_STOREPASS:-aegis-demo}")
fi
SERVER_ARGS+=(
  --tls-port "$TLS_PORT"
  --ws-port "$WS_PORT"
  --bridge-port "$BRIDGE_PORT"
  --bridge-origins "$WEB_BRIDGE_ORIGINS"
)
if [ "$LOOPBACK_ONLY" = "0" ] && [ "$HAS_LAN_STATUS" = "0" ]; then
  SERVER_ARGS+=(--lan-status)
fi
if { [ "$REQUIRE_MTLS" = "1" ] || [ "$HA_ROLE_LC" = "standby" ]; } && [ -f "$REPO/certs/aegis-truststore.p12" ]; then
  if [ "$HAS_TRUSTSTORE_FLAG" = "0" ]; then
    SERVER_ARGS+=(--truststore "$JREPO/certs/aegis-truststore.p12")
  fi
  if [ "$HAS_TRUSTPASS_FLAG" = "0" ]; then
    SERVER_ARGS+=(--trustpass "${AEGIS_TRUSTPASS:-aegis-demo}")
  fi
fi

java -cp "$CP" aegis.server.ServerMain \
  "${SERVER_ARGS[@]}" \
  "${EXTRA_SERVER_ARGS[@]+"${EXTRA_SERVER_ARGS[@]}"}" \
  > "$EVIDENCE/server.log" 2>&1 &
SERVER_PID=$!
if [ "$HA_ROLE_LC" = "standby" ]; then
  if [ "$NO_HTTP" = "0" ]; then
    if ! wait_port "$HTTP_PORT" "standby-healthz" 90 "$SERVER_PID"; then
      echo "demo-web: standby server failed to start (see $EVIDENCE/server.log)"
      exit 1
    fi
  fi
  echo "demo-web: standby server up (pid $SERVER_PID, HTTP /healthz $HTTP_PORT — TLS/Bridge inactive until HA promotion)"
else
  if ! wait_port "$TLS_PORT" "server" 90 "$SERVER_PID"; then
    echo "demo-web: server failed to start (see $EVIDENCE/server.log)"
    exit 1
  fi
  if [ "$NO_BRIDGE" = "0" ]; then
    if ! wait_port "$BRIDGE_PORT" "java-bridge" 20 "$SERVER_PID"; then
      echo "demo-web: built-in Java bridge failed to start (see $EVIDENCE/server.log)"
      exit 1
    fi
    echo "demo-web: server + Java HTTP bridge up (pid $SERVER_PID, TLS $TLS_PORT, WS $WS_PORT, Bridge $BRIDGE_PORT)"
  else
    echo "demo-web: server up (pid $SERVER_PID, TLS $TLS_PORT, WS $WS_PORT, Bridge disabled)"
  fi
fi

# ---- 5. dashboard ----------------------------------------------------------
if [ ! -d aegis-dashboard/node_modules ]; then
  echo "demo-web: npm install (first run)..."
  (cd aegis-dashboard && npm install)
fi
(cd aegis-dashboard && npm run dev -- --host 127.0.0.1 --port "$DASH_PORT" --strictPort) \
  > "$EVIDENCE/dashboard.log" 2>&1 &
DASH_PID=$!
if ! wait_port "$DASH_PORT" "dashboard" 90 "$DASH_PID"; then
  echo "demo-web: dashboard failed to start (see $EVIDENCE/dashboard.log)"
  exit 1
fi

WS_SCHEME="ws"
BRIDGE_SCHEME="http"
DASH_URL="http://localhost:$DASH_PORT"
if [ "$WS_TLS" = "1" ]; then
  WS_SCHEME="wss"
  BRIDGE_SCHEME="https"
  DASH_URL="http://localhost:$DASH_PORT/?ws=wss://localhost:$WS_PORT&bridge=https://localhost:$BRIDGE_PORT"
fi

CA_CERT="$REPO/certs/aegis-ca.crt"
[ -f "$CA_CERT" ] || CA_CERT="$REPO/certs/aegis-server.crt"

detect_lan_ip() {
  local health_json=""
  if [ "$NO_BRIDGE" = "0" ]; then
    if [ "$BRIDGE_SCHEME" = "https" ] && command -v curl >/dev/null 2>&1 && [ -f "$CA_CERT" ]; then
      health_json="$(curl -fsS --max-time 2 --cacert "$CA_CERT" "https://127.0.0.1:${BRIDGE_PORT}/api/health" 2>/dev/null || true)"
    fi
  fi
  python3 - "$BRIDGE_PORT" "$NO_BRIDGE" "$BRIDGE_SCHEME" "$CA_CERT" "$health_json" <<'PY'
import json, os, re, socket, ssl, sys, urllib.request
bridge_port, no_bridge, scheme, ca_cert, pre_json = sys.argv[1:6]
# 1) Prefer server's own /api/health lanUrls (already filtered by AegisServer.isVirtualOrIgnoredInterface)
if no_bridge == "0":
    data = None
    if pre_json:
        try:
            data = json.loads(pre_json)
        except Exception:
            data = None
    if data is None:
        try:
            ctx = None
            if scheme == "https" and ca_cert and os.path.isfile(ca_cert):
                ctx = ssl.create_default_context(cafile=ca_cert)
            with urllib.request.urlopen(f"{scheme}://127.0.0.1:{bridge_port}/api/health", timeout=2, context=ctx) as r:
                data = json.loads(r.read().decode("utf-8"))
        except Exception:
            data = None
    if isinstance(data, dict):
        for u in data.get("lanUrls") or []:
            m = re.match(r"^https?://([0-9]+\.[0-9]+\.[0-9]+\.[0-9]+):", str(u))
            if m and not m.group(1).startswith("127."):
                print(m.group(1))
                sys.exit(0)
# 2) Fallback: default-route local IPv4 via non-sending UDP connect
try:
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.connect(("10.255.255.255", 1))
    ip = s.getsockname()[0]
    s.close()
    if ip and not ip.startswith("127."):
        print(ip)
        sys.exit(0)
except Exception:
    pass
print("127.0.0.1")
PY
}

LAN_IP="127.0.0.1"
if [ "$LOOPBACK_ONLY" = "0" ]; then
  LAN_IP="$(detect_lan_ip)"
fi

echo ""
echo "AEGIS EBS READY (100% Java backend — no Python runtime required)"
echo "  Dashboard   : $DASH_URL   (Twin 3D · Operator · Admin)"
if [ "$WS_TLS" = "1" ]; then
  echo "  WSS/TLS Note: --ws-tls enabled — import certs/aegis-ca.crt into browser/OS truststore"
  echo "                (or accept https://localhost:$WS_PORT and https://localhost:$BRIDGE_PORT once)."
fi
echo "  Status Feed : ${WS_SCHEME}://${LAN_IP}:$WS_PORT/   (status/1 · /device)"
if [ "$NO_BRIDGE" = "0" ]; then
  echo "  Web Client  : ${BRIDGE_SCHEME}://${LAN_IP}:$BRIDGE_PORT/client  (Desktop & Mobile multi-tab)"
  echo "  Java Bridge : ${BRIDGE_SCHEME}://${LAN_IP}:$BRIDGE_PORT/api/health  (-> loopback TLS :$TLS_PORT)"
fi
if [ "$NO_HTTP" = "0" ]; then
  echo "  CAP 1.2     : http://localhost:$HTTP_PORT/cap/active   (Atom + CAP XML, status=Exercise)"
  echo "  Metrics     : http://localhost:$HTTP_PORT/metrics       (Prometheus)  ·  /healthz"
fi
echo "  Backend DB  : $DB_TYPE${HA_ROLE:+  ·  HA role: $HA_ROLE}"
echo "  RMI         : ./run rmi                           (Bài 9, thống kê chỉ đọc)"
echo "  Audit Chain : ./run verify-audit                  (SHA-256 tamper-evident check)"
echo "  Operator UI : ./run operator-ui auto  (hoặc máy Windows: run.cmd operator-ui auto)"
echo "  Client UI   : ./run client DEV-A-F05-B-01 auto  (hoặc máy Windows: run.cmd client DEV-A-F05-B-01 auto)"
echo "  Logs        : $EVIDENCE/{server,dashboard}.log"
echo "  Dừng        : Ctrl-C (kills server + dashboard)"
echo ""

while alive "$SERVER_PID" && alive "$DASH_PID"; do
  sleep 1
done
exit 1
