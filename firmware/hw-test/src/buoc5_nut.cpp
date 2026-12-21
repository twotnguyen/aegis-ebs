// Bước 5: thử 2 nút nhấn.
// Kết quả đúng: mỗi lần nhấn/nhả, Serial in tên nút và thời gian giữ.
// Giữ nút SOS 3 giây sẽ in "SOS". Nếu đã lắp LED (bước 4): nhấn XÁC NHẬN thì đèn xanh sáng,
// nhấn SOS thì đèn đỏ sáng.
#include <Arduino.h>
#include "button.h"
#include "pins.h"

static Button ack(PIN_BTN_ACK), sos(PIN_BTN_SOS);
static bool sosReported = false;

static void checkStuck(Button& b, const char* name) {
  if (b.pressed()) {
    Serial.printf("CANH BAO: nut %s dang bi nhan ngay khi khoi dong.\n", name);
    Serial.println("  -> Nut bi cam sai chieu (xoay 90 do) hoac chan GPIO dang cham GND.");
  }
}

void setup() {
  Serial.begin(115200);
  pinMode(PIN_LED_RED, OUTPUT);
  pinMode(PIN_LED_GREEN, OUTPUT);
  ack.begin();
  sos.begin();
  delay(300);
  Serial.println();
  Serial.println("=== BUOC 5: THU 2 NUT NHAN ===");
  Serial.println("Nhan nut XAC NHAN (GPIO 7) hoac nut SOS (GPIO 18). Giu SOS 3 giay de thu SOS.");
  checkStuck(ack, "XAC NHAN");
  checkStuck(sos, "SOS");
}

void loop() {
  if (ack.update()) {
    if (ack.pressed()) Serial.println("[XAC NHAN] nhan xuong");
    else Serial.printf("[XAC NHAN] nha ra (giu %lu ms)\n", (unsigned long)ack.lastPressMs());
  }
  if (sos.update()) {
    if (sos.pressed()) {
      Serial.println("[SOS] nhan xuong... giu 3 giay");
      sosReported = false;
    } else {
      Serial.printf("[SOS] nha ra (giu %lu ms)%s\n", (unsigned long)sos.lastPressMs(),
                    sosReported ? "" : " - chua du 3 giay");
    }
  }
  if (sos.heldMs() >= 3000 && !sosReported) {
    sosReported = true;
    Serial.println("[SOS] DA GIU 3 GIAY -> firmware chinh se gui DEVICE_SOS");
  }
  digitalWrite(PIN_LED_GREEN, ack.pressed() ? HIGH : LOW);
  digitalWrite(PIN_LED_RED, sos.pressed() ? HIGH : LOW);
  delay(5);
}
