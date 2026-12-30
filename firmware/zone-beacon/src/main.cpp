// AEGIS Zone Beacon - Real IoT Fire/Gas Detector & Emergency Broadcast Device
// - NVS Wi-Fi Captive Portal ("AEGIS-SETUP-xxxx" @ 192.168.4.1) + UDP Discovery / Static/Domain TLS
// - 3-Stage Fire (KY-026) & Gas (MQ-2) Detection: 5s sustain verify -> 10s Admin confirm/dismiss -> CRITICAL continuous siren + red flashing LED
// - Durable LittleFS alert inbox + Two-tier ACK + Manual SOS + Integrated 9-Component Self-Test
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
#include "hw_selftest.h"
#include "inbox.h"
#include "net_config.h"
#include "pins.h"
#include "sensors.h"
#include "status_led.h"

static const uint32_t WIFI_TIMEOUT_MS = 20000;
static const uint32_t WIFI_RETRY_MS = 8000;
static const int WIFI_FAILS_BEFORE_PORTAL = 3;
static const uint32_t DISC_WAIT_MS = 1500;
static const uint32_t NTP_WAIT_MS = 4500;
static const uint32_t BACKOFF_MAX_MS = 15000;
static const int DISC_FAILS_BEFORE_FALLBACK = 3;
static const int TLS_FAILS_BEFORE_REDISCOVER = 2;

static NetState state = NetState::Booting;
static uint32_t stateSince = 0;
static uint32_t nextAttemptAt = 0;
static uint32_t backoffMs = 1000;
static int wifiConsecFails = 0;
static int discFails = 0;
static int tlsFails = 0;
static ServerInfo server;
static EbspClient ebsp;
static Button btnAck(PIN_BTN_ACK), btnSos(PIN_BTN_SOS);
static bool sosFired = false;
static bool manualEvacOffline = false;
static bool manualEvacOfflineSilenced = false;
static uint32_t preAlarmAlertSeq = 0;
static uint32_t lastCancelSeq = 0;
static bool comboActive = false;
static bool comboTriggered = false;
static uint32_t comboStartAt = 0;
static bool bootStable = true, bootLastRaw = true, bootLongFired = false;
static uint32_t bootChangedAt = 0, bootPressedAt = 0;

static bool hasActiveUnackedAlert() {
  for (int i = 0; i < inbox.count(); i++) {
    const InboxAlert& a = inbox.at(i);
    if (inbox.isActive(a) && !a.userAcked) return true;
  }
  return false;
}

static bool hasActiveEmergencyOrPreAlarm() {
  if (sensors.preAlarmActive() || sensors.isWaitingAdmin()) return true;
  for (int i = 0; i < inbox.count(); i++) {
    const InboxAlert& a = inbox.at(i);
    if (inbox.isActive(a) && !a.userAcked && !isAllClear(a) && priorityRank(a.priority) >= 3) {
      return true;
    }
  }
  return false;
}

static void resetButtonStates() {
  btnAck.syncState();
  btnSos.syncState();
  sosFired = btnSos.pressed();
  comboActive = btnAck.pressed() && btnSos.pressed();
  comboTriggered = comboActive;
  bool raw = digitalRead(PIN_BOOT_BTN);
  bootStable = bootLastRaw = raw;
  bootLongFired = !raw;
  bootChangedAt = bootPressedAt = millis();
}

static void enter(NetState s) {
  if (s == state) return;
  Serial.printf("[net] %s -> %s\n", netStateName(state), netStateName(s));
  state = s;
  stateSince = millis();
  ledSet(s);
}

static void enterPortal() {
  buzzerStop();
  ebsp.close();
  hintStop();
  netConfig.startPortal();
  displayInvalidate();
}

