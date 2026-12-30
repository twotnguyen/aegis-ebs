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
  ky026CalibStartAt_ = now;
  ky026CalibSumMv_ = 0;
  ky026CalibSamples_ = 0;
  ky026Calibrated_ = false;
  ky026BaselineMv_ = 0;
  mq2CalibStartAt_ = now;
  mq2CalibSumMv_ = 0;
  mq2CalibSamples_ = 0;
  mq2Calibrated_ = false;
  mq2Available_ = false;
  mq2BaselineMv_ = 0;
  mq2LastDecayAt_ = now;

  fireTracking_ = false;
  fireTriggeredOnce_ = false;
  fireCooldownMs_ = COOLDOWN_MS;
  gasTracking_ = false;
  gasTriggeredOnce_ = false;
  gasCooldownMs_ = COOLDOWN_MS;
  simKind_ = "";
  stage_ = SensorStage::Idle;
  localSilenced_ = false;
  eventSeq_ = 0;
  verifyElapsedMs_ = 0;

  Serial.printf("[sensor] KY-026 (DO=%d PULLUP, AO=%d, sustain %lus) ready; MQ-2 (AO=%d, sustain %lus) calibrating %lus...\n",
                PIN_KY026_DO, PIN_KY026_AO, (unsigned long)(KY026_SUSTAIN_MS / 1000),
                PIN_MQ2_AO, (unsigned long)(MQ2_SUSTAIN_MS / 1000),
                (unsigned long)(MQ2_CALIB_MS / 1000));
}

const char* SensorManager::stageName() const {
  switch (stage_) {
    case SensorStage::Idle:          return "IDLE";
    case SensorStage::Verifying:     return "VERIFYING";
    case SensorStage::WaitingAdmin:  return "WAITING_ADMIN";
    case SensorStage::Dismissed:     return "DISMISSED";
    case SensorStage::LocalCritical: return "LOCAL_CRITICAL";
  }
  return "IDLE";
}

uint32_t SensorManager::adminRemainingSec() const {
  if (stage_ != SensorStage::WaitingAdmin) return 0;
  uint32_t elapsed = millis() - stageStartedAt_;
  if (elapsed >= adminCountdownTotalMs_) return 0;
  return (adminCountdownTotalMs_ - elapsed + 999) / 1000;
}

int SensorManager::readMq2Mv() const {
  int sum = 0;
  for (int i = 0; i < 4; i++) sum += analogReadMilliVolts(PIN_MQ2_AO);
  return sum / 4;
}

int SensorManager::readKy026Do() const { return digitalRead(PIN_KY026_DO); }

int SensorManager::readKy026AoMv() const {
  int sum = 0;
  for (int i = 0; i < 4; i++) sum += analogReadMilliVolts(PIN_KY026_AO);
  return sum / 4;
}

int SensorManager::readMq2AoMv() const { return readMq2Mv(); }

void SensorManager::resetTracking() {
  fireTracking_ = false;
  gasTracking_ = false;
  verifyElapsedMs_ = 0;
  if (stage_ == SensorStage::Verifying) {
    stage_ = SensorStage::Idle;
    activeKind_ = "";
    activeDetail_ = "";
  }
}

void SensorManager::setDiagnosticMode(bool enabled) {
  diagnosticMode_ = enabled;
  simKind_ = "";
  resetTracking();
}

void SensorManager::startSimulation(const char* kind) {
  simKind_ = String(kind);
  fireTracking_ = false;
  gasTracking_ = false;
  stage_ = SensorStage::Idle;
  localSilenced_ = false;
  Serial.printf("[sensor] SIM STARTED: %s (verifying 5.0s -> Admin 10s -> CRITICAL)\n", simKind_.c_str());
}

void SensorManager::stopSimulation() {
  if (!simKind_.isEmpty()) {
    Serial.printf("[sensor] SIM STOPPED (%s)\n", simKind_.c_str());
  }
  simKind_ = "";
  resetTracking();
}

void SensorManager::enterWaitingAdmin(const char* kind, const String& detail, uint32_t now) {
  stage_ = SensorStage::WaitingAdmin;
  stageStartedAt_ = now;
  adminCountdownTotalMs_ = DEFAULT_ADMIN_WAIT_MS;
  localSilenced_ = false;
  eventSeq_++;
  activeKind_ = kind;
  activeDetail_ = detail;
  dismissNote_ = "";
}

