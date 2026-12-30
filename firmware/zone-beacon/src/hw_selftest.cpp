#include "hw_selftest.h"
#include <LittleFS.h>
#include <WiFi.h>
#include "buzzer.h"
#include "config.h"
#include "display.h"
#include "hw_leds.h"
#include "inbox.h"
#include "lcd.h"
#include "net_config.h"
#include "pins.h"
#include "secrets.h"
#include "sensors.h"
#include "status_led.h"

HwSelfTest hwSelfTest;

static constexpr int W = 240;
static constexpr int H = 320;
static constexpr int TOP_H = 28;
static constexpr int FOOT_BTN_Y = 274;
static constexpr int FOOT_BTN_H = 40;
static constexpr const char* SELFTEST_TMP_PATH = "/selftest.tmp";

// Helper for 16-bit RGB565 colors using the single shared LGFX instance.
static inline uint32_t C565(uint8_t r, uint8_t g, uint8_t b) {
  return displayLcd().color565(r, g, b);
}

static void drawCenterText(const String& s, int cx, int y, int size, uint32_t fg, uint32_t bg) {
  LGFX& lcd = displayLcd();
  lcd.setTextSize(size);
  lcd.setTextColor(fg, bg);
  lcd.setCursor(cx - lcd.textWidth(s) / 2, y);
  lcd.print(s);
}

static void drawBtn(int x, int y, int w, int h, const char* label, uint32_t bg, uint32_t border,
                    int textSize = 1, uint32_t fg = TFT_WHITE) {
  LGFX& lcd = displayLcd();
  lcd.fillRoundRect(x, y, w, h, 5, bg);
  lcd.drawRoundRect(x, y, w, h, 5, border);
  int ty = y + (h - 8 * textSize) / 2;
  drawCenterText(label, x + w / 2, ty, textSize, fg, bg);
}

static bool hitRect(int32_t x, int32_t y, int rx, int ry, int rw, int rh) {
  return x >= rx && x < rx + rw && y >= ry && y < ry + rh;
}

void HwSelfTest::begin() {
  active_ = false;
  justExited_ = false;
  runningStep_ = false;
  runningAll_ = false;
  remotePending_ = false;
  cliLen_ = 0;
  lastFlashTotal_ = LittleFS.totalBytes();
  lastFlashUsed_ = LittleFS.usedBytes();
  lastFlashOk_ = lastFlashTotal_ > 0;
}

bool HwSelfTest::consumeJustExited() {
  bool v = justExited_;
  justExited_ = false;
  return v;
}

bool HwSelfTest::consumeWifiSetupRequested() {
  bool v = wifiSetupRequested_;
  wifiSetupRequested_ = false;
  return v;
}

bool HwSelfTest::normalizeComponent(const String& raw, String& outCanonical) const {
  String s = raw;
  s.trim();
  s.toUpperCase();
  if (s == "LED" || s == "LED_ALL") { outCanonical = "LED_ALL"; return true; }
  if (s == "RED" || s == "LED_RED") { outCanonical = "LED_RED"; return true; }
  if (s == "YELLOW" || s == "LED_YELLOW") { outCanonical = "LED_YELLOW"; return true; }
  if (s == "GREEN" || s == "LED_GREEN") { outCanonical = "LED_GREEN"; return true; }
  if (s == "RGB") { outCanonical = "RGB"; return true; }
  if (s == "BUZZER") { outCanonical = "BUZZER"; return true; }
  if (s == "TFT") { outCanonical = "TFT"; return true; }
  if (s == "TOUCH") { outCanonical = "TOUCH"; return true; }
  if (s == "BUTTONS" || s == "BUTTON") { outCanonical = "BUTTONS"; return true; }
  if (s == "SENSORS" || s == "SENSOR") { outCanonical = "SENSORS"; return true; }
  if (s == "FLASH") { outCanonical = "FLASH"; return true; }
  if (s == "ALL") { outCanonical = "ALL"; return true; }
  if (s == "EXIT") { outCanonical = "EXIT"; return true; }
  if (s == "REBOOT" || s == "RESTART") { outCanonical = "REBOOT"; return true; }
  if (s == "CLEAR_INBOX" || s == "CLEAR-INBOX" || s == "CLEAR" || s == "WIPE") {
    outCanonical = "CLEAR_INBOX";
    return true;
  }
  return false;
}

void HwSelfTest::enterSelfTest(uint32_t currentAlertSeq) {
  if (!active_) {
    buzzerStop();
    digitalWrite(PIN_BUZZER, LOW);
    hwLedsSetRaw(false, false, false);
    ledSetRaw(0, 0, 0);
    sensors.setDiagnosticMode(true);
    enterAlertSeq_ = currentAlertSeq;
    active_ = true;
    touchDown_ = true;  // prevent the entry tap from immediately clicking a menu tile
  }
  lastActivityAt_ = millis();
  lastCountdownSec_ = -1;
}

void HwSelfTest::enterMenu(uint32_t currentAlertSeq) {
  enterSelfTest(currentAlertSeq);
  runningStep_ = false;
  runningAll_ = false;
  buzzerStop();
  digitalWrite(PIN_BUZZER, LOW);
  hwLedsSetRaw(false, false, false);
  screen_ = Screen::Menu;
  screenEnteredAt_ = millis();
  drawMenuScreen();
  Serial.println("[selftest] ENTERED interactive menu (auto-exit 60s)");
}

void HwSelfTest::exit(bool silent) {
  buzzerStop();
  digitalWrite(PIN_BUZZER, LOW);
  hwLedsSetRaw(false, false, false);
  ledSetRaw(0, 0, 0);
  sensors.setDiagnosticMode(false);
  sensors.resetTracking();

  bool wasActive = active_;
  if (screen_ == Screen::TouchCal && displayReady()) {
    displayLcd().setRotation(calSavedRot_);
  }
  active_ = false;
  runningStep_ = false;
  runningAll_ = false;
  remotePending_ = false;
  remoteTestId_ = "";
  remoteCorrId_ = "";
  screen_ = Screen::Menu;

  if (wasActive) {
    justExited_ = true;
    displayInvalidate();
    if (!silent) Serial.println("[selftest] EXITED -> normal beacon mode");
  }
}

void HwSelfTest::abortForAlert(EbspClient& ebsp) {
  buzzerStop();
  digitalWrite(PIN_BUZZER, LOW);
  hwLedsSetRaw(false, false, false);

  if (remotePending_) {
    JsonDocument payload;
    payload["testId"] = remoteTestId_;
    payload["component"] = activeComp_.length() ? activeComp_ : String("ALL");
    payload["ok"] = false;
    payload["passed"] = false;
    payload["summary"] = "Blocked by active emergency alert";
    payload["durationMs"] = (uint32_t)(millis() - stepStartedAt_);
    JsonObject details = payload["details"].to<JsonObject>();
    populateTelemetryDetails(details, false);
    ebsp.sendHwTestResult(remoteCorrId_.c_str(), payload);
    remotePending_ = false;
  }

  Serial.println("[selftest] ABORTED: preempted by active alert!");
  exit(true);
}

void HwSelfTest::populateTelemetryDetails(JsonObject details, bool includeItems) {
  int kyDo = sensors.readKy026Do();
  int kyAo = sensors.readKy026AoMv();
  int mqAo = sensors.readMq2AoMv();
  int mqBase = sensors.mq2BaselineMv();
  int mqDelta = sensors.mq2Calibrated() ? (mqAo - mqBase) : 0;

  lastFlashTotal_ = LittleFS.totalBytes();
  lastFlashUsed_ = LittleFS.usedBytes();

  details["ky026Do"] = (kyDo == LOW) ? "LOW" : "HIGH";
  details["ky026AoMv"] = kyAo;
  details["mq2AoMv"] = mqAo;
  details["mq2BaselineMv"] = mqBase;
  details["mq2DeltaMv"] = mqDelta;
  details["mq2Available"] = sensors.mq2Available();
  details["mq2Calibrated"] = sensors.mq2Calibrated();
  details["flashOk"] = lastFlashOk_;
  details["flashUsedBytes"] = lastFlashUsed_;
  details["flashTotalBytes"] = lastFlashTotal_;
  details["inboxCount"] = inbox.count();
  details["rssiDbm"] = (WiFi.status() == WL_CONNECTED) ? (int)WiFi.RSSI() : 0;
  details["freeHeap"] = (uint32_t)ESP.getFreeHeap();
  details["freePsram"] = (uint32_t)ESP.getFreePsram();
  details["touchCalibrated"] = displayTouchCalibrated();
  details["btnAck"] = (digitalRead(PIN_BTN_ACK) == LOW);
  details["btnSos"] = (digitalRead(PIN_BTN_SOS) == LOW);
  details["btnBoot"] = (digitalRead(PIN_BOOT_BTN) == LOW);

  JsonArray arr = details["items"].to<JsonArray>();
  if (includeItems) {
    for (int i = 0; i < itemCount_; i++) {
      JsonObject it = arr.add<JsonObject>();
      it["component"] = items_[i].component;
      it["passed"] = items_[i].passed;
      it["summary"] = items_[i].summary;
    }
  }
}

void HwSelfTest::sendImmediateRefusal(const HwTestRequest& req, const String& canonicalComp,
                                      const char* summary, EbspClient& ebsp) {
  JsonDocument payload;
  payload["testId"] = req.testId;
  payload["component"] = canonicalComp.length() ? canonicalComp : req.component;
  payload["ok"] = false;
  payload["passed"] = false;
  payload["summary"] = summary;
  payload["durationMs"] = 0;
  JsonObject details = payload["details"].to<JsonObject>();
  populateTelemetryDetails(details, false);
  ebsp.sendHwTestResult(req.messageId.c_str(), payload);
  Serial.printf("[selftest] REFUSED remote %s: %s\n", req.component.c_str(), summary);
}

