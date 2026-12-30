#include "discovery.h"
#include <ArduinoJson.h>
#include <WiFi.h>
#include <WiFiUdp.h>
#include "config.h"
#include "net_config.h"

struct DeniedEndpoint {
  String host;
  uint16_t port = 0;
  uint32_t untilMs = 0;
  bool used = false;
};

static constexpr int DENY_CAP = 8;
static DeniedEndpoint gDeny[DENY_CAP];

void discoveryDenyEndpoint(const String& host, uint16_t port, uint32_t ttlMs) {
  if (host.isEmpty() || port == 0) return;
  uint32_t now = millis();
  uint32_t until = now + ttlMs;
  int freeSlot = -1;
  int oldestSlot = 0;
  for (int i = 0; i < DENY_CAP; i++) {
    if (gDeny[i].used && gDeny[i].host == host && gDeny[i].port == port) {
      gDeny[i].untilMs = until;
      return;
    }
    if (!gDeny[i].used || (int32_t)(gDeny[i].untilMs - now) <= 0) {
      if (freeSlot < 0) freeSlot = i;
    } else if ((int32_t)(gDeny[i].untilMs - gDeny[oldestSlot].untilMs) < 0) {
      oldestSlot = i;
    }
  }
  int slot = (freeSlot >= 0) ? freeSlot : oldestSlot;
  gDeny[slot].host = host;
  gDeny[slot].port = port;
  gDeny[slot].untilMs = until;
  gDeny[slot].used = true;
}

bool discoveryIsDenied(const String& host, uint16_t port) {
  uint32_t now = millis();
  for (int i = 0; i < DENY_CAP; i++) {
    if (!gDeny[i].used) continue;
    if ((int32_t)(gDeny[i].untilMs - now) <= 0) {
      gDeny[i].used = false;
      continue;
    }
    if (gDeny[i].port == port && gDeny[i].host == host) return true;
  }
  return false;
}

void discoveryClearDenyList() {
  for (int i = 0; i < DENY_CAP; i++) {
    gDeny[i].used = false;
    gDeny[i].host = "";
    gDeny[i].port = 0;
    gDeny[i].untilMs = 0;
  }
}

static String makeNonce() {
  static const char hex[] = "0123456789abcdef";
  String n;
  for (int i = 0; i < 16; i++) n += hex[esp_random() & 0xF];
  return n;
}

static bool validHost(const char* h) {
  size_t len = strlen(h);
  if (len == 0 || len > 253) return false;
  for (size_t i = 0; i < len; i++) {
    char c = h[i];
    if (!(isalnum((unsigned char)c) || c == '.' || c == '-' || c == '_' || c == ':')) return false;
  }
  return true;
}

bool discoverOnce(ServerInfo& out, uint32_t timeoutMs) {
  WiFiUDP udp;
  if (!udp.begin(0)) {  // ephemeral local port, like the Java DiscoveryClient
    Serial.println("[disc] cannot open UDP socket");
    return false;
  }
  String nonce = makeNonce();
  JsonDocument req;
  req["type"] = "DISCOVER_EBS";
  req["version"] = AEGIS_PROTOCOL_VERSION;
  req["nonce"] = nonce;
  char body[128];
  size_t len = serializeJson(req, body, sizeof(body));

  // Limited broadcast plus the subnet broadcast: some routers drop one of them.
  IPAddress targets[] = {IPAddress(255, 255, 255, 255), WiFi.broadcastIP()};
  for (IPAddress dst : targets) {
    udp.beginPacket(dst, AEGIS_DISCOVERY_PORT);
    udp.write((const uint8_t*)body, len);
    udp.endPacket();
  }
  Serial.printf("[disc] -> %s (broadcast :%d)\n", body, AEGIS_DISCOVERY_PORT);

  uint8_t buf[AEGIS_MAX_DATAGRAM + 1];
  uint32_t start = millis();
  bool found = false;
  while (millis() - start < timeoutMs && !found) {
    int size = udp.parsePacket();
    if (size <= 0) { delay(10); continue; }
    if (size > AEGIS_MAX_DATAGRAM) { udp.clear(); continue; }  // oversize: drop, like the server
    int n = udp.read(buf, size);
    if (n <= 0) continue;
    buf[n] = 0;
    JsonDocument rep;
    if (deserializeJson(rep, (const char*)buf, n)) continue;          // not JSON: drop
    if (rep["type"] != "DISCOVER_EBS_REPLY") continue;
    if (rep["nonce"] != nonce) {                                       // stale or spoofed reply
      Serial.println("[disc] reply with wrong nonce dropped");
      continue;
    }
    const char* host = rep["serverHost"] | "";
    int port = rep["tlsPort"] | 0;
    const char* sid = rep["serverId"] | "";
    if (!validHost(host) || port < 1 || port > 65535 || !*sid) {
      Serial.println("[disc] malformed reply dropped");
      continue;
    }
    if (discoveryIsDenied(String(host), (uint16_t)port)) {
      Serial.printf("[disc] skipping denied endpoint %s:%d\n", host, port);
      continue;
    }
    out.host = host;
    out.tlsPort = (uint16_t)port;
    out.serverId = sid;
    out.nonce = nonce;
    out.repliedFrom = udp.remoteIP();
    found = true;
  }
  udp.stop();
  return found;
}

bool discoverFallback(ServerInfo& out) {
  const String& host = netConfig.serverHost();
  uint16_t port = netConfig.serverPort();
  if (port == 0) port = 9443;
  if (!host.isEmpty() && validHost(host.c_str())) {
    out.host = host;
    out.tlsPort = port;
    out.serverId = "static-fallback";
    out.nonce = "";
    IPAddress ip;
    if (ip.fromString(host)) out.repliedFrom = ip;
    return true;
  }
  return false;
}
