#include "ebsp_client.h"
#include <NetworkClientSecure.h>
#include <WiFi.h>
#include "clock_utc.h"
#include "config.h"
#include "hint_listener.h"
#include "net_config.h"
#include "sensors.h"
#include "server_cert.h"

static constexpr const char* AEGIS_FW_VERSION = "2.3.2";

static const uint32_t MAX_FRAME = 65536;       // EBSP/2.0 limit, checked BEFORE allocating
static const uint32_t HANDSHAKE_TIMEOUT_MS = 8000;
static NetworkClientSecure tls;

static String uuid4() {
  uint8_t b[16];
  esp_fill_random(b, sizeof(b));
  b[6] = (b[6] & 0x0F) | 0x40;
  b[8] = (b[8] & 0x3F) | 0x80;
  char s[37];
  snprintf(s, sizeof(s), "%02x%02x%02x%02x-%02x%02x-%02x%02x-%02x%02x-%02x%02x%02x%02x%02x%02x", b[0], b[1],
           b[2], b[3], b[4], b[5], b[6], b[7], b[8], b[9], b[10], b[11], b[12], b[13], b[14], b[15]);
  return String(s);
}

LinkResult EbspClient::connect(const String& host, uint16_t port, const String& expectedServerId,
                               const String& discoveryNonce) {
  close();
  retryAfterMs_ = 0;
  // Trust anchor = the embedded AEGIS certificate (Internal Root CA or leaf self-signed cert),
  // nothing else: no public CA can vouch for an impostor. We dial the discovered IP but verify
  // the CN/SAN written in the cert, and mbedTLS also checks signature + validity dates.
  IPAddress ip;
  if (!ip.fromString(host)) {
    if (!WiFi.hostByName(host.c_str(), ip)) {
      Serial.printf("[tls] DNS lookup failed for '%s'\n", host.c_str());
      return LinkResult::NetError;
    }
    Serial.printf("[tls] resolved '%s' -> %s\n", host.c_str(), ip.toString().c_str());
  }
  tls.setHandshakeTimeout(10);
  Serial.printf("[tls] connecting %s:%u (expect cert '%s') ...\n", host.c_str(), port, AEGIS_SERVER_CERT_NAME);
  uint32_t t0 = millis();
  if (!tls.connect(ip, port, AEGIS_SERVER_CERT_NAME, AEGIS_SERVER_CERT_PEM, nullptr, nullptr)) {
    char err[128] = "";
    int code = tls.lastError(err, sizeof(err));
    Serial.printf("[tls] handshake failed (%d): %s\n", code, err);
    // mbedTLS X509 verify failure => this is not our server: never fall back to plaintext/insecure.
    return (code == -0x2700 /* MBEDTLS_ERR_X509_CERT_VERIFY_FAILED */) ? LinkResult::BadCert
                                                                        : LinkResult::NetError;
  }
  tls.setNoDelay(true);  // TCP_NODELAY like the Java client: small frames go out at once
  Serial.printf("[tls] handshake ok in %lu ms, server cert verified\n", (unsigned long)(millis() - t0));

  JsonDocument hello;
  hello["clientType"] = "DEVICE";
  hello["deviceId"] = netConfig.deviceCode();
  hello["supportedVersions"].add(AEGIS_PROTOCOL_VERSION);
  if (discoveryNonce.length() > 0) {
    hello["nonce"] = discoveryNonce;
  }
  if (!sendFrame("HELLO", nullptr, hello)) {
    close();
    return LinkResult::NetError;
  }

  JsonDocument env;
  if (!readFrameBlocking(env, HANDSHAKE_TIMEOUT_MS) || env["type"] != "SERVER_HELLO") {
    Serial.println("[ebsp] no SERVER_HELLO");
    close();
    return LinkResult::NetError;
  }
  JsonVariantConst helloPayload = env["payload"];
  // Discovery -> TLS binding: when connected via UDP discovery, REQUIRE serverId and echoed
  // nonce inside pinned TLS SERVER_HELLO to be present (non-null strings) and strictly match
  // UDP discovery before trusting serverTime or sending credentials.
  if (discoveryNonce.length() > 0) {
    const char* echoedNonce = helloPayload["nonce"].is<const char*>()
                                  ? helloPayload["nonce"].as<const char*>()
                                  : nullptr;
    if (!echoedNonce || discoveryNonce != echoedNonce) {
      Serial.println("[ebsp] SERVER_HELLO missing/mismatched nonce — rejecting");
      close();
      return LinkResult::BadCert;
    }
  }
  if (expectedServerId.length() > 0 && expectedServerId != "static-fallback") {
    const char* actualServerId = helloPayload["serverId"].is<const char*>()
                                     ? helloPayload["serverId"].as<const char*>()
                                     : nullptr;
    if (!actualServerId || expectedServerId != actualServerId) {
      Serial.printf("[ebsp] SERVER_HELLO missing/mismatched serverId — rejecting (expected '%s', got '%s')\n",
                    expectedServerId.c_str(), actualServerId ? actualServerId : "<missing/non-string>");
      close();
      return LinkResult::BadCert;
    }
  }
  captureHeartbeat(helloPayload);
  // Sync system UTC directly from the pinned TLS server's SERVER_HELLO.serverTime so offline
  // LAN deployments (without Internet NTP) still get exact second-level UTC for Ed25519 hints.
  const char* serverTime = helloPayload["serverTime"] | "";
  if (serverTime[0] != '\0') {
    if (!clockSyncFromIsoUtc(serverTime)) {
      Serial.printf("[clock] ignoring invalid SERVER_HELLO.serverTime '%s'\n", serverTime);
    }
  }

  JsonDocument auth;
  auth["deviceCode"] = netConfig.deviceCode();
  auth["credential"] = netConfig.deviceSecret();
  if (!sendFrame("AUTH_DEVICE", nullptr, auth)) {
    close();
    return LinkResult::NetError;
  }

  env.clear();
  if (!readFrameBlocking(env, HANDSHAKE_TIMEOUT_MS) || env["type"] != "AUTH_RESULT") {
    Serial.println("[ebsp] no AUTH_RESULT");
    close();
    return LinkResult::NetError;
  }
  JsonVariantConst p = env["payload"];
  if (!(p["ok"] | false)) {
    const char* code = p["code"] | "";
    Serial.printf("[ebsp] AUTH rejected: %s %s\n", code, (const char*)(p["reason"] | ""));
    close();
    if (strcmp(code, "RATE_LIMITED") == 0) {
      retryAfterMs_ = (uint32_t)(p["retryAfterSeconds"] | 3) * 1000;
      return LinkResult::RateLimited;
    }
    return LinkResult::AuthRejected;
  }
  captureHeartbeat(p);
  // New key on every server start; it only ever arrives inside the verified TLS session.
  hasHintKey_ = hintDecodeKey(p["hintPublicKey"] | "", hintKey_);
  if (!hasHintKey_) Serial.println("[mcast] no usable hintPublicKey, multicast hints ignored");
  deviceId_ = (const char*)(p["deviceId"] | netConfig.deviceCode().c_str());
  deviceCode_ = (const char*)(p["deviceCode"] | netConfig.deviceCode().c_str());
  floorNumber_ = p["floorNumber"] | 0;
  zoneCode_ = (const char*)(p["zoneCode"] | "");
  zoneLabel_ = (const char*)(p["zoneLabel"] | "");
  online_ = true;
  lastFrameAt_ = lastSentHb_ = millis();
  Serial.printf("[ebsp] ONLINE as %s (uuid %s, floor %d, zone %s \"%s\"), heartbeat %lu ms\n",
                deviceCode_.c_str(), deviceId_.c_str(), floorNumber_, zoneCode_.c_str(),
                zoneLabel_.c_str(), (unsigned long)heartbeatMs_);
  for (int k = 0; k < MAX_PENDING; k++) pendingMsg_[k] = "";
  requestSync();  // authoritative state on first connect and on every reconnect
  resendPending();
  if (sosPending_) sendSos();
  return LinkResult::Ok;
}