void HwSelfTest::handleRemoteRequest(const HwTestRequest& req, EbspClient& ebsp,
                                     bool blockedByEmergency) {
  String comp;
  if (!normalizeComponent(req.component, comp)) {
    String msg = "Unknown component: " + req.component;
    sendImmediateRefusal(req, req.component, msg.c_str(), ebsp);
    return;
  }
  // SYSTEM_ADMIN maintenance commands (CLEAR_INBOX, REBOOT) always succeed even if
  // an unacked demo alert is currently stored in LittleFS so clean demo resets never stall.
  if (comp == "CLEAR_INBOX") {
    if (active_) exit(true);
    buzzerStop();
    digitalWrite(PIN_BUZZER, LOW);
    sensors.clearPreAlarm();
    int removed = inbox.clearAll();
    displayInvalidate();

    JsonDocument payload;
    payload["testId"] = req.testId;
    payload["component"] = "CLEAR_INBOX";
    payload["ok"] = true;
    payload["passed"] = true;
    payload["summary"] = "Cleared " + String(removed) + " alert(s) from LittleFS inbox";
    payload["durationMs"] = 10;
    JsonObject details = payload["details"].to<JsonObject>();
    populateTelemetryDetails(details, false);
    details["clearedCount"] = removed;
    ebsp.sendHwTestResult(req.messageId.c_str(), payload);
    Serial.printf("[selftest] REMOTE CLEAR_INBOX OK (%d removed)\n", removed);
    return;
  }
  if (comp == "REBOOT") {
    if (active_) exit(true);
    buzzerStop();
    digitalWrite(PIN_BUZZER, LOW);

    JsonDocument payload;
    payload["testId"] = req.testId;
    payload["component"] = "REBOOT";
    payload["ok"] = true;
    payload["passed"] = true;
    payload["summary"] = "Rebooting ESP32-S3...";
    payload["durationMs"] = 10;
    JsonObject details = payload["details"].to<JsonObject>();
    populateTelemetryDetails(details, false);
    ebsp.sendHwTestResult(req.messageId.c_str(), payload);
    Serial.println("[selftest] REMOTE REBOOT -> restarting ESP32-S3 in 350ms...");
    Serial.flush();
    delay(350);
    ebsp.close();
    delay(50);
    ESP.restart();
    return;
  }
  if (blockedByEmergency) {
    sendImmediateRefusal(req, comp, "Blocked by active emergency alert", ebsp);
    return;
  }
  if (comp == "EXIT") {
    exit(false);
    JsonDocument payload;
    payload["testId"] = req.testId;
    payload["component"] = "EXIT";
    payload["ok"] = true;
    payload["passed"] = true;
    payload["summary"] = "Exited self-test mode";
    payload["durationMs"] = 0;
    JsonObject details = payload["details"].to<JsonObject>();
    populateTelemetryDetails(details, false);
    ebsp.sendHwTestResult(req.messageId.c_str(), payload);
    return;
  }

  uint32_t dur = req.durationMs;
  if (dur == 0) dur = 1500;
  if (dur < 400) dur = 400;
  if (dur > 4000) dur = 4000;
  startComponentTest(comp, dur, true, req.testId, req.messageId, ebsp);
}

// =============================================================================
// Hardware component checks
// =============================================================================

bool HwSelfTest::runFlashTest(String& outSummary) {
  LittleFS.remove(SELFTEST_TMP_PATH);
  String token = "AEGIS-HW-SELFTEST-" + String(millis()) + "-" + String((uint32_t)esp_random(), HEX);

  bool writeOk = false;
  {
    File f = LittleFS.open(SELFTEST_TMP_PATH, "w");
    if (f) {
      size_t written = f.print(token);
      f.close();
      writeOk = (written == token.length());
    }
  }

  bool readOk = false;
  String readBack;
  if (writeOk) {
    File f = LittleFS.open(SELFTEST_TMP_PATH, "r");
    if (f) {
      readBack = f.readString();
      f.close();
      readOk = (readBack == token);
    }
  }

  bool removed = LittleFS.remove(SELFTEST_TMP_PATH) && !LittleFS.exists(SELFTEST_TMP_PATH);
  lastFlashOk_ = writeOk && readOk && removed;
  lastFlashTotal_ = LittleFS.totalBytes();
  lastFlashUsed_ = LittleFS.usedBytes();
  uint32_t freeBytes = (lastFlashTotal_ >= lastFlashUsed_) ? (lastFlashTotal_ - lastFlashUsed_) : 0;
  int rssi = (WiFi.status() == WL_CONNECTED) ? (int)WiFi.RSSI() : 0;

  char buf[128];
  snprintf(buf, sizeof(buf), "LittleFS %s (%lu/%lu KB, free %lu KB) | Inbox %d | RSSI %d dBm | Heap %lu KB",
           lastFlashOk_ ? "R/W OK" : "R/W FAIL",
           (unsigned long)(lastFlashUsed_ / 1024),
           (unsigned long)(lastFlashTotal_ / 1024),
           (unsigned long)(freeBytes / 1024),
           inbox.count(),
           rssi,
           (unsigned long)(ESP.getFreeHeap() / 1024));
  outSummary = String(buf);
  return lastFlashOk_;
}

String HwSelfTest::readTftIdSummary() {
  if (!displayReady()) return "TFT not initialized";
  LGFX& lcd = displayLcd();
  uint32_t id = lcd.getPanel()->readCommand(0xD3, 0, 4);
  uint8_t b2 = (uint8_t)(id >> 16);
  uint8_t b3 = (uint8_t)(id >> 24);
  char buf[64];
  if (b2 == 0x93 && b3 == 0x41) {
    snprintf(buf, sizeof(buf), "ILI9341 %dx%d (ID 9341 OK)", (int)lcd.width(), (int)lcd.height());
  } else {
    snprintf(buf, sizeof(buf), "ILI9341 %dx%d (SPI OK, ID %02X%02X)", (int)lcd.width(),
             (int)lcd.height(), b2, b3);
  }
  lastTftIdSummary_ = String(buf);
  return lastTftIdSummary_;
}

String HwSelfTest::buildSensorSummary() {
  int kyDo = sensors.readKy026Do();
  int kyAo = sensors.readKy026AoMv();
  int mqAo = sensors.readMq2AoMv();
  int mqBase = sensors.mq2BaselineMv();
  char buf[128];
  if (!sensors.mq2Calibrated()) {
    snprintf(buf, sizeof(buf), "KY026 DO=%s AO=%dmV | MQ2=%dmV (calibrating)",
             kyDo == LOW ? "LOW" : "HIGH", kyAo, mqAo);
  } else if (!sensors.mq2Available()) {
    snprintf(buf, sizeof(buf), "KY026 DO=%s AO=%dmV | MQ2=%dmV (not connected)",
             kyDo == LOW ? "LOW" : "HIGH", kyAo, mqAo);
  } else {
    int delta = mqAo - mqBase;
    snprintf(buf, sizeof(buf), "KY026 DO=%s AO=%dmV | MQ2=%dmV base=%dmV (%+dmV)",
             kyDo == LOW ? "LOW" : "HIGH", kyAo, mqAo, mqBase, delta);
  }
  return String(buf);
}

String HwSelfTest::buildButtonsSummary() {
  bool a = (digitalRead(PIN_BTN_ACK) == LOW);
  bool s = (digitalRead(PIN_BTN_SOS) == LOW);
  bool b = (digitalRead(PIN_BOOT_BTN) == LOW);
  char buf[72];
  snprintf(buf, sizeof(buf), "ACK=%s SOS=%s BOOT=%s",
           a ? "PRESSED" : "UP", s ? "PRESSED" : "UP", b ? "PRESSED" : "UP");
  return String(buf);
}

void HwSelfTest::drawTouchCalTarget(int cornerIdx, uint32_t fg) {
  if (!displayReady()) return;
  LGFX& lcd = displayLcd();
  int32_t px = (lcd.width() - 1) * ((cornerIdx >> 1) & 1);
  int32_t py = (lcd.height() - 1) * (cornerIdx & 1);
  int32_t dx = (px == 0) ? 1 : -1;
  int32_t dy = (py == 0) ? 1 : -1;
  lcd.drawLine(px, py, px + dx * 18, py, fg);
  lcd.drawLine(px, py, px, py + dy * 18, fg);
  lcd.drawLine(px, py, px + dx * 14, py + dy * 14, fg);
}

void HwSelfTest::startTouchCalibration() {
  if (!displayReady()) return;
  buzzerStop();
  digitalWrite(PIN_BUZZER, LOW);

  LGFX& lcd = displayLcd();
  calSavedRot_ = lcd.getRotation();
  lcd.setRotation(0);
  lcd.fillScreen(TFT_BLACK);
  drawTopBar("HIEU CHINH CAM UNG", C565(180, 95, 0), false);
  drawCenterText("An vao mui ten o 4 goc", W / 2, 118, 1, TFT_YELLOW, TFT_BLACK);
  drawCenterText("Tu thoat sau 25s neu khong cham", W / 2, 140, 1, TFT_DARKGREY, TFT_BLACK);
  drawTouchCalTarget(0, TFT_WHITE);

  calCorner_ = 0;
  calSamples_ = 0;
  calSumX_ = 0;
  calSumY_ = 0;
  memset(calBuf_, 0, sizeof(calBuf_));
  calStartedAt_ = millis();
  calCornerReadyAt_ = calStartedAt_ + 350;
  calWaitRelease_ = true;  // wait until finger lifts from the triggering tap
  screen_ = Screen::TouchCal;
  screenEnteredAt_ = calStartedAt_;
  lastActivityAt_ = calStartedAt_;
  Serial.println("[selftest] TOUCH CALIBRATION (non-blocking, 25s timeout): tap the 4 corner arrows...");
}

