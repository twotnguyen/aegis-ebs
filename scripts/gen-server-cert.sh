#!/usr/bin/env bash
# Generates the Internal Root CA, TLS server/node certificates, mTLS client
# certificates, and unified PKCS12 truststore for AEGIS-EBS (port 9443 / HA).
# Keep this launcher executable in the repository.
# POSIX chmod bit is part of the committed contract.
#
# Usage (100% backward-compatible):
#   scripts/gen-server-cert.sh [output-dir] [store-password] [options]
#
# Defaults:
#   output-dir     certs
#   store-password aegis-demo
#
# Options:
#   --force                   Regenerate existing keystore(s) (and CA in default mode)
#   --reissue-server          Re-sign ONLY aegis-server.p12/.crt with current LAN IP(s) reusing existing Root CA
#   --extra-san <entry>       Append extra SAN (repeatable), e.g. ip:192.168.1.7 or dns:aegis.local
#   --node <alias>            Sign <dir>/aegis-<alias>.p12 (+ .crt) with existing CA (e.g. standby)
#   --client-cert <name>      Sign <dir>/client-<name>.p12 (+ .crt) for mTLS (eku=clientAuth)
#   -h, --help                Show this help and exit
#
# Produces (default mode):
#   <dir>/aegis-ca.p12          Internal Root CA keystore (RSA 2048, 1825d, CA:true)
#   <dir>/aegis-ca.crt          Internal Root CA PEM (for truststores & ESP32 firmware)
#   <dir>/aegis-server.p12      PKCS12 server keystore (CN=AEGIS-BLD-A + full chain)
#   <dir>/aegis-server.crt      Server leaf PEM certificate
#   <dir>/aegis-truststore.p12  Unified PKCS12 truststore (alias aegis-ca; trusts Primary, Standby & CA-signed certs)
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO="$(cd "$SCRIPT_DIR/.." && pwd)"
cd "$REPO"

usage() {
  cat <<'EOF'
Usage: scripts/gen-server-cert.sh [output-dir] [store-password] [options]

Defaults:
  output-dir       certs
  store-password   aegis-demo

Options:
  --force                 Regenerate target cert(s) (regenerates CA too in default mode)
  --reissue-server        Re-sign ONLY aegis-server.p12/.crt for new LAN IP(s), preserving existing Root CA
  --extra-san <entry>     Add extra SAN entry (repeatable: ip:192.168.1.7, dns:aegis.local)
  --node <alias>          Sign <dir>/aegis-<alias>.p12 using existing CA (e.g. --node standby)
  --client-cert <name>    Sign <dir>/client-<name>.p12 using existing CA for mTLS
  --server-client-auth    Include clientAuth EKU on server/node certs (default: serverAuth only)
  -h, --help              Show this help and exit

Examples:
  scripts/gen-server-cert.sh
  scripts/gen-server-cert.sh certs aegis-demo --extra-san ip:192.168.1.7 --extra-san dns:aegis.local
  scripts/gen-server-cert.sh certs aegis-demo --node standby
  scripts/gen-server-cert.sh certs aegis-demo --client-cert dev01
EOF
}

FORCE=0
REISSUE_SERVER=0
SERVER_CLIENT_AUTH="${AEGIS_SERVER_CLIENT_AUTH:-0}"
EXTRA_SANS=()
NODE_ALIASES=()
CLIENT_NAMES=()
POSITIONAL=()