void EbspClient::close() {
  online_ = false;
  tls.stop();
  hdrGot_ = bodyGot_ = bodyLen_ = 0;
  if (body_) { free(body_); body_ = nullptr; }
  hwTestReq_ = HwTestRequest{};
}

void EbspClient::captureHeartbeat(JsonVariantConst payload) {
  uint32_t ms = payload["heartbeatIntervalMs"] | 0;
  if (ms >= 1000 && ms <= 120000) heartbeatMs_ = ms;
}

bool EbspClient::sendFrame(const char* type, const char* correlationId, JsonDocument& payload,
                           String* outMessageId) {
  JsonDocument env;
  String messageId = "msg-" + uuid4();  // new id for every transport attempt
  if (outMessageId) *outMessageId = messageId;
  env["version"] = AEGIS_PROTOCOL_VERSION;
  env["type"] = type;
  env["messageId"] = messageId;
  if (correlationId) env["correlationId"] = correlationId;
  env["sentAt"] = isoNow();
  env["payload"] = payload;
  size_t len = measureJson(env);
  if (len == 0 || len > MAX_FRAME) return false;
  uint8_t* buf = (uint8_t*)ps_malloc(len + 5);  // +4 length prefix, +1 for the NUL serializeJson writes
  if (!buf) return false;
  buf[0] = len >> 24; buf[1] = len >> 16; buf[2] = len >> 8; buf[3] = len;  // big-endian prefix
  serializeJson(env, (char*)buf + 4, len + 1);
  // write the prefix and body as ONE TLS record so the server never sees a half frame by accident
  size_t w = tls.write(buf, len + 4);
  free(buf);
  if (w != len + 4) {
    Serial.printf("[ebsp] send %s failed\n", type);
    return false;
  }
  if (strcmp(type, "HEARTBEAT") != 0) Serial.printf("[ebsp] -> %s (%u B)\n", type, (unsigned)len);
  return true;
}