void HwSelfTest::tickTouchCalibration() {
  if (!displayReady() || screen_ != Screen::TouchCal) return;
  uint32_t now = millis();
  if (now - calStartedAt_ >= TOUCH_CAL_TIMEOUT_MS) {
    Serial.println("[selftest] TOUCH CALIBRATION timed out (25s) -> aborted safely");
    displayLcd().setRotation(calSavedRot_);
    screen_ = Screen::Menu;
    screenEnteredAt_ = now;
    lastActivityAt_ = now;
    drawMenuScreen();
    return;
  }

  LGFX& lcd = displayLcd();
  lgfx::touch_point_t tp;
  bool rawDown = lcd.getTouchRaw(&tp) > 0;
  if (calWaitRelease_) {
    if (!rawDown && (int32_t)(now - calCornerReadyAt_) >= 0) {
      calWaitRelease_ = false;
    }
    return;
  }
  if (!rawDown) return;

  lastActivityAt_ = now;
  calSumX_ += (uint32_t)tp.x;
  calSumY_ += (uint32_t)tp.y;
  calSamples_++;
  if (calSamples_ < 4) return;

  calBuf_[calCorner_ * 2] = (uint16_t)(calSumX_ / (uint32_t)calSamples_);
  calBuf_[calCorner_ * 2 + 1] = (uint16_t)(calSumY_ / (uint32_t)calSamples_);
  drawTouchCalTarget(calCorner_, TFT_BLACK);
  calCorner_++;
  calSamples_ = 0;
  calSumX_ = 0;
  calSumY_ = 0;
  calWaitRelease_ = true;
  calCornerReadyAt_ = now + 250;

  if (calCorner_ < 4) {
    drawTouchCalTarget(calCorner_, TFT_WHITE);
    return;
  }

  lcd.setTouchCalibrate(calBuf_);
  lcd.setRotation(calSavedRot_);
  saveTouchCalibration(calBuf_);
  displaySetTouchCalibrated(true);

  Serial.print("[selftest] PASS TOUCH_CAL saved NVS hwtest/touchcal: ");
  for (int i = 0; i < 8; i++) Serial.printf("%u%s", calBuf_[i], i < 7 ? ", " : "\n");

  touchDown_ = true;
  screen_ = Screen::Touch;
  screenEnteredAt_ = now;
  lastActivityAt_ = now;
  drawTouchScreen();
}

// =============================================================================
// Start / Finish Component Tests
// =============================================================================

void HwSelfTest::startComponentTest(const String& comp, uint32_t durationMs, bool fromRemote,
                                    const String& testId, const String& corrId, EbspClient& ebsp) {
  enterSelfTest(ebsp.alertSeq());
  buzzerStop();
  digitalWrite(PIN_BUZZER, LOW);
  hwLedsSetRaw(false, false, false);
  ledSetRaw(0, 0, 0);

  runningStep_ = false;
  runningAll_ = false;
  activeComp_ = comp;
  stepStartedAt_ = millis();
  stepDurationMs_ = durationMs;
  lastSubPhase_ = -1;
  itemCount_ = 0;
  remotePending_ = fromRemote;
  remoteTestId_ = testId;
  remoteCorrId_ = corrId;
  screenEnteredAt_ = stepStartedAt_;
  lastActivityAt_ = stepStartedAt_;

  Serial.printf("[selftest] START %s (%s)\n", comp.c_str(), fromRemote ? "remote" : "local");

  if (comp == "LED_RED" || comp == "LED_YELLOW" || comp == "LED_GREEN" || comp == "LED_ALL") {
    screen_ = Screen::Led;
    if (comp == "LED_ALL" && stepDurationMs_ < 1200) stepDurationMs_ = 1500;
    else if (comp != "LED_ALL" && stepDurationMs_ == 1500) stepDurationMs_ = 1200;
    runningStep_ = true;
    drawLedScreen(false, false, false, "Dang kiem tra...");
    return;
  }

  if (comp == "RGB") {
    screen_ = Screen::Rgb;
    if (stepDurationMs_ == 1500) stepDurationMs_ = 1200;
    runningStep_ = true;
    drawRgbScreen(0, 0, 0, "Chuan bi...");
    return;
  }

  if (comp == "BUZZER") {
    screen_ = Screen::Buzzer;
    stepDurationMs_ = 600;  // Safe fixed 3x (100ms ON / 100ms OFF)
    runningStep_ = true;
    drawBuzzerScreen("3 bip an toan (100ms)...", false);
    return;
  }

  if (comp == "TFT") {
    screen_ = Screen::Tft;
    stepDurationMs_ = min<uint32_t>(durationMs, 1200);
    if (stepDurationMs_ < 600) stepDurationMs_ = 900;
    String idTxt = readTftIdSummary();
    drawTftPattern(idTxt);
    runningStep_ = true;
    return;
  }

  if (comp == "TOUCH") {
    screen_ = Screen::Touch;
    drawTouchScreen();
    String sum = displayTouchCalibrated() ? "Touch XPT2046 ready (NVS calibrated)"
                                          : "Touch XPT2046 ready (default calibration)";
    items_[0] = {"TOUCH", displayReady(), sum};
    itemCount_ = 1;
    finishCurrentTest(true, displayReady(), sum, ebsp);
    return;
  }

  if (comp == "BUTTONS") {
    screen_ = Screen::Buttons;
    const int pins[3] = {PIN_BTN_ACK, PIN_BTN_SOS, PIN_BOOT_BTN};
    uint32_t now = millis();
    for (int i = 0; i < 3; i++) {
      btnPrev_[i] = btnRaw_[i] = (digitalRead(pins[i]) == LOW);
      btnChangedAt_[i] = now;
      btnPressCount_[i] = 0;
    }
    bootHoldArmed_ = !btnPrev_[2];
    bootHoldSince_ = now;
    drawButtonsScreen(true);
    String sum = buildButtonsSummary();
    items_[0] = {"BUTTONS", true, sum};
    itemCount_ = 1;
    finishCurrentTest(true, true, sum, ebsp);
    return;
  }

  if (comp == "SENSORS") {
    screen_ = Screen::Sensors;
    lastSensorDrawAt_ = millis();
    drawSensorsScreen(true);
    String sum = buildSensorSummary();
    items_[0] = {"SENSORS", true, sum};
    itemCount_ = 1;
    finishCurrentTest(true, true, sum, ebsp);
    return;
  }

  if (comp == "FLASH") {
    screen_ = Screen::Flash;
    String sum;
    bool ok = runFlashTest(sum);
    drawFlashScreen(sum);
    items_[0] = {"FLASH", ok, sum};
    itemCount_ = 1;
    finishCurrentTest(true, ok, sum, ebsp);
    return;
  }

  if (comp == "ALL") {
    screen_ = Screen::All;
    runningStep_ = true;
    runningAll_ = true;
    allStage_ = 0;
    allStartedAt_ = stepStartedAt_;
    allStageStartedAt_ = stepStartedAt_;
    allLastSubPhase_ = -1;
    itemCount_ = 0;
    drawAllProgress(0, "1/7 LED Do / Vang / Xanh");
    return;
  }
}

void HwSelfTest::finishCurrentTest(bool ok, bool passed, const String& summary, EbspClient& ebsp) {
  buzzerStop();
  digitalWrite(PIN_BUZZER, LOW);
  runningStep_ = false;
  runningAll_ = false;

  uint32_t elapsedMs = millis() - stepStartedAt_;
  Serial.printf("[selftest] %s %s (%lu ms): %s\n",
                passed ? "PASS" : "FAIL", activeComp_.c_str(),
                (unsigned long)elapsedMs, summary.c_str());

  JsonDocument payload;
  if (remoteTestId_.length()) payload["testId"] = remoteTestId_;
  payload["component"] = activeComp_;
  payload["ok"] = ok;
  payload["passed"] = passed;
  payload["summary"] = summary;
  payload["durationMs"] = elapsedMs;
  JsonObject details = payload["details"].to<JsonObject>();
  populateTelemetryDetails(details, true);

  Serial.print("[selftest] JSON ");
  serializeJson(payload, Serial);
  Serial.println();

  if (remotePending_) {
    ebsp.sendHwTestResult(remoteCorrId_.c_str(), payload);
    remotePending_ = false;
    remoteTestId_ = "";
    remoteCorrId_ = "";
  }
  lastActivityAt_ = millis();
}

// =============================================================================
// Timed Step & Auto-Test ALL Non-Blocking State Machines
// =============================================================================