while [ $# -gt 0 ]; do
  case "$1" in
    -h|--help)
      usage
      exit 0
      ;;
    --force)
      FORCE=1
      shift
      ;;
    --reissue-server)
      REISSUE_SERVER=1
      shift
      ;;
    --server-client-auth)
      SERVER_CLIENT_AUTH=1
      shift
      ;;
    --extra-san)
      if [ $# -lt 2 ] || [ -z "$2" ]; then
        echo "gen-server-cert: --extra-san requires a value (e.g. ip:192.168.1.7 or dns:aegis.local)" >&2
        exit 2
      fi
      EXTRA_SANS+=("$2")
      shift 2
      ;;
    --extra-san=*)
      val="${1#*=}"
      if [ -z "$val" ]; then
        echo "gen-server-cert: --extra-san requires a non-empty value" >&2
        exit 2
      fi
      EXTRA_SANS+=("$val")
      shift
      ;;
    --node)
      if [ $# -lt 2 ] || [ -z "$2" ]; then
        echo "gen-server-cert: --node requires an alias (e.g. standby)" >&2
        exit 2
      fi
      NODE_ALIASES+=("$2")
      shift 2
      ;;
    --node=*)
      val="${1#*=}"
      if [ -z "$val" ]; then
        echo "gen-server-cert: --node requires a non-empty alias" >&2
        exit 2
      fi
      NODE_ALIASES+=("$val")
      shift
      ;;
    --client-cert)
      if [ $# -lt 2 ] || [ -z "$2" ]; then
        echo "gen-server-cert: --client-cert requires a client name (e.g. dev01)" >&2
        exit 2
      fi
      CLIENT_NAMES+=("$2")
      shift 2
      ;;
    --client-cert=*)
      val="${1#*=}"
      if [ -z "$val" ]; then
        echo "gen-server-cert: --client-cert requires a non-empty name" >&2
        exit 2
      fi
      CLIENT_NAMES+=("$val")
      shift
      ;;
    --)
      shift
      while [ $# -gt 0 ]; do
        POSITIONAL+=("$1")
        shift
      done
      ;;
    --*)
      echo "gen-server-cert: unknown option: $1 (try --help)" >&2
      exit 2
      ;;
    *)
      POSITIONAL+=("$1")
      shift
      ;;
  esac
done

if [ "${#POSITIONAL[@]}" -gt 2 ]; then
  echo "gen-server-cert: too many positional arguments (expected [output-dir] [store-password])" >&2
  exit 2
fi

DIR="${POSITIONAL[0]:-certs}"
PASS="${POSITIONAL[1]:-aegis-demo}"

command -v keytool >/dev/null 2>&1 || {
  echo "gen-server-cert: keytool not found on PATH (install JDK 24+)" >&2
  exit 1
}

IS_WINDOWS=0
case "$(uname -s 2>/dev/null || echo unknown)" in
  MINGW*|MSYS*|CYGWIN*|Windows_NT) IS_WINDOWS=1 ;;
esac

to_java_path() {
  if [ "$IS_WINDOWS" = "1" ] && command -v cygpath >/dev/null 2>&1; then
    cygpath -m "$1"
  else
    printf '%s' "$1"
  fi
}

validate_label() {
  local kind="$1" val="$2"
  case "$val" in
    *[!A-Za-z0-9._-]*|'')
      echo "gen-server-cert: invalid $kind '$val' (allowed: A-Z a-z 0-9 . _ -)" >&2
      exit 2
      ;;
  esac
}

validate_san_entry() {
  local val="$1"
  if [[ ! "$val" =~ ^(dns:[A-Za-z0-9.-]+|ip:[0-9a-fA-F.:]+)$ ]]; then
    echo "gen-server-cert: invalid SAN entry '$val' (expected dns:<host> or ip:<addr>)" >&2
    exit 2
  fi
}

chmod_private() {
  if [ "$IS_WINDOWS" != "1" ] && [ -f "$1" ]; then
    chmod 600 "$1"
  fi
}

chmod_public() {
  if [ "$IS_WINDOWS" != "1" ] && [ -f "$1" ]; then
    chmod 644 "$1"
  fi
}

for alias_name in "${NODE_ALIASES[@]+"${NODE_ALIASES[@]}"}"; do
  validate_label "--node alias" "$alias_name"
done
for client_name in "${CLIENT_NAMES[@]+"${CLIENT_NAMES[@]}"}"; do
  validate_label "--client-cert name" "$client_name"
done

umask 077
mkdir -p "$DIR"
TMP_WORK="$(mktemp -d "${TMPDIR:-/tmp}/aegis-cert-work.XXXXXX")"
export AEGIS_KT_PASS="$PASS"
cleanup_tmp() {
  unset AEGIS_KT_PASS || true
  rm -rf "$TMP_WORK"
}
trap cleanup_tmp EXIT

# Default mode generates aegis-server.p12 when neither --node nor --client-cert was given.
DO_SERVER=1
if [ "${#NODE_ALIASES[@]}" -gt 0 ] || [ "${#CLIENT_NAMES[@]}" -gt 0 ]; then
  DO_SERVER=0
fi

CA_P12="$DIR/aegis-ca.p12"
CA_CRT="$DIR/aegis-ca.crt"
TRUST_P12="$DIR/aegis-truststore.p12"

CA_P12_J="$(to_java_path "$CA_P12")"
CA_CRT_J="$(to_java_path "$CA_CRT")"
TRUST_P12_J="$(to_java_path "$TRUST_P12")"