// Non-blocking incremental reader: copes with partial and coalesced TCP reads.
bool EbspClient::pumpFrame(JsonDocument& out) {
  while (tls.available() > 0) {
    if (hdrGot_ < 4) {
      int r = tls.read(hdr_ + hdrGot_, 4 - hdrGot_);
      if (r <= 0) return false;
      hdrGot_ += r;
      if (hdrGot_ < 4) continue;
      bodyLen_ = ((uint32_t)hdr_[0] << 24) | ((uint32_t)hdr_[1] << 16) | ((uint32_t)hdr_[2] << 8) | hdr_[3];
      if (bodyLen_ < 1 || bodyLen_ > MAX_FRAME) {  // reject before allocation
        Serial.printf("[ebsp] bad frame length %lu, dropping link\n", (unsigned long)bodyLen_);
        close();
        return false;
      }
      body_ = (uint8_t*)ps_malloc(bodyLen_ + 1);
      if (!body_) { close(); return false; }
      bodyGot_ = 0;
    }
    int r = tls.read(body_ + bodyGot_, bodyLen_ - bodyGot_);
    if (r <= 0) return false;
    bodyGot_ += r;
    if (bodyGot_ == bodyLen_) return decodeBody(out);
  }
  return false;
}

bool EbspClient::decodeBody(JsonDocument& out) {
  DeserializationError err = deserializeJson(out, (const char*)body_, bodyLen_);
  free(body_);
  body_ = nullptr;
  hdrGot_ = bodyGot_ = 0;
  if (err || out["version"] != AEGIS_PROTOCOL_VERSION || !out["type"].is<const char*>()) {
    Serial.println("[ebsp] malformed frame dropped");
    return false;
  }
  lastFrameAt_ = millis();
  return true;
}

bool EbspClient::readFrameBlocking(JsonDocument& out, uint32_t timeoutMs) {
  uint32_t t0 = millis();
  while (millis() - t0 < timeoutMs) {
    if (!tls.connected() && tls.available() <= 0) return false;
    if (pumpFrame(out)) return true;
    delay(5);
  }
  return false;
}