void HwSelfTest::tickTimedStep(EbspClient& ebsp) {
  if (!runningStep_) return;
  if (runningAll_) {
    tickAllPipeline(ebsp);
    return;
  }

  uint32_t elapsed = millis() - stepStartedAt_;

  if (activeComp_ == "LED_RED" || activeComp_ == "LED_YELLOW" || activeComp_ == "LED_GREEN") {
    if (elapsed >= stepDurationMs_) {
      hwLedsSetRaw(false, false, false);
      drawLedScreen(false, false, false, "HOAN TAT (PASS)", false);
      String sum = activeComp_ + " pulsed OK";
      items_[0] = {activeComp_, true, sum};
      itemCount_ = 1;
      finishCurrentTest(true, true, sum, ebsp);
      return;
    }
    int phase = (int)(elapsed / 200) % 2;
    if (phase != lastSubPhase_) {
      lastSubPhase_ = phase;
      bool on = (phase == 0);
      bool r = (activeComp_ == "LED_RED") && on;
      bool y = (activeComp_ == "LED_YELLOW") && on;
      bool g = (activeComp_ == "LED_GREEN") && on;
      hwLedsSetRaw(r, y, g);
      drawLedScreen(r, y, g, on ? "DANG SANG..." : "DANG NHAP NHAY...", false);
    }
    return;
  }

  if (activeComp_ == "LED_ALL") {
    if (elapsed >= stepDurationMs_) {
      hwLedsSetRaw(false, false, false);
      drawLedScreen(false, false, false, "3 LED PASS!", false);
      String sum = "LED Red(GPIO4) -> Yellow(GPIO5) -> Green(GPIO6) OK";
      items_[0] = {"LED_ALL", true, sum};
      itemCount_ = 1;
      finishCurrentTest(true, true, sum, ebsp);
      return;
    }
    int q = (int)((elapsed * 4) / stepDurationMs_);
    if (q > 3) q = 3;
    if (q != lastSubPhase_) {
      lastSubPhase_ = q;
      bool r = (q == 0 || q == 3);
      bool y = (q == 1 || q == 3);
      bool g = (q == 2 || q == 3);
      hwLedsSetRaw(r, y, g);
      const char* lbl = q == 0 ? "LED DO (GPIO 4)"
                        : q == 1 ? "LED VANG (GPIO 5)"
                        : q == 2 ? "LED XANH (GPIO 6)" : "CA 3 LED SANG";
      drawLedScreen(r, y, g, lbl, false);
    }
    return;
  }

  if (activeComp_ == "RGB") {
    if (elapsed >= stepDurationMs_) {
      ledSetRaw(0, 0, 0);
      drawRgbScreen(0, 0, 0, "HOAN TAT (PASS)", false);
      String sum = "WS2812 RGB (GPIO 48/38) Red->Green->Blue->White OK";
      items_[0] = {"RGB", true, sum};
      itemCount_ = 1;
      finishCurrentTest(true, true, sum, ebsp);
      return;
    }
    int q = (int)((elapsed * 4) / stepDurationMs_);
    if (q > 3) q = 3;
    if (q != lastSubPhase_) {
      lastSubPhase_ = q;
      if (q == 0) { ledSetRaw(60, 0, 0); drawRgbScreen(220, 30, 30, "DO (RED)", false); }
      else if (q == 1) { ledSetRaw(0, 60, 0); drawRgbScreen(30, 200, 50, "XANH LA (GREEN)", false); }
      else if (q == 2) { ledSetRaw(0, 0, 60); drawRgbScreen(40, 110, 240, "XANH DUONG (BLUE)", false); }
      else { ledSetRaw(50, 50, 50); drawRgbScreen(240, 240, 240, "TRANG (WHITE)", false); }
    }
    return;
  }

  if (activeComp_ == "BUZZER") {
    // 3 short safe beeps: 100ms ON / 100ms OFF (total 600ms), strictly LOW after.
    if (elapsed >= 600) {
      buzzerStop();
      digitalWrite(PIN_BUZZER, LOW);
      drawBuzzerScreen("HOAN TAT - GPIO 15 LOW", false, false);
      String sum = "Buzzer (GPIO 15) 3x100ms beeps OK, pin LOW";
      items_[0] = {"BUZZER", true, sum};
      itemCount_ = 1;
      finishCurrentTest(true, true, sum, ebsp);
      return;
    }
    int slot = (int)(elapsed / 100);  // 0..5 (even=ON, odd=OFF)
    if (slot != lastSubPhase_) {
      lastSubPhase_ = slot;
      bool on = (slot % 2 == 0) && (slot < 6);
      digitalWrite(PIN_BUZZER, on ? HIGH : LOW);
      char msg[32];
      snprintf(msg, sizeof(msg), on ? "Bip %d/3 (HIGH)" : "Nghi %d/3 (LOW)", slot / 2 + 1);
      drawBuzzerScreen(msg, on, false);
    }
    return;
  }

  if (activeComp_ == "TFT") {
    if (elapsed >= stepDurationMs_) {
      bool ok = displayReady();
      String sum = lastTftIdSummary_.length() ? lastTftIdSummary_ : String("TFT 240x320 OK");
      items_[0] = {"TFT", ok, sum};
      itemCount_ = 1;
      finishCurrentTest(true, ok, sum, ebsp);
    }
    return;
  }
}

void HwSelfTest::tickAllPipeline(EbspClient& ebsp) {
  uint32_t now = millis();
  uint32_t stElapsed = now - allStageStartedAt_;

  switch (allStage_) {
    case 0: {  // LED_ALL (750 ms)
      if (stElapsed >= 750) {
        hwLedsSetRaw(false, false, false);
        items_[itemCount_++] = {"LED_ALL", true, "Red/Yellow/Green GPIO 4/5/6 OK"};
        allStage_ = 1;
        allStageStartedAt_ = now;
        allLastSubPhase_ = -1;
        drawAllProgress(1, "2/7 LED RGB WS2812");
        return;
      }
      int q = (int)(stElapsed / 190);
      if (q > 3) q = 3;
      if (q != allLastSubPhase_) {
        allLastSubPhase_ = q;
        hwLedsSetRaw(q == 0 || q == 3, q == 1 || q == 3, q == 2 || q == 3);
      }
      break;
    }

    case 1: {  // RGB (800 ms)
      if (stElapsed >= 800) {
        ledSetRaw(0, 0, 0);
        items_[itemCount_++] = {"RGB", true, "WS2812 R/G/B/W GPIO 48/38 OK"};
        allStage_ = 2;
        allStageStartedAt_ = now;
        allLastSubPhase_ = -1;
        drawAllProgress(2, "3/7 Coi Buzzer (3 bip)");
        return;
      }
      int q = (int)(stElapsed / 200);
      if (q > 3) q = 3;
      if (q != allLastSubPhase_) {
        allLastSubPhase_ = q;
        if (q == 0) ledSetRaw(60, 0, 0);
        else if (q == 1) ledSetRaw(0, 60, 0);
        else if (q == 2) ledSetRaw(0, 0, 60);
        else ledSetRaw(50, 50, 50);
      }
      break;
    }

    case 2: {  // BUZZER (600 ms: 3x 100ms on / 100ms off)
      if (stElapsed >= 600) {
        buzzerStop();
        digitalWrite(PIN_BUZZER, LOW);
        items_[itemCount_++] = {"BUZZER", true, "3x100ms safe beeps, pin LOW"};
        allStage_ = 3;
        allStageStartedAt_ = now;
        allLastSubPhase_ = -1;
        String idTxt = readTftIdSummary();
        drawTftPattern(idTxt);
        return;
      }
      int slot = (int)(stElapsed / 100);
      if (slot != allLastSubPhase_) {
        allLastSubPhase_ = slot;
        digitalWrite(PIN_BUZZER, (slot % 2 == 0 && slot < 6) ? HIGH : LOW);
      }
      break;
    }

    case 3: {  // TFT color bars hold (650 ms)
      if (stElapsed >= 650) {
        items_[itemCount_++] = {"TFT", displayReady(),
                                lastTftIdSummary_.length() ? lastTftIdSummary_ : String("240x320 OK")};
        allStage_ = 4;
        allStageStartedAt_ = now;
        allLastSubPhase_ = -1;
      }
      break;
    }

    case 4: {  // SENSORS + FLASH + BUTTONS snapshots (fast, ~30 ms total)
      String sensorSum = buildSensorSummary();
      items_[itemCount_++] = {"SENSORS", true, sensorSum};

      String flashSum;
      bool flashOk = runFlashTest(flashSum);
      items_[itemCount_++] = {"FLASH", flashOk, flashSum};

      String btnSum = buildButtonsSummary();
      items_[itemCount_++] = {"BUTTONS", true, btnSum};

      int passCount = 0;
      for (int i = 0; i < itemCount_; i++) if (items_[i].passed) passCount++;
      bool allPassed = (passCount == itemCount_);
      uint32_t totalMs = millis() - allStartedAt_;

      drawAllChecklist(totalMs);

      char sumBuf[96];
      snprintf(sumBuf, sizeof(sumBuf), "Auto-Test %d/%d PASS in %lu ms",
               passCount, itemCount_, (unsigned long)totalMs);
      finishCurrentTest(true, allPassed, String(sumBuf), ebsp);
      break;
    }
  }
}

// =============================================================================
// Live Interactive Screens & Touch Handling
// =============================================================================

void HwSelfTest::tickLiveViews() {
  uint32_t now = millis();

  if (screen_ == Screen::Menu) {
    updateMenuCountdown(false);
    return;
  }

  if (screen_ == Screen::Sensors) {
    if (now - lastSensorDrawAt_ >= 250) {
      lastSensorDrawAt_ = now;
      drawSensorsScreen(false);
    }
    return;
  }

  if (screen_ == Screen::Buttons) {
    const int pins[3] = {PIN_BTN_ACK, PIN_BTN_SOS, PIN_BOOT_BTN};
    bool changed = false;
    for (int i = 0; i < 3; i++) {
      bool raw = (digitalRead(pins[i]) == LOW);
      if (raw != btnRaw_[i]) {
        btnRaw_[i] = raw;
        btnChangedAt_[i] = now;
      }
      if (btnRaw_[i] != btnPrev_[i] && (now - btnChangedAt_[i] >= 30)) {
        btnPrev_[i] = btnRaw_[i];
        lastActivityAt_ = now;
        changed = true;
        if (btnPrev_[i]) {
          btnPressCount_[i]++;
          if (i == 2) bootHoldSince_ = now;
        } else {
          if (i == 2) bootHoldArmed_ = true;
        }
      }
    }
    if (changed) drawButtonsScreen(false);
    // Hold BOOT for 3 seconds to leave BUTTONS view cleanly.
    if (btnPrev_[2] && bootHoldArmed_ && (now - bootHoldSince_ >= 3000)) {
      screen_ = Screen::Menu;
      screenEnteredAt_ = now;
      lastActivityAt_ = now;
      drawMenuScreen();
    }
    return;
  }
}

