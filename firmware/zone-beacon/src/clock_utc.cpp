#include "clock_utc.h"
#include <Preferences.h>
#include <atomic>
#include <esp_sntp.h>
#include <sys/time.h>
#include <time.h>

static constexpr time_t MIN_VALID_EPOCH = 1700000000;  // Nov 2023
// Build host may be in a negative UTC offset (up to UTC-12). Adding +14 h ensures the seeded
// fallback timestamp is strictly >= cert notBefore even right after generating a fresh 365-day cert.
static constexpr time_t BUILD_TZ_MARGIN_SEC = 14L * 3600L;
static constexpr int64_t HWM_PERSIST_STEP_SEC = 60LL;
static constexpr int64_t MAX_BACKDATE_SKEW_SEC = 300LL;

static std::atomic<bool> g_syncedPrecise{false};
static std::atomic<bool> g_usedCompileFallback{false};
static std::atomic<int64_t> g_pendingSntpHwm{0};
static bool g_beginCalled = false;
static uint32_t g_beginAtMs = 0;
static int64_t g_hwmEpoch = 0;
static bool g_hwmLoaded = false;

static int64_t loadHighWaterEpoch() {
  if (g_hwmLoaded) return g_hwmEpoch;
  g_hwmLoaded = true;
  Preferences prefs;
  if (prefs.begin("aegis-clk", true)) {
    g_hwmEpoch = prefs.getLong64("hwm", 0);
    prefs.end();
  }
  return g_hwmEpoch;
}

static void updateHighWaterEpoch(int64_t epoch) {
  if (epoch <= MIN_VALID_EPOCH) return;
  int64_t prev = loadHighWaterEpoch();
  if (epoch <= prev) return;
  bool shouldPersist = (prev == 0) || (epoch - prev >= HWM_PERSIST_STEP_SEC);
  g_hwmEpoch = epoch;
  if (shouldPersist) {
    Preferences prefs;
    if (prefs.begin("aegis-clk", false)) {
      prefs.putLong64("hwm", epoch);
      prefs.end();
    }
  }
}

// Runs inside lwIP tcpip_thread: NEVER touch Preferences/NVS or Serial here.
static void onSntpSync(struct timeval* tv) {
  g_syncedPrecise.store(true, std::memory_order_release);
  g_usedCompileFallback.store(false, std::memory_order_release);
  if (tv && tv->tv_sec > MIN_VALID_EPOCH) {
    int64_t ts = (int64_t)tv->tv_sec;
    int64_t cur = g_pendingSntpHwm.load(std::memory_order_relaxed);
    while (ts > cur && !g_pendingSntpHwm.compare_exchange_weak(cur, ts, std::memory_order_release,
                                                               std::memory_order_relaxed)) {}
  }
}

void clockUtcTick() {
  int64_t pending = g_pendingSntpHwm.exchange(0, std::memory_order_acq_rel);
  if (pending > MIN_VALID_EPOCH) {
    updateHighWaterEpoch(pending);
  }
}

static bool isLeapYear(int y) {
  return (y % 4 == 0 && y % 100 != 0) || (y % 400 == 0);
}

static int daysInMonth(int y, int m) {
  static const int kDays[12] = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
  if (m < 1 || m > 12) return 0;
  return (m == 2 && isLeapYear(y)) ? 29 : kDays[m - 1];
}

// Civil UTC date/time -> Unix epoch seconds (Howard Hinnant), independent of TZ / timegm.
static int64_t utcToEpoch(int Y, int M, int D, int h, int m, int sec) {
  Y -= M <= 2;
  int64_t era = (Y >= 0 ? Y : Y - 399) / 400;
  int64_t yoe = Y - era * 400;
  int64_t doy = (153 * (M + (M > 2 ? -3 : 9)) + 2) / 5 + D - 1;
  int64_t doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
  int64_t days = era * 146097 + doe - 719468;
  return days * 86400LL + (int64_t)h * 3600LL + (int64_t)m * 60LL + sec;
}

static bool parseDigits(const char* p, int count, int& out) {
  int val = 0;
  for (int i = 0; i < count; i++) {
    char c = p[i];
    if (c < '0' || c > '9') return false;
    val = val * 10 + (c - '0');
  }
  out = val;
  return true;
}

void clockBegin() {
  if (!g_beginCalled || (!clockSynced() && !g_usedCompileFallback.load(std::memory_order_acquire))) {
    g_beginAtMs = millis();
    g_beginCalled = true;
  }
  sntp_set_time_sync_notification_cb(onSntpSync);
  configTime(0, 0, "pool.ntp.org", "time.google.com");
}

bool clockSynced() {
  if (g_syncedPrecise.load(std::memory_order_acquire)) return true;
  if (!g_usedCompileFallback.load(std::memory_order_acquire) && time(nullptr) > MIN_VALID_EPOCH) {
    g_syncedPrecise.store(true, std::memory_order_release);
    return true;
  }
  return false;
}

bool clockReadyForTls() {
  return clockSynced() || g_usedCompileFallback.load(std::memory_order_acquire);
}

uint32_t clockWaitElapsedMs() {
  return g_beginCalled ? (millis() - g_beginAtMs) : 0;
}

