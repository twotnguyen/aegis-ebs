#include "sensors.h"
#include "pins.h"

SensorManager sensors;

static constexpr uint32_t MQ2_MIN_CALIB_SAMPLES = 20;

void SensorManager::begin() {
  pinMode(PIN_KY026_DO, INPUT_PULLUP);
  analogReadResolution(12);
  analogSetPinAttenuation(PIN_KY026_AO, ADC_11db);
  analogSetPinAttenuation(PIN_MQ2_AO, ADC_11db);

  uint32_t now = millis();
  lastPollAt_ = now;
  mq2CalibStartAt_ = now;
  mq2CalibSumMv_ = 0;
  mq2CalibSamples_ = 0;
  mq2Calibrated_ = false;
  mq2Available_ = false;
  mq2BaselineMv_ = 0;

  fireTracking_ = false;
  fireTriggeredOnce_ = false;
  gasTracking_ = false;
  gasTriggeredOnce_ = false;
  preAlarmActive_ = false;
  preAlarmSilenced_ = false;
  preAlarmId_ = 0;

  Serial.printf("[sensor] KY-026 (DO=%d PULLUP, AO=%d) ready; MQ-2 (AO=%d) calibrating %lu s...\n",
                PIN_KY026_DO, PIN_KY026_AO, PIN_MQ2_AO, (unsigned long)(MQ2_CALIB_MS / 1000));
}

int SensorManager::readMq2Mv() const {
  int sum = 0;
  for (int i = 0; i < 4; i++) sum += analogReadMilliVolts(PIN_MQ2_AO);
  return sum / 4;
}

int SensorManager::readKy026Do() const {
  return digitalRead(PIN_KY026_DO);
}

int SensorManager::readKy026AoMv() const {
  int sum = 0;
  for (int i = 0; i < 4; i++) sum += analogReadMilliVolts(PIN_KY026_AO);
  return sum / 4;
}

int SensorManager::readMq2AoMv() const {
  return readMq2Mv();
}

void SensorManager::resetTracking() {
  fireTracking_ = false;
  gasTracking_ = false;
}

void SensorManager::setDiagnosticMode(bool enabled) {
  diagnosticMode_ = enabled;
  resetTracking();
}

void SensorManager::activatePreAlarm(const char* kind, const String& detail, uint32_t now) {
  preAlarmActive_ = true;
  preAlarmSilenced_ = false;
  preAlarmStartedAt_ = now;
  preAlarmId_++;
  preAlarmKind_ = kind;
  preAlarmDetail_ = detail;
}

void SensorManager::silencePreAlarm() {
  if (!preAlarmActive_ || preAlarmSilenced_) return;
  preAlarmSilenced_ = true;
  Serial.println("[sensor] Local Pre-Alarm silenced locally via ACK");
}

void SensorManager::clearPreAlarm() {
  if (!preAlarmActive_) return;
  preAlarmActive_ = false;
  preAlarmSilenced_ = false;
  preAlarmKind_ = "";
  preAlarmDetail_ = "";
  Serial.println("[sensor] Local Pre-Alarm cleared");
}

String SensorManager::statusSummary() const {
  if (!mq2Calibrated_) return "KY026:OK MQ2:hieu chuan...";
  if (!mq2Available_) return "KY026:OK MQ2:chua noi";
  return "KY026:OK MQ2:" + String(mq2BaselineMv_) + "mV";
}