void HwSelfTest::tickTouchUi(EbspClient& ebsp) {
  if (!displayReady()) return;
  uint32_t now = millis();
  if (now - lastTouchPollAt_ < 20) return;
  lastTouchPollAt_ = now;

  int32_t x = 0, y = 0;
  bool touching = displayLcd().getTouch(&x, &y);
  bool tap = touching && !touchDown_;
  touchDown_ = touching;

  if (touching) lastActivityAt_ = now;

  // Special continuous drawing on TOUCH pad canvas.
  if (screen_ == Screen::Touch) {
    if (touching && y >= 48 && y <= 264) {
      displayLcd().fillCircle(x, y, 3, TFT_YELLOW);
      if (abs(x - lastTouchX_) >= 2 || abs(y - lastTouchY_) >= 2) {
        lastTouchX_ = x;
        lastTouchY_ = y;
        updateTouchHeaderCoords(x, y, true);
      }
      return;
    }
    if (!tap) return;
    if (hitRect(x, y, 6, FOOT_BTN_Y, 108, FOOT_BTN_H)) {
      if (digitalRead(PIN_BOOT_BTN) == LOW) {
        startTouchCalibration();
      } else {
        drawCenterText("Giu nut BOOT + cham HIEU CHINH", W / 2, 248, 1, TFT_YELLOW, TFT_BLACK);
        Serial.println("[selftest] touch calibration requires holding BOOT button");
      }
    } else if (hitRect(x, y, 120, FOOT_BTN_Y, 50, FOOT_BTN_H)) {
      drawTouchScreen();
    } else if (hitRect(x, y, 176, FOOT_BTN_Y, 58, FOOT_BTN_H)) {
      screen_ = Screen::Menu;
      screenEnteredAt_ = now;
      drawMenuScreen();
    }
    return;
  }

  if (!tap) return;
  // Ignore taps during an actively running timed animation or right after screen switch.
  if (runningStep_ || (now - screenEnteredAt_ < 250)) return;

  if (screen_ == Screen::Menu) {
    // 2-column grid (4 rows x 2 cols)
    static constexpr int MX = 6, GX = 6, GY = 6, TW = 111, TH = 46, TOP = 34;
    const char* gridComps[8] = {
        "LED_ALL", "RGB",
        "BUZZER",  "TFT",
        "TOUCH",   "BUTTONS",
        "SENSORS", "FLASH",
    };
    for (int idx = 0; idx < 8; idx++) {
      int col = idx % 2;
      int row = idx / 2;
      int rx = MX + col * (TW + GX);
      int ry = TOP + row * (TH + GY);
      if (hitRect(x, y, rx, ry, TW, TH)) {
        startComponentTest(gridComps[idx], 1500, false, "", "", ebsp);
        return;
      }
    }
    // Bottom action row: AUTO TEST ALL (left) and THOAT (right)
    if (hitRect(x, y, 6, 244, 148, 50)) {
      startComponentTest("ALL", 3500, false, "", "", ebsp);
      return;
    }
    if (hitRect(x, y, 160, 244, 74, 50)) {
      exit(false);
      return;
    }
    return;
  }

  if (screen_ == Screen::Tft) {
    screen_ = Screen::Menu;
    screenEnteredAt_ = now;
    drawMenuScreen();
    return;
  }

  if (screen_ == Screen::Led) {
    if (hitRect(x, y, 6, 176, 52, 36)) { startComponentTest("LED_RED", 1200, false, "", "", ebsp); return; }
    if (hitRect(x, y, 64, 176, 52, 36)) { startComponentTest("LED_YELLOW", 1200, false, "", "", ebsp); return; }
    if (hitRect(x, y, 122, 176, 52, 36)) { startComponentTest("LED_GREEN", 1200, false, "", "", ebsp); return; }
    if (hitRect(x, y, 180, 176, 54, 36)) { startComponentTest("LED_ALL", 1500, false, "", "", ebsp); return; }
    if (hitRect(x, y, 6, FOOT_BTN_Y, 110, FOOT_BTN_H)) { screen_ = Screen::Menu; screenEnteredAt_ = now; drawMenuScreen(); return; }
    if (hitRect(x, y, 124, FOOT_BTN_Y, 110, FOOT_BTN_H)) { exit(false); return; }
    return;
  }

  if (screen_ == Screen::Rgb || screen_ == Screen::Buzzer || screen_ == Screen::All) {
    if (hitRect(x, y, 6, FOOT_BTN_Y, 74, FOOT_BTN_H)) {
      const char* retryComp = screen_ == Screen::Rgb ? "RGB"
                              : screen_ == Screen::Buzzer ? "BUZZER" : "ALL";
      startComponentTest(retryComp, 1500, false, "", "", ebsp);
      return;
    }
    if (hitRect(x, y, 86, FOOT_BTN_Y, 74, FOOT_BTN_H)) {
      screen_ = Screen::Menu;
      screenEnteredAt_ = now;
      drawMenuScreen();
      return;
    }
    if (hitRect(x, y, 166, FOOT_BTN_Y, 68, FOOT_BTN_H)) {
      exit(false);
      return;
    }
    return;
  }

  if (screen_ == Screen::Flash) {
    if (hitRect(x, y, 6, FOOT_BTN_Y, 110, FOOT_BTN_H)) {
      startComponentTest("FLASH", 1500, false, "", "", ebsp);
      return;
    }
    if (hitRect(x, y, 124, FOOT_BTN_Y, 110, FOOT_BTN_H)) {
      screen_ = Screen::Menu;
      screenEnteredAt_ = now;
      drawMenuScreen();
      return;
    }
    return;
  }

  if (screen_ == Screen::Buttons || screen_ == Screen::Sensors) {
    if (hitRect(x, y, 6, FOOT_BTN_Y, 110, FOOT_BTN_H)) {
      screen_ = Screen::Menu;
      screenEnteredAt_ = now;
      drawMenuScreen();
      return;
    }
    if (hitRect(x, y, 124, FOOT_BTN_Y, 110, FOOT_BTN_H)) {
      exit(false);
      return;
    }
    return;
  }
}

void HwSelfTest::tick(EbspClient& ebsp) {
  if (!active_) return;

  if (screen_ == Screen::TouchCal) {
    tickTouchCalibration();
    return;
  }

  tickTimedStep(ebsp);
  if (!active_) return;

  tickLiveViews();
  if (!active_) return;

  tickTouchUi(ebsp);
  if (!active_) return;

  // Invariant #3: Auto-exit after 60 seconds of inactivity when no timed step is mid-flight.
  if (!runningStep_ && (millis() - lastActivityAt_ >= INACTIVITY_TIMEOUT_MS)) {
    Serial.println("[selftest] inactivity timeout (60s) -> auto-exit");
    exit(false);
  }
}

// =============================================================================
// USB Serial CLI (115200 baud, non-blocking)
// =============================================================================

void HwSelfTest::printSerialHelp() const {
  Serial.println("[selftest] Commands (115200 baud):");
  Serial.println("  help          - show this help");
  Serial.println("  test led      - sequence Red -> Yellow -> Green LEDs (GPIO 4/5/6)");
  Serial.println("  test red      - pulse Red LED (GPIO 4)");
  Serial.println("  test yellow   - pulse Yellow LED (GPIO 5)");
  Serial.println("  test green    - pulse Green LED (GPIO 6)");
  Serial.println("  test rgb      - cycle onboard WS2812 RGB (GPIO 48/38)");
  Serial.println("  test buzzer   - 3 safe 100ms beeps on GPIO 15 (LOW after)");
  Serial.println("  test tft      - color bars + border grid + ILI9341 chip ID");
  Serial.println("  test touch    - interactive touch pad & calibration status");
  Serial.println("  test cal      - 4-corner touch calibration (saves NVS hwtest/touchcal)");
  Serial.println("  test buttons  - live ACK / SOS / BOOT button state monitor");
  Serial.println("  test sensors  - live KY-026 (flame) & MQ-2 (gas) mV readout (NO SOS)");
  Serial.println("  test flash    - LittleFS R/W verify + Inbox + Wi-Fi RSSI + Heap/PSRAM");
  Serial.println("  test all      - Auto-Test All (~3s) + checklist + JSON report");
  Serial.println("  test exit     - exit self-test and restore normal beacon screen");
  Serial.println("  status        - print JSON beacon status (Wi-Fi, IP, RSSI, inbox, sensors, heap)");
  Serial.println("  clear-inbox   - wipe LittleFS alert inbox & seen history for clean demo");
  Serial.println("  reboot        - safely restart ESP32-S3");
  Serial.println("  sim fire      - simulate KY-026 flame through real 5s -> 10s Admin -> CRITICAL flow");
  Serial.println("  sim gas       - simulate MQ-2 gas through real 5s -> 10s Admin -> CRITICAL flow");
  Serial.println("  sim stop      - stop active sensor simulation (tests <5s false-alarm cancel)");
  Serial.println("  wifi-setup    - open Wi-Fi Captive Portal (AEGIS-SETUP @ 192.168.4.1)");
  Serial.println("  factory-cfg   - reset NVS Wi-Fi/Server config back to secrets.h defaults");
}

