// Bước 4: thử 3 đèn LED.
// Kết quả đúng: đỏ, vàng, xanh lần lượt sáng 0,5 giây, rồi cả ba cùng sáng 1 giây, lặp lại.
// Serial in tên đèn đang sáng. Đèn nào không sáng đúng lúc Serial báo: kiểm tra chiều LED
// (chân dài về phía điện trở) và dây từ chân GPIO đó.
#include <Arduino.h>
#include "pins.h"

struct Led { int pin; const char* name; };
static const Led LEDS[] = {
  {PIN_LED_RED, "DO   (GPIO 4)"},
  {PIN_LED_YELLOW, "VANG (GPIO 5)"},
  {PIN_LED_GREEN, "XANH (GPIO 6)"},
};

static void allOff() { for (auto& l : LEDS) digitalWrite(l.pin, LOW); }

void setup() {
  Serial.begin(115200);
  for (auto& l : LEDS) { pinMode(l.pin, OUTPUT); digitalWrite(l.pin, LOW); }
  delay(300);
  Serial.println();
  Serial.println("=== BUOC 4: THU 3 DEN LED ===");
}

void loop() {
  for (auto& l : LEDS) {
    allOff();
    digitalWrite(l.pin, HIGH);
    Serial.printf("Dang sang: LED %s\n", l.name);
    delay(500);
  }
  for (auto& l : LEDS) digitalWrite(l.pin, HIGH);
  Serial.println("Ca 3 LED cung sang");
  delay(1000);
  allOff();
  delay(300);
}
