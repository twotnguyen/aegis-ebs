#pragma once
#include <Arduino.h>
#include <ArduinoJson.h>
#include "inbox.h"

// EBSP/2.0 device session over TLS (Bài 5 + 6): uint32 big-endian length + UTF-8 JSON envelope.
// Handshake HELLO -> SERVER_HELLO -> AUTH_DEVICE -> AUTH_RESULT, then client heartbeats.
enum class LinkResult { Ok, NetError, BadCert, AuthRejected, RateLimited };

struct HwTestRequest {
  bool pending = false;
  String messageId;
  String testId;
  String component;
  uint32_t durationMs = 1500;
};

struct ReportUpdateEvent {
  bool pending = false;
  String reportId;
  String status;        // RESOLVED | ESCALATED | ACKNOWLEDGED | IN_PROGRESS
  String operatorNote;
};

class EbspClient {
 public:
  LinkResult connect(const String& host, uint16_t port, const String& expectedServerId = "",
                     const String& discoveryNonce = "");
  void close();
  bool online() const { return online_; }
  // Call from loop(): reads frames, answers server HEARTBEAT, sends ours, detects silence.
  // Returns false when the link is dead and the caller should reconnect.
  bool poll();

  // Human pressed the button: durable first, then ACK_USER (resent after reconnect until
  // the server answers COMMAND_RESULT ok).
  void userAcknowledge(InboxAlert& a);

  // SOS (button held 3 s, or sensor trigger SENSOR_FIRE / SENSOR_GAS): sent now if online,
  // else as soon as the link is back; resent every 5 s until the server confirms (it dedups
  // repeats into one report).
  void requestSos(const char* kind = "SOS", const char* note = "button held 3s");
  void clearPendingSos();
  bool sosPending() const { return sosPending_; }
  // millis() when the server last confirmed an SOS (0 = never), for the LED confirmation.
  uint32_t sosConfirmedAt() const { return sosConfirmedAt_; }
  // Monotonic counter incremented each time a genuinely new alert/revision is stored.
  uint32_t alertSeq() const { return alertSeq_; }
  // Monotonic counter incremented each time a CANCEL_PUSH hides an active alert.
  uint32_t cancelSeq() const { return cancelSeq_; }

  // Ask the server for anything we are missing (on connect, and when a multicast hint says so).
  bool requestSync();
  // Take pending remote DEVICE_HW_TEST request (received via poll()), if any.
  bool takeHwTestRequest(HwTestRequest& out);
  // Take server countdown arming seconds returned in DEVICE_SOS COMMAND_RESULT.
  bool takeServerCountdownArmed(uint32_t& outRemSec);
  // Take inbound REPORT_UPDATE (e.g. Admin clicked Dismiss False Alarm -> status=RESOLVED).
  bool takeReportUpdate(ReportUpdateEvent& out);
  // Send DEVICE_HW_TEST_RESULT correlated to the original DEVICE_HW_TEST messageId.
  bool sendHwTestResult(const char* correlationId, JsonDocument& payload);
  // Ed25519 key that verifies multicast hints; nullptr until AUTH_RESULT delivered one.
  const uint8_t* hintKey() const { return hasHintKey_ ? hintKey_ : nullptr; }

  const String& deviceId() const { return deviceId_; }
  const String& deviceCode() const { return deviceCode_; }
  int floorNumber() const { return floorNumber_; }
  const String& zoneCode() const { return zoneCode_; }
  const String& zoneLabel() const { return zoneLabel_; }
  uint32_t heartbeatMs() const { return heartbeatMs_; }
  uint32_t retryAfterMs() const { return retryAfterMs_; }

 private:
  bool sendFrame(const char* type, const char* correlationId, JsonDocument& payload,
                 String* outMessageId = nullptr);
  void handleAlert(JsonVariantConst p, const char* pushMsgId);
  void handleCancel(JsonVariantConst p, const char* pushMsgId);
  void sendAckReceived(const InboxAlert& a);
  bool sendUserAck(const InboxAlert& a);
  void resendPending();
  bool readFrameBlocking(JsonDocument& out, uint32_t timeoutMs);
  bool pumpFrame(JsonDocument& out);  // non-blocking; true when a full frame is decoded
  bool decodeBody(JsonDocument& out);
  void dispatch(JsonDocument& env);
  void captureHeartbeat(JsonVariantConst payload);

  bool online_ = false;
  bool hasHintKey_ = false;
  uint8_t hintKey_[32];
  String deviceId_;            // canonical UUID from AUTH_RESULT
  String deviceCode_;          // device code from AUTH_RESULT
  int floorNumber_ = 0;        // floor number from AUTH_RESULT (0 if unknown)
  String zoneCode_;            // zone code from AUTH_RESULT (e.g. "F05-A")
  String zoneLabel_;           // human-readable zone/room label from AUTH_RESULT
  uint32_t heartbeatMs_ = 10000;
  uint32_t retryAfterMs_ = 0;
  uint32_t lastSentHb_ = 0;
  uint32_t lastFrameAt_ = 0;
  // ACK_USER waiting for COMMAND_RESULT: messageId -> alertId (small, fixed)
  static const int MAX_PENDING = 8;
  String pendingMsg_[MAX_PENDING];
  String pendingAlert_[MAX_PENDING];
  bool sosPending_ = false;
  uint32_t sosLastSent_ = 0;
  uint32_t sosConfirmedAt_ = 0;
  uint32_t alertSeq_ = 0;
  uint32_t cancelSeq_ = 0;
  bool countdownArmedPending_ = false;
  uint32_t countdownArmedSec_ = 10;
  ReportUpdateEvent reportUpdate_;
  String sosMsgId_;
  String sosKind_ = "SOS";
  String sosNote_ = "button held 3s";
  void sendSos();

  // incremental frame reader state
  uint8_t hdr_[4];
  size_t hdrGot_ = 0;
  uint32_t bodyLen_ = 0;
  size_t bodyGot_ = 0;
  uint8_t* body_ = nullptr;
  HwTestRequest hwTestReq_;
};