void HwSelfTest::handleCliLine(const String& rawLine, EbspClient& ebsp, bool blockedByEmergency) {
  String line = rawLine;
  line.trim();
  if (line.isEmpty()) return;

  String lower = line;
  lower.toLowerCase();

  if (lower == "help" || lower == "?") {
    printSerialHelp();
    if (active_) lastActivityAt_ = millis();
    return;
  }

  if (lower == "status" || lower == "info") {
    JsonDocument doc;
    doc["deviceCode"] = netConfig.deviceCode();
    doc["wifiSsid"] = netConfig.wifiSsid();
    doc["wifiConnected"] = (WiFi.status() == WL_CONNECTED);
    doc["ip"] = (WiFi.status() == WL_CONNECTED) ? WiFi.localIP().toString() : String("");
    doc["rssiDbm"] = (WiFi.status() == WL_CONNECTED) ? (int)WiFi.RSSI() : 0;
    doc["zoneCode"] = ebsp.zoneCode();
    doc["floorNumber"] = ebsp.floorNumber();
    doc["uptimeSec"] = (uint32_t)(millis() / 1000UL);
    doc["sensorStage"] = sensors.stageName();
    doc["portalActive"] = netConfig.portalActive();
    doc["selfTestActive"] = active_;
    JsonObject details = doc["details"].to<JsonObject>();
    populateTelemetryDetails(details, false);
    Serial.print("[status] ");
    serializeJson(doc, Serial);
    Serial.println();
    return;
  }

  if (lower == "sim stop" || lower == "sim clear") {
    sensors.stopSimulation();
    return;
  }

  if (lower == "test exit" || lower == "exit") {
    exit(false);
    return;
  }

  // Enforce emergency guard BEFORE all destructive, alerting, or maintenance commands.
  if (blockedByEmergency) {
    Serial.println("[selftest] BLOCKED: active emergency alert");
    return;
  }

  if (lower == "sim fire" || lower == "sim gas") {
#ifdef AEGIS_ENABLE_SIM_CLI
    if (active_) exit(true);
    sensors.startSimulation(lower == "sim fire" ? "SENSOR_FIRE" : "SENSOR_GAS");
#else
    Serial.println("[selftest] sim commands disabled in release build (rebuild with -DAEGIS_ENABLE_SIM_CLI=1)");
#endif
    return;
  }
  if (lower == "wifi-setup" || lower == "portal") {
    if (active_) exit(true);
    wifiSetupRequested_ = true;
    Serial.println("[selftest] Opening Wi-Fi Captive Portal...");
    return;
  }
  if (lower == "factory-cfg") {
    netConfig.factoryResetNvs();
    Serial.println("[selftest] NVS network config reset to secrets.h defaults");
    return;
  }

  if (lower == "clear-inbox" || lower == "clear" || lower == "clear_inbox") {
    if (active_) exit(true);
    buzzerStop();
    digitalWrite(PIN_BUZZER, LOW);
    sensors.clearPreAlarm();
    int removed = inbox.clearAll();
    displayInvalidate();
    Serial.printf("[selftest] INBOX CLEARED (%d alert(s) removed)\n", removed);
    return;
  }

  if (lower == "reboot" || lower == "restart") {
    if (active_) exit(true);
    buzzerStop();
    digitalWrite(PIN_BUZZER, LOW);
    Serial.println("[selftest] REBOOTING ESP32-S3...");
    Serial.flush();
    ebsp.close();
    delay(150);
    ESP.restart();
    return;
  }

  if (lower == "test cal" || lower == "cal") {
    enterSelfTest(ebsp.alertSeq());
    startTouchCalibration();
    return;
  }

  if (lower == "test menu" || lower == "menu") {
    enterMenu(ebsp.alertSeq());
    return;
  }

  if (lower.startsWith("test ")) {
    String arg = lower.substring(5);
    arg.trim();
    String comp;
    if (normalizeComponent(arg, comp)) {
      if (comp == "EXIT") {
        exit(false);
      } else {
        startComponentTest(comp, 1500, false, "", "", ebsp);
      }
      return;
    }
  }

  Serial.printf("[selftest] unknown command '%s' (type 'help')\n", line.c_str());
}

void HwSelfTest::pollSerial(EbspClient& ebsp, bool blockedByEmergency) {
  while (Serial.available() > 0) {
    char c = (char)Serial.read();
    if (c == '\r' || c == '\n') {
      if (cliLen_ > 0) {
        cliBuf_[cliLen_] = '\0';
        String line(cliBuf_);
        cliLen_ = 0;
        handleCliLine(line, ebsp, blockedByEmergency);
      }
    } else if (c >= 0x20 && c <= 0x7E) {
      if (cliLen_ + 1 < CLI_BUF_CAP) cliBuf_[cliLen_++] = c;
    }
  }
}

// =============================================================================
// TFT Screens (240x320 portrait, folded ASCII Vietnamese matching display.cpp)
// =============================================================================

void HwSelfTest::drawTopBar(const char* title, uint32_t bg, bool showCountdown) {
  if (!displayReady()) return;
  LGFX& lcd = displayLcd();
  lcd.fillRect(0, 0, W, TOP_H, bg);
  if (showCountdown) {
    lcd.setTextSize(2);
    lcd.setTextColor(TFT_WHITE, bg);
    lcd.setCursor(8, 6);
    lcd.print(title);
    updateMenuCountdown(true);
  } else {
    drawCenterText(title, W / 2, 6, 2, TFT_WHITE, bg);
  }
}

void HwSelfTest::updateMenuCountdown(bool force) {
  if (!displayReady() || screen_ != Screen::Menu) return;
  uint32_t elapsed = millis() - lastActivityAt_;
  int rem = (elapsed >= INACTIVITY_TIMEOUT_MS) ? 0 : (int)((INACTIVITY_TIMEOUT_MS - elapsed + 999) / 1000);
  if (!force && rem == lastCountdownSec_) return;
  lastCountdownSec_ = rem;
  LGFX& lcd = displayLcd();
  uint32_t bg = C565(18, 52, 110);
  lcd.fillRect(194, 4, 42, 20, bg);
  lcd.setTextSize(1);
  lcd.setTextColor(C565(170, 220, 255), bg);
  lcd.setCursor(204, 10);
  lcd.printf("%2ds", rem);
}

void HwSelfTest::drawMenuScreen() {
  if (!displayReady()) return;
  LGFX& lcd = displayLcd();
  lcd.fillScreen(TFT_BLACK);
  drawTopBar("TU KIEM TRA", C565(18, 52, 110), true);

  struct Tile {
    const char* l1;
    const char* l2;
    uint32_t accent;
  };
  const Tile tiles[8] = {
      {"1.LED Do/Vang", "Xanh (GPIO 4-6)", C565(220, 65, 55)},
      {"2.LED RGB",     "WS2812 Onboard",  C565(135, 80, 230)},
      {"3.Coi Buzzer",  "3 bip an toan",   C565(235, 155, 25)},
      {"4.Man hinh",    "TFT 240x320",     C565(35, 160, 220)},
      {"5.Cam ung",     "Ve & Hieu chinh", C565(20, 175, 160)},
      {"6.Nut nhan",    "ACK / SOS / BOOT",C565(80, 145, 235)},
      {"7.Cam bien",    "Lua & Gas (mV)",  C565(230, 95, 45)},
      {"8.Flash/WiFi",  "LittleFS & RAM",  C565(55, 175, 95)},
  };

  static constexpr int MX = 6, GX = 6, GY = 6, TW = 111, TH = 46, TOP = 34;
  uint32_t cardBg = C565(22, 30, 44);
  uint32_t cardBorder = C565(65, 85, 115);

  for (int i = 0; i < 8; i++) {
    int col = i % 2;
    int row = i / 2;
    int x = MX + col * (TW + GX);
    int y = TOP + row * (TH + GY);
    lcd.fillRoundRect(x, y, TW, TH, 5, cardBg);
    lcd.drawRoundRect(x, y, TW, TH, 5, cardBorder);
    lcd.fillRect(x + 2, y + 6, 4, TH - 12, tiles[i].accent);
    lcd.setTextSize(1);
    lcd.setTextColor(TFT_WHITE, cardBg);
    lcd.setCursor(x + 10, y + 10);
    lcd.print(tiles[i].l1);
    lcd.setTextColor(C565(175, 195, 215), cardBg);
    lcd.setCursor(x + 10, y + 26);
    lcd.print(tiles[i].l2);
  }

  // Prominent bottom buttons: AUTO TEST ALL + THOAT
  uint32_t autoBg = C565(0, 145, 65);
  lcd.fillRoundRect(6, 244, 148, 50, 5, autoBg);
  lcd.drawRoundRect(6, 244, 148, 50, 5, C565(120, 240, 165));
  drawCenterText("AUTO TEST", 80, 252, 2, TFT_WHITE, autoBg);
  drawCenterText("CHAY TAT CA (~3s)", 80, 275, 1, C565(220, 255, 230), autoBg);

  drawBtn(160, 244, 74, 50, "THOAT", C565(180, 40, 40), C565(255, 130, 130), 2, TFT_WHITE);
  drawCenterText("Tu thoat sau 60s | CLI: help", W / 2, 302, 1, TFT_DARKGREY, TFT_BLACK);
}

void HwSelfTest::drawLedScreen(bool r, bool y, bool g, const char* statusText, bool fullRedraw) {
  if (!displayReady()) return;
  LGFX& lcd = displayLcd();
  if (fullRedraw) {
    lcd.fillScreen(TFT_BLACK);
    drawTopBar("TEST 3 LED ROI", C565(150, 40, 40), false);
    drawBtn(6, 176, 52, 36, "DO", C565(170, 25, 25), TFT_RED, 1);
    drawBtn(64, 176, 52, 36, "VANG", C565(170, 130, 0), TFT_YELLOW, 1);
    drawBtn(122, 176, 52, 36, "XANH", C565(15, 135, 50), TFT_GREEN, 1);
    drawBtn(180, 176, 54, 36, "3 LED", C565(35, 90, 175), C565(130, 195, 255), 1);
    drawBtn(6, FOOT_BTN_Y, 110, FOOT_BTN_H, "QUAY LAI", C565(45, 65, 95), TFT_LIGHTGREY, 1);
    drawBtn(124, FOOT_BTN_Y, 110, FOOT_BTN_H, "THOAT", C565(175, 40, 40), C565(255, 130, 130), 1);
  }

  struct LedVis { int cx; const char* lbl; const char* pin; bool on; uint32_t col; };
  LedVis v[3] = {
      {45,  "DO",   "GPIO4", r, TFT_RED},
      {120, "VANG", "GPIO5", y, TFT_YELLOW},
      {195, "XANH", "GPIO6", g, TFT_GREEN},
  };
  for (int i = 0; i < 3; i++) {
    uint32_t fill = v[i].on ? v[i].col : C565(30, 35, 42);
    lcd.fillCircle(v[i].cx, 82, 24, fill);
    lcd.drawCircle(v[i].cx, 82, 25, TFT_WHITE);
    if (fullRedraw) {
      drawCenterText(v[i].lbl, v[i].cx, 114, 1, TFT_WHITE, TFT_BLACK);
      drawCenterText(v[i].pin, v[i].cx, 128, 1, TFT_DARKGREY, TFT_BLACK);
    }
  }

  lcd.fillRect(0, 146, W, 18, TFT_BLACK);
  drawCenterText(statusText, W / 2, 150, 1, C565(140, 230, 255), TFT_BLACK);
}

