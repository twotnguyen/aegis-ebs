// Bước 9 (tùy chọn): thử cảm biến khí MQ-2 qua chân AO, nguồn 3V3 (tạm, khi chân 5V không có điện).
// Nối: VCC → 3V3, GND chung, AO → GPIO 1 trực tiếp (AO không vượt VCC nên không cần chia áp).
// Heater chạy ở 3,3V nên yếu hơn bình thường: chỉ so sánh tương đối, không quy ra nồng độ.
#include <Arduino.h>

constexpr int PIN_MQ2_AO = 1;

void setup() {
  Serial.begin(115200);
  delay(300);
  Serial.println();
  Serial.println("=== BUOC 9: MQ-2 KHI/KHOI (3V3, AO GPIO 1) ===");
}

void loop() {
  int mv = analogReadMilliVolts(PIN_MQ2_AO);
  Serial.printf("AO=%4d mV\n", mv);
  delay(500);
}