void EbspClient::dispatch(JsonDocument& env) {
  const char* type = env["type"] | "";
  JsonVariantConst p = env["payload"];
  if (strcmp(type, "HEARTBEAT") == 0) {
    JsonDocument ack;
    ack["deviceId"] = deviceId_;
    ack["receivedAt"] = isoNow();
    sendFrame("HEARTBEAT_ACK", env["messageId"], ack);
  } else if (strcmp(type, "HEARTBEAT_ACK") == 0) {
    // liveness already recorded by lastFrameAt_
  } else if (strcmp(type, "ALERT_PUSH") == 0) {
    handleAlert(p, env["messageId"] | "");
  } else if (strcmp(type, "CANCEL_PUSH") == 0) {
    handleCancel(p, env["messageId"] | "");
  } else if (strcmp(type, "SYNC_RESULT") == 0) {
    int na = 0, nt = 0;
    for (JsonVariantConst a : p["alerts"].as<JsonArrayConst>()) { handleAlert(a, env["messageId"] | ""); na++; }
    for (const char* f : {"tombstones", "cancels"})
      for (JsonVariantConst c : p[f].as<JsonArrayConst>()) { handleCancel(c, nullptr); nt++; }
    Serial.printf("[ebsp] <- SYNC_RESULT: %d active alert(s), %d tombstone(s)\n", na, nt);
  } else if (strcmp(type, "COMMAND_RESULT") == 0 || strcmp(type, "ERROR") == 0) {
    const char* corr = env["correlationId"] | "";
    if (sosMsgId_.length() && sosMsgId_ == corr) {
      bool ok = p["ok"] | false;
      const char* autoAct = p["sensorAutoAction"] | "";
      uint32_t cdRem = p["countdownRemainingSec"] | 0;
      Serial.printf("[sos] server %s SOS (id %s%s%s%s)\n", ok ? "CONFIRMED" : "REJECTED",
                    (const char*)(p["sosId"] | (const char*)(p["code"] | "?")),
                    (p["duplicate"] | false) ? ", duplicate" : "",
                    autoAct[0] ? ", auto=" : "", autoAct);
      sosPending_ = false;
      sosMsgId_ = "";
      if (ok) {
        sosConfirmedAt_ = millis();
        if (strcmp(autoAct, "COUNTDOWN_ARMED") == 0 && cdRem > 0) {
          countdownArmedPending_ = true;
          countdownArmedSec_ = cdRem;
        }
      }
    }
    for (int k = 0; k < MAX_PENDING; k++) {
      if (pendingMsg_[k].length() && pendingMsg_[k] == corr) {
        bool ok = p["ok"] | false;
        Serial.printf("[ebsp] <- %s for ACK_USER %s: %s\n", type, pendingAlert_[k].c_str(), ok ? "ok" : "rejected");
        // ok, or a definitive rejection (alert gone/duplicate): stop resending either way
        inbox.markUserAckSent(pendingAlert_[k]);
        pendingMsg_[k] = "";
      }
    }
  } else if (strcmp(type, "REPORT_UPDATE") == 0) {
    JsonVariantConst rep = p["report"].is<JsonObjectConst>() ? p["report"] : p;
    reportUpdate_.pending = true;
    reportUpdate_.reportId = (const char*)(rep["reportId"] | "");
    reportUpdate_.status = (const char*)(rep["status"] | "");
    reportUpdate_.operatorNote = (const char*)(rep["operatorNote"] | "");
    Serial.printf("[ebsp] <- REPORT_UPDATE %s status=%s note=%s\n",
                  reportUpdate_.reportId.c_str(), reportUpdate_.status.c_str(),
                  reportUpdate_.operatorNote.c_str());
  } else if (strcmp(type, "DEVICE_HW_TEST") == 0) {
    hwTestReq_.pending = true;
    hwTestReq_.messageId = (const char*)(env["messageId"] | "");
    hwTestReq_.testId = (const char*)(p["testId"] | "");
    hwTestReq_.component = (const char*)(p["component"] | "");
    hwTestReq_.durationMs = p["durationMs"] | 1500;
    Serial.printf("[ebsp] <- DEVICE_HW_TEST %s (testId %s, %lu ms)\n",
                  hwTestReq_.component.c_str(), hwTestReq_.testId.c_str(),
                  (unsigned long)hwTestReq_.durationMs);
  } else {
    Serial.printf("[ebsp] <- %s\n", type);
  }
}

