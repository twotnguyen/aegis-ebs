#pragma once
#include <Arduino.h>

// UDP discovery (Bài 7): broadcast DISCOVER_EBS {version, nonce}, accept only a
// DISCOVER_EBS_REPLY echoing the same nonce. The reply is untrusted: it only says
// where to try the TLS handshake, which authenticates the server later.
struct ServerInfo {
  String host;
  uint16_t tlsPort = 0;
  String serverId;
  IPAddress repliedFrom;
};

// One discovery round: sends a request and waits up to timeoutMs for a matching reply.
bool discoverOnce(ServerInfo& out, uint32_t timeoutMs);

// Static fallback when UDP broadcast (:9999) is blocked on the LAN: uses optional
// compile-time AEGIS_FALLBACK_HOST / AEGIS_FALLBACK_PORT (default 9443) from secrets.h.
bool discoverFallback(ServerInfo& out);
