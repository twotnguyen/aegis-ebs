#pragma once
#include <Arduino.h>

// Còi chủ động (GPIO 15 qua S8050), không chặn loop().
// Có hai nguồn tiếng: nhịp cảnh báo lặp lại theo mức ưu tiên (cho đến khi có người xác nhận),
// và tiếng phản hồi ngắn khi bấm nút. Tiếng phản hồi được ưu tiên hơn nhịp cảnh báo.
void buzzerBegin();
// Tắt còi ngay lập tức (kéo PIN_BUZZER xuống LOW); gọi trước các lời gọi blocking (UDP/TLS/WiFi).
void buzzerStop();
// rank: 4 CRITICAL .. 1 INFO, 0 = không có cảnh báo. key đổi (cảnh báo mới / bản sửa đổi)
// thì nhịp bắt đầu lại từ đầu. Đã xác nhận (acked) thì im lặng.
// allClear = true: chỉ phát 2 tiếng bíp nhẹ báo bình an (không lặp).
void buzzerAlert(int rank, bool acked, const String& key, bool allClear = false);
// Tiếng phản hồi: `times` tiếng, mỗi tiếng onMs, nghỉ offMs.
void buzzerBeep(uint16_t onMs, uint16_t offMs = 0, uint8_t times = 1);
void buzzerTick();  // gọi thường xuyên từ loop()
