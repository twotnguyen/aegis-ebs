#include "inbox.h"
#include <LittleFS.h>
#include <Preferences.h>
#include <time.h>
#include "clock_utc.h"

Inbox inbox;
// A file, not an NVS string: those stop at ~4000 bytes, which about ten alerts exceed.
static const char* PATH = "/inbox.json";
static const char* TMP = "/inbox.tmp";
static const char* SEEN_PATH = "/seen.txt";

int priorityRank(const String& p) {
  if (p == "CRITICAL") return 4;
  if (p == "EMERGENCY") return 3;
  if (p == "WARNING") return 2;
  return 1;
}

bool isAllClear(const InboxAlert& a) {
  return a.category.equalsIgnoreCase("ALL_CLEAR");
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
    if (clockSynced() && exp > 0 && now >= exp) return false;  // only trust accurate synced clock
  }
  return true;
}

void Inbox::begin() {
  if (!LittleFS.begin(true)) Serial.println("[inbox] LittleFS mount failed, alerts will not be acknowledged");
  load();
  File f = LittleFS.open(SEEN_PATH, "r");
  while (f && f.available() && seenNext_ < SEEN) seen_[seenNext_++] = f.readStringUntil('\n');
  if (f) f.close();
  seenNext_ %= SEEN;
}

void Inbox::remember(const String& alertId, long revision) {
  seen_[seenNext_] = alertId + " " + revision;
  seenNext_ = (seenNext_ + 1) % SEEN;
  File f = LittleFS.open(SEEN_PATH, "w");
  if (!f) return;  // worst case that alert rings once more after a reboot
  for (int k = 0; k < SEEN; k++) {
    const String& line = seen_[(seenNext_ + k) % SEEN];  // oldest first
    if (line.length()) f.print(line + "\n");
  }
  f.close();
}

bool Inbox::wasSeen(const String& alertId, long revision) const {
  String prefix = alertId + " ";
  for (int k = 0; k < SEEN; k++)
    if (seen_[k].startsWith(prefix) && seen_[k].substring(prefix.length()).toInt() >= revision) return true;
  return false;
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
    if (wasSeen(a.alertId, a.revision)) return StoreResult::Duplicate;
    if (n_ == CAPACITY) {  // evict the oldest inactive entry, else the oldest of the least urgent
      int victim = -1;
      for (int j = 0; j < n_ && victim < 0; j++)
        if (!isActive(items_[j])) victim = j;
      if (victim < 0) {
        victim = 0;
        for (int j = 1; j < n_; j++)
          if (priorityRank(items_[j].priority) < priorityRank(items_[victim].priority)) victim = j;
        // never drop a more urgent alert for a lesser one; not ACKed, so the operator sees it missing
        if (priorityRank(items_[victim].priority) > priorityRank(a.priority)) return StoreResult::NoRoom;
        remember(items_[victim].alertId, items_[victim].revision);
      }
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
  if (!a) {  // cancel for an alert we do not hold: remember it so a late push is not shown
    remember(alertId, revision);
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

int Inbox::clearAll() {
  int removed = n_;
  n_ = 0;
  for (int k = 0; k < CAPACITY; k++) items_[k] = InboxAlert();
  for (int k = 0; k < SEEN; k++) seen_[k] = "";
  seenNext_ = 0;
  LittleFS.remove(PATH);
  LittleFS.remove(TMP);
  LittleFS.remove(SEEN_PATH);
  Preferences prefs;
  if (prefs.begin("aegis-inbox", false)) {
    prefs.clear();
  }
  prefs.end();
  Serial.printf("[inbox] cleared %d stored alert(s) and seen history\n", removed);
  return removed;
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