void HwSelfTest::drawRgbScreen(uint8_t r, uint8_t g, uint8_t b, const char* colorLabel, bool fullRedraw) {
  if (!displayReady()) return;
  LGFX& lcd = displayLcd();
  if (fullRedraw) {
    lcd.fillScreen(TFT_BLACK);
    drawTopBar("TEST LED RGB", C565(95, 40, 165), false);
    drawCenterText("WS2812 GPIO 48 & GPIO 38", W / 2, 214, 1, TFT_DARKGREY, TFT_BLACK);
    drawBtn(6, FOOT_BTN_Y, 74, FOOT_BTN_H, "CHAY LAI", C565(0, 130, 65), TFT_GREEN, 1);
    drawBtn(86, FOOT_BTN_Y, 74, FOOT_BTN_H, "MENU", C565(45, 65, 95), TFT_LIGHTGREY, 1);
    drawBtn(166, FOOT_BTN_Y, 68, FOOT_BTN_H, "THOAT", C565(175, 40, 40), C565(255, 130, 130), 1);
  }

  uint32_t sw = C565(r, g, b);
  lcd.fillRoundRect(40, 56, 160, 110, 10, sw);
  lcd.drawRoundRect(40, 56, 160, 110, 10, TFT_WHITE);

  lcd.fillRect(0, 178, W, 28, TFT_BLACK);
  drawCenterText(colorLabel, W / 2, 184, 2, TFT_WHITE, TFT_BLACK);
}

void HwSelfTest::drawBuzzerScreen(const char* statusText, bool activeNow, bool fullRedraw) {
  if (!displayReady()) return;
  LGFX& lcd = displayLcd();
  if (fullRedraw) {
    lcd.fillScreen(TFT_BLACK);
    drawTopBar("TEST COI BUZZER", C565(180, 100, 0), false);
    drawCenterText("GPIO 15 (S8050) - Tu dong tat LOW", W / 2, 198, 1, TFT_DARKGREY, TFT_BLACK);
    drawBtn(6, FOOT_BTN_Y, 74, FOOT_BTN_H, "KEU LAI", C565(185, 110, 0), TFT_YELLOW, 1);
    drawBtn(86, FOOT_BTN_Y, 74, FOOT_BTN_H, "MENU", C565(45, 65, 95), TFT_LIGHTGREY, 1);
    drawBtn(166, FOOT_BTN_Y, 68, FOOT_BTN_H, "THOAT", C565(175, 40, 40), C565(255, 130, 130), 1);
  }

  uint32_t ringCol = activeNow ? C565(245, 165, 0) : C565(35, 45, 58);
  lcd.fillCircle(W / 2, 112, 42, ringCol);
  lcd.drawCircle(W / 2, 112, 44, TFT_WHITE);
  drawCenterText(activeNow ? "BEEP!" : "LOW", W / 2, 104, 2,
                 activeNow ? TFT_BLACK : TFT_GREEN, ringCol);

  lcd.fillRect(0, 168, W, 20, TFT_BLACK);
  drawCenterText(statusText, W / 2, 174, 1, TFT_YELLOW, TFT_BLACK);
}

void HwSelfTest::drawTftPattern(const String& idText) {
  if (!displayReady()) return;
  LGFX& lcd = displayLcd();
  const uint32_t bars[5] = {TFT_RED, TFT_GREEN, TFT_BLUE, TFT_WHITE, TFT_BLACK};
  int bw = W / 5;  // 48 px each
  for (int i = 0; i < 5; i++) {
    lcd.fillRect(i * bw, 0, bw, H, bars[i]);
  }
  // Diagnostic border + pixel grid
  lcd.drawRect(0, 0, W, H, TFT_WHITE);
  lcd.drawRect(2, 2, W - 4, H - 4, TFT_YELLOW);
  for (int gx = bw; gx < W; gx += bw) lcd.drawFastVLine(gx, 0, H, C565(140, 140, 140));
  for (int gy = 40; gy < H; gy += 40) lcd.drawFastHLine(0, gy, W, C565(140, 140, 140));

  // Center info badge
  lcd.fillRoundRect(16, 116, W - 32, 88, 6, TFT_BLACK);
  lcd.drawRoundRect(16, 116, W - 32, 88, 6, TFT_WHITE);
  drawCenterText("TFT TEST PASS", W / 2, 126, 2, TFT_GREEN, TFT_BLACK);
  drawCenterText(idText, W / 2, 152, 1, TFT_WHITE, TFT_BLACK);
  drawCenterText("Do | XanhLa | Xanh | Trang | Den", W / 2, 170, 1, C565(180, 210, 240), TFT_BLACK);
  drawCenterText("Cham man hinh de quay lai", W / 2, 186, 1, TFT_YELLOW, TFT_BLACK);
}

void HwSelfTest::drawTouchScreen() {
  if (!displayReady()) return;
  LGFX& lcd = displayLcd();
  lcd.fillScreen(TFT_BLACK);
  drawTopBar("TEST CAM UNG", C565(15, 125, 120), false);

  lastTouchX_ = -1;
  lastTouchY_ = -1;
  updateTouchHeaderCoords(-1, -1, false);

  lcd.drawRect(4, 46, W - 8, 222, C565(80, 160, 160));
  drawCenterText("Cham/ve trong khung nay", W / 2, 150, 1, TFT_DARKGREY, TFT_BLACK);

  drawBtn(6, FOOT_BTN_Y, 108, FOOT_BTN_H, "HIEU CHINH", C565(195, 105, 0), TFT_YELLOW, 1);
  drawBtn(120, FOOT_BTN_Y, 50, FOOT_BTN_H, "XOA", C565(60, 70, 85), TFT_LIGHTGREY, 1);
  drawBtn(176, FOOT_BTN_Y, 58, FOOT_BTN_H, "QUAY LAI", C565(45, 65, 95), TFT_WHITE, 1);
}

void HwSelfTest::updateTouchHeaderCoords(int32_t x, int32_t y, bool touching) {
  if (!displayReady()) return;
  LGFX& lcd = displayLcd();
  lcd.fillRect(0, TOP_H, W, 16, C565(16, 24, 34));
  lcd.setTextSize(1);
  lcd.setTextColor(TFT_CYAN, C565(16, 24, 34));
  lcd.setCursor(8, TOP_H + 4);
  if (touching) lcd.printf("X:%3ld  Y:%3ld", (long)x, (long)y);
  else lcd.print("X:---  Y:---");

  lcd.setCursor(138, TOP_H + 4);
  lcd.setTextColor(displayTouchCalibrated() ? TFT_GREEN : TFT_YELLOW, C565(16, 24, 34));
  lcd.print(displayTouchCalibrated() ? "Cal: NVS OK" : "Cal: Mac dinh");
}

void HwSelfTest::drawButtonsScreen(bool forceFull) {
  if (!displayReady()) return;
  LGFX& lcd = displayLcd();
  if (forceFull) {
    lcd.fillScreen(TFT_BLACK);
    drawTopBar("TEST 3 NUT NHAN", C565(40, 85, 165), false);
    drawCenterText("Giu BOOT 3s hoac cham QUAY LAI", W / 2, 250, 1, TFT_DARKGREY, TFT_BLACK);
    drawBtn(6, FOOT_BTN_Y, 110, FOOT_BTN_H, "QUAY LAI", C565(45, 65, 95), TFT_LIGHTGREY, 1);
    drawBtn(124, FOOT_BTN_Y, 110, FOOT_BTN_H, "THOAT", C565(175, 40, 40), C565(255, 130, 130), 1);
  }

  struct BtnInfo { const char* name; const char* gpio; uint32_t hiBg; };
  const BtnInfo info[3] = {
      {"NUT ACK",  "GPIO 7",  C565(0, 145, 65)},
      {"NUT SOS",  "GPIO 18", C565(195, 35, 35)},
      {"NUT BOOT", "GPIO 0",  C565(0, 125, 165)},
  };

  for (int i = 0; i < 3; i++) {
    int y = 40 + i * 66;
    bool down = btnPrev_[i];
    uint32_t bg = down ? info[i].hiBg : C565(24, 32, 46);
    uint32_t bd = down ? TFT_WHITE : C565(75, 95, 125);
    lcd.fillRoundRect(10, y, W - 20, 56, 6, bg);
    lcd.drawRoundRect(10, y, W - 20, 56, 6, bd);
    lcd.setTextSize(2);
    lcd.setTextColor(TFT_WHITE, bg);
    lcd.setCursor(20, y + 8);
    lcd.print(info[i].name);
    lcd.setTextSize(1);
    lcd.setTextColor(C565(195, 215, 235), bg);
    lcd.setCursor(20, y + 32);
    lcd.printf("%s  |  So lan bam: %lu", info[i].gpio, (unsigned long)btnPressCount_[i]);

    lcd.setTextSize(2);
    lcd.setTextColor(down ? TFT_YELLOW : TFT_DARKGREY, bg);
    lcd.setCursor(164, y + 18);
    lcd.print(down ? "NHAN" : "THA ");
  }
}