static void startWifi() {
  buzzerStop();
  ebsp.close();
  hintStop();
  if (!netConfig.hasWifiCreds()) {
    enterPortal();
    return;
  }
  Serial.printf("[wifi] connecting to \"%s\"...\n", netConfig.wifiSsid().c_str());
  WiFi.disconnect(true);
  WiFi.mode(WIFI_STA);
  WiFi.setSleep(false);
  WiFi.setAutoReconnect(true);
  WiFi.begin(netConfig.wifiSsid().c_str(), netConfig.wifiPass().c_str());
  enter(NetState::WifiConnecting);
}

static uint32_t jitter(uint32_t ms) { return ms * 3 / 4 + esp_random() % (ms / 2 + 1); }
static void scheduleRetry(const char* what) {
  uint32_t wait = jitter(backoffMs);
  Serial.printf("[%s] retry in %lu ms\n", what, (unsigned long)wait);
  nextAttemptAt = millis() + wait;
  backoffMs = min(backoffMs * 2, BACKOFF_MAX_MS);
}
static bool due() { return (int32_t)(millis() - nextAttemptAt) >= 0; }

static void startDiscovery(bool resetCounters = true) {
  backoffMs = 1000;
  if (resetCounters) {
    discFails = 0;
    discoveryClearDenyList();
  }
  tlsFails = 0;
  nextAttemptAt = millis();
  enter(NetState::Discovering);
}

// BOOT button (GPIO 0, active low):
//   - Short press: ACK_USER (or cancel Portal if in AP setup mode).
//   - Hold >= 6 s while idle: open Wi-Fi Captive Portal ("AEGIS-SETUP-xxxx").
static const uint32_t DEBOUNCE_MS = 30;
static const uint32_t LONG_PRESS_SOS_MS = 3000;
static const uint32_t LONG_PRESS_PORTAL_MS = 6000;
static const uint32_t SELFTEST_COMBO_MS = 2000;

static void onShortPress(InboxAlert* cur) {
  if (netConfig.portalActive()) {
    if (netConfig.hasWifiCreds()) {
      netConfig.stopPortal();
      startWifi();
    }
    return;
  }
  // Q5 decision: during the 10s Admin confirmation window while online, local ACK is locked
  // so only the Admin control room decides Fire Now / Dismiss False Alarm.
  if (!cur && sensors.isWaitingAdmin()) {
    Serial.println("[btn] ACK locked during 10s Admin confirmation window");
    return;
  }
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
  if (manualEvacOffline && !cur) {
    if (!manualEvacOfflineSilenced) {
      ledFlashConfirm();
      buzzerBeep(80);
      manualEvacOfflineSilenced = true;
    }
    return;
  }
  if (!cur || cur->userAcked) {
    Serial.println("[btn] short press: nothing to acknowledge");
    return;
  }
  ledFlashConfirm();
  // Chỉ nháy đèn xanh khi là tin ALL_CLEAR; cảnh báo khẩn giữ đèn đỏ cho tới khi Admin báo xanh.
  if (isAllClear(*cur)) hwLedsConfirm();
  buzzerBeep(80);
  ebsp.userAcknowledge(*cur);
}

static void onSosHold() {
  ledFlashConfirm();
  buzzerBeep(120, 120, 5);
  ebsp.requestSos("MANUAL_EVAC", "button held 3s");
  if (!ebsp.online()) {
    manualEvacOffline = true;
    manualEvacOfflineSilenced = false;
    Serial.println("[sos] offline hold-3s -> local CRITICAL evacuation alarm engaged");
  }
}

static void handleBootButton(InboxAlert* cur) {
  bool raw = digitalRead(PIN_BOOT_BTN);
  uint32_t now = millis();
  if (raw != bootLastRaw) { bootLastRaw = raw; bootChangedAt = now; }
  if (now - bootChangedAt < DEBOUNCE_MS) return;
  if (raw != bootStable) {
    bootStable = raw;
    if (!bootStable) { bootPressedAt = now; bootLongFired = false; }
    else if (!bootLongFired) onShortPress(cur);
  } else if (!bootStable && !bootLongFired && now - bootPressedAt >= LONG_PRESS_PORTAL_MS) {
    bootLongFired = true;
    if (!netConfig.portalActive() && !hasActiveEmergencyOrPreAlarm()) {
      ledFlashConfirm();
      buzzerBeep(90, 90, 2);
      enterPortal();
    }
  }
}