void SensorManager::onServerCountdownArmed(uint32_t remainingSec) {
  if (stage_ != SensorStage::WaitingAdmin) return;
  if (remainingSec >= 1 && remainingSec <= 60) {
    adminCountdownTotalMs_ = remainingSec * 1000UL;
    stageStartedAt_ = millis();
  }
}

void SensorManager::onAdminDismissed(const String& note) {
  if (stage_ == SensorStage::Idle) return;
  simKind_ = "";
  fireTracking_ = false;
  gasTracking_ = false;
  // Shorten re-trigger cooldown after manual Admin dismiss so live re-testing works right away
  if (activeKind_ == "SENSOR_FIRE") {
    fireLastTriggerAt_ = millis();
    fireCooldownMs_ = DISMISS_COOLDOWN_MS;
  } else if (activeKind_ == "SENSOR_GAS") {
    gasLastTriggerAt_ = millis();
    gasCooldownMs_ = DISMISS_COOLDOWN_MS;
  }
  stage_ = SensorStage::Dismissed;
  stageStartedAt_ = millis();
  localSilenced_ = false;
  dismissNote_ = note.isEmpty() ? String("Admin da huy bao gia") : note;
  Serial.printf("[sensor] ADMIN DISMISSED: %s\n", dismissNote_.c_str());
}

void SensorManager::silencePreAlarm() {
  if (stage_ != SensorStage::LocalCritical || localSilenced_) return;
  localSilenced_ = true;
  Serial.println("[sensor] Local CRITICAL alarm silenced locally via ACK");
}

void SensorManager::clearPreAlarm() {
  if (stage_ == SensorStage::Idle) return;
  if (activeKind_ == "SENSOR_FIRE") {
    fireLastTriggerAt_ = millis();
    fireCooldownMs_ = DISMISS_COOLDOWN_MS;
  } else if (activeKind_ == "SENSOR_GAS") {
    gasLastTriggerAt_ = millis();
    gasCooldownMs_ = DISMISS_COOLDOWN_MS;
  }
  simKind_ = "";
  fireTracking_ = false;
  gasTracking_ = false;
  stage_ = SensorStage::Idle;
  localSilenced_ = false;
  verifyElapsedMs_ = 0;
  activeKind_ = "";
  activeDetail_ = "";
  dismissNote_ = "";
  Serial.println("[sensor] sensor alarm stage cleared -> Idle");
}

