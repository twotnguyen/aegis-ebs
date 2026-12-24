#include "hint_listener.h"
#include <ArduinoJson.h>
#include <WiFi.h>
#include <WiFiUdp.h>
#include <mbedtls/base64.h>
#include <sodium.h>
#include <sys/time.h>
#include "clock_utc.h"
#include "config.h"
#include "ebsp_client.h"
#include "inbox.h"

static const int64_t MAX_SKEW_MS = 30000;  // HintSigner.MAX_SKEW_MILLIS
static const int SEEN_SIZE = 16;

static WiFiUDP udp;
static bool joined = false;
static String seen[SEEN_SIZE];  // "alertId#revision" already handled (UDP duplicates / replays)
static int seenNext = 0;

void hintBegin() {
  hintStop();
  if (sodium_init() < 0) {
    Serial.println("[mcast] libsodium init failed, hints disabled");
    return;
  }
  IPAddress group(AEGIS_MULTICAST_GROUP);
  joined = udp.beginMulticast(group, AEGIS_MULTICAST_PORT);  // IGMP join (Bài 8.3)
  Serial.printf("[mcast] %s %s:%d\n", joined ? "joined" : "could NOT join", group.toString().c_str(),
                AEGIS_MULTICAST_PORT);
}

void hintStop() {
  if (joined) udp.stop();
  joined = false;
}

bool hintDecodeKey(const char* base64, uint8_t out[32]) {
  // DER header of an Ed25519 SubjectPublicKeyInfo; the 32 key bytes follow it.
  static const uint8_t SPKI[12] = {0x30, 0x2a, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x70, 0x03, 0x21, 0x00};
  uint8_t der[64];
  size_t len = 0;
  if (mbedtls_base64_decode(der, sizeof(der), &len, (const uint8_t*)base64, strlen(base64)) != 0) return false;
  if (len != sizeof(SPKI) + 32 || memcmp(der, SPKI, sizeof(SPKI)) != 0) return false;
  memcpy(out, der + sizeof(SPKI), 32);
  return true;
}

static bool validId(const char* s) {
  size_t len = strlen(s);
  if (len == 0 || len > 128) return false;
  for (size_t i = 0; i < len; i++) {
    char c = s[i];
    if (!(isalnum((unsigned char)c) || c == '.' || c == '_' || c == ':' || c == '-')) return false;
  }
  return true;
}

static bool onlyKnownFields(JsonObjectConst o) {
  for (JsonPairConst kv : o) {
    const char* k = kv.key().c_str();
    if (strcmp(k, "type") && strcmp(k, "alertId") && strcmp(k, "revision") && strcmp(k, "serverId") &&
        strcmp(k, "issuedAt") && strcmp(k, "sig") && strcmp(k, "floorNumber") && strcmp(k, "zoneCode"))
      return false;
  }
  return true;
}

static int64_t nowMillis() {
  struct timeval tv;
  gettimeofday(&tv, nullptr);
  return (int64_t)tv.tv_sec * 1000 + tv.tv_usec / 1000;
}

static void reject(const char* why) {
  Serial.printf("[mcast] REJECTED hint from %s: %s\n", udp.remoteIP().toString().c_str(), why);
}