void HwSelfTest::drawSensorsScreen(bool forceFull) {
  if (!displayReady()) return;
  LGFX& lcd = displayLcd();
  if (forceFull) {
    lcd.fillScreen(TFT_BLACK);
    drawTopBar("CAM BIEN (NO SOS)", C565(175, 70, 20), false);
    drawBtn(6, FOOT_BTN_Y, 110, FOOT_BTN_H, "QUAY LAI", C565(45, 65, 95), TFT_LIGHTGREY, 1);
    drawBtn(124, FOOT_BTN_Y, 110, FOOT_BTN_H, "THOAT", C565(175, 40, 40), C565(255, 130, 130), 1);
  }

  int kyDo = sensors.readKy026Do();
  int kyAo = sensors.readKy026AoMv();
  int mqAo = sensors.readMq2AoMv();
  int mqBase = sensors.mq2BaselineMv();
  int mqDelta = sensors.mq2Calibrated() ? (mqAo - mqBase) : 0;

  // KY-026 card
  bool flame = (kyDo == LOW);
  uint32_t c1Bg = flame ? C565(95, 15, 15) : C565(20, 30, 42);
  lcd.fillRoundRect(8, 36, W - 16, 98, 6, c1Bg);
  lcd.drawRoundRect(8, 36, W - 16, 98, 6, flame ? TFT_RED : C565(75, 105, 135));
  lcd.setTextSize(2);
  lcd.setTextColor(TFT_ORANGE, c1Bg);
  lcd.setCursor(16, 44);
  lcd.print("KY-026 (LUA)");

  lcd.setTextSize(1);
  lcd.setTextColor(flame ? TFT_YELLOW : TFT_GREEN, c1Bg);
  lcd.setCursor(16, 68);
  lcd.printf("DO (GPIO 14): %s", flame ? "LOW (PHAT HIEN LUA!)" : "HIGH (An toan)");

  lcd.setTextColor(TFT_WHITE, c1Bg);
  lcd.setCursor(16, 86);
  lcd.printf("AO (GPIO 2) : %4d mV", kyAo);

  int bar1 = constrain((kyAo * 196) / 3300, 0, 196);
  lcd.drawRect(16, 104, 200, 16, TFT_LIGHTGREY);
  lcd.fillRect(18, 106, bar1, 12, flame ? TFT_RED : TFT_CYAN);

  // MQ-2 card
  bool highGas = sensors.mq2Available() && (mqAo >= sensors.mq2TriggerMv());
  uint32_t c2Bg = highGas ? C565(95, 45, 0) : C565(20, 30, 42);
  lcd.fillRoundRect(8, 144, W - 16, 118, 6, c2Bg);
  lcd.drawRoundRect(8, 144, W - 16, 118, 6, highGas ? TFT_YELLOW : C565(75, 105, 135));
  lcd.setTextSize(2);
  lcd.setTextColor(C565(130, 225, 255), c2Bg);
  lcd.setCursor(16, 152);
  lcd.print("MQ-2 (KHI/KHOI)");

  lcd.setTextSize(1);
  lcd.setTextColor(TFT_WHITE, c2Bg);
  lcd.setCursor(16, 176);
  lcd.printf("AO (GPIO 1) : %4d mV", mqAo);
  lcd.setCursor(16, 192);
  lcd.printf("Nen (Base)  : %4d mV", mqBase);
  lcd.setTextColor(highGas ? TFT_YELLOW : TFT_GREEN, c2Bg);
  lcd.setCursor(16, 208);
  lcd.printf("Nguong: >=%4d mV (delta %+d)", sensors.mq2TriggerMv(), mqDelta);

  const char* mqSt = !sensors.mq2Calibrated() ? "Dang hieu chuan 15s..."
                     : !sensors.mq2Available() ? "Chua san sang"
                     : highGas ? "VUOT NGUONG (TEST ONLY)" : "SAN SANG (An toan)";
  lcd.setTextColor(C565(200, 220, 240), c2Bg);
  lcd.setCursor(16, 226);
  lcd.printf("Status: %s", mqSt);

  lcd.setTextColor(TFT_DARKGREY, c2Bg);
  lcd.setCursor(16, 244);
  lcd.print("Che do chan doan: KHONG gui SOS");
}

void HwSelfTest::drawFlashScreen(const String& /*summary*/) {
  if (!displayReady()) return;
  LGFX& lcd = displayLcd();
  lcd.fillScreen(TFT_BLACK);
  drawTopBar("FLASH & HE THONG", C565(25, 125, 65), false);

  uint32_t freeBytes = (lastFlashTotal_ >= lastFlashUsed_) ? (lastFlashTotal_ - lastFlashUsed_) : 0;
  bool wifiOk = (WiFi.status() == WL_CONNECTED);

  uint32_t bg = C565(18, 26, 38);
  lcd.fillRoundRect(8, 36, W - 16, 226, 6, bg);
  lcd.drawRoundRect(8, 36, W - 16, 226, 6, lastFlashOk_ ? TFT_GREEN : TFT_RED);

  lcd.setTextSize(2);
  lcd.setTextColor(lastFlashOk_ ? TFT_GREEN : TFT_RED, bg);
  lcd.setCursor(16, 46);
  lcd.print(lastFlashOk_ ? "LittleFS: PASS" : "LittleFS: FAIL");

  lcd.setTextSize(1);
  lcd.setTextColor(TFT_WHITE, bg);
  int y = 76;
  lcd.setCursor(16, y);      lcd.printf("Tong Flash : %lu KB", (unsigned long)(lastFlashTotal_ / 1024));
  lcd.setCursor(16, y + 18); lcd.printf("Da dung    : %lu KB", (unsigned long)(lastFlashUsed_ / 1024));
  lcd.setCursor(16, y + 36); lcd.printf("Con trong  : %lu KB", (unsigned long)(freeBytes / 1024));
  lcd.setCursor(16, y + 54); lcd.printf("Inbox luu  : %d / %d canh bao", inbox.count(), Inbox::CAPACITY);

  lcd.setTextColor(wifiOk ? C565(120, 235, 160) : TFT_YELLOW, bg);
  lcd.setCursor(16, y + 78);
  if (wifiOk) {
    lcd.printf("Wi-Fi IP   : %s", WiFi.localIP().toString().c_str());
    lcd.setCursor(16, y + 96);
    lcd.printf("RSSI       : %d dBm", (int)WiFi.RSSI());
  } else {
    lcd.print("Wi-Fi      : Chua ket noi");
    lcd.setCursor(16, y + 96);
    lcd.print("RSSI       : 0 dBm");
  }

  lcd.setTextColor(C565(150, 215, 255), bg);
  lcd.setCursor(16, y + 120); lcd.printf("Free Heap  : %lu KB", (unsigned long)(ESP.getFreeHeap() / 1024));
  lcd.setCursor(16, y + 138); lcd.printf("Free PSRAM : %lu KB", (unsigned long)(ESP.getFreePsram() / 1024));
  lcd.setCursor(16, y + 156); lcd.printf("Touch Cal  : %s", displayTouchCalibrated() ? "NVS OK" : "Default");

  drawBtn(6, FOOT_BTN_Y, 110, FOOT_BTN_H, "KIEM TRA LAI", C565(0, 130, 65), TFT_GREEN, 1);
  drawBtn(124, FOOT_BTN_Y, 110, FOOT_BTN_H, "QUAY LAI", C565(45, 65, 95), TFT_LIGHTGREY, 1);
}

void HwSelfTest::drawAllProgress(int stageIdx, const char* label) {
  if (!displayReady()) return;
  LGFX& lcd = displayLcd();
  lcd.fillScreen(TFT_BLACK);
  drawTopBar("AUTO-TEST ALL", C565(0, 115, 65), false);

  char stepHdr[24];
  snprintf(stepHdr, sizeof(stepHdr), "BUOC %d / 7", stageIdx + 1);
  drawCenterText(stepHdr, W / 2, 90, 2, TFT_YELLOW, TFT_BLACK);
  drawCenterText(label, W / 2, 122, 1, TFT_WHITE, TFT_BLACK);

  int pct = ((stageIdx + 1) * 100) / 7;
  int bw = (pct * 200) / 100;
  lcd.drawRect(20, 162, 200, 20, TFT_WHITE);
  lcd.fillRect(22, 164, bw, 16, TFT_GREEN);
  drawCenterText("Khong phat SOS trong che do test", W / 2, 208, 1, TFT_DARKGREY, TFT_BLACK);
}

void HwSelfTest::drawAllChecklist(uint32_t elapsedMs) {
  if (!displayReady()) return;
  LGFX& lcd = displayLcd();
  lcd.fillScreen(TFT_BLACK);

  int passCount = 0;
  for (int i = 0; i < itemCount_; i++) if (items_[i].passed) passCount++;
  bool allOk = (passCount == itemCount_);

  drawTopBar("KET QUA AUTO-TEST", allOk ? C565(0, 130, 55) : C565(180, 35, 35), false);

  char hdr[48];
  snprintf(hdr, sizeof(hdr), "%d/%d PASS  (%.1fs)", passCount, itemCount_, elapsedMs / 1000.0f);
  drawCenterText(hdr, W / 2, 36, 2, allOk ? TFT_GREEN : TFT_RED, TFT_BLACK);

  int y = 64;
  for (int i = 0; i < itemCount_ && i < 7; i++) {
    uint32_t rowBg = (i % 2 == 0) ? C565(18, 24, 34) : C565(12, 16, 24);
    lcd.fillRect(6, y, W - 12, 26, rowBg);
    lcd.setTextSize(1);
    lcd.setTextColor(items_[i].passed ? TFT_GREEN : TFT_RED, rowBg);
    lcd.setCursor(10, y + 4);
    lcd.print(items_[i].passed ? "[OK]" : "[NO]");

    lcd.setTextColor(TFT_WHITE, rowBg);
    lcd.setCursor(38, y + 4);
    lcd.print(items_[i].component);

    // Compact detail line clipped cleanly to width
    String detail = items_[i].summary;
    if (detail.length() > 36) detail = detail.substring(0, 33) + "...";
    lcd.setTextColor(C565(175, 195, 215), rowBg);
    lcd.setCursor(10, y + 15);
    lcd.print(detail);
    y += 28;
  }

  drawBtn(6, FOOT_BTN_Y, 74, FOOT_BTN_H, "CHAY LAI", C565(0, 130, 65), TFT_GREEN, 1);
  drawBtn(86, FOOT_BTN_Y, 74, FOOT_BTN_H, "MENU", C565(45, 65, 95), TFT_LIGHTGREY, 1);
  drawBtn(166, FOOT_BTN_Y, 68, FOOT_BTN_H, "THOAT", C565(175, 40, 40), C565(255, 130, 130), 1);
}
