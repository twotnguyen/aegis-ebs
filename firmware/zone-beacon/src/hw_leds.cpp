#include "hw_leds.h"
#include "pins.h"

static uint32_t confirmUntil = 0;

static void set(bool r, bool y, bool g) {
  digitalWrite(PIN_LED_RED, r);
  digitalWrite(PIN_LED_YELLOW, y);
  digitalWrite(PIN_LED_GREEN, g);
}

void hwLedsBegin() {
  for (int p : {PIN_LED_RED, PIN_LED_YELLOW, PIN_LED_GREEN}) pinMode(p, OUTPUT);
  set(false, false, false);
}

void hwLedsSetRaw(bool red, bool yellow, bool green) { set(red, yellow, green); }

void hwLedsConfirm() { confirmUntil = millis() + 1000; }

void hwLedsUpdate(NetState net, int alertRank, bool acked, int sosMode, int holdState,
                  bool allClear, int sensorVisualStage) {
  uint32_t t = millis();
  auto blink = [&](uint32_t periodMs) { return (t / periodMs) % 2 == 0; };

  if (holdState == 1) { set(true, false, false); return; }
  if (holdState == 2 || sosMode == 1) { set(blink(120), false, false); return; }
  if (sosMode == 2 && alertRank <= 0 && sensorVisualStage == 0) { set(true, false, false); return; }
  // Chỉ nháy đèn xanh xác nhận khi KHÔNG có cảnh báo khẩn đang hiệu lực (chỉ xanh lại khi Admin báo xanh).
  if ((int32_t)(confirmUntil - t) > 0 && (alertRank <= 0 || allClear)) { set(false, false, true); return; }

  if (alertRank > 0) {
    if (allClear) {
      // ALL_CLEAR: LED xanh lá sáng báo an toàn, không bật LED vàng/đỏ cảnh báo.
      set(false, false, true);
      return;
    }
    bool red = alertRank >= 3;
    if (acked) { set(red, !red, false); return; }
    uint32_t period = alertRank >= 4 ? 120 : alertRank == 3 ? 200 : alertRank == 2 ? 400 : 800;
    bool on = blink(period);
    set(red && on, !red && on, false);
    return;
  }

  if (sensorVisualStage == 1) { set(false, blink(250), false); return; }          // Verifying 5s: yellow blink
  if (sensorVisualStage == 2) { bool r = blink(350); set(r, !r, false); return; } // WaitingAdmin 10s: red/yellow alt
  if (sensorVisualStage == 3) { set(false, false, true); return; }                // Dismissed: calm green

  switch (net) {
    case NetState::Booting:        set(false, true, false); break;
    case NetState::WifiConnecting: set(false, blink(250), false); break;
    case NetState::Discovering:    set(false, blink(500), false); break;
    case NetState::TlsConnecting:  set(false, blink(150), false); break;
    case NetState::Online:         set(false, false, true); break;
    case NetState::WifiFailed:     set(blink(1000), false, false); break;
    case NetState::AuthFailed:     set(blink(200), false, false); break;
  }
}
