#include "buzzer.h"
#include "pins.h"

// Một nhịp: n tiếng, mỗi tiếng `on` ms, nghỉ `off` ms; lặp lại sau mỗi `cycle` ms (0 = chỉ một lần).
struct Pattern {
  uint8_t n;
  uint16_t on, off;
  uint32_t cycle;
};

static bool patternOn(const Pattern& p, uint32_t sinceMs) {
  uint32_t unit = (uint32_t)p.on + p.off;
  if (unit == 0) return false;
  uint32_t ph = sinceMs;
  if (p.cycle) ph %= p.cycle;
  else if (ph >= (uint32_t)p.n * unit) return false;
  uint32_t k = ph / unit;
  if (k >= p.n) return false;
  return (ph % unit) < p.on;
}

static bool patternDone(const Pattern& p, uint32_t sinceMs) {
  return sinceMs >= (uint32_t)p.n * ((uint32_t)p.on + p.off);
}

static Pattern alertPat = {0, 0, 0, 0};
static bool alertActive = false;
static bool alertContinuous = false;
static uint32_t alertStart = 0;
static String alertKey;

static Pattern onePat = {0, 0, 0, 0};
static bool oneActive = false;
static uint32_t oneStart = 0;

void buzzerBegin() {
  pinMode(PIN_BUZZER, OUTPUT);
  digitalWrite(PIN_BUZZER, LOW);
}

void buzzerStop() {
  oneActive = false;
  alertActive = false;
  alertContinuous = false;
  alertKey = "";
  digitalWrite(PIN_BUZZER, LOW);
}

void buzzerAlert(int rank, bool acked, const String& key, bool allClear) {
  if (rank <= 0 || acked) {
    alertActive = false;
    alertContinuous = false;
    alertKey = "";
    return;
  }
  if (alertActive && key == alertKey) return;
  alertKey = key;
  alertActive = true;
  alertContinuous = false;
  alertStart = millis();
  if (allClear) {
    alertPat = {2, 70, 90, 0};  // ALL_CLEAR: 2 tiếng bíp ngắn nhẹ báo bình an, không lặp
    return;
  }
  switch (rank) {
    case 4:
      // CRITICAL: còi kêu liên tục không ngắt cho đến khi người dùng bấm ACK hoặc Admin tắt!
      alertContinuous = true;
      break;
    case 3: alertPat = {3, 220, 220, 3000}; break;  // EMERGENCY: 3 tiếng vừa
    case 2: alertPat = {2, 400, 400, 8000}; break;  // WARNING: 2 tiếng chậm, lặp thưa
    default: alertPat = {1, 150, 0, 0}; break;      // INFO: một tiếng, không lặp
  }
}

void buzzerBeep(uint16_t onMs, uint16_t offMs, uint8_t times) {
  onePat = {times, onMs, offMs, 0};
  oneActive = times > 0 && onMs > 0;
  oneStart = millis();
}

void buzzerTick() {
  uint32_t now = millis();
  bool on = false;
  if (oneActive) {
    uint32_t since = now - oneStart;
    if (patternDone(onePat, since)) oneActive = false;
    else on = patternOn(onePat, since);
  }
  if (!oneActive && alertActive) {
    on = alertContinuous ? true : patternOn(alertPat, now - alertStart);
  }
  digitalWrite(PIN_BUZZER, on ? HIGH : LOW);
}
