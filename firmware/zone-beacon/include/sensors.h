#pragma once
#include <Arduino.h>

// Cảm biến tùy chọn gắn trên Zone Beacon (ADR-0006):
// - KY-026 (lửa): DO trên GPIO 14 (INPUT_PULLUP, an toàn khi rút dây), AO trên GPIO 2.
//   Chỉ kích hoạt khi DO == LOW liên tục >= 800 ms.
// - MQ-2 (khí/khói): AO trên GPIO 1. Tự hiệu chuẩn nền không khí sạch 15 giây đầu;
//   chỉ bật theo dõi khi baseline >= 80 mV (an toàn khi rút dây). Kích hoạt khi
//   currentMv >= baselineMv + 350 mV liên tục >= 1500 ms.
// - Cooldown độc lập 60 giây cho từng cảm biến (FIRE / GAS).
// - Khi kích hoạt: bật Local Pre-Alarm tại phòng (còi + LED đỏ + khung cảnh báo TFT,
//   có thể tắt còi cục bộ bằng nút/chạm ACK) và trả sự kiện để main gửi DEVICE_SOS.

struct SensorTrigger {
  bool fired = false;
  const char* kind = "";  // "SENSOR_FIRE" hoặc "SENSOR_GAS"
  String note;            // Ghi chú tiếng Việt kèm số đo gửi lên DEVICE_SOS
  String detail;          // Dòng thông số ngắn hiển thị trên TFT
};

class SensorManager {
 public:
  static constexpr uint32_t KY026_SUSTAIN_MS = 800;
  static constexpr uint32_t MQ2_CALIB_MS = 15000;
  static constexpr int MQ2_MIN_BASELINE_MV = 80;
  static constexpr int MQ2_DELTA_MV = 350;
  static constexpr uint32_t MQ2_SUSTAIN_MS = 1500;
  static constexpr uint32_t COOLDOWN_MS = 60000;
  static constexpr uint32_t PREALARM_TIMEOUT_MS = 60000;
  static constexpr uint32_t POLL_INTERVAL_MS = 50;

  void begin();
  // Gọi định kỳ từ loop(). Khi một cảm biến vượt ngưỡng duy trì và hết cooldown,
  // tự bật Local Pre-Alarm và trả SensorTrigger{fired=true, ...}.
  SensorTrigger poll();

  // Trạng thái Local Pre-Alarm tại phòng.
  bool preAlarmActive() const { return preAlarmActive_; }
  bool preAlarmSilenced() const { return preAlarmSilenced_; }
  const String& preAlarmKind() const { return preAlarmKind_; }
  const String& preAlarmDetail() const { return preAlarmDetail_; }
  uint32_t preAlarmId() const { return preAlarmId_; }

  // Người tại phòng nhấn nút ACK hoặc chạm màn hình -> tắt còi cục bộ (không hủy SOS đã gửi).
  void silencePreAlarm();
  // Đóng hẳn trạng thái Local Pre-Alarm (khi nhận Alert chính thức từ server hoặc bấm ACK lần 2).
  // Không đặt lại bộ đếm cooldown 60 giây của từng cảm biến.
  void clearPreAlarm();

  // Chuỗi tóm tắt gọn (không dấu hoặc sẽ được display fold) cho màn hình chờ.
  String statusSummary() const;

  // Live diagnostic accessors (purely passive reads — NEVER trigger Pre-Alarm or SOS).
  int readKy026Do() const;
  int readKy026AoMv() const;
  int readMq2AoMv() const;
  int mq2BaselineMv() const { return mq2BaselineMv_; }
  bool mq2Available() const { return mq2Available_; }
  bool mq2Calibrated() const { return mq2Calibrated_; }

  // When diagnosticMode is true, poll() never fires Local Pre-Alarm or SOS.
  void setDiagnosticMode(bool enabled);
  bool diagnosticMode() const { return diagnosticMode_; }
  void resetTracking();

 private:
  int readMq2Mv() const;
  void activatePreAlarm(const char* kind, const String& detail, uint32_t now);

  uint32_t lastPollAt_ = 0;
  bool diagnosticMode_ = false;

  // KY-026 (lửa)
  bool fireTracking_ = false;
  uint32_t fireLowSince_ = 0;
  bool fireTriggeredOnce_ = false;
  uint32_t fireLastTriggerAt_ = 0;

  // MQ-2 (khí/khói)
  uint32_t mq2CalibStartAt_ = 0;
  uint64_t mq2CalibSumMv_ = 0;
  uint32_t mq2CalibSamples_ = 0;
  bool mq2Calibrated_ = false;
  bool mq2Available_ = false;
  int mq2BaselineMv_ = 0;
  bool gasTracking_ = false;
  uint32_t gasHighSince_ = 0;
  bool gasTriggeredOnce_ = false;
  uint32_t gasLastTriggerAt_ = 0;

  // Local Pre-Alarm
  bool preAlarmActive_ = false;
  bool preAlarmSilenced_ = false;
  uint32_t preAlarmStartedAt_ = 0;
  uint32_t preAlarmId_ = 0;
  String preAlarmKind_;
  String preAlarmDetail_;
};

extern SensorManager sensors;
