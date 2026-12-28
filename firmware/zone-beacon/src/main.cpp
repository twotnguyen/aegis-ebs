// AEGIS Zone Beacon - Wi-Fi -> UDP discovery -> pinned TLS -> EBSP/2.0 device login
// -> heartbeats -> alerts with two-tier ACK + SOS, plus signed multicast wake-up hints.
// Output: onboard RGB LED (network/alert), 3 discrete LEDs, buzzer, TFT screen.
// Input: ACK button (GPIO 7) or touch, SOS button (GPIO 18, hold 3 s), BOOT button as backup.
#include <Arduino.h>
#include <WiFi.h>
#include "button.h"
#include "buzzer.h"
#include "clock_utc.h"
#include "config.h"
#include "discovery.h"
#include "display.h"
#include "ebsp_client.h"
#include "hint_listener.h"
#include "hw_leds.h"
#include "inbox.h"
#include "pins.h"
#include "secrets.h"
#include "sensors.h"
#include "status_led.h"

static const uint32_t WIFI_TIMEOUT_MS = 20000;
static const uint32_t WIFI_RETRY_MS = 10000;
static const uint32_t DISC_WAIT_MS = 1500;
static const uint32_t NTP_WAIT_MS = 4500;  // quick NTP window before build-time UTC fallback for offline LAN
static const uint32_t BACKOFF_MAX_MS = 15000;
static const int DISC_FAILS_BEFORE_FALLBACK = 3;
static const int TLS_FAILS_BEFORE_REDISCOVER = 2;

static NetState state = NetState::Booting;
static uint32_t stateSince = 0;
static uint32_t nextAttemptAt = 0;
static uint32_t backoffMs = 1000;
static int discFails = 0;
static int tlsFails = 0;
static ServerInfo server;
static EbspClient ebsp;
static Button btnAck(PIN_BTN_ACK), btnSos(PIN_BTN_SOS);
static bool sosFired = false;        // SOS button held >= 3 s in the current press
static uint32_t preAlarmAlertSeq = 0;  // ebsp.alertSeq() snapshot when Local Pre-Alarm started

static void enter(NetState s) {
  if (s == state) return;
  Serial.printf("[net] %s -> %s\n", netStateName(state), netStateName(s));
  state = s;
  stateSince = millis();
  ledSet(s);
}

static void startWifi() {
  buzzerStop();  // never leave buzzer stuck HIGH during Wi-Fi reconnect
  ebsp.close();
  hintStop();
  Serial.printf("[wifi] connecting to \"%s\"...\n", WIFI_SSID);
  WiFi.disconnect(true);
  WiFi.mode(WIFI_STA);
  WiFi.setSleep(false);  // modem sleep drops multicast frames; the beacon is mains/USB powered
  WiFi.setAutoReconnect(true);
  WiFi.begin(WIFI_SSID, WIFI_PASS);
  enter(NetState::WifiConnecting);
}

// Exponential backoff with +-25% jitter so many beacons never retry in lockstep.
static uint32_t jitter(uint32_t ms) { return ms * 3 / 4 + esp_random() % (ms / 2 + 1); }
static void scheduleRetry(const char* what) {
  uint32_t wait = jitter(backoffMs);
  Serial.printf("[%s] retry in %lu ms\n", what, (unsigned long)wait);
  nextAttemptAt = millis() + wait;
  backoffMs = min(backoffMs * 2, BACKOFF_MAX_MS);
}
static bool due() { return (int32_t)(millis() - nextAttemptAt) >= 0; }

static void startDiscovery() {
  backoffMs = 1000;
  discFails = 0;
  tlsFails = 0;
  nextAttemptAt = millis();
  enter(NetState::Discovering);
}

// BOOT button (GPIO0, active low). Short press = ACK_USER on the current alert.
// Long press (>= 3 s) is reserved for SOS. 30 ms debounce.
static const uint32_t DEBOUNCE_MS = 30;
static const uint32_t LONG_PRESS_MS = 3000;
static void onShortPress(InboxAlert* cur) {
  if (sensors.preAlarmActive()) {
    if (!sensors.preAlarmSilenced()) {
      ledFlashConfirm();
      hwLedsConfirm();
      buzzerBeep(80);
      sensors.silencePreAlarm();
      return;
    }
    if (!cur || cur->userAcked) {
      ledFlashConfirm();
      hwLedsConfirm();
      buzzerBeep(60);
      sensors.clearPreAlarm();
      return;
    }
    sensors.clearPreAlarm();
  }
  if (!cur || cur->userAcked) {
    Serial.println("[btn] short press: nothing to acknowledge");
    return;
  }
  ledFlashConfirm();
  hwLedsConfirm();
  buzzerBeep(80);
  ebsp.userAcknowledge(*cur);
}
static void onLongPress() {
  ledFlashConfirm();
  buzzerBeep(120, 120, 5);
  ebsp.requestSos();
}
static void handleButton(InboxAlert* cur) {
  static bool stable = true, lastRaw = true, longFired = false;
  static uint32_t changedAt = 0, pressedAt = 0;
  bool raw = digitalRead(PIN_BOOT_BTN);
  uint32_t now = millis();
  if (raw != lastRaw) { lastRaw = raw; changedAt = now; }
  if (now - changedAt < DEBOUNCE_MS) return;
  if (raw != stable) {
    stable = raw;
    if (!stable) { pressedAt = now; longFired = false; }
    else if (!longFired) onShortPress(cur);
  } else if (!stable && !longFired && now - pressedAt >= LONG_PRESS_MS) {
    longFired = true;
    onLongPress();
  }
}

