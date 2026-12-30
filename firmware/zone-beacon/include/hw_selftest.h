#pragma once
#include <Arduino.h>
#include <ArduinoJson.h>
#include "ebsp_client.h"

// Integrated Hardware Component Self-Test for AEGIS Zone Beacon (ESP32-S3 N16R8).
// Supports 3 control paths:
//   1) On-board 2.4" TFT touchscreen 2-column menu (enter via [TEST] pill or ACK+SOS 2s hold)
//   2) USB Serial CLI at 115200 baud (non-blocking line reader)
//   3) Remote EBSP/2.0 TLS DEVICE_HW_TEST -> DEVICE_HW_TEST_RESULT
//
// Safety invariants:
//   - Alert-Preempt: abortForAlert() immediately turns buzzer LOW, restores LEDs/TFT, and yields.
//   - No Fake SOS: sensors.setDiagnosticMode(true) while active so sensors.poll() never fires SOS.
//   - Auto-Exit: returns to normal idle screen after 60 seconds of inactivity, buzzer always LOW.
class HwSelfTest {
 public:
  static constexpr uint32_t INACTIVITY_TIMEOUT_MS = 60000;

  void begin();
  bool active() const { return active_; }
  // True while a timed hardware animation/beep step is actively executing.
  bool isTimedActionRunning() const { return active_ && runningStep_; }
  uint32_t enterAlertSeq() const { return enterAlertSeq_; }

  // Enter interactive 2-column touchscreen menu from idle screen.
  void enterMenu(uint32_t currentAlertSeq);

  // Handle remote EBSP/2.0 DEVICE_HW_TEST frame.
  // If blockedByEmergency is true, refuses immediately with ok:false, passed:false.
  void handleRemoteRequest(const HwTestRequest& req, EbspClient& ebsp, bool blockedByEmergency);

  // Non-blocking USB Serial CLI (115200 baud). Call every loop().
  void pollSerial(EbspClient& ebsp, bool blockedByEmergency);

  // Advance timed tests, live sensor/button views, touchscreen UI, and 60s timeout.
  // Call every loop() while active().
  void tick(EbspClient& ebsp);

  // Cleanly exit self-test: forces buzzer LOW, clears test LEDs, restores normal display.
  void exit(bool silent = false);

  // Immediate Alert-Preempt abort when an active unacked ALERT_PUSH arrives.
  void abortForAlert(EbspClient& ebsp);

  // Returns true once after exit()/abortForAlert() so main.cpp can re-sync button states.
  bool consumeJustExited();
  // Returns true once when Serial CLI (`wifi-setup`) requests opening the Wi-Fi Captive Portal.
  bool consumeWifiSetupRequested();

 private:
  enum class Screen {
    Menu,
    Led,
    Rgb,
    Buzzer,
    Tft,
    Touch,
    TouchCal,
    Buttons,
    Sensors,
    Flash,
    All,
  };

  struct TestItemResult {
    String component;
    bool passed = false;
    String summary;
  };

  static constexpr int MAX_ITEMS = 8;

  bool normalizeComponent(const String& raw, String& outCanonical) const;
  void enterSelfTest(uint32_t currentAlertSeq);
  void startComponentTest(const String& comp, uint32_t durationMs, bool fromRemote,
                          const String& testId, const String& corrId, EbspClient& ebsp);
  void finishCurrentTest(bool ok, bool passed, const String& summary, EbspClient& ebsp);
  void sendImmediateRefusal(const HwTestRequest& req, const String& canonicalComp,
                            const char* summary, EbspClient& ebsp);
  void populateTelemetryDetails(JsonObject details, bool includeItems);
  void printSerialHelp() const;
  void handleCliLine(const String& line, EbspClient& ebsp, bool blockedByEmergency);

  // Hardware test helpers
  bool runFlashTest(String& outSummary);
  void startTouchCalibration();
  void tickTouchCalibration();
  void drawTouchCalTarget(int cornerIdx, uint32_t fg);
  String readTftIdSummary();
  String buildSensorSummary();
  String buildButtonsSummary();

