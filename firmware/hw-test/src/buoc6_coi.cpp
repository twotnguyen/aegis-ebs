// Bước 6: thử còi chủ động qua transistor S8050.
// Kết quả đúng: lặp lại 3 kiểu kêu, mỗi kiểu cách nhau 3 giây:
//   1) một tiếng bíp ngắn
//   2) nhịp CRITICAL: 5 tiếng bíp nhanh
//   3) nhịp WARNING: 2 tiếng bíp chậm
// Còi kêu liên tục ngay khi cắm điện: chân B và C transistor chạm nhau, hoặc dây (-) của còi
// cắm nhầm vào GND. Không kêu gì: kiểm tra chiều transistor, chiều còi và dây 5V.
#include <Arduino.h>
#include "pins.h"

static void beep(uint32_t onMs, uint32_t offMs, int times) {
  for (int i = 0; i < times; i++) {
    digitalWrite(PIN_BUZZER, HIGH);
    delay(onMs);
    digitalWrite(PIN_BUZZER, LOW);
    delay(offMs);
  }
}

void setup() {
  pinMode(PIN_BUZZER, OUTPUT);
  digitalWrite(PIN_BUZZER, LOW);  // tắt còi ngay từ đầu
  Serial.begin(115200);
  delay(300);
  Serial.println();
  Serial.println("=== BUOC 6: THU COI (GPIO 15 -> S8050) ===");
}

void loop() {
  Serial.println("1) Bip ngan");
  beep(150, 0, 1);
  delay(3000);
  Serial.println("2) Nhip CRITICAL: 5 tieng nhanh");
  beep(120, 120, 5);
  delay(3000);
  Serial.println("3) Nhip WARNING: 2 tieng cham");
  beep(400, 400, 2);
  delay(3000);
}