// Panel buttons: ACK (short press or touch the on-screen button), SOS (hold 3 s).
static void handlePanel(InboxAlert* cur) {
  if (btnAck.update() && btnAck.pressed()) onShortPress(cur);
  if (displayTouchedAck()) onShortPress(cur);
  if (btnSos.update() && btnSos.pressed()) sosFired = false;
  if (btnSos.pressed() && !sosFired && btnSos.heldMs() >= LONG_PRESS_MS) {
    sosFired = true;
    onLongPress();
  }
}

static void updateOutputs(InboxAlert* cur) {
  static uint32_t seenSosConfirm = 0;
  bool preAlarm = sensors.preAlarmActive();
  bool preSilenced = sensors.preAlarmSilenced();
  int rank = preAlarm ? 4 : (cur ? priorityRank(cur->priority) : 0);
  bool acked = preAlarm ? preSilenced : (cur ? cur->userAcked : false);
  bool allClear = preAlarm ? false : (cur && isAllClear(*cur));
  uint32_t sosAt = ebsp.sosConfirmedAt();
  int sosMode = ebsp.sosPending() ? 1 : (sosAt && millis() - sosAt < 3000) ? 2 : 0;
  if (sosAt && sosAt != seenSosConfirm) {  // server confirmed the SOS: one long beep
    seenSosConfirm = sosAt;
    if (!preAlarm) buzzerBeep(400);
  }
  int holdState = !btnSos.pressed() ? 0 : sosFired ? 2 : 1;
  // During an active unsilenced Local Pre-Alarm, keep red LED flashing urgently instead of
  // letting the 3s blue/solid SOS-confirm overlay mask the local warning.
  int ledSosMode = (preAlarm && !preSilenced) ? 0 : sosMode;
  String buzzerKey = preAlarm ? ("PREALARM:" + sensors.preAlarmKind() + ":" + String(sensors.preAlarmId()))
                              : (cur ? cur->alertId + ":" + cur->revision + ":" + cur->category : String());

  ledAlert(rank, acked, allClear);
  ledSos(ledSosMode);
  hwLedsUpdate(state, rank, acked, ledSosMode, holdState, allClear);
  buzzerAlert(rank, acked, buzzerKey, allClear);
  buzzerTick();

  DisplayState ds;
  ds.net = state;
  ds.host = server.host;
  ds.ip = WiFi.status() == WL_CONNECTED ? WiFi.localIP().toString() : String();
  ds.zoneCode = ebsp.zoneCode();
  ds.zoneLabel = ebsp.zoneLabel();
  ds.floorNumber = ebsp.floorNumber();
  ds.alert = cur;
  for (int i = 0; i < inbox.count(); i++) {
    InboxAlert& a = inbox.at(i);
    if (&a != cur && inbox.isActive(a) && !a.userAcked) ds.otherUnacked++;
  }
  ds.sosMode = sosMode;
  ds.sosHoldMs = btnSos.pressed() ? max<uint32_t>(btnSos.heldMs(), 1) : 0;
  ds.preAlarm = preAlarm;
  ds.preAlarmSilenced = preSilenced;
  ds.preAlarmKind = sensors.preAlarmKind();
  ds.preAlarmDetail = sensors.preAlarmDetail();
  ds.sensorStatus = sensors.statusSummary();
  displayUpdate(ds);
}

void setup() {
  Serial.begin(115200);
  delay(300);
  pinMode(PIN_BOOT_BTN, INPUT_PULLUP);
  ledBegin();
  hwLedsBegin();
  buzzerBegin();
  btnAck.begin();
  btnSos.begin();
  sensors.begin();
  displayBegin();
  buzzerBeep(100);
  inbox.begin();
  Serial.println("\n=== AEGIS Zone Beacon - stage 4 (alerts + two-tier ACK + KY-026/MQ-2) ===");
  Serial.printf("device %s\n", AEGIS_DEVICE_CODE);
  startWifi();
}