String SensorManager::statusSummary() const {
  if (!mq2Calibrated_) return "KY026:OK MQ2:hieu chuan...";
  if (!mq2Available_) return "KY026:OK MQ2:chua noi";
  return "KY026:OK MQ2:" + String(mq2BaselineMv_) + "mV (>" + String(mq2TriggerMv()) + ")";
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

  // 0a) Keep KY-026 AO 2s initial baseline calibration progressing (ambient IR ~2800-3200 mV)
  int currentKyAoMv = readKy026AoMv();
  if (!ky026Calibrated_) {
    ky026CalibSumMv_ += (uint64_t)currentKyAoMv;
    ky026CalibSamples_++;
    if ((now - ky026CalibStartAt_ >= KY026_CALIB_MS) && (ky026CalibSamples_ >= 10)) {
      ky026BaselineMv_ = (int)(ky026CalibSumMv_ / ky026CalibSamples_);
      ky026Calibrated_ = true;
      Serial.printf("[sensor] KY-026 calibrated: AO baseline=%d mV (AO drop trig<=%d mV, DO=LOW)\n",
                    ky026BaselineMv_, max(0, ky026BaselineMv_ - KY026_AO_DROP_MV));
    }
  }

  // 0b) Always keep MQ-2 15s initial calibration progressing while idle
  int currentMq2Mv = readMq2Mv();
  if (!mq2Calibrated_) {
    mq2CalibSumMv_ += (uint64_t)currentMq2Mv;
    mq2CalibSamples_++;
    if ((now - mq2CalibStartAt_ >= MQ2_CALIB_MS) && (mq2CalibSamples_ >= MQ2_MIN_CALIB_SAMPLES)) {
      mq2BaselineMv_ = (int)(mq2CalibSumMv_ / mq2CalibSamples_);
      mq2Calibrated_ = true;
      mq2Available_ = (mq2BaselineMv_ >= MQ2_MIN_BASELINE_MV);
      mq2LastDecayAt_ = now;
      if (mq2Available_) {
        Serial.printf("[sensor] MQ-2 calibrated: baseline=%d mV, trigger>=%d mV (+%d / min %d mV, %lu ms)\n",
                      mq2BaselineMv_, mq2TriggerMv(), MQ2_DELTA_MV, MQ2_MIN_TRIGGER_MV,
                      (unsigned long)MQ2_SUSTAIN_MS);
      } else {
        Serial.printf("[sensor] MQ-2 not detected (baseline=%d mV < %d mV) - disabled\n",
                      mq2BaselineMv_, MQ2_MIN_BASELINE_MV);
      }
    }
  } else if (mq2Available_ && stage_ == SensorStage::Idle && !gasTracking_ && (now - mq2LastDecayAt_ >= 2000)) {
    // Allow baseline to gently settle downward as MQ-2 warms up (never drifts upward during gas)
    mq2LastDecayAt_ = now;
    if (currentMq2Mv + 5 < mq2BaselineMv_) {
      int step = max(1, (mq2BaselineMv_ - currentMq2Mv) / 4);
      mq2BaselineMv_ = max(currentMq2Mv, mq2BaselineMv_ - step);
    }
  }

  // Handle active post-verification stages
  if (stage_ == SensorStage::Dismissed) {
    if (now - stageStartedAt_ >= DISMISSED_BANNER_MS) {
      clearPreAlarm();
    }
    return trig;
  }
  if (stage_ == SensorStage::WaitingAdmin) {
    // Offline Fail-Safe: if neither ALERT_PUSH nor REPORT_UPDATE arrived within countdown + 2.5s
    if (now - stageStartedAt_ >= adminCountdownTotalMs_ + OFFLINE_FAILSAFE_GRACE_MS) {
      stage_ = SensorStage::LocalCritical;
      stageStartedAt_ = now;
      localSilenced_ = false;
      eventSeq_++;
      Serial.println("[sensor] OFFLINE FAIL-SAFE: Admin timeout without server reply -> LOCAL CRITICAL!");
    }
    return trig;
  }
  if (stage_ == SensorStage::LocalCritical) {
    return trig;
  }

  // 1) KY-026 Flame sensor (or `sim fire`): DO == LOW OR significant AO IR drop (>=600mV below baseline)
  //    sustained >= 5000 ms (600ms flicker grace)
  bool simFire = (simKind_ == "SENSOR_FIRE");
  bool fireByDo = (digitalRead(PIN_KY026_DO) == LOW);
  bool fireByAo = ky026Calibrated_ && (ky026BaselineMv_ >= KY026_MIN_BASELINE_MV) &&
                  (currentKyAoMv <= (ky026BaselineMv_ - KY026_AO_DROP_MV));
  bool fireActive = simFire || fireByDo || fireByAo;
  if (fireActive) {
    if (!fireTracking_) {
      bool cooled = simFire || !fireTriggeredOnce_ || (now - fireLastTriggerAt_ >= fireCooldownMs_);
      if (cooled) {
        fireTracking_ = true;
        fireStartAt_ = now;
        fireLastActiveAt_ = now;
        Serial.printf("[sensor] KY-026 detected (%s, DO=%s, AO=%d mV, base=%d mV) -> verifying 5.0s sustain...\n",
                      simFire ? "SIM" : (fireByDo ? "DO+IR" : "AO-IR"),
                      fireByDo ? "LOW" : "HIGH", currentKyAoMv, ky026BaselineMv_);
      }
    } else {
      fireLastActiveAt_ = now;
    }
  } else if (fireTracking_ && (now - fireLastActiveAt_ >= KY026_FLICKER_GRACE_MS)) {
    Serial.printf("[sensor] KY-026 cleared after %lu ms (<5000ms) -> false alarm ignored\n",
                  (unsigned long)(now - fireStartAt_));
    fireTracking_ = false;
    if (stage_ == SensorStage::Verifying && activeKind_ == "SENSOR_FIRE") {
      stage_ = SensorStage::Idle;
      verifyElapsedMs_ = 0;
      activeKind_ = "";
      activeDetail_ = "";
    }
  }

  if (fireTracking_) {
    uint32_t elapsed = now - fireStartAt_;
    int aoMv = currentKyAoMv;
    char detailBuf[80];
    snprintf(detailBuf, sizeof(detailBuf), "KY-026: DO=%s, AO=%d mV%s",
             fireByDo ? "LOW" : "HIGH", aoMv, simFire ? " [SIM]" : "");
    if (elapsed >= KY026_SUSTAIN_MS) {
      fireTriggeredOnce_ = true;
      fireLastTriggerAt_ = now;
      fireCooldownMs_ = COOLDOWN_MS;
      fireTracking_ = false;
      simKind_ = "";
      char noteBuf[196];
      snprintf(noteBuf, sizeof(noteBuf),
               "Cảm biến lửa KY-026 xác minh lửa duy trì >=5s (DO=%s, AO=%d mV, nền %d mV)%s",
               fireByDo ? "LOW" : "HIGH", aoMv, ky026BaselineMv_, simFire ? " [SIM-TEST]" : "");
      enterWaitingAdmin("SENSOR_FIRE", String(detailBuf), now);
      trig.fired = true;
      trig.kind = "SENSOR_FIRE";
      trig.note = String(noteBuf);
      trig.detail = String(detailBuf);
      Serial.printf("[sensor] FIRE CONFIRMED >=5s: %s -> sending to Admin (10s window)\n", detailBuf);
      return trig;
    }
    stage_ = SensorStage::Verifying;
    activeKind_ = "SENSOR_FIRE";
    activeDetail_ = String(detailBuf);
    verifyElapsedMs_ = elapsed;
    verifyTargetMs_ = KY026_SUSTAIN_MS;
    return trig;
  }

  // 2) MQ-2 Gas/Smoke sensor (or `sim gas`): >= max(baseline + 350, 420) mV sustained >= 5000 ms (600ms drop grace)
  bool simGas = (simKind_ == "SENSOR_GAS");
  int mqTrigMv = mq2TriggerMv();
  bool gasActive = simGas || (mq2Calibrated_ && mq2Available_ && currentMq2Mv >= mqTrigMv);
  if (gasActive) {
    if (!gasTracking_) {
      bool cooled = simGas || !gasTriggeredOnce_ || (now - gasLastTriggerAt_ >= gasCooldownMs_);
      if (cooled) {
        gasTracking_ = true;
        gasStartAt_ = now;
        gasLastActiveAt_ = now;
        Serial.printf("[sensor] MQ-2 threshold exceeded (%d mV >= %d mV, base=%d mV) -> verifying 5.0s sustain...\n",
                      currentMq2Mv, mqTrigMv, mq2BaselineMv_);
      }
    } else {
      gasLastActiveAt_ = now;
    }
  } else if (gasTracking_ && (now - gasLastActiveAt_ >= MQ2_DROP_GRACE_MS)) {
    Serial.printf("[sensor] MQ-2 dropped after %lu ms (<5000ms) -> false alarm ignored\n",
                  (unsigned long)(now - gasStartAt_));
    gasTracking_ = false;
    if (stage_ == SensorStage::Verifying && activeKind_ == "SENSOR_GAS") {
      stage_ = SensorStage::Idle;
      verifyElapsedMs_ = 0;
      activeKind_ = "";
      activeDetail_ = "";
    }
  }

  if (gasTracking_) {
    uint32_t elapsed = now - gasStartAt_;
    int deltaMv = simGas ? (MQ2_DELTA_MV + 120) : (currentMq2Mv - mq2BaselineMv_);
    int dispMv = simGas ? (mq2BaselineMv_ + deltaMv) : currentMq2Mv;
    char detailBuf[80];
    snprintf(detailBuf, sizeof(detailBuf), "MQ-2: %d mV (nen %d, +%d mV)%s",
             dispMv, mq2BaselineMv_, deltaMv, simGas ? " [SIM]" : "");
    if (elapsed >= MQ2_SUSTAIN_MS) {
      gasTriggeredOnce_ = true;
      gasLastTriggerAt_ = now;
      gasCooldownMs_ = COOLDOWN_MS;
      gasTracking_ = false;
      simKind_ = "";
      char noteBuf[180];
      snprintf(noteBuf, sizeof(noteBuf),
               "Cảm biến khí/khói MQ-2 vượt ngưỡng duy trì >=5s (%d mV, nền %d mV, +%d mV)%s",
               dispMv, mq2BaselineMv_, deltaMv, simGas ? " [SIM-TEST]" : "");
      enterWaitingAdmin("SENSOR_GAS", String(detailBuf), now);
      trig.fired = true;
      trig.kind = "SENSOR_GAS";
      trig.note = String(noteBuf);
      trig.detail = String(detailBuf);
      Serial.printf("[sensor] GAS CONFIRMED >=5s: %s -> sending to Admin (10s window)\n", detailBuf);
      return trig;
    }
    stage_ = SensorStage::Verifying;
    activeKind_ = "SENSOR_GAS";
    activeDetail_ = String(detailBuf);
    verifyElapsedMs_ = elapsed;
    verifyTargetMs_ = MQ2_SUSTAIN_MS;
    return trig;
  }

  return trig;
}
