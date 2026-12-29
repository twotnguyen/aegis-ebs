#pragma once
#include <Arduino.h>
#include <ArduinoJson.h>

// Durable alert inbox in LittleFS (same contract as the Java client's SQLite inbox):
// an alert is committed to flash BEFORE ACK_RECEIVED is sent, so a crash or power cut
// can never lose an alert the server believes was received.
struct InboxAlert {
  String alertId;
  long revision = 0;
  String deliveryId;
  String priority;     // INFO | WARNING | EMERGENCY | CRITICAL
  String category;
  String title;
  String instruction;
  String expiresAt;    // ISO-8601 or empty
  String pushMsgId;    // messageId of the push we are acknowledging (correlationId)
  bool cancelled = false;
  bool ackRecvSent = false;
  bool userAcked = false;    // a human pressed the button (durable)
  bool userAckSent = false;  // server confirmed it with COMMAND_RESULT ok
};

enum class StoreResult { Stored, Duplicate, Failed, NoRoom };

class Inbox {
 public:
  static const int CAPACITY = 16;
  void begin();
  StoreResult store(const InboxAlert& a);
  bool markAckRecvSent(const String& alertId, long revision);
  bool applyCancel(const String& alertId, long revision);  // true if it hid an active alert
  bool markUserAcked(const String& alertId);
  bool markUserAckSent(const String& alertId);
  int clearAll();  // removes all stored alerts & seen history from LittleFS/NVS for clean demo reset
  void knownRevisions(JsonObject out) const;
  InboxAlert* find(const String& alertId);
  // The alert the device should show: unacknowledged first, then by priority, newest last.
  InboxAlert* current();
  bool hasActive();
  int count() const { return n_; }
  InboxAlert& at(int i) { return items_[i]; }
  bool isActive(const InboxAlert& a) const;

 private:
  void load();
  bool persist();
  // Alerts pushed out of a full inbox (or cancelled before we held them). Without this memory every
  // SYNC would hand them back as new and ring again.
  static const int SEEN = 64;  // shortcut: oldest forgotten first; raise if a floor can have more live alerts
  String seen_[SEEN];          // "alertId revision"
  int seenNext_ = 0;
  void remember(const String& alertId, long revision);
  bool wasSeen(const String& alertId, long revision) const;
  int slotFor(const String& alertId);
  InboxAlert items_[CAPACITY];
  int n_ = 0;
};

int priorityRank(const String& p);       // CRITICAL 4 .. INFO 1
bool isAllClear(const InboxAlert& a);    // true when category == "ALL_CLEAR"
extern Inbox inbox;