bool EbspClient::poll() {
  if (!online_) return false;
  if (!tls.connected() && tls.available() <= 0) {
    Serial.println("[ebsp] server closed the connection");
    close();
    return false;
  }
  JsonDocument env;
  while (online_ && pumpFrame(env)) {
    dispatch(env);
    env.clear();
  }
  if (!online_) return false;

  uint32_t now = millis();
  if (sosPending_ && now - sosLastSent_ >= 5000) sendSos();
  if (now - lastSentHb_ >= heartbeatMs_) {
    lastSentHb_ = now;
    JsonDocument hb;
    hb["deviceId"] = deviceId_;
    hb["sentAt"] = isoNow();
    JsonObject tel = hb["telemetry"].to<JsonObject>();
    tel["ky026Do"] = (sensors.readKy026Do() == LOW) ? "LOW" : "HIGH";
    tel["ky026AoMv"] = sensors.readKy026AoMv();
    tel["mq2AoMv"] = sensors.readMq2AoMv();
    tel["mq2BaselineMv"] = sensors.mq2BaselineMv();
    tel["mq2Available"] = sensors.mq2Available();
    tel["mq2Calibrated"] = sensors.mq2Calibrated();
    tel["sensorStage"] = sensors.stageName();
    tel["rssiDbm"] = (WiFi.status() == WL_CONNECTED) ? (int)WiFi.RSSI() : 0;
    tel["uptimeSec"] = (uint32_t)(now / 1000UL);
    tel["freeHeap"] = (uint32_t)ESP.getFreeHeap();
    tel["inboxCount"] = inbox.count();
    tel["firmwareVersion"] = AEGIS_FW_VERSION;
    if (!sendFrame("HEARTBEAT", nullptr, hb)) { close(); return false; }
  }
  // Same rule as the server: 3 missed heartbeat intervals of silence => link is suspect.
  if (now - lastFrameAt_ > 3 * heartbeatMs_ + 2000) {
    Serial.println("[ebsp] server silent for 3 heartbeats, reconnecting");
    close();
    return false;
  }
  return true;
}

// ---------------------------------------------------------------- alerts & ACKs (stage 3)

void EbspClient::handleAlert(JsonVariantConst p, const char* pushMsgId) {
  InboxAlert a;
  a.alertId = (const char*)(p["alertId"] | "");
  a.revision = p["revision"] | 0;
  a.deliveryId = (const char*)(p["deliveryId"] | "");
  a.title = (const char*)(p["title"] | "");
  if (!a.alertId.length() || a.revision < 1 || !a.deliveryId.length() || !a.title.length()) {
    Serial.println("[alert] malformed alert dropped");
    return;
  }
  a.priority = (const char*)(p["priority"] | "INFO");
  a.category = (const char*)(p["category"] | "");
  a.instruction = (const char*)(p["instruction"] | "");
  a.expiresAt = (const char*)(p["expiresAt"] | "");
  a.pushMsgId = pushMsgId ? pushMsgId : "";

  StoreResult r = inbox.store(a);  // 1) commit to flash
  if (r == StoreResult::Failed) {
    Serial.println("[alert] FLASH WRITE FAILED - not acknowledging, server will retry");
    return;
  }
  if (r == StoreResult::NoRoom) {
    Serial.printf("[alert] inbox full of more urgent alerts, %s not taken\n", a.alertId.c_str());
    return;
  }
  if (r == StoreResult::Duplicate) {
    // retry/SYNC of something we already hold: re-ACK (idempotent) but do not alarm again
    InboxAlert* cur = inbox.find(a.alertId);
    if (cur && !cur->cancelled) sendAckReceived(*cur);
    return;
  }
  alertSeq_++;
  Serial.printf("[alert] NEW %s rev %ld [%s/%s] \"%s\" - %s\n", a.alertId.c_str(), a.revision,
                a.priority.c_str(), a.category.c_str(), a.title.c_str(), a.instruction.c_str());
  sendAckReceived(a);                               // 2) then tell the server
  inbox.markAckRecvSent(a.alertId, a.revision);     // 3) then remember we told it
}

void EbspClient::sendAckReceived(const InboxAlert& a) {
  JsonDocument ack;
  ack["alertId"] = a.alertId;
  ack["deliveryId"] = a.deliveryId;
  ack["revision"] = a.revision;
  ack["deviceId"] = deviceId_;
  ack["ackAt"] = isoNow();
  sendFrame("ACK_RECEIVED", a.pushMsgId.length() ? a.pushMsgId.c_str() : nullptr, ack);
}

void EbspClient::handleCancel(JsonVariantConst p, const char* pushMsgId) {
  String alertId = (const char*)(p["alertId"] | "");
  long revision = p["revision"] | 0;
  if (!alertId.length() || revision < 1) return;
  InboxAlert* known = inbox.find(alertId);
  String deliveryId = (const char*)(p["deliveryId"] | (known ? known->deliveryId.c_str() : ""));
  bool hid = inbox.applyCancel(alertId, revision);
  if (hid) {
    cancelSeq_++;
    Serial.printf("[alert] CANCELLED %s (%s)\n", alertId.c_str(), (const char*)(p["reason"] | ""));
  }
  if (!pushMsgId) return;  // SYNC tombstones need no ACK_CANCEL
  JsonDocument ack;
  ack["alertId"] = alertId;
  ack["revision"] = revision;
  ack["deviceId"] = deviceId_;
  ack["ackAt"] = isoNow();
  if (deliveryId.length()) ack["deliveryId"] = deliveryId;
  if (p["operationId"].is<const char*>()) ack["operationId"] = p["operationId"];
  sendFrame("ACK_CANCEL", pushMsgId, ack);
}