static void handlePanel(InboxAlert* cur) {
  bool ackChanged = btnAck.update();
  bool sosChanged = btnSos.update();
  bool idle = !netConfig.portalActive() && sensors.stage() == SensorStage::Idle && !hasActiveUnackedAlert();

  if (btnAck.pressed() && btnSos.pressed()) {
    if (!comboActive) {
      comboActive = true;
      comboTriggered = false;
      comboStartAt = millis();
      sosFired = true;
    }
    if (idle && !comboTriggered && (millis() - comboStartAt >= SELFTEST_COMBO_MS)) {
      comboTriggered = true;
      hwSelfTest.enterMenu(ebsp.alertSeq());
    }
    return;
  }

  if (comboActive) {
    if (!btnAck.pressed() && !btnSos.pressed()) {
      comboActive = false;
      comboTriggered = false;
    }
    return;
  }

  if (ackChanged && btnAck.pressed()) onShortPress(cur);

  DisplayTouch dt = displayPollTouch();
  if (dt == DisplayTouch::Ack) {
    onShortPress(cur);
  } else if (dt == DisplayTouch::TestPill && idle) {
    hwSelfTest.enterMenu(ebsp.alertSeq());
    return;
  }

  if (sosChanged && btnSos.pressed()) sosFired = false;
  if (!netConfig.portalActive() && btnSos.pressed() && !sosFired && btnSos.heldMs() >= LONG_PRESS_SOS_MS) {
    sosFired = true;
    onSosHold();
  }
}

