// Bước 7: thử màn hình ILI9341 và cảm ứng XPT2046.
// Kết quả đúng:
//   1) Màn hình lần lượt tô ĐỎ, XANH LÁ, XANH DƯƠNG, TRẮNG, ĐEN (mỗi màu ~0,7 giây).
//   2) Hiện chữ "AEGIS Zone Beacon" và dòng "Man hinh OK".
//   3) Hiệu chỉnh cảm ứng: màn hình hiện mũi tên ở từng góc. Ấn mạnh (móng tay/bút) đúng vào
//      đầu mũi tên, lần lượt 4 góc. Giá trị hiệu chỉnh được lưu lại cho các lần sau.
//      Giữ nút XÁC NHẬN (GPIO 7) khi khởi động để bắt buộc hiệu chỉnh lại.
//   4) Chế độ vẽ: chạm đâu, chấm vẽ ở đó; Serial in tọa độ.
// Nếu màn hình chỉ sáng trắng: kiểm tra CS, DC, RESET, SDI, SCK. Nếu kẹt ở bước hiệu chỉnh
// (ấn không ăn): kiểm tra T_CS, T_IRQ, T_DO, T_DIN, T_CLK.
#include <Arduino.h>
#include "lcd.h"

static LGFX lcd;

static void colorTest() {
  struct { uint32_t c; const char* name; } colors[] = {
    {TFT_RED, "DO"}, {TFT_GREEN, "XANH LA"}, {TFT_BLUE, "XANH DUONG"},
    {TFT_WHITE, "TRANG"}, {TFT_BLACK, "DEN"},
  };
  for (auto& c : colors) {
    Serial.printf("Mau: %s\n", c.name);
    lcd.fillScreen(c.c);
    delay(700);
  }
}

static void calibrate(bool force) {
  uint16_t cal[8];
  if (!force && loadTouchCalibration(cal)) {
    lcd.setTouchCalibrate(cal);
    Serial.println("Da nap hieu chinh cam ung da luu (giu nut XAC NHAN khi khoi dong de lam lai).");
    return;
  }
  lcd.fillScreen(TFT_BLACK);
  lcd.setTextColor(TFT_YELLOW, TFT_BLACK);
  lcd.setTextSize(2);
  lcd.setCursor(10, 120);
  lcd.println("Hieu chinh cam ung");
  lcd.setTextSize(1);
  lcd.setCursor(10, 150);
  lcd.println("An manh vao dau mui ten o tung goc");
  Serial.println("Hieu chinh: an manh vao dau mui ten o tung goc (4 goc).");
  Serial.println("  Neu an mai khong qua: kiem tra T_CS (GPIO16), T_IRQ (GPIO17), T_DO, T_DIN, T_CLK.");
  delay(1500);
  lcd.calibrateTouch(cal, TFT_WHITE, TFT_BLACK, 20);
  saveTouchCalibration(cal);
  Serial.print("Gia tri hieu chinh: ");
  for (int i = 0; i < 8; i++) Serial.printf("%u%s", cal[i], i < 7 ? ", " : "\n");
}

static void drawScreen() {
  lcd.fillScreen(TFT_BLACK);
  lcd.setTextColor(TFT_WHITE, TFT_BLACK);
  lcd.setTextSize(2);
  lcd.setCursor(10, 10);
  lcd.println("Che do ve");
  lcd.setTextSize(1);
  lcd.setCursor(10, 34);
  lcd.println("Cham de ve. Nhan nut XAC NHAN de xoa.");
}

void setup() {
  Serial.begin(115200);
  pinMode(PIN_BTN_ACK, INPUT_PULLUP);
  delay(300);
  Serial.println();
  Serial.println("=== BUOC 7: THU MAN HINH + CAM UNG ===");

  lcd.init();
  lcd.setRotation(0);  // dọc, hàng chân ở dưới
  // Lệnh 0xD3 của ILI9341 trả về 4 byte: dummy, 00, 93, 41. Đọc được "93 41" nghĩa là dây SDO (MISO) đúng.
  uint32_t id = lcd.getPanel()->readCommand(0xD3, 0, 4);
  uint8_t b[4] = {uint8_t(id), uint8_t(id >> 8), uint8_t(id >> 16), uint8_t(id >> 24)};
  Serial.printf("Doc ID man hinh qua SDO (MISO): %02X %02X %02X %02X\n", b[0], b[1], b[2], b[3]);
  if (b[2] == 0x93 && b[3] == 0x41) Serial.println("  -> Dung chip ILI9341, day SDO OK.");
  else Serial.println("  -> Khong doc duoc 93 41: kiem tra day SDO (GPIO13). Hinh van co the hien binh thuong.");

  colorTest();

  lcd.fillScreen(TFT_NAVY);
  lcd.setTextColor(TFT_WHITE, TFT_NAVY);
  lcd.setTextSize(2);
  lcd.setCursor(10, 100);
  lcd.println("AEGIS Zone Beacon");
  lcd.setTextColor(TFT_GREEN, TFT_NAVY);
  lcd.setCursor(10, 130);
  lcd.println("Man hinh OK");
  lcd.setTextColor(TFT_WHITE, TFT_NAVY);
  lcd.setTextSize(1);
  lcd.setCursor(10, 170);
  lcd.printf("%dx%d  ILI9341", (int)lcd.width(), (int)lcd.height());
  Serial.println("Hien chu: 'AEGIS Zone Beacon / Man hinh OK'");
  delay(2500);

  calibrate(digitalRead(PIN_BTN_ACK) == LOW);
  drawScreen();
  Serial.println("Che do ve: cham vao man hinh.");
}

void loop() {
  int32_t x, y;
  static uint32_t lastPrint = 0;
  if (lcd.getTouch(&x, &y)) {
    lcd.fillCircle(x, y, 3, TFT_YELLOW);
    if (millis() - lastPrint > 100) {
      lastPrint = millis();
      Serial.printf("Cham: x=%ld y=%ld\n", (long)x, (long)y);
    }
  }
  if (digitalRead(PIN_BTN_ACK) == LOW) {
    drawScreen();
    delay(300);
  }
  delay(5);
}
