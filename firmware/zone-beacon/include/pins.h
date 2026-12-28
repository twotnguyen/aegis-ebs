#pragma once
// Bảng chân dùng chung cho mọi bài thử.
// Bản sao của hw-test/include/pins.h. Phải khớp với docs/hardware/parts/so-do-noi-day.md.

// 3 đèn LED, mỗi đèn qua điện trở 220 ohm xuống GND. Mức HIGH = sáng.
constexpr int PIN_LED_RED = 4;
constexpr int PIN_LED_YELLOW = 5;
constexpr int PIN_LED_GREEN = 6;

// 2 nút nhấn nối xuống GND, dùng trở kéo lên bên trong. Nhấn = LOW.
constexpr int PIN_BTN_ACK = 7;
constexpr int PIN_BTN_SOS = 18;

// Còi chủ động qua transistor S8050 (GPIO -> 1K -> B). Mức HIGH = kêu.
constexpr int PIN_BUZZER = 15;

// SPI dùng chung cho màn hình và cảm ứng.
constexpr int PIN_SPI_SCK = 12;
constexpr int PIN_SPI_MOSI = 11;
constexpr int PIN_SPI_MISO = 13;
constexpr int PIN_TFT_CS = 10;
constexpr int PIN_TFT_DC = 9;
constexpr int PIN_TFT_RST = 8;
constexpr int PIN_TOUCH_CS = 16;
constexpr int PIN_TOUCH_IRQ = 17;

// Cảm biến tùy chọn (an toàn khi rút dây — ADR-0006):
// KY-026 lửa: DO (mức LOW khi có lửa, INPUT_PULLUP), AO (ADC cường độ IR).
// MQ-2 khí/khói: AO (ADC, tự hiệu chuẩn nền 15 giây đầu).
constexpr int PIN_KY026_DO = 14;
constexpr int PIN_KY026_AO = 2;
constexpr int PIN_MQ2_AO = 1;