bool EbspClient::sendUserAck(const InboxAlert& a) {
  JsonDocument ack;
  ack["alertId"] = a.alertId;
  ack["deliveryId"] = a.deliveryId;
  ack["revision"] = a.revision;
  ack["deviceId"] = deviceId_;
  ack["action"] = "ACKNOWLEDGE";  // no userId: device-level acknowledgement (allowed by EBSP)
  String msgId;
  if (!sendFrame("ACK_USER", a.pushMsgId.length() ? a.pushMsgId.c_str() : nullptr, ack, &msgId)) return false;
  for (int k = 0; k < MAX_PENDING; k++)
    if (!pendingMsg_[k].length()) { pendingMsg_[k] = msgId; pendingAlert_[k] = a.alertId; break; }
  return true;
}

void EbspClient::userAcknowledge(InboxAlert& a) {
  if (!a.userAcked && !inbox.markUserAcked(a.alertId)) Serial.println("[alert] flash write failed");
  Serial.printf("[alert] USER ACK %s%s\n", a.alertId.c_str(), online_ ? "" : " (offline: queued)");
  if (online_) sendUserAck(a);
}

bool EbspClient::requestSync() {
  if (!online_) return false;
  JsonDocument p;
  p["deviceId"] = deviceId_;
  inbox.knownRevisions(p["knownRevisions"].to<JsonObject>());
  return sendFrame("SYNC_REQUEST", nullptr, p);
}

void EbspClient::resendPending() {
  for (int k = 0; k < inbox.count(); k++) {
    InboxAlert& a = inbox.at(k);
    if (a.cancelled) continue;
    if (!a.ackRecvSent) { sendAckReceived(a); inbox.markAckRecvSent(a.alertId, a.revision); }
    if (a.userAcked && !a.userAckSent) sendUserAck(a);
  }
}

// ---------------------------------------------------------------- SOS

void EbspClient::requestSos(const char* kind, const char* note) {
  sosKind_ = (kind && kind[0]) ? String(kind) : String("SOS");
  sosNote_ = (note && note[0]) ? String(note) : String("button held 3s");
  sosPending_ = true;
  Serial.printf("[sos] SOS requested [%s]: %s%s\n", sosKind_.c_str(), sosNote_.c_str(),
                online_ ? "" : " (offline: will send on reconnect)");
  if (online_) sendSos();
}

void EbspClient::sendSos() {
  JsonDocument p;
  p["deviceId"] = deviceId_;
  p["reportType"] = "SOS";
  p["kind"] = sosKind_.length() ? sosKind_ : String("SOS");
  p["note"] = sosNote_.length() ? sosNote_ : String("button held 3s");
  sosLastSent_ = millis();
  if (!sendFrame("DEVICE_SOS", nullptr, p, &sosMsgId_)) sosMsgId_ = "";
}

void EbspClient::clearPendingSos() {
  sosPending_ = false;
  sosMsgId_ = "";
}

bool EbspClient::takeServerCountdownArmed(uint32_t& outRemSec) {
  if (!countdownArmedPending_) return false;
  outRemSec = countdownArmedSec_;
  countdownArmedPending_ = false;
  return true;
}

bool EbspClient::takeReportUpdate(ReportUpdateEvent& out) {
  if (!reportUpdate_.pending) return false;
  out = reportUpdate_;
  reportUpdate_.pending = false;
  return true;
}

bool EbspClient::takeHwTestRequest(HwTestRequest& out) {
  if (!hwTestReq_.pending) return false;
  out = hwTestReq_;
  hwTestReq_ = HwTestRequest{};
  return true;
}

bool EbspClient::sendHwTestResult(const char* correlationId, JsonDocument& payload) {
  if (!online_) return false;
  return sendFrame("DEVICE_HW_TEST_RESULT", (correlationId && correlationId[0]) ? correlationId : nullptr,
                   payload);
}