# ---- Step A: Internal Root CA ----------------------------------------------
CA_CREATED=0
if [ ! -f "$CA_P12" ] || { [ "$DO_SERVER" = "1" ] && [ "$FORCE" = "1" ] && [ "$REISSUE_SERVER" != "1" ]; }; then
  rm -f "$CA_P12" "$CA_CRT"
  keytool -genkeypair \
    -alias aegis-ca \
    -keyalg RSA -keysize 2048 -validity 1825 \
    -dname "CN=AEGIS-EBS Internal Root CA, OU=AEGIS-EBS, O=CMP180, L=HoChiMinh, C=VN" \
    -ext "bc:c=ca:true" \
    -ext "ku:c=keyCertSign,cRLSign" \
    -keystore "$CA_P12_J" -storetype PKCS12 \
    -storepass:env AEGIS_KT_PASS -keypass:env AEGIS_KT_PASS
  chmod_private "$CA_P12"
  CA_CREATED=1
  echo "CREATED $CA_P12"
else
  chmod_private "$CA_P12"
  echo "EXISTS  $CA_P12 (reusing Internal Root CA)"
fi

if [ "$CA_CREATED" = "1" ] || [ ! -f "$CA_CRT" ]; then
  keytool -exportcert -alias aegis-ca \
    -keystore "$CA_P12_J" -storetype PKCS12 -storepass:env AEGIS_KT_PASS \
    -rfc -file "$CA_CRT_J"
  chmod_public "$CA_CRT"
  echo "EXPORTED $CA_CRT"
fi

# ---- Step B: Auto-detect non-loopback site-local IPv4s + build SAN ---------
detect_lan_ipv4s() {
  local os
  os="$(uname -s 2>/dev/null || echo unknown)"
  case "$os" in
    Darwin)
      if command -v ifconfig >/dev/null 2>&1; then
        ifconfig 2>/dev/null | awk '
          /^[a-zA-Z0-9._-]+:/ {
            iface = $1; sub(/:$/, "", iface);
            skip = (iface ~ /^(lo|utun|awdl|llw|bridge|vmnet|docker|veth|br-|anpi|gif|stf|ap|feth)/);
          }
          !skip && $1 == "inet" {
            ip = $2;
            if (ip ~ /^10\./ || ip ~ /^192\.168\./ || ip ~ /^172\.(1[6-9]|2[0-9]|3[0-1])\./) {
              print ip;
            }
          }
        ' || true
      fi
      ;;
    Linux)
      if command -v ip >/dev/null 2>&1; then
        ip -4 -o addr show scope global 2>/dev/null | awk '
          {
            iface = $2;
            if (iface ~ /^(lo|docker|br-|veth|virbr|vmnet|utun|tun|wg|cni|flannel|podman)/) next;
            ip = $4; sub(/\/.*/, "", ip);
            if (ip ~ /^10\./ || ip ~ /^192\.168\./ || ip ~ /^172\.(1[6-9]|2[0-9]|3[0-1])\./) {
              print ip;
            }
          }
        ' || true
      elif command -v ifconfig >/dev/null 2>&1; then
        ifconfig 2>/dev/null | awk '
          /^[a-zA-Z0-9._-]+[: ]/ {
            iface = $1; sub(/:$/, "", iface);
            skip = (iface ~ /^(lo|docker|br-|veth|virbr|vmnet|utun|tun|wg|cni|flannel|podman)/);
          }
          !skip && ($1 == "inet" || $1 == "inet addr:") {
            for (i = 1; i <= NF; i++) {
              if ($i ~ /^(addr:)?[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$/) {
                ip = $i; sub(/^addr:/, "", ip);
                if (ip ~ /^10\./ || ip ~ /^192\.168\./ || ip ~ /^172\.(1[6-9]|2[0-9]|3[0-1])\./) {
                  print ip;
                }
                break;
              }
            }
          }
        ' || true
      fi
      ;;
    MINGW*|MSYS*|CYGWIN*|Windows_NT)
      if command -v ipconfig.exe >/dev/null 2>&1; then
        ipconfig.exe 2>/dev/null | tr -d '\r' | awk '
          /^[^[:space:]]/ {
            low = tolower($0);
            skip = (low ~ /(vethernet|wsl|docker|vmware|vmnet|virtualbox|hyper-v|loopback|tailscale)/);
          }
          !skip && /IPv4/ {
            if (match($0, /[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+/)) {
              ip = substr($0, RSTART, RLENGTH);
              if (ip ~ /^10\./ || ip ~ /^192\.168\./ || ip ~ /^172\.(1[6-9]|2[0-9]|3[0-1])\./) {
                print ip;
              }
            }
          }
        ' || true
      fi
      ;;
  esac
  return 0
}