void loop() {
  ledTick();
  if (state != NetState::WifiConnecting && state != NetState::WifiFailed &&
      state != NetState::Booting && WiFi.status() != WL_CONNECTED) {
    Serial.println("[wifi] lost connection");
    startWifi();
  }

  switch (state) {
    case NetState::Booting:
      break;

    case NetState::WifiConnecting:
      if (WiFi.status() == WL_CONNECTED) {
        Serial.printf("[wifi] connected: ip %s, rssi %d dBm\n", WiFi.localIP().toString().c_str(),
                      (int)WiFi.RSSI());
        clockBegin();
        hintBegin();
        startDiscovery();
      } else if (millis() - stateSince > WIFI_TIMEOUT_MS) {
        Serial.printf("[wifi] failed (status %d)\n", (int)WiFi.status());
        enter(NetState::WifiFailed);
      }
      break;

    case NetState::WifiFailed:
      if (millis() - stateSince > WIFI_RETRY_MS) startWifi();
      break;

    case NetState::Discovering:
      if (!due()) break;
      buzzerStop();  // V-P1-9: ensure PIN_BUZZER is LOW before blocking UDP discovery
      if (discoverOnce(server, DISC_WAIT_MS)) {
        Serial.printf("[disc] server %s at %s:%u\n", server.serverId.c_str(), server.host.c_str(),
                      server.tlsPort);
        discFails = 0;
        backoffMs = 1000;
        nextAttemptAt = millis();
        enter(NetState::TlsConnecting);
      } else if (++discFails >= DISC_FAILS_BEFORE_FALLBACK && discoverFallback(server)) {
        Serial.printf("[disc] UDP discovery failed %d times -> static fallback %s:%u\n",
                      discFails, server.host.c_str(), server.tlsPort);
        discFails = 0;
        backoffMs = 1000;
        nextAttemptAt = millis();
        enter(NetState::TlsConnecting);
      } else {
        scheduleRetry("disc");
      }
      break;

    case NetState::TlsConnecting: {
      if (!due()) break;
      // Wait briefly for Internet NTP; on an offline LAN seed build-time UTC so mbedTLS
      // verifies the pinned server cert without setInsecure(), then SERVER_HELLO syncs exact UTC.
      if (!clockReadyForTls()) {
        if (clockWaitElapsedMs() < NTP_WAIT_MS) break;
        clockSeedFromBuild();
      }
      buzzerStop();  // V-P1-9: ensure PIN_BUZZER is LOW before blocking TLS handshake
      switch (ebsp.connect(server.host, server.tlsPort, server.serverId, server.nonce)) {
        case LinkResult::Ok:
          backoffMs = 1000;
          tlsFails = 0;
          enter(NetState::Online);
          break;
        case LinkResult::AuthRejected:
          Serial.println("[net] device credentials rejected - will retry in 30 s");
          enter(NetState::AuthFailed);
          break;
        case LinkResult::BadCert:
          Serial.println("[net] server certificate/identity NOT trusted - refusing to connect (will re-check in 30 s)");
          enter(NetState::AuthFailed);  // never downgrade to an unverified connection
          break;
        case LinkResult::RateLimited:
          nextAttemptAt = millis() + ebsp.retryAfterMs();
          break;
        case LinkResult::NetError:
          // Server may have moved (new IP / restarted elsewhere): rediscover after a few failures.
          if (++tlsFails >= TLS_FAILS_BEFORE_REDISCOVER) startDiscovery();
          else scheduleRetry("tls");
          break;
      }
      break;
    }

    case NetState::Online:
      if (!ebsp.poll()) {
        backoffMs = 1000;
        scheduleRetry("tls");
        enter(NetState::TlsConnecting);
      }
      break;

    case NetState::AuthFailed:
      if (millis() - stateSince > 30000) startDiscovery();
      break;  // LED blinks red fast; auto-recovers once enabled or the trusted server returns
  }

  hintPoll(ebsp);  // after poll(): a TLS push that already arrived wins over its hint

  // If the server pushed a brand-new alert (e.g. Operator 1-click Escalate or All-Clear)
  // after Local Pre-Alarm started, yield immediately so the official alert owns the display/ACK.
  if (sensors.preAlarmActive() && ebsp.alertSeq() != preAlarmAlertSeq) {
    sensors.clearPreAlarm();
  }

  // Optional KY-026 (flame) and MQ-2 (gas/smoke) sensors -> Local Pre-Alarm + DEVICE_SOS.
  SensorTrigger trig = sensors.poll();
  if (trig.fired) {
    preAlarmAlertSeq = ebsp.alertSeq();
    ebsp.requestSos(trig.kind, trig.note.c_str());
  }

  // The most urgent active alert (or Local Pre-Alarm) drives every output.
  InboxAlert* cur = inbox.current();
  handleButton(cur);
  handlePanel(cur);
  updateOutputs(cur);
  delay(5);
}