  // Drawing helpers (single LGFX via displayLcd())
  void drawTopBar(const char* title, uint32_t bg, bool showCountdown = false);
  void drawMenuScreen();
  void updateMenuCountdown(bool force = false);
  void drawLedScreen(bool r, bool y, bool g, const char* statusText, bool fullRedraw = true);
  void drawRgbScreen(uint8_t r, uint8_t g, uint8_t b, const char* colorLabel, bool fullRedraw = true);
  void drawBuzzerScreen(const char* statusText, bool activeNow, bool fullRedraw = true);
  void drawTftPattern(const String& idText);
  void drawTouchScreen();
  void updateTouchHeaderCoords(int32_t x, int32_t y, bool touching);
  void drawButtonsScreen(bool forceFull);
  void drawSensorsScreen(bool forceFull);
  void drawFlashScreen(const String& summary);
  void drawAllProgress(int stageIdx, const char* label);
  void drawAllChecklist(uint32_t elapsedMs);

  // Interactive handlers
  void tickTimedStep(EbspClient& ebsp);
  void tickAllPipeline(EbspClient& ebsp);
  void tickLiveViews();
  void tickTouchUi(EbspClient& ebsp);

  bool active_ = false;
  bool justExited_ = false;
  bool wifiSetupRequested_ = false;
  Screen screen_ = Screen::Menu;
  uint32_t enterAlertSeq_ = 0;
  uint32_t lastActivityAt_ = 0;
  uint32_t screenEnteredAt_ = 0;
  int lastCountdownSec_ = -1;

  // Active timed test state
  bool runningStep_ = false;
  String activeComp_;
  uint32_t stepStartedAt_ = 0;
  uint32_t stepDurationMs_ = 1200;
  int lastSubPhase_ = -1;

  // Auto-Test ALL pipeline state
  bool runningAll_ = false;
  int allStage_ = 0;
  uint32_t allStartedAt_ = 0;
  uint32_t allStageStartedAt_ = 0;
  int allLastSubPhase_ = -1;

  // Remote EBSP request tracking
  bool remotePending_ = false;
  String remoteTestId_;
  String remoteCorrId_;

  // Results & cached telemetry
  TestItemResult items_[MAX_ITEMS];
  int itemCount_ = 0;
  bool lastFlashOk_ = false;
  uint32_t lastFlashUsed_ = 0;
  uint32_t lastFlashTotal_ = 0;
  String lastTftIdSummary_;

  // Live BUTTONS screen state
  bool btnPrev_[3] = {false, false, false};
  bool btnRaw_[3] = {false, false, false};
  uint32_t btnChangedAt_[3] = {0, 0, 0};
  uint32_t btnPressCount_[3] = {0, 0, 0};
  uint32_t bootHoldSince_ = 0;
  bool bootHoldArmed_ = false;

  // Live SENSORS screen refresh cadence
  uint32_t lastSensorDrawAt_ = 0;

  // Touch UI polling state
  bool touchDown_ = false;
  uint32_t lastTouchPollAt_ = 0;
  int32_t lastTouchX_ = -1;
  int32_t lastTouchY_ = -1;

  // Non-blocking 4-corner touch calibration state (never blocks loop / Alert-Preempt)
  static constexpr uint32_t TOUCH_CAL_TIMEOUT_MS = 25000;
  int calCorner_ = 0;
  int calSamples_ = 0;
  uint32_t calSumX_ = 0;
  uint32_t calSumY_ = 0;
  uint16_t calBuf_[8] = {0};
  uint32_t calStartedAt_ = 0;
  uint32_t calCornerReadyAt_ = 0;
  bool calWaitRelease_ = false;
  uint8_t calSavedRot_ = 0;

  // Non-blocking Serial CLI line buffer
  static constexpr size_t CLI_BUF_CAP = 96;
  char cliBuf_[CLI_BUF_CAP];
  size_t cliLen_ = 0;
};

extern HwSelfTest hwSelfTest;
