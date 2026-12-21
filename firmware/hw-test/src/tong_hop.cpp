// Thử tổng hợp: chạy khi đã lắp xong tất cả (LED, nút, còi, màn hình).
// Kết quả đúng:
//   - Khởi động: 3 LED sáng lần lượt, còi bíp một tiếng, màn hình hiện bảng trạng thái.
//   - LED vàng nhấp nháy mỗi giây (chương trình đang chạy).
//   - Nhấn XÁC NHẬN: LED xanh sáng 1 giây, còi bíp ngắn, bộ đếm trên màn hình tăng.
//   - Giữ SOS 3 giây: LED đỏ nháy nhanh, còi kêu 5 tiếng, màn hình hiện "SOS".
//   - Chạm màn hình: vẽ chấm vàng ở vùng vẽ, còi "tích" một tiếng khi bắt đầu chạm.
// Dùng hiệu chỉnh cảm ứng đã lưu ở bài thử bước 7 (nếu có).
#include <Arduino.h>
#include "button.h"
#include "lcd.h"

static LGFX lcd;
static Button ack(PIN_BTN_ACK), sos(PIN_BTN_SOS);

// ---- Còi không chặn (non-blocking) ----
static int beepLeft = 0;          // số lần đổi trạng thái còn lại
static uint32_t beepOn = 0, beepOff = 0, beepNext = 0;
static void beep(uint32_t onMs, uint32_t offMs, int times) {
  beepOn = onMs; beepOff = offMs; beepLeft = times * 2;
  digitalWrite(PIN_BUZZER, HIGH);
  beepNext = millis() + onMs;
  beepLeft--;
}
static void beepTick() {
  if (beepLeft <= 0 || (int32_t)(millis() - beepNext) < 0) return;
  bool on = (beepLeft % 2) == 0;
  digitalWrite(PIN_BUZZER, on ? HIGH : LOW);
  beepNext = millis() + (on ? beepOn : beepOff);
  beepLeft--;
}

// ---- Màn hình ----
static constexpr int DRAW_TOP = 170;
static int ackCount = 0, touchCount = 0;

static void drawStatus(const char* event, uint32_t color) {
  lcd.fillRect(0, 40, lcd.width(), DRAW_TOP - 42, TFT_BLACK);
  lcd.setTextSize(2);
  lcd.setTextColor(TFT_WHITE, TFT_BLACK);
  lcd.setCursor(8, 48);
  lcd.printf("Xac nhan: %d", ackCount);
  lcd.setCursor(8, 74);
  lcd.printf("Cham    : %d", touchCount);
  lcd.setTextColor(color, TFT_BLACK);
  lcd.setTextSize(3);
  lcd.setCursor(8, 112);
  lcd.print(event);
}

static void drawFrame() {
  lcd.fillScreen(TFT_BLACK);
  lcd.fillRect(0, 0, lcd.width(), 36, TFT_NAVY);
  lcd.setTextColor(TFT_WHITE, TFT_NAVY);
  lcd.setTextSize(2);
  lcd.setCursor(8, 10);
  lcd.print("AEGIS - Tong hop");
  lcd.drawRect(0, DRAW_TOP, lcd.width(), lcd.height() - DRAW_TOP, TFT_DARKGREY);
  lcd.setTextSize(1);
  lcd.setTextColor(TFT_DARKGREY, TFT_BLACK);
  lcd.setCursor(4, DRAW_TOP + 4);
  lcd.print("Vung ve - cham vao day");
  drawStatus("San sang", TFT_GREEN);
}

void setup() {
  pinMode(PIN_BUZZER, OUTPUT);
  digitalWrite(PIN_BUZZER, LOW);
  for (int p : {PIN_LED_RED, PIN_LED_YELLOW, PIN_LED_GREEN}) { pinMode(p, OUTPUT); digitalWrite(p, LOW); }
  ack.begin();
  sos.begin();
  Serial.begin(115200);
  delay(300);
  Serial.println();
  Serial.println("=== THU TONG HOP ===");

  for (int p : {PIN_LED_RED, PIN_LED_YELLOW, PIN_LED_GREEN}) {
    digitalWrite(p, HIGH); delay(250); digitalWrite(p, LOW);
  }

  lcd.init();
  lcd.setRotation(0);
  uint16_t cal[8];
  if (loadTouchCalibration(cal)) {
    lcd.setTouchCalibrate(cal);
    Serial.println("Da nap hieu chinh cam ung tu buoc 7.");
  } else {
    Serial.println("Chua co hieu chinh cam ung: nen chay buoc7-man-hinh truoc. Tam dung gia tri mac dinh.");
  }
  drawFrame();
  beep(150, 0, 1);
  Serial.println("San sang. Nhan XAC NHAN, giu SOS 3 giay, hoac cham man hinh.");
}

void loop() {
  static uint32_t greenUntil = 0, lastBlink = 0;
  static bool sosFired = false, wasTouching = false;
  uint32_t now = millis();

  // Nhịp tim: LED vàng nháy mỗi giây
  if (now - lastBlink >= 500) {
    lastBlink = now;
    digitalWrite(PIN_LED_YELLOW, !digitalRead(PIN_LED_YELLOW));
  }

  if (ack.update() && ack.pressed()) {
    ackCount++;
    greenUntil = now + 1000;
    beep(80, 0, 1);
    drawStatus("XAC NHAN", TFT_GREEN);
    Serial.printf("[XAC NHAN] lan %d\n", ackCount);
  }
  digitalWrite(PIN_LED_GREEN, (int32_t)(greenUntil - now) > 0 ? HIGH : LOW);

  if (sos.update()) {
    if (sos.pressed()) { sosFired = false; Serial.println("[SOS] dang giu..."); }
    else if (!sosFired) drawStatus("Huy SOS", TFT_ORANGE);
  }
  if (sos.pressed() && !sosFired) {
    digitalWrite(PIN_LED_RED, HIGH);  // đang giữ: đỏ sáng đứng
    if (sos.heldMs() >= 3000) {
      sosFired = true;
      beep(120, 120, 5);
      drawStatus("SOS!", TFT_RED);
      Serial.println("[SOS] DA GIU 3 GIAY");
    }
  } else if (sosFired && sos.pressed()) {
    digitalWrite(PIN_LED_RED, (now / 120) % 2);  // đã kích hoạt: nháy nhanh khi còn giữ
  } else {
    digitalWrite(PIN_LED_RED, LOW);
  }

  int32_t x, y;
  bool touching = lcd.getTouch(&x, &y);
  if (touching) {
    if (!wasTouching) {
      touchCount++;
      beep(20, 0, 1);
      drawStatus("Cham", TFT_YELLOW);
      Serial.printf("[CHAM] x=%ld y=%ld\n", (long)x, (long)y);
    }
    if (y > DRAW_TOP + 2) lcd.fillCircle(x, y, 3, TFT_YELLOW);
  }
  wasTouching = touching;

  beepTick();
  delay(5);
}