bool clockSeedFromBuild() {
  if (clockSynced() || g_usedCompileFallback.load(std::memory_order_acquire)) return true;

  // Standard preprocessor formats: __DATE__ = "Mmm dd yyyy", __TIME__ = "hh:mm:ss"
  static const char* const kMonths[12] = {"Jan", "Feb", "Mar", "Apr", "May", "Jun",
                                          "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"};
  char monStr[4] = {};
  int day = 0, year = 0, hour = 0, minute = 0, sec = 0;
  if (sscanf(__DATE__, "%3s %d %d", monStr, &day, &year) != 3 ||
      sscanf(__TIME__, "%d:%d:%d", &hour, &minute, &sec) != 3) {
    Serial.println("[clock] failed to parse __DATE__/__TIME__");
    return false;
  }
  int month = 0;
  for (int i = 0; i < 12; i++) {
    if (strcmp(monStr, kMonths[i]) == 0) {
      month = i + 1;
      break;
    }
  }
  if (month == 0 || year < 2024 || day < 1 || day > daysInMonth(year, month)) {
    Serial.println("[clock] invalid build timestamp");
    return false;
  }

  int64_t epoch = utcToEpoch(year, month, day, hour, minute, sec) + BUILD_TZ_MARGIN_SEC;
  int64_t hwm = loadHighWaterEpoch();
  if (hwm > epoch) {
    epoch = hwm;
  }
  if (epoch <= MIN_VALID_EPOCH) return false;

  struct timeval tv;
  tv.tv_sec = (time_t)epoch;
  tv.tv_usec = 0;
  if (settimeofday(&tv, nullptr) != 0) return false;
  g_usedCompileFallback.store(true, std::memory_order_release);
  Serial.printf("[clock] NTP timeout -> monotonic UTC fallback %s (cert window only, awaiting SERVER_HELLO)\n",
                isoNow().c_str());
  return true;
}

bool clockSyncFromIsoUtc(const char* isoUtc) {
  if (!isoUtc) return false;
  // Expected: YYYY-MM-DDTHH:MM:SS[.f...]Z  (e.g. "2026-12-24T06:00:00.123456789Z")
  if (strlen(isoUtc) < 20) return false;
  if (isoUtc[4] != '-' || isoUtc[7] != '-' || (isoUtc[10] != 'T' && isoUtc[10] != 't') ||
      isoUtc[13] != ':' || isoUtc[16] != ':') {
    return false;
  }
  int Y = 0, M = 0, D = 0, h = 0, m = 0, sec = 0;
  if (!parseDigits(isoUtc + 0, 4, Y) || !parseDigits(isoUtc + 5, 2, M) ||
      !parseDigits(isoUtc + 8, 2, D) || !parseDigits(isoUtc + 11, 2, h) ||
      !parseDigits(isoUtc + 14, 2, m) || !parseDigits(isoUtc + 17, 2, sec)) {
    return false;
  }
  if (Y < 2023 || Y > 2100 || M < 1 || M > 12 || D < 1 || D > daysInMonth(Y, M) ||
      h < 0 || h > 23 || m < 0 || m > 59 || sec < 0 || sec > 60) {
    return false;
  }
  if (sec == 60) sec = 59;

  const char* p = isoUtc + 19;
  long usec = 0;
  if (*p == '.') {
    p++;
    if (*p < '0' || *p > '9') return false;
    long scale = 100000;
    while (*p >= '0' && *p <= '9') {
      if (scale > 0) {
        usec += (*p - '0') * scale;
        scale /= 10;
      }
      p++;
    }
  }
  if (!((p[0] == 'Z' || p[0] == 'z') && p[1] == '\0')) {
    return false;
  }

  int64_t epoch = utcToEpoch(Y, M, D, h, m, sec);
  if (epoch <= MIN_VALID_EPOCH) return false;
  int64_t hwm = loadHighWaterEpoch();
  if (hwm > MIN_VALID_EPOCH && epoch + MAX_BACKDATE_SKEW_SEC < hwm) {
    Serial.printf("[clock] rejecting backdated SERVER_HELLO.serverTime (%lld < hwm %lld)\n",
                  (long long)epoch, (long long)hwm);
    return false;
  }

  struct timeval tv;
  tv.tv_sec = (time_t)epoch;
  tv.tv_usec = usec;
  if (settimeofday(&tv, nullptr) != 0) return false;
  updateHighWaterEpoch(epoch);
  g_syncedPrecise.store(true, std::memory_order_release);
  g_usedCompileFallback.store(false, std::memory_order_release);
  Serial.printf("[clock] synced UTC from SERVER_HELLO: %s\n", isoNow().c_str());
  return true;
}

String isoNow() {
  struct timeval tv;
  gettimeofday(&tv, nullptr);
  struct tm t;
  gmtime_r(&tv.tv_sec, &t);
  char buf[48];
  snprintf(buf, sizeof(buf), "%04d-%02d-%02dT%02d:%02d:%02d.%03ldZ", t.tm_year + 1900, t.tm_mon + 1,
           t.tm_mday, t.tm_hour, t.tm_min, t.tm_sec, (long)(tv.tv_usec / 1000));
  return String(buf);
}
