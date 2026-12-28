// Bước 8 (tùy chọn): thử cảm biến lửa KY-026 và dò chân DO.
// DO → GPIO 14 (mức LOW khi có lửa), AO → GPIO 2 (ADC, tăng theo cường độ IR).
// Dò: các chân trống kéo lên nội bộ; chân nào bị kéo xuống LOW là chân đang nối với dây DO.
#include <Arduino.h>

constexpr int PIN_KY_DO = 14;
constexpr int PIN_KY_AO = 2;
static const int SCAN[] = {1, 2, 14, 21, 39, 40, 41, 42, 47};

void setup() {
  Serial.begin(115200);
  pinMode(PIN_KY_DO, INPUT);
  for (int p : SCAN) pinMode(p, INPUT_PULLUP);
  delay(300);
  Serial.println();
  Serial.println("=== BUOC 8: KY-026 CAM BIEN LUA ===");
}

void loop() {
  bool fire = digitalRead(PIN_KY_DO) == LOW;
  Serial.printf("DO=%d  AO=%4d  %s  LOW:", digitalRead(PIN_KY_DO), analogRead(PIN_KY_AO),
                fire ? "CO LUA" : "khong");
  for (int p : SCAN) if (digitalRead(p) == LOW) Serial.printf(" %d", p);
  Serial.println();
  delay(200);
}
