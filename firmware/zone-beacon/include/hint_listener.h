#pragma once
#include <Arduino.h>

class EbspClient;

// Multicast wake-up (Bài 8), same rules as the Java client's MulticastWakeup: an ALERT_HINT
// datagram carries NO content. A hint signed by the server (Ed25519, key received over pinned TLS
// in AUTH_RESULT) naming a revision we do not hold yet makes the beacon send SYNC_REQUEST over TLS.
// Unsigned, forged, stale or malformed datagrams are dropped. The TLS push still delivers alerts
// when the network blocks multicast.
void hintBegin();                 // join the group; call each time Wi-Fi (re)connects
void hintStop();
void hintPoll(EbspClient& ebsp);  // non-blocking, at most one datagram per call

// Base64 X.509 SubjectPublicKeyInfo (hintPublicKey) -> raw 32-byte Ed25519 key.
bool hintDecodeKey(const char* base64, uint8_t out[32]);