static void updateOutputs(InboxAlert* cur) {
  static uint32_t seenSosConfirm = 0;
  bool portal = netConfig.portalActive();
  if (manualEvacOffline && cur != nullptr) {
    manualEvacOffline = false;
    manualEvacOfflineSilenced = false;
  }
  bool sensorLocalCrit = sensors.preAlarmActive();
  bool localCrit = sensorLocalCrit || manualEvacOffline;
  bool localSilenced = sensorLocalCrit ? sensors.preAlarmSilenced() : manualEvacOfflineSilenced;

  int rank = localCrit ? 4 : (cur ? priorityRank(cur->priority) : 0);
  bool acked = localCrit ? localSilenced : (cur ? cur->userAcked : false);
  bool allClear = localCrit ? false : (cur && isAllClear(*cur));
  bool activeUrgentAlert = cur && !cur->userAcked && !isAllClear(*cur) && priorityRank(cur->priority) >= 3;

  int sensorVis = 0;
  if (portal) {
    sensorVis = 4;
  } else if (!activeUrgentAlert && !localCrit) {
    if (sensors.isVerifying()) sensorVis = 1;
    else if (sensors.isWaitingAdmin()) sensorVis = 2;
    else if (sensors.isDismissed()) sensorVis = 3;
  }

  uint32_t sosAt = ebsp.sosConfirmedAt();
  int sosMode = ebsp.sosPending() ? 1 : (sosAt && millis() - sosAt < 3000) ? 2 : 0;
  if (sosAt && sosAt != seenSosConfirm) {
    seenSosConfirm = sosAt;
    // Play long SOS confirm beep only for manual SOS (sensor flow already plays 1 short notify beep)
    if (!localCrit && !sensors.isWaitingAdmin()) buzzerBeep(400);
  }

  int holdState = (comboActive || !btnSos.pressed()) ? 0 : sosFired ? 2 : 1;
  int ledSosMode = (localCrit || sensors.isWaitingAdmin() || sensors.isVerifying() || portal) ? 0 : sosMode;

  String buzzerKey = localCrit
      ? (sensorLocalCrit
          ? ("LOCALCRIT:" + sensors.preAlarmKind() + ":" + String(sensors.preAlarmId()))
          : String("MANUAL_EVAC_OFFLINE"))
      : (cur ? cur->alertId + ":" + cur->revision + ":" + cur->category : String());

  ledAlert(rank, acked, allClear);
  ledSensorStage(sensorVis);
  ledSos(ledSosMode);
  hwLedsUpdate(state, rank, acked, ledSosMode, holdState, allClear, sensorVis == 4 ? 0 : sensorVis);
  buzzerAlert(rank, acked, buzzerKey, allClear);
  buzzerTick();

  DisplayState ds;
  ds.net = state;
  ds.deviceCode = netConfig.deviceCode();
  ds.host = server.host;
  ds.ip = WiFi.status() == WL_CONNECTED ? WiFi.localIP().toString() : String();
  ds.zoneCode = ebsp.zoneCode();
  ds.zoneLabel = ebsp.zoneLabel();
  ds.floorNumber = ebsp.floorNumber();
  ds.alert = cur;
  ds.alertUrgentUnacked = activeUrgentAlert;
  for (int i = 0; i < inbox.count(); i++) {
    InboxAlert& a = inbox.at(i);
    if (&a != cur && inbox.isActive(a) && !a.userAcked) ds.otherUnacked++;
  }
  ds.sosMode = (sensors.isWaitingAdmin() || sensors.isVerifying()) ? 0 : sosMode;
  ds.sosHoldMs = (!comboActive && btnSos.pressed()) ? max<uint32_t>(btnSos.heldMs(), 1) : 0;
  ds.bootHoldMs = (!bootStable && !bootLongFired) ? (millis() - bootPressedAt) : 0;
  ds.portalActive = portal;
  ds.portalSsid = netConfig.apSsid();
  ds.portalPass = netConfig.apPass();
  ds.portalIp = netConfig.apIp();
  ds.sensorStage = sensors.stage();
  ds.preAlarm = localCrit;
  ds.preAlarmSilenced = localSilenced;
  ds.preAlarmKind = sensorLocalCrit ? sensors.activeKind()
      : (manualEvacOffline ? String("MANUAL_EVAC") : sensors.activeKind());
  ds.preAlarmDetail = sensorLocalCrit ? sensors.activeDetail()
      : (manualEvacOffline ? String("Nut SOS giu 3s (offline) - So tan khan cap toan toa nha!") : sensors.activeDetail());
  ds.verifyElapsedMs = sensors.verifyElapsedMs();
  ds.verifyTargetMs = sensors.verifyTargetMs();
  ds.adminRemSec = sensors.adminRemainingSec();
  ds.dismissNote = sensors.dismissNote();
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
  netConfig.begin();
  sensors.begin();
  displayBegin();
  buzzerBeep(100);
  inbox.begin();
  hwSelfTest.begin();
  Serial.println("\n=== AEGIS Zone Beacon v2.3.2 (SOS 3s Evac + 5s Verify -> 10s Admin -> CRITICAL + MQ-2 Fix) ===");
  Serial.printf("device %s (Serial CLI: type 'help')\n", netConfig.deviceCode().c_str());
  startWifi();
}