SensorTrigger SensorManager::poll() {
  SensorTrigger trig;
  if (diagnosticMode_) {
    resetTracking();
    return trig;
  }
  uint32_t now = millis();
  if (now - lastPollAt_ < POLL_INTERVAL_MS) return trig;
  lastPollAt_ = now;

  // Tự động đóng Local Pre-Alarm sau 60 giây nếu không có kích hoạt mới.
  if (preAlarmActive_ && (now - preAlarmStartedAt_ >= PREALARM_TIMEOUT_MS)) {
    Serial.println("[sensor] Local Pre-Alarm timed out after 60 s");
    clearPreAlarm();
  }

  // 1) KY-026 cảm biến lửa: DO == LOW liên tục >= 800 ms (INPUT_PULLUP -> an toàn khi rút dây).
  bool fireLow = (digitalRead(PIN_KY026_DO) == LOW);
  if (fireLow) {
    if (!fireTracking_) {
      fireTracking_ = true;
      fireLowSince_ = now;
    } else if (now - fireLowSince_ >= KY026_SUSTAIN_MS) {
      bool cooled = !fireTriggeredOnce_ || (now - fireLastTriggerAt_ >= COOLDOWN_MS);
      if (cooled) {
        int aoRaw = analogRead(PIN_KY026_AO);
        int aoMv = analogReadMilliVolts(PIN_KY026_AO);
        fireTriggeredOnce_ = true;
        fireLastTriggerAt_ = now;
        fireTracking_ = false;

        char detailBuf[64];
        snprintf(detailBuf, sizeof(detailBuf), "KY-026: DO=LOW >=800ms, AO=%d (%d mV)", aoRaw, aoMv);
        char noteBuf[160];
        snprintf(noteBuf, sizeof(noteBuf),
                 "Cảm biến lửa KY-026 phát hiện lửa (DO=LOW >=800ms, AO=%d / %d mV)", aoRaw, aoMv);

        activatePreAlarm("SENSOR_FIRE", String(detailBuf), now);
        trig.fired = true;
        trig.kind = "SENSOR_FIRE";
        trig.note = String(noteBuf);
        trig.detail = String(detailBuf);
        Serial.printf("[sensor] FIRE TRIGGERED: %s -> Local Pre-Alarm + SOS\n", detailBuf);
        return trig;
      }
    }
  } else {
    fireTracking_ = false;
  }

  // 2) MQ-2 cảm biến khí/khói: 15s đầu lấy nền không khí sạch, yêu cầu baseline >= 80 mV.
  int currentMv = readMq2Mv();
  if (!mq2Calibrated_) {
    mq2CalibSumMv_ += (uint64_t)currentMv;
    mq2CalibSamples_++;
    if ((now - mq2CalibStartAt_ >= MQ2_CALIB_MS) && (mq2CalibSamples_ >= MQ2_MIN_CALIB_SAMPLES)) {
      mq2BaselineMv_ = (int)(mq2CalibSumMv_ / mq2CalibSamples_);
      mq2Calibrated_ = true;
      mq2Available_ = (mq2BaselineMv_ >= MQ2_MIN_BASELINE_MV);
      if (mq2Available_) {
        Serial.printf("[sensor] MQ-2 calibrated: baseline=%d mV, trigger>=%d mV (+%d mV, %lu ms)\n",
                      mq2BaselineMv_, mq2BaselineMv_ + MQ2_DELTA_MV, MQ2_DELTA_MV,
                      (unsigned long)MQ2_SUSTAIN_MS);
      } else {
        Serial.printf("[sensor] MQ-2 not detected (baseline=%d mV < %d mV) - disabled\n",
                      mq2BaselineMv_, MQ2_MIN_BASELINE_MV);
      }
    }
    return trig;
  }

  if (!mq2Available_) return trig;

  int thresholdMv = mq2BaselineMv_ + MQ2_DELTA_MV;
  if (currentMv >= thresholdMv) {
    if (!gasTracking_) {
      gasTracking_ = true;
      gasHighSince_ = now;
    } else if (now - gasHighSince_ >= MQ2_SUSTAIN_MS) {
      bool cooled = !gasTriggeredOnce_ || (now - gasLastTriggerAt_ >= COOLDOWN_MS);
      if (cooled) {
        int deltaMv = currentMv - mq2BaselineMv_;
        gasTriggeredOnce_ = true;
        gasLastTriggerAt_ = now;
        gasTracking_ = false;

        char detailBuf[72];
        snprintf(detailBuf, sizeof(detailBuf), "MQ-2: %d mV (nen %d mV, +%d mV)", currentMv,
                 mq2BaselineMv_, deltaMv);
        char noteBuf[160];
        snprintf(noteBuf, sizeof(noteBuf),
                 "Cảm biến khí/khói MQ-2 vượt ngưỡng (%d mV, nền %d mV, +%d mV >=1500ms)",
                 currentMv, mq2BaselineMv_, deltaMv);

        activatePreAlarm("SENSOR_GAS", String(detailBuf), now);
        trig.fired = true;
        trig.kind = "SENSOR_GAS";
        trig.note = String(noteBuf);
        trig.detail = String(detailBuf);
        Serial.printf("[sensor] GAS TRIGGERED: %s -> Local Pre-Alarm + SOS\n", detailBuf);
        return trig;
      }
    }
  } else {
    gasTracking_ = false;
  }

  return trig;
}
