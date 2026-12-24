#!/usr/bin/env bash
# One-command, web-only AEGIS-EBS demo launcher (SIMULATION/TRAINING ONLY).
# Keep this launcher executable in the repository.
#
#   bash scripts/demo-web.sh [--build]
#
# Builds only if needed (missing/stale classes or cp.txt; --build or
# AEGIS_FORCE_BUILD=1 forces a rebuild), initialises aegis.db / TLS certs if missing, starts the real
# aegis-server JVM, the loopback web-operator bridge and the Vite dashboard,
# then prints the dashboard URL. Nothing is committed; Ctrl-C stops all
# three processes and leaves the logs under docs/evidence/demo-web/.
#
# Env: AEGIS_TLS_PORT (9443), AEGIS_WS_PORT (9444), WEB_BRIDGE_PORT (9445),
#      AEGIS_DASH_PORT (5173).
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$REPO"
export AEGIS_REPO="$REPO"

export AEGIS_TLS_PORT="${AEGIS_TLS_PORT:-9443}"
export AEGIS_WS_PORT="${AEGIS_WS_PORT:-9444}"
export WEB_BRIDGE_PORT="${WEB_BRIDGE_PORT:-9445}"
export AEGIS_DASH_PORT="${AEGIS_DASH_PORT:-5173}"
TLS_PORT="$AEGIS_TLS_PORT"
WS_PORT="$AEGIS_WS_PORT"
BRIDGE_PORT="$WEB_BRIDGE_PORT"
DASH_PORT="$AEGIS_DASH_PORT"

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
FORCE_BUILD="${AEGIS_FORCE_BUILD:-0}"
for arg in "$@"; do
  case "$arg" in
    --build) FORCE_BUILD=1 ;;
  esac
done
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
if [ ! -f aegis.db ]; then
  echo "demo-web: initialising aegis.db..."
  bash scripts/initdb.sh aegis.db
fi
if [ ! -f certs/aegis-server.p12 ] || [ ! -f certs/aegis-server.crt ] || \
   [ ! -f certs/aegis-truststore.p12 ]; then
  echo "demo-web: generating demo TLS certs..."
  bash scripts/gen-server-cert.sh
fi

# ---- 3. real Java server (TLS :9443 + WS :9444 + built-in Java bridge :9445)
if [ -z "${WEB_BRIDGE_ORIGINS:-}" ]; then
  export WEB_BRIDGE_ORIGINS="http://localhost:$DASH_PORT,http://127.0.0.1:$DASH_PORT"
fi
java -cp "$CP" aegis.server.ServerMain \
  --db "$JREPO/aegis.db" \
  --keystore "$JREPO/certs/aegis-server.p12" --storepass aegis-demo \
  --tls-port "$TLS_PORT" --ws-port "$WS_PORT" \
  --bridge-port "$BRIDGE_PORT" --bridge-origins "$WEB_BRIDGE_ORIGINS" \
  > "$EVIDENCE/server.log" 2>&1 &
SERVER_PID=$!
if ! wait_port "$TLS_PORT" "server" 90 "$SERVER_PID"; then
  echo "demo-web: server failed to start (see $EVIDENCE/server.log)"
  exit 1
fi
if ! wait_port "$BRIDGE_PORT" "java-bridge" 20 "$SERVER_PID"; then
  echo "demo-web: built-in Java bridge failed to start (see $EVIDENCE/server.log)"
  exit 1
fi
echo "demo-web: server + Java HTTP bridge up (pid $SERVER_PID, TLS $TLS_PORT, WS $WS_PORT, Bridge $BRIDGE_PORT)"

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

echo ""
echo "AEGIS EBS READY (100% Java backend — no Python runtime required)"
echo "  Dashboard   : http://localhost:$DASH_PORT   (Twin 3D · Operator · Admin)"
echo "  Java Bridge : http://127.0.0.1:$BRIDGE_PORT/api/health  (-> loopback TLS :$TLS_PORT)"
echo "  CAP 1.2     : http://localhost:9447/cap/active   (Atom + CAP XML, status=Exercise)"
echo "  Metrics     : http://localhost:9447/metrics       (Prometheus)  ·  /healthz"
echo "  RMI         : ./run rmi                           (Bài 9, thống kê chỉ đọc)"
echo "  Operator UI : ./run operator-ui auto  (hoặc máy Windows: run.cmd operator-ui auto)"
echo "  Client UI   : ./run client DEV-A-F05-B-01 auto  (hoặc máy Windows: run.cmd client DEV-A-F05-B-01 auto)"
echo "  Logs        : $EVIDENCE/{server,dashboard}.log"
echo "  Dừng        : Ctrl-C (kills server + dashboard)"
echo ""

while alive "$SERVER_PID" && alive "$DASH_PID"; do
  sleep 1
done
exit 1