SAN_ENTRIES=()
add_san() {
  local entry="$1" existing
  [ -n "$entry" ] || return 0
  case "$entry" in
    *,*|*[[:space:]]*)
      echo "gen-server-cert: invalid SAN entry '$entry' (commas/spaces not allowed)" >&2
      exit 2
      ;;
    *:*) ;;
    *)
      if [[ "$entry" =~ ^[0-9]+\.[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
        entry="ip:$entry"
      else
        entry="dns:$entry"
      fi
      ;;
  esac
  validate_san_entry "$entry"
  for existing in "${SAN_ENTRIES[@]+"${SAN_ENTRIES[@]}"}"; do
    [ "$existing" = "$entry" ] && return 0
  done
  SAN_ENTRIES+=("$entry")
}

build_server_san() {
  local node_dns="${1:-}" ip extra
  SAN_ENTRIES=()
  add_san "dns:AEGIS-BLD-A"
  add_san "dns:localhost"
  add_san "ip:127.0.0.1"
  if [ -n "$node_dns" ]; then
    add_san "dns:$node_dns"
  fi
  while IFS= read -r ip; do
    [ -n "$ip" ] && add_san "ip:$ip"
  done < <(detect_lan_ipv4s)
  for extra in "${EXTRA_SANS[@]+"${EXTRA_SANS[@]}"}"; do
    add_san "$extra"
  done
  local IFS=','
  printf '%s' "${SAN_ENTRIES[*]}"
}

# ---- Step C: Sign server / node keystore with CA ---------------------------
sign_server_keystore() {
  local ks_alias="$1" p12="$2" crt="$3" san="$4"
  local p12_j crt_j csr_j signed_j eku_val
  p12_j="$(to_java_path "$p12")"
  crt_j="$(to_java_path "$crt")"
  csr_j="$(to_java_path "$TMP_WORK/${ks_alias}.csr")"
  signed_j="$(to_java_path "$TMP_WORK/${ks_alias}.signed.crt")"
  eku_val="serverAuth"
  if [ "$SERVER_CLIENT_AUTH" = "1" ]; then
    eku_val="serverAuth,clientAuth"
  fi

  if [ -f "$p12" ] && [ "$FORCE" != "1" ] && [ "$REISSUE_SERVER" != "1" ] && [ "$CA_CREATED" != "1" ]; then
    chmod_private "$p12"
    echo "EXISTS  $p12 (pass --force to regenerate)"
  else
    rm -f "$p12" "$crt"
    keytool -genkeypair \
      -alias "$ks_alias" \
      -keyalg RSA -keysize 2048 -validity 397 \
      -dname "CN=AEGIS-BLD-A, OU=AEGIS-EBS, O=CMP180, L=HoChiMinh, C=VN" \
      -keystore "$p12_j" -storetype PKCS12 \
      -storepass:env AEGIS_KT_PASS -keypass:env AEGIS_KT_PASS

    keytool -certreq \
      -alias "$ks_alias" \
      -keystore "$p12_j" -storetype PKCS12 -storepass:env AEGIS_KT_PASS \
      -file "$csr_j"

    keytool -gencert \
      -alias aegis-ca \
      -keystore "$CA_P12_J" -storetype PKCS12 -storepass:env AEGIS_KT_PASS \
      -infile "$csr_j" -outfile "$signed_j" \
      -validity 397 \
      -ext "SAN=$san" \
      -ext "eku=$eku_val" \
      -ext "bc=ca:false" \
      -rfc

    keytool -importcert -noprompt -trustcacerts \
      -alias aegis-ca \
      -file "$CA_CRT_J" \
      -keystore "$p12_j" -storetype PKCS12 -storepass:env AEGIS_KT_PASS

    keytool -importcert -noprompt -trustcacerts \
      -alias "$ks_alias" \
      -file "$signed_j" \
      -keystore "$p12_j" -storetype PKCS12 -storepass:env AEGIS_KT_PASS

    chmod_private "$p12"
    echo "CREATED $p12 (SAN=$san, eku=$eku_val, validity=397d)"
  fi

  keytool -exportcert \
    -alias "$ks_alias" \
    -keystore "$p12_j" -storetype PKCS12 -storepass:env AEGIS_KT_PASS \
    -rfc -file "$crt_j"
  chmod_public "$crt"
  echo "EXPORTED $crt"
}

# ---- Step E: Sign mTLS client keystore with CA -----------------------------
sign_client_keystore() {
  local name="$1"
  local ks_alias="client-${name}"
  local p12="$DIR/client-${name}.p12"
  local crt="$DIR/client-${name}.crt"
  local p12_j crt_j csr_j signed_j
  p12_j="$(to_java_path "$p12")"
  crt_j="$(to_java_path "$crt")"
  csr_j="$(to_java_path "$TMP_WORK/${ks_alias}.csr")"
  signed_j="$(to_java_path "$TMP_WORK/${ks_alias}.signed.crt")"

  if [ -f "$p12" ] && [ "$FORCE" != "1" ] && [ "$REISSUE_SERVER" != "1" ] && [ "$CA_CREATED" != "1" ]; then
    chmod_private "$p12"
    echo "EXISTS  $p12 (pass --force to regenerate)"
  else
    rm -f "$p12" "$crt"
    keytool -genkeypair \
      -alias "$ks_alias" \
      -keyalg RSA -keysize 2048 -validity 397 \
      -dname "CN=${name}, OU=AEGIS-EBS-Client, O=CMP180, L=HoChiMinh, C=VN" \
      -keystore "$p12_j" -storetype PKCS12 \
      -storepass:env AEGIS_KT_PASS -keypass:env AEGIS_KT_PASS

    keytool -certreq \
      -alias "$ks_alias" \
      -keystore "$p12_j" -storetype PKCS12 -storepass:env AEGIS_KT_PASS \
      -file "$csr_j"

    keytool -gencert \
      -alias aegis-ca \
      -keystore "$CA_P12_J" -storetype PKCS12 -storepass:env AEGIS_KT_PASS \
      -infile "$csr_j" -outfile "$signed_j" \
      -validity 397 \
      -ext "eku=clientAuth" \
      -ext "bc=ca:false" \
      -rfc

    keytool -importcert -noprompt -trustcacerts \
      -alias aegis-ca \
      -file "$CA_CRT_J" \
      -keystore "$p12_j" -storetype PKCS12 -storepass:env AEGIS_KT_PASS

    keytool -importcert -noprompt -trustcacerts \
      -alias "$ks_alias" \
      -file "$signed_j" \
      -keystore "$p12_j" -storetype PKCS12 -storepass:env AEGIS_KT_PASS

    chmod_private "$p12"
    echo "CREATED $p12 (mTLS CN=$name, eku=clientAuth, validity=397d)"
  fi

  keytool -exportcert \
    -alias "$ks_alias" \
    -keystore "$p12_j" -storetype PKCS12 -storepass:env AEGIS_KT_PASS \
    -rfc -file "$crt_j"
  chmod_public "$crt"
  echo "EXPORTED $crt"
}

if [ "$DO_SERVER" = "1" ]; then
  SERVER_SAN="$(build_server_san)"
  sign_server_keystore "aegis-server" "$DIR/aegis-server.p12" "$DIR/aegis-server.crt" "$SERVER_SAN"
fi

for node_alias in "${NODE_ALIASES[@]+"${NODE_ALIASES[@]}"}"; do
  NODE_SAN="$(build_server_san "aegis-${node_alias}")"
  sign_server_keystore "aegis-${node_alias}" "$DIR/aegis-${node_alias}.p12" "$DIR/aegis-${node_alias}.crt" "$NODE_SAN"
done

for client_name in "${CLIENT_NAMES[@]+"${CLIENT_NAMES[@]}"}"; do
  sign_client_keystore "$client_name"
done

# ---- Step D: Unified Truststore (trusts Internal Root CA) ------------------
if [ "$DO_SERVER" = "1" ] || [ "$CA_CREATED" = "1" ] || [ ! -f "$TRUST_P12" ]; then
  rm -f "$TRUST_P12"
  keytool -importcert -noprompt -alias aegis-ca \
    -file "$CA_CRT_J" \
    -keystore "$TRUST_P12_J" -storetype PKCS12 -storepass:env AEGIS_KT_PASS
  chmod_public "$TRUST_P12"
  echo "TRUSTSTORE $TRUST_P12 (alias aegis-ca)"
else
  chmod_public "$TRUST_P12"
  echo "EXISTS  $TRUST_P12 (trusts Internal Root CA)"
fi

if [ "$DO_SERVER" = "1" ]; then
  echo "Run server: ./run"
  echo "  or direct: mvn -q -pl aegis-server exec:java -Dexec.mainClass=aegis.server.ServerMain \\"
  echo "    -Dexec.args=\"--keystore $DIR/aegis-server.p12 --storepass $PASS\""
fi
