#pragma once
#include <Arduino.h>
#include "inbox.h"
#include "sensors.h"
#include "status_led.h"

class LGFX;

enum class DisplayTouch { None, Ack, TestPill };

// Màn hình TFT 2.4" (ILI9341) + cảm ứng. Font có sẵn không có dấu tiếng Việt, nên chữ được bỏ dấu
// trước khi vẽ ("Cháy" -> "Chay").
struct DisplayState {
  NetState net = NetState::Booting;
  String host;               // địa chỉ máy chủ đã tìm thấy (rỗng nếu chưa)
  String ip;                 // IP của beacon (rỗng nếu chưa có)
  String deviceCode;         // mã thiết bị từ NVS / secrets.h
  String zoneCode;           // mã khu vực từ AUTH_RESULT (vd. "F05-A")
  String zoneLabel;          // tên phòng/khu vực từ AUTH_RESULT
  int floorNumber = 0;       // số tầng từ AUTH_RESULT (0 = chưa rõ)
  InboxAlert* alert = nullptr;  // cảnh báo đang hiển thị (nullptr = không có)
  bool alertUrgentUnacked = false; // true chỉ khi có EMERGENCY/CRITICAL đang kêu chưa ACK
  int otherUnacked = 0;      // số cảnh báo khác còn chờ xác nhận
  int sosMode = 0;           // 0 không, 1 đang gửi, 2 đã được server xác nhận
  uint32_t sosHoldMs = 0;    // thời gian đang giữ nút SOS (0 = không giữ)
  uint32_t bootHoldMs = 0;   // thời gian đang giữ nút BOOT để mở cài đặt Wi-Fi (0 = không giữ)
  bool portalActive = false; // đang mở Captive Portal Wi-Fi Setup
  String portalSsid;         // AEGIS-SETUP-xxxx
  String portalPass;         // WPA2 passphrase ngẫu nhiên cho phiên Portal
  String portalIp;           // 192.168.4.1
  SensorStage sensorStage = SensorStage::Idle;
  bool preAlarm = false;          // LocalCritical (offline fail-safe)
  bool preAlarmSilenced = false;  // người tại chỗ đã nhấn/chạm ACK để tắt còi cục bộ
  String preAlarmKind;            // "SENSOR_FIRE" hoặc "SENSOR_GAS"
  String preAlarmDetail;          // dòng thông số cảm biến hiển thị trên màn hình
  uint32_t verifyElapsedMs = 0;   // tiến độ xác minh 0..5000 ms
  uint32_t verifyTargetMs = 5000;
  uint32_t adminRemSec = 0;       // đếm ngược 10..0 giây chờ Admin
  String dismissNote;             // ghi chú khi Admin hủy báo giả
  String sensorStatus;            // tóm tắt trạng thái cảm biến cho màn hình chờ
};

void displayBegin();
// Gọi từ loop(): chỉ vẽ lại phần nào thay đổi.
void displayUpdate(const DisplayState& s);
// Xóa cache vẽ để lần gọi displayUpdate() tiếp theo vẽ lại toàn bộ màn hình bình thường.
void displayInvalidate();
// Poll cảm ứng khi đang ở màn hình bình thường (nút ACK hoặc pill [TEST] trên header).
DisplayTouch displayPollTouch();
// true đúng một lần mỗi khi người dùng chạm vào nút "CHẠM ĐỂ XÁC NHẬN" ở chân màn hình.
bool displayTouchedAck();
// Dùng chung đúng 1 instance LGFX duy nhất trên bus SPI cho hw_selftest.
LGFX& displayLcd();
bool displayReady();
bool displayTouchCalibrated();
void displaySetTouchCalibrated(bool calibrated);