void hintPoll(EbspClient& ebsp) {
  if (!joined) return;
  int size = udp.parsePacket();
  if (size <= 0) return;
  if (size > AEGIS_MAX_DATAGRAM) {
    udp.clear();
    reject("oversize datagram");
    return;
  }
  static char buf[AEGIS_MAX_DATAGRAM + 1];
  int n = udp.read((uint8_t*)buf, size);
  if (n <= 0) return;
  buf[n] = 0;

  const uint8_t* key = ebsp.hintKey();
  if (!key) return;  // not authenticated yet: the SYNC on connect covers this alert

  JsonDocument h;
  if (deserializeJson(h, (const char*)buf, n) || !h.is<JsonObject>()) return reject("not a JSON object");
  if (h["type"] != "ALERT_HINT" || !onlyKnownFields(h.as<JsonObjectConst>())) return reject("not an ALERT_HINT");
  const char* alertId = h["alertId"] | "";
  const char* serverId = h["serverId"] | "";
  long revision = h["revision"] | 0L;
  if (!validId(alertId) || !validId(serverId) || revision < 1) return reject("bad fields");
  if (!h["issuedAt"].is<int64_t>() || !h["sig"].is<const char*>()) return reject("unsigned");
  int64_t issuedAt = h["issuedAt"].as<int64_t>();
  int hintFloor = 0;
  if (!h["floorNumber"].isNull()) {
    if (!h["floorNumber"].is<int>()) return reject("bad floorNumber");
    hintFloor = h["floorNumber"].as<int>();
    if (hintFloor < 0 || hintFloor > 1000) return reject("bad floorNumber");
  }
  const char* hintZone = "";
  if (!h["zoneCode"].isNull()) {
    if (!h["zoneCode"].is<const char*>()) return reject("bad zoneCode");
    hintZone = h["zoneCode"].as<const char*>();
    if (hintZone[0] != '\0' && (!validId(hintZone) || strlen(hintZone) > 64)) {
      return reject("bad zoneCode");
    }
  }

  const char* sigText = h["sig"];
  uint8_t sig[crypto_sign_ed25519_BYTES + 4];
  size_t sigLen = 0;
  if (mbedtls_base64_decode(sig, sizeof(sig), &sigLen, (const uint8_t*)sigText, strlen(sigText)) != 0 ||
      sigLen != crypto_sign_ed25519_BYTES)
    return reject("bad signature encoding");

  if (!clockSynced()) return reject("clock not synced yet");
  int64_t skew = nowMillis() - issuedAt;
  if (skew > MAX_SKEW_MS || skew < -MAX_SKEW_MS) return reject("stale (outside the 30 s window)");

  // Exactly the bytes HintSigner.canonical() signs on the server (backward-compatible when unscoped).
  char msg[512];
  int len = 0;
  if (hintFloor == 0 && hintZone[0] == '\0') {
    len = snprintf(msg, sizeof(msg), "ALERT_HINT|%s|%ld|%s|%lld", alertId, revision, serverId,
                   (long long)issuedAt);
  } else {
    len = snprintf(msg, sizeof(msg), "ALERT_HINT|%s|%ld|%s|%lld|%d|%s", alertId, revision, serverId,
                   (long long)issuedAt, hintFloor, hintZone);
  }
  if (len <= 0 || len >= (int)sizeof(msg)) return reject("canonical overflow");
  if (crypto_sign_ed25519_verify_detached(sig, (const uint8_t*)msg, len, key) != 0)
    return reject("signature does not verify");

  // Drop hints outside this beacon's floor/zone scope to avoid unnecessary SYNC_REQUEST storms.
  if (hintFloor > 0 && ebsp.floorNumber() > 0 && hintFloor != ebsp.floorNumber()) {
    Serial.printf("[mcast] hint out of scope (floor %d != %d)\n", hintFloor, ebsp.floorNumber());
    return;
  }
  if (hintZone[0] != '\0' && ebsp.zoneCode().length() > 0 && ebsp.zoneCode() != hintZone) {
    Serial.printf("[mcast] hint out of scope (zone %s != %s)\n", hintZone, ebsp.zoneCode().c_str());
    return;
  }

  String tag = String(alertId) + "#" + revision;
  for (int i = 0; i < SEEN_SIZE; i++)
    if (seen[i] == tag) {  // UDP duplicate or replay
      Serial.printf("[mcast] duplicate/replayed hint %s ignored\n", tag.c_str());
      return;
    }

  InboxAlert* known = inbox.find(alertId);
  if (known && known->revision >= revision) {
    Serial.printf("[mcast] hint OK %s: already have it (TLS push came first)\n", tag.c_str());
  } else if (ebsp.requestSync()) {
    Serial.printf("[mcast] hint OK %s: unknown here -> SYNC_REQUEST\n", tag.c_str());
  } else {
    return;  // offline: the SYNC on reconnect covers it, so do not mark it seen
  }
  seen[seenNext] = tag;
  seenNext = (seenNext + 1) % SEEN_SIZE;
}
