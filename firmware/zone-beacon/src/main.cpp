// AEGIS Zone Beacon - stage 2: Wi-Fi -> UDP discovery -> pinned TLS -> EBSP/2.0 device login
// -> heartbeats. Network state is shown on the onboard RGB LED.
#include <Arduino.h>
#include <WiFi.h>
#include "clock_utc.h"
#include "config.h"
#include "discovery.h"
#include "ebsp_client.h"
#include "inbox.h"
#include "secrets.h"
#include "status_led.h"

static const uint32_t WIFI_TIMEOUT_MS = 20000;
static const uint32_t WIFI_RETRY_MS = 10000;
static const uint32_t DISC_WAIT_MS = 1500;
static const uint32_t BACKOFF_MAX_MS = 15000;
static const int TLS_FAILS_BEFORE_REDISCOVER = 3;

static NetState state = NetState::Booting;
static uint32_t stateSince = 0;
static uint32_t nextAttemptAt = 0;
static uint32_t backoffMs = 1000;
static int tlsFails = 0;
static ServerInfo server;
static EbspClient ebsp;

static void enter(NetState s) {
  if (s == state) return;
  Serial.printf("[net] %s -> %s\n", netStateName(state), netStateName(s));
  state = s;
  stateSince = millis();
  ledSet(s);
}

static void startWifi() {
  ebsp.close();
  Serial.printf("[wifi] connecting to \"%s\"...\n", WIFI_SSID);
  WiFi.disconnect(true);
  WiFi.mode(WIFI_STA);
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
  tlsFails = 0;
  nextAttemptAt = millis();
  enter(NetState::Discovering);
}

// BOOT button (GPIO0, active low). Short press = ACK_USER on the current alert.
// Long press (>= 3 s) is reserved for SOS. 30 ms debounce.
static const uint32_t DEBOUNCE_MS = 30;
static const uint32_t LONG_PRESS_MS = 3000;
static void onShortPress(InboxAlert* cur) {
  if (!cur || cur->userAcked) {
    Serial.println("[btn] short press: nothing to acknowledge");
    return;
  }
  ledFlashConfirm();
  ebsp.userAcknowledge(*cur);
}
static void onLongPress() {
  ledFlashConfirm();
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

void setup() {
  Serial.begin(115200);
  delay(300);
  pinMode(PIN_BOOT_BTN, INPUT_PULLUP);
  ledBegin();
  inbox.begin();
  Serial.println("\n=== AEGIS Zone Beacon - stage 3 (alerts + two-tier ACK) ===");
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
      if (discoverOnce(server, DISC_WAIT_MS)) {
        Serial.printf("[disc] server %s at %s:%u\n", server.serverId.c_str(), server.host.c_str(),
                      server.tlsPort);
        backoffMs = 1000;
        nextAttemptAt = millis();
        enter(NetState::TlsConnecting);
      } else {
        scheduleRetry("disc");
      }
      break;

    case NetState::TlsConnecting: {
      if (!due()) break;
      // TLS checks the cert validity dates, so wait (up to 15 s) for NTP before the handshake.
      if (!clockSynced() && millis() - stateSince < 15000) break;
      switch (ebsp.connect(server.host, server.tlsPort)) {
        case LinkResult::Ok:
          backoffMs = 1000;
          tlsFails = 0;
          enter(NetState::Online);
          break;
        case LinkResult::AuthRejected:
          Serial.println("[net] device credentials rejected - fix secrets.h and reflash");
          enter(NetState::AuthFailed);  // retrying cannot help
          break;
        case LinkResult::BadCert:
          Serial.println("[net] server certificate NOT trusted - refusing to connect (possible impostor)");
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
      break;  // needs a config fix + reset; LED blinks magenta fast
  }

  // Alert display: the most urgent active alert drives the LED.
  InboxAlert* cur = inbox.current();
  ledAlert(cur ? priorityRank(cur->priority) : 0, cur ? cur->userAcked : false);
  uint32_t sosAt = ebsp.sosConfirmedAt();
  ledSos(ebsp.sosPending() ? 1 : (sosAt && millis() - sosAt < 3000) ? 2 : 0);

  handleButton(cur);
  delay(5);
}
