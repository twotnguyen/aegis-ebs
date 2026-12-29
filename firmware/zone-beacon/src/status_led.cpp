#include "status_led.h"
#include "config.h"

static NetState state = NetState::Booting;
static int alertRank = 0;
static bool alertAcked = false;
static bool alertAllClear = false;
static uint32_t confirmUntil = 0;

void ledAlert(int rank, bool acked, bool allClear) {
  alertRank = rank;
  alertAcked = acked;
  alertAllClear = allClear;
}
void ledFlashConfirm() { confirmUntil = millis() + 300; }
static int sosMode = 0;
void ledSos(int mode) { sosMode = mode; }
static int sensorStageLed = 0;
void ledSensorStage(int stage) { sensorStageLed = stage; }

static void rgb(uint8_t r, uint8_t g, uint8_t b) {
  rgbLedWrite(PIN_RGB_A, r, g, b);
  rgbLedWrite(PIN_RGB_B, r, g, b);
}

void ledBegin() { rgb(20, 20, 20); }
void ledSetRaw(uint8_t r, uint8_t g, uint8_t b) { rgb(r, g, b); }
void ledSet(NetState s) { state = s; }

const char* netStateName(NetState s) {
  switch (s) {
    case NetState::Booting: return "BOOTING";
    case NetState::WifiConnecting: return "WIFI_CONNECTING";
    case NetState::Discovering: return "DISCOVERING";
    case NetState::TlsConnecting: return "TLS_CONNECTING";
    case NetState::Online: return "ONLINE";
    case NetState::WifiFailed: return "WIFI_FAILED";
    case NetState::AuthFailed: return "AUTH_FAILED";
  }
  return "?";
}

void ledTick() {
  uint32_t t = millis();
  bool on;
  if ((int32_t)(confirmUntil - t) > 0) { rgb(60, 60, 60); return; }
  if (sensorStageLed == 4) { on = (t / 400) % 2; rgb(0, on ? 35 : 5, on ? 55 : 10); return; }  // Captive Portal cyan
  if (alertRank > 0) {
    if (alertAllClear) {
      rgb(0, alertAcked ? 18 : 55, 0);  // ALL_CLEAR: calm solid green
      return;
    }
    bool red = alertRank >= 3;  // EMERGENCY / CRITICAL
    uint8_t r = red ? 60 : 45, g = red ? 0 : 25;
    if (alertAcked) { rgb(r / 6, g / 6, 0); return; }               // steady dim: handled
    uint32_t period = alertRank >= 4 ? 120 : alertRank == 3 ? 200 : alertRank == 2 ? 400 : 800;
    on = (t / period) % 2;
    rgb(on ? r : 0, on ? g : 0, 0);
    return;
  }
  if (sensorStageLed == 1) { on = (t / 250) % 2; rgb(on ? 50 : 0, on ? 35 : 0, 0); return; }  // Verifying yellow
  if (sensorStageLed == 2) { on = (t / 350) % 2; rgb(on ? 55 : 25, on ? 12 : 25, 0); return; } // WaitingAdmin orange/yellow
  if (sensorStageLed == 3) { rgb(0, 50, 0); return; }                                          // Dismissed green
  if (sosMode == 1) { on = (t / 150) % 2; rgb(on ? 0 : 40, on ? 0 : 40, 60); return; }  // blue/white
  if (sosMode == 2) { rgb(0, 0, 60); return; }                                          // solid blue
  switch (state) {
    case NetState::Booting:        rgb(20, 20, 20); break;                       // white
    case NetState::WifiConnecting: on = (t / 250) % 2; rgb(0, 0, on ? 40 : 0); break;   // blue fast blink
    case NetState::Discovering:    on = (t / 500) % 2; rgb(0, on ? 25 : 0, on ? 25 : 0); break; // cyan slow blink
    case NetState::TlsConnecting:  on = (t / 150) % 2; rgb(0, on ? 25 : 0, on ? 25 : 0); break; // cyan fast blink
    case NetState::Online:         on = (t % 3000) < 120; rgb(0, on ? 40 : 4, 0); break; // dim green + heartbeat flash
    case NetState::WifiFailed:     on = (t / 1000) % 2; rgb(on ? 30 : 0, 0, on ? 30 : 0); break; // magenta slow
    case NetState::AuthFailed:     on = (t / 200) % 2; rgb(on ? 30 : 0, 0, on ? 30 : 0); break;  // magenta fast
  }
}
