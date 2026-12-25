#include "discovery.h"
#include <ArduinoJson.h>
#include <WiFi.h>
#include <WiFiUdp.h>
#include "config.h"
#include "secrets.h"

#ifndef AEGIS_FALLBACK_PORT
#define AEGIS_FALLBACK_PORT 9443
#endif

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
#ifdef AEGIS_FALLBACK_HOST
  const char* host = AEGIS_FALLBACK_HOST;
  int port = AEGIS_FALLBACK_PORT;
  if (port < 1 || port > 65535) port = 9443;
  IPAddress ip;
  if (host && host[0] != '\0' && validHost(host) && ip.fromString(host)) {
    out.host = host;
    out.tlsPort = (uint16_t)port;
    out.serverId = "static-fallback";
    out.nonce = "";
    out.repliedFrom = ip;
    return true;
  }
  if (host && host[0] != '\0') {
    Serial.printf("[disc] invalid AEGIS_FALLBACK_HOST '%s' ignored\n", host);
  }
#else
  (void)out;
#endif
  return false;
}
