#pragma once
#include <Arduino.h>

// Quy trình phát hiện Lửa (KY-026) & Khí gas/khói (MQ-2) chuẩn thương mại (3 giai đoạn):
//   1) Verifying (0 -> 5s): duy trì liên tục >= 5000 ms (chống rung ngọn lửa 300ms / ADC 400ms).
//      Nếu lửa/khí gas mất trước 5s -> tự hủy về Idle (không báo động giả, không kêu còi).
//   2) WaitingAdmin (5s -> 15s): gửi DEVICE_SOS lên phòng Admin & chờ xác nhận/hủy trong 10s
//      (1 bíp ngắn thông báo, LED vàng/đỏ nháy nhẹ, đếm ngược trên TFT, khóa ACK cục bộ khi online).
//      - Nếu Admin bấm Hủy (REPORT_UPDATE status=RESOLVED) -> hiện Dismissed 3s rồi về Idle.
//      - Nếu Admin bấm Phát ngay hoặc hết 10s -> Server đẩy ALERT_PUSH CRITICAL (còi & đèn đỏ liên tục).
//      - Nếu mất mạng (Offline Fail-Safe quá 12.5s không phản hồi) -> tự bật LocalCritical.
//   3) LocalCritical: còi kêu liên tục + đèn chớp đỏ liên tục cho tới khi bấm ACK hoặc nhận lệnh hủy.

enum class SensorStage { Idle, Verifying, WaitingAdmin, Dismissed, LocalCritical };

struct SensorTrigger {
  bool fired = false;
  const char* kind = "";  // "SENSOR_FIRE" hoặc "SENSOR_GAS"
  String note;            // Ghi chú tiếng Việt kèm số đo gửi lên DEVICE_SOS
  String detail;          // Dòng thông số ngắn hiển thị trên TFT
};

class SensorManager {
 public:
  static constexpr uint32_t KY026_CALIB_MS = 2000;
  static constexpr int KY026_MIN_BASELINE_MV = 2400;
  static constexpr int KY026_AO_DROP_MV = 600;
  static constexpr uint32_t KY026_SUSTAIN_MS = 5000;
  static constexpr uint32_t KY026_FLICKER_GRACE_MS = 600;
  static constexpr uint32_t MQ2_CALIB_MS = 15000;
  static constexpr int MQ2_MIN_BASELINE_MV = 0;
  static constexpr int MQ2_DELTA_MV = 150;
  static constexpr int MQ2_MIN_TRIGGER_MV = 180;
  static constexpr uint32_t MQ2_SUSTAIN_MS = 5000;
  static constexpr uint32_t MQ2_DROP_GRACE_MS = 600;
  static constexpr uint32_t COOLDOWN_MS = 60000;
  static constexpr uint32_t DISMISS_COOLDOWN_MS = 8000;
  static constexpr uint32_t DEFAULT_ADMIN_WAIT_MS = 10000;
  static constexpr uint32_t OFFLINE_FAILSAFE_GRACE_MS = 2500;
  static constexpr uint32_t DISMISSED_BANNER_MS = 3000;
  static constexpr uint32_t POLL_INTERVAL_MS = 50;

  void begin();
  SensorTrigger poll();

  // State machine accessors
  SensorStage stage() const { return stage_; }
  const char* stageName() const;
  bool preAlarmActive() const { return stage_ == SensorStage::LocalCritical; }
  bool preAlarmSilenced() const { return localSilenced_; }
  bool isVerifying() const { return stage_ == SensorStage::Verifying; }
  bool isWaitingAdmin() const { return stage_ == SensorStage::WaitingAdmin; }
  bool isDismissed() const { return stage_ == SensorStage::Dismissed; }
  const String& activeKind() const { return activeKind_; }
  const String& activeDetail() const { return activeDetail_; }
  const String& dismissNote() const { return dismissNote_; }
  uint32_t eventSeq() const { return eventSeq_; }
  uint32_t verifyElapsedMs() const { return verifyElapsedMs_; }
  uint32_t verifyTargetMs() const { return verifyTargetMs_; }
  uint32_t adminRemainingSec() const;