void loop() {
  clockUtcTick();
  if (!hwSelfTest.active()) ledTick();

  // Wi-Fi Captive Portal mode (AP "AEGIS-SETUP-xxxx" @ 192.168.4.1)
  if (netConfig.portalActive()) {
    PortalTick pt = netConfig.pollPortal();
    if (pt == PortalTick::SavedReboot) {
      Serial.println("[portal] Saved new NVS config -> rebooting...");
      Serial.flush();
      ESP.restart();
    } else if (pt == PortalTick::Cancelled || pt == PortalTick::RetryOldWifi) {
      netConfig.stopPortal();
      wifiConsecFails = 0;
      startWifi();
    }
    hwSelfTest.pollSerial(ebsp, false);
    InboxAlert* cur = inbox.current();
    handleBootButton(cur);
    updateOutputs(cur);
    delay(5);
    return;
  }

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
        wifiConsecFails = 0;
        Serial.printf("[wifi] connected: ip %s, rssi %d dBm\n", WiFi.localIP().toString().c_str(),
                      (int)WiFi.RSSI());
        clockBegin();
        hintBegin();
        startDiscovery();
      } else if (millis() - stateSince > WIFI_TIMEOUT_MS) {
        wifiConsecFails++;
        Serial.printf("[wifi] failed #%d (status %d)\n", wifiConsecFails, (int)WiFi.status());
        // Never auto-open the Captive Portal on transient Wi-Fi loss once credentials exist;
        // require a physical 6 s BOOT hold so an RF deauth attacker cannot force portal mode.
        if (wifiConsecFails >= WIFI_FAILS_BEFORE_PORTAL && !netConfig.hasWifiCreds() &&
            !hasActiveEmergencyOrPreAlarm()) {
          Serial.println("[wifi] no saved credentials -> opening Captive Portal");
          enterPortal();
          return;
        }
        if (wifiConsecFails >= WIFI_FAILS_BEFORE_PORTAL) {
          Serial.println("[wifi] still retrying saved Wi-Fi (hold BOOT 6s to open Wi-Fi setup)");
        }
        enter(NetState::WifiFailed);
      }
      break;

    case NetState::WifiFailed:
      if (millis() - stateSince > WIFI_RETRY_MS) startWifi();
      break;

    case NetState::Discovering:
      if (!due() || hwSelfTest.isTimedActionRunning()) break;
      buzzerStop();
      if (discoverOnce(server, DISC_WAIT_MS)) {
        Serial.printf("[disc] server %s at %s:%u\n", server.serverId.c_str(), server.host.c_str(),
                      server.tlsPort);
        backoffMs = 1000;
        nextAttemptAt = millis();
        enter(NetState::TlsConnecting);
      } else if (++discFails >= DISC_FAILS_BEFORE_FALLBACK && discoverFallback(server)) {
        Serial.printf("[disc] UDP discovery failed %d times -> static/domain fallback %s:%u\n",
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
      if (!due() || hwSelfTest.isTimedActionRunning()) break;
      if (!clockReadyForTls()) {
        if (clockWaitElapsedMs() < NTP_WAIT_MS) break;
        clockSeedFromBuild();
      }
      buzzerStop();
      switch (ebsp.connect(server.host, server.tlsPort, server.serverId, server.nonce)) {
        case LinkResult::Ok:
          backoffMs = 1000;
          discFails = 0;
          tlsFails = 0;
          discoveryClearDenyList();
          enter(NetState::Online);
          break;
        case LinkResult::AuthRejected:
          Serial.println("[net] device credentials rejected - will retry in 30 s");
          enter(NetState::AuthFailed);
          break;
        case LinkResult::BadCert:
          Serial.println("[net] server certificate/identity NOT trusted - refusing to connect");
          if (server.serverId != "static-fallback") {
            discoveryDenyEndpoint(server.host, server.tlsPort, 60000);
            if (++discFails >= DISC_FAILS_BEFORE_FALLBACK && discoverFallback(server)) {
              Serial.printf("[disc] repeated untrusted replies -> static/domain fallback %s:%u\n",
                            server.host.c_str(), server.tlsPort);
              discFails = 0;
              tlsFails = 0;
              nextAttemptAt = millis();
              break;
            }
            startDiscovery(false);
          } else {
            enter(NetState::AuthFailed);
          }
          break;
        case LinkResult::RateLimited:
          nextAttemptAt = millis() + ebsp.retryAfterMs();
          break;
        case LinkResult::NetError:
          if (++tlsFails >= TLS_FAILS_BEFORE_REDISCOVER) {
            if (server.serverId != "static-fallback") {
              discoveryDenyEndpoint(server.host, server.tlsPort, 30000);
              if (++discFails >= DISC_FAILS_BEFORE_FALLBACK && discoverFallback(server)) {
                Serial.printf("[disc] repeated TLS failures -> static/domain fallback %s:%u\n",
                              server.host.c_str(), server.tlsPort);
                discFails = 0;
                tlsFails = 0;
                nextAttemptAt = millis();
                break;
              }
            }
            startDiscovery(false);
          } else {
            scheduleRetry("tls");
          }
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
      break;
  }

  hintPoll(ebsp);

  // Sync server countdown seconds & inbound REPORT_UPDATE (Admin Dismiss False Alarm!)
  uint32_t armedSec = 0;
  if (ebsp.takeServerCountdownArmed(armedSec)) {
    sensors.onServerCountdownArmed(armedSec);
  }
  ReportUpdateEvent ru;
  if (ebsp.takeReportUpdate(ru)) {
    if (ru.status.equalsIgnoreCase("RESOLVED")) {
      ebsp.clearPendingSos();
      sensors.onAdminDismissed(ru.operatorNote);
      ledFlashConfirm();
      hwLedsConfirm();
      buzzerBeep(80);
    }
  }

  // Alert-Preempt invariant for Self-Test
  if (hwSelfTest.active()) {
    bool newAlertArrived = (ebsp.alertSeq() != hwSelfTest.enterAlertSeq()) && hasActiveUnackedAlert();
    if (newAlertArrived || hasActiveEmergencyOrPreAlarm()) {
      hwSelfTest.abortForAlert(ebsp);
    }
  }

  HwTestRequest hwReq;
  if (ebsp.takeHwTestRequest(hwReq)) {
    hwSelfTest.handleRemoteRequest(hwReq, ebsp, hasActiveEmergencyOrPreAlarm());
  }

  hwSelfTest.pollSerial(ebsp, hasActiveEmergencyOrPreAlarm());
  if (hwSelfTest.consumeWifiSetupRequested()) {
    enterPortal();
    return;
  }

  if (hwSelfTest.active()) {
    hwSelfTest.tick(ebsp);
    if (hwSelfTest.active()) {
      delay(5);
      return;
    }
  }

  if (hwSelfTest.consumeJustExited()) {
    resetButtonStates();
    ledTick();
  }

  // If the server pushed an official alert (Admin Fire Now / 10s Auto CRITICAL / All-Clear)
  // OR cancelled an alert, clear the sensor WaitingAdmin/LocalCritical stage immediately!
  if ((sensors.isWaitingAdmin() || sensors.preAlarmActive()) && ebsp.alertSeq() != preAlarmAlertSeq) {
    sensors.clearPreAlarm();
  }
  if (ebsp.cancelSeq() != lastCancelSeq) {
    lastCancelSeq = ebsp.cancelSeq();
    if (sensors.preAlarmActive() || sensors.isWaitingAdmin()) {
      sensors.clearPreAlarm();
    }
    buzzerStop();
  }

  // KY-026 (flame) and MQ-2 (gas/smoke) 5s sustain -> 10s Admin window -> CRITICAL continuous
  SensorTrigger trig = sensors.poll();
  if (trig.fired) {
    preAlarmAlertSeq = ebsp.alertSeq();
    buzzerBeep(150);  // Q5: 1 short notify beep when sending to Admin (no continuous siren yet)
    ebsp.requestSos(trig.kind, trig.note.c_str());
  }

  InboxAlert* cur = inbox.current();
  handleBootButton(cur);
  handlePanel(cur);
  if (!hwSelfTest.active()) {
    updateOutputs(cur);
  }
  delay(5);
}
