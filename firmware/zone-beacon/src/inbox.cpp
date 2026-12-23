#include "inbox.h"
#include <LittleFS.h>
#include <Preferences.h>
#include <time.h>

Inbox inbox;
// A file, not an NVS string: those stop at ~4000 bytes, which about ten alerts exceed.
static const char* PATH = "/inbox.json";
static const char* TMP = "/inbox.tmp";

int priorityRank(const String& p) {
  if (p == "CRITICAL") return 4;
  if (p == "EMERGENCY") return 3;
  if (p == "WARNING") return 2;
  return 1;
}

// "2026-12-18T14:05:00Z" / "...00.123Z" -> epoch seconds (UTC); 0 when unparsable.
static time_t parseIso(const String& s) {
  int Y, M, D, h, m, sec;
  if (sscanf(s.c_str(), "%4d-%2d-%2dT%2d:%2d:%2d", &Y, &M, &D, &h, &m, &sec) != 6) return 0;
  // days from civil (Howard Hinnant), avoids timegm/TZ dependence
  Y -= M <= 2;
  long era = (Y >= 0 ? Y : Y - 399) / 400;
  long yoe = Y - era * 400;
  long doy = (153 * (M + (M > 2 ? -3 : 9)) + 2) / 5 + D - 1;
  long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
  long days = era * 146097 + doe - 719468;
  return (time_t)days * 86400 + h * 3600 + m * 60 + sec;
}

bool Inbox::isActive(const InboxAlert& a) const {
  if (a.cancelled) return false;
  if (a.expiresAt.length()) {
    time_t now = time(nullptr), exp = parseIso(a.expiresAt);
    if (now > 1700000000 && exp > 0 && now >= exp) return false;  // only trust a synced clock
  }
  return true;
}

void Inbox::begin() {
  if (!LittleFS.begin(true)) Serial.println("[inbox] LittleFS mount failed, alerts will not be acknowledged");
  load();
}

void Inbox::load() {
  String raw = "[]";
  File f = LittleFS.open(PATH, "r");
  if (f) {
    raw = f.readString();
    f.close();
  } else {  // inbox written by earlier firmware
    Preferences prefs;
    if (prefs.begin("aegis-inbox", true)) raw = prefs.getString("items", "[]");
    prefs.end();
  }
  JsonDocument doc;
  n_ = 0;
  if (deserializeJson(doc, raw)) {
    Serial.println("[inbox] stored inbox unreadable, starting empty");
    return;
  }
  for (JsonObject o : doc.as<JsonArray>()) {
    if (n_ >= CAPACITY) break;
    InboxAlert& a = items_[n_++];
    a.alertId = (const char*)(o["id"] | "");
    a.revision = o["rev"] | 0;
    a.deliveryId = (const char*)(o["dlv"] | "");
    a.priority = (const char*)(o["pri"] | "INFO");
    a.category = (const char*)(o["cat"] | "");
    a.title = (const char*)(o["t"] | "");
    a.instruction = (const char*)(o["i"] | "");
    a.expiresAt = (const char*)(o["exp"] | "");
    a.pushMsgId = (const char*)(o["msg"] | "");
    a.cancelled = o["x"] | false;
    a.ackRecvSent = o["ar"] | false;
    a.userAcked = o["ua"] | false;
    a.userAckSent = o["us"] | false;
  }
  Serial.printf("[inbox] loaded %d alert(s) from flash\n", n_);
}

bool Inbox::persist() {
  JsonDocument doc;
  JsonArray arr = doc.to<JsonArray>();
  for (int k = 0; k < n_; k++) {
    const InboxAlert& a = items_[k];
    JsonObject o = arr.add<JsonObject>();
    o["id"] = a.alertId; o["rev"] = a.revision; o["dlv"] = a.deliveryId; o["pri"] = a.priority;
    o["cat"] = a.category; o["t"] = a.title; o["i"] = a.instruction; o["exp"] = a.expiresAt;
    o["msg"] = a.pushMsgId; o["x"] = a.cancelled; o["ar"] = a.ackRecvSent; o["ua"] = a.userAcked;
    o["us"] = a.userAckSent;
  }
  // Write aside, then rename: either the whole new inbox is committed or the old one stays.
  File f = LittleFS.open(TMP, "w");
  if (!f) return false;
  bool written = serializeJson(doc, f) == measureJson(doc);
  f.close();
  return written && LittleFS.rename(TMP, PATH);
}

int Inbox::slotFor(const String& alertId) {
  for (int k = 0; k < n_; k++)
    if (items_[k].alertId == alertId) return k;
  return -1;
}

InboxAlert* Inbox::find(const String& alertId) {
  int k = slotFor(alertId);
  return k < 0 ? nullptr : &items_[k];
}

StoreResult Inbox::store(const InboxAlert& a) {
  int k = slotFor(a.alertId);
  if (k >= 0) {
    // same or older revision, or a cancel tombstone at >= this revision: never redisplay
    if (a.revision <= items_[k].revision) return StoreResult::Duplicate;
    InboxAlert& cur = items_[k];
    cur = a;  // a new revision is a new message for the human: needs a fresh ACK_USER
  } else {
    if (n_ == CAPACITY) {  // evict the oldest inactive entry, else the oldest overall
      int victim = 0;
      for (int j = 0; j < n_; j++)
        if (!isActive(items_[j])) { victim = j; break; }
      for (int j = victim; j < n_ - 1; j++) items_[j] = items_[j + 1];
      n_--;
    }
    items_[n_++] = a;
  }
  if (persist()) return StoreResult::Stored;
  load();  // forget what was not committed, or the retry would look like a duplicate and be ACKed
  return StoreResult::Failed;
}

bool Inbox::markAckRecvSent(const String& alertId, long revision) {
  InboxAlert* a = find(alertId);
  if (!a || a->revision != revision) return false;
  a->ackRecvSent = true;
  return persist();
}

bool Inbox::applyCancel(const String& alertId, long revision) {
  InboxAlert* a = find(alertId);
  if (!a) {  // cancel for an alert we never saw: keep a tombstone so a late push is not shown
    InboxAlert t;
    t.alertId = alertId; t.revision = revision; t.cancelled = true; t.ackRecvSent = true;
    t.userAcked = t.userAckSent = true;
    store(t);
    return false;
  }
  bool wasActive = isActive(*a);
  a->cancelled = true;
  if (revision > a->revision) a->revision = revision;
  persist();
  return wasActive;
}

bool Inbox::markUserAcked(const String& alertId) {
  InboxAlert* a = find(alertId);
  if (!a) return false;
  a->userAcked = true;
  return persist();
}

bool Inbox::markUserAckSent(const String& alertId) {
  InboxAlert* a = find(alertId);
  if (!a) return false;
  a->userAckSent = true;
  return persist();
}

void Inbox::knownRevisions(JsonObject out) const {
  for (int k = 0; k < n_; k++) out[items_[k].alertId] = items_[k].revision;
}

bool Inbox::hasActive() {
  for (int k = 0; k < n_; k++)
    if (isActive(items_[k])) return true;
  return false;
}

InboxAlert* Inbox::current() {
  InboxAlert* best = nullptr;
  for (int k = 0; k < n_; k++) {
    InboxAlert& a = items_[k];
    if (!isActive(a)) continue;
    if (!best) { best = &a; continue; }
    if (a.userAcked != best->userAcked) { if (!a.userAcked) best = &a; continue; }
    if (priorityRank(a.priority) >= priorityRank(best->priority)) best = &a;
  }
  return best;
}