  // Backward-compatible aliases used by existing code
  const String& preAlarmKind() const { return activeKind_; }
  const String& preAlarmDetail() const { return activeDetail_; }
  uint32_t preAlarmId() const { return eventSeq_; }

  // Server & user transitions
  void onServerCountdownArmed(uint32_t remainingSec);
  void onAdminDismissed(const String& note);
  void silencePreAlarm();
  void clearPreAlarm();

  // Safe test simulation via Serial CLI (`sim fire` / `sim gas` / `sim stop`)
  // Runs through the exact 5s sustain -> 10s Admin -> CRITICAL state machine!
  void startSimulation(const char* kind);
  void stopSimulation();
  bool simulating() const { return !simKind_.isEmpty(); }

  String statusSummary() const;

  // Live diagnostic accessors (purely passive reads — NEVER trigger alarm or SOS).
  int readKy026Do() const;
  int readKy026AoMv() const;
  int ky026BaselineMv() const { return ky026BaselineMv_; }
  bool ky026Calibrated() const { return ky026Calibrated_; }
  int readMq2AoMv() const;
  int mq2BaselineMv() const { return mq2BaselineMv_; }
  int mq2TriggerMv() const { return max(mq2BaselineMv_ + MQ2_DELTA_MV, MQ2_MIN_TRIGGER_MV); }
  bool mq2Available() const { return mq2Available_; }
  bool mq2Calibrated() const { return mq2Calibrated_; }

  void setDiagnosticMode(bool enabled);
  bool diagnosticMode() const { return diagnosticMode_; }
  void resetTracking();

 private:
  int readMq2Mv() const;
  void enterWaitingAdmin(const char* kind, const String& detail, uint32_t now);

  uint32_t lastPollAt_ = 0;
  bool diagnosticMode_ = false;

  // KY-026 (lửa) tracking with 2s AO baseline calib, DO/AO dual trigger, 5s sustain & 600ms flicker grace
  uint32_t ky026CalibStartAt_ = 0;
  uint64_t ky026CalibSumMv_ = 0;
  uint32_t ky026CalibSamples_ = 0;
  bool ky026Calibrated_ = false;
  int ky026BaselineMv_ = 0;
  bool fireTracking_ = false;
  uint32_t fireStartAt_ = 0;
  uint32_t fireLastActiveAt_ = 0;
  bool fireTriggeredOnce_ = false;
  uint32_t fireLastTriggerAt_ = 0;
  uint32_t fireCooldownMs_ = COOLDOWN_MS;

  // MQ-2 (khí/khói) tracking with 15s baseline calib, 5s sustain & 400ms drop grace
  uint32_t mq2CalibStartAt_ = 0;
  uint64_t mq2CalibSumMv_ = 0;
  uint32_t mq2CalibSamples_ = 0;
  bool mq2Calibrated_ = false;
  bool mq2Available_ = false;
  int mq2BaselineMv_ = 0;
  uint32_t mq2LastDecayAt_ = 0;
  bool gasTracking_ = false;
  uint32_t gasStartAt_ = 0;
  uint32_t gasLastActiveAt_ = 0;
  bool gasTriggeredOnce_ = false;
  uint32_t gasLastTriggerAt_ = 0;
  uint32_t gasCooldownMs_ = COOLDOWN_MS;

  // Test simulation flag ("SENSOR_FIRE" | "SENSOR_GAS" | "")
  String simKind_;

  // State machine
  SensorStage stage_ = SensorStage::Idle;
  uint32_t stageStartedAt_ = 0;
  uint32_t adminCountdownTotalMs_ = DEFAULT_ADMIN_WAIT_MS;
  uint32_t verifyElapsedMs_ = 0;
  uint32_t verifyTargetMs_ = KY026_SUSTAIN_MS;
  bool localSilenced_ = false;
  uint32_t eventSeq_ = 0;
  String activeKind_;
  String activeDetail_;
  String dismissNote_;
};

extern SensorManager sensors;
