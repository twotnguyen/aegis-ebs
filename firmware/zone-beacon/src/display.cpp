#include "display.h"
#include "lcd.h"
#include "secrets.h"

static LGFX lcd;
static bool ready = false;
static bool touchCalibrated = false;
static bool headerHasTestPill = false;
static bool displayNeedsFullRedraw = false;
static bool touchWasDown = false;

static constexpr int W = 240, H = 320;
static constexpr int HEAD_H = 30;
static constexpr int TEST_PILL_X = 186, TEST_PILL_Y = 3, TEST_PILL_W = 50, TEST_PILL_H = 24;
static constexpr int NET_Y = 34, NET_H = 26;
static constexpr int BODY_Y = 64, BODY_H = 206;
static constexpr int FOOT_Y = 274, FOOT_H = H - FOOT_Y;
static constexpr int MARGIN = 8;

// ---------- bỏ dấu tiếng Việt ----------
static uint32_t nextCp(const char*& p) {
  uint8_t c = (uint8_t)*p++;
  if (c < 0x80) return c;
  int extra = (c >= 0xF0) ? 3 : (c >= 0xE0) ? 2 : 1;
  uint32_t cp = c & (0x3F >> extra);
  while (extra-- > 0 && ((uint8_t)*p & 0xC0) == 0x80) cp = (cp << 6) | ((uint8_t)*p++ & 0x3F);
  return cp;
}

struct FoldGroup { char base; const char* chars; };
static const FoldGroup FOLD[] = {
    {'a', "àáảãạăằắẳẵặâầấẩẫậ"}, {'A', "ÀÁẢÃẠĂẰẮẲẴẶÂẦẤẨẪẬ"},
    {'e', "èéẻẽẹêềếểễệ"},       {'E', "ÈÉẺẼẸÊỀẾỂỄỆ"},
    {'i', "ìíỉĩị"},             {'I', "ÌÍỈĨỊ"},
    {'o', "òóỏõọôồốổỗộơờớởỡợ"}, {'O', "ÒÓỎÕỌÔỒỐỔỖỘƠỜỚỞỠỢ"},
    {'u', "ùúủũụưừứửữự"},       {'U', "ÙÚỦŨỤƯỪỨỬỮỰ"},
    {'y', "ỳýỷỹỵ"},             {'Y', "ỲÝỶỸỴ"},
    {'d', "đ"},                 {'D', "Đ"},
};

static char foldCp(uint32_t cp, const char*& extra) {
  extra = nullptr;
  if (cp < 0x80) return (char)cp;
  for (const FoldGroup& g : FOLD) {
    const char* p = g.chars;
    while (*p) if (nextCp(p) == cp) return g.base;
  }
  switch (cp) {
    case 0x2013: case 0x2014: return '-';
    case 0x2018: case 0x2019: return '\'';
    case 0x201C: case 0x201D: return '"';
    case 0x2026: extra = ".."; return '.';
    case 0x0300 ... 0x036F: return 0;  // dấu rời (chuỗi NFD): bỏ
    default: return '?';
  }
}

static String fold(const String& in) {
  String out;
  out.reserve(in.length());
  const char* p = in.c_str();
  while (*p) {
    const char* extra;
    char c = foldCp(nextCp(p), extra);
    if (!c) continue;
    if (c == '\n' || c == '\r' || c == '\t') c = ' ';
    out += c;
    if (extra) out += extra;
  }
  return out;
}

// ---------- vẽ chữ xuống dòng ----------
// Trả về số dòng đã vẽ. Quá maxLines thì dòng cuối bị cắt và thêm "...".
static int drawWrapped(const String& text, int x, int y, int w, int size, int maxLines,
                       uint32_t fg, uint32_t bg = TFT_BLACK) {
  static constexpr int MAX_WRAP_LINES = 16;
  lcd.setTextSize(size);
  lcd.setTextColor(fg, bg);
  String lines[MAX_WRAP_LINES];
  int nLines = 0;
  bool overflow = false;
  String s = fold(text);
  s.trim();
  String line;
  int i = 0, n = s.length();
  auto flush = [&]() {
    if (nLines >= maxLines || nLines >= MAX_WRAP_LINES) { overflow = true; return; }
    lines[nLines++] = line;
    line = "";
  };
  while (i < n && !overflow) {
    int j = i;
    while (j < n && s[j] != ' ') j++;
    String word = s.substring(i, j);
    i = j + 1;
    if (word.isEmpty()) continue;
    String trial = line.isEmpty() ? word : line + " " + word;
    if (lcd.textWidth(trial) <= w) { line = trial; continue; }
    if (!line.isEmpty()) flush();
    // Từ dài hơn cả dòng: cắt cứng.
    while (!overflow && lcd.textWidth(word) > w) {
      int k = word.length();
      while (k > 1 && lcd.textWidth(word.substring(0, k)) > w) k--;
      line = word.substring(0, k);
      flush();
      word = word.substring(k);
    }
    line = word;
  }
  if (!overflow && !line.isEmpty()) flush();
  if (overflow && nLines > 0) {
    String& last = lines[nLines - 1];
    while (!last.isEmpty() && lcd.textWidth(last + "...") > w) last.remove(last.length() - 1);
    last += "...";
  }
  int lh = 8 * size + 3;
  for (int k = 0; k < nLines; k++) {
    lcd.setCursor(x, y + k * lh);
    lcd.print(lines[k]);
  }
  return nLines;
}

static void drawCentered(const String& text, int cx, int y, int size, uint32_t fg, uint32_t bg) {
  String s = fold(text);
  lcd.setTextSize(size);
  lcd.setTextColor(fg, bg);
  lcd.setCursor(cx - lcd.textWidth(s) / 2, y);
  lcd.print(s);
}

// ---------- màu và nhãn ----------
static uint32_t C(uint8_t r, uint8_t g, uint8_t b) { return lcd.color565(r, g, b); }

static void priorityStyle(const String& p, const char*& label, uint32_t& bg, uint32_t& fg) {
  if (p == "CRITICAL") { label = "KHAN CAP - CRITICAL"; bg = C(200, 0, 0); fg = TFT_WHITE; }
  else if (p == "EMERGENCY") { label = "KHAN CAP"; bg = C(220, 70, 0); fg = TFT_WHITE; }
  else if (p == "WARNING") { label = "CANH BAO"; bg = C(240, 190, 0); fg = TFT_BLACK; }
  else { label = "THONG TIN"; bg = C(0, 100, 200); fg = TFT_WHITE; }
}

static void netStyle(NetState s, const char*& label, uint32_t& bg) {
  switch (s) {
    case NetState::Booting:        label = "Khoi dong"; bg = C(90, 90, 90); break;
    case NetState::WifiConnecting: label = "Dang noi WiFi"; bg = C(0, 70, 180); break;
    case NetState::Discovering:    label = "Tim may chu"; bg = C(0, 120, 130); break;
    case NetState::TlsConnecting:  label = "Ket noi an toan"; bg = C(0, 120, 130); break;
    case NetState::Online:         label = "TRUC TUYEN"; bg = C(0, 130, 50); break;
    case NetState::WifiFailed:     label = "MAT WIFI"; bg = C(150, 0, 120); break;
    case NetState::AuthFailed:     label = "SAI THONG TIN"; bg = C(150, 0, 120); break;
    default:                       label = "?"; bg = C(90, 90, 90); break;
  }
}

// ---------- các vùng ----------
static void drawHeader(int mode = 0, bool showTestPill = false) {
  uint32_t bg = mode == 2 ? C(185, 0, 0) : mode == 1 ? C(0, 115, 45) : TFT_NAVY;
  headerHasTestPill = showTestPill;
  lcd.fillRect(0, 0, W, HEAD_H, bg);
  if (showTestPill) {
    const char* shortTitle = mode == 1 ? "AEGIS AN TOAN" : "AEGIS Beacon";
    lcd.setTextSize(2);
    lcd.setTextColor(TFT_WHITE, bg);
    lcd.setCursor(8, 7);
    lcd.print(shortTitle);
    uint32_t pillBg = mode == 1 ? C(0, 82, 32) : C(22, 86, 175);
    lcd.fillRoundRect(TEST_PILL_X, TEST_PILL_Y, TEST_PILL_W, TEST_PILL_H, 5, pillBg);
    lcd.drawRoundRect(TEST_PILL_X, TEST_PILL_Y, TEST_PILL_W, TEST_PILL_H, 5, C(150, 210, 255));
    drawCentered("TEST", TEST_PILL_X + TEST_PILL_W / 2, TEST_PILL_Y + 8, 1, TFT_WHITE, pillBg);
    return;
  }
  const char* title = mode == 2 ? "AEGIS - PRE-ALARM"
                                : mode == 1 ? "AEGIS - DA AN TOAN" : "AEGIS Zone Beacon";
  drawCentered(title, W / 2, 7, 2, TFT_WHITE, bg);
}

static void drawNet(NetState s) {
  const char* label;
  uint32_t bg;
  netStyle(s, label, bg);
  lcd.fillRect(0, NET_Y, W, NET_H, bg);
  drawCentered(label, W / 2, NET_Y + 5, 2, TFT_WHITE, bg);
}

static void drawBody(const DisplayState& s) {
  if (s.preAlarm) {
    uint32_t bodyBg = C(48, 0, 0);
    uint32_t bannerBg = C(210, 0, 0);
    lcd.fillRect(0, BODY_Y, W, BODY_H, bodyBg);
    lcd.fillRect(0, BODY_Y, W, 42, bannerBg);
    drawCentered("CANH BAO CAM BIEN", W / 2, BODY_Y + 3, 2, TFT_WHITE, bannerBg);
    drawCentered(s.preAlarmKind == "SENSOR_GAS" ? "KHI/KHOI (MQ-2)" : "LUA (KY-026)",
                 W / 2, BODY_Y + 22, 2, TFT_WHITE, bannerBg);

    if (s.sosMode == 1) {
      drawCentered("DANG GUI SOS...", W / 2, BODY_Y + 48, 2, C(255, 210, 80), bodyBg);
    } else if (s.net != NetState::Online) {
      drawCentered("CHO KET NOI SOS", W / 2, BODY_Y + 48, 2, C(255, 190, 80), bodyBg);
    } else {
      drawCentered("DA GUI SOS", W / 2, BODY_Y + 48, 2, TFT_YELLOW, bodyBg);
    }

    int y = BODY_Y + 74;
    if (!s.preAlarmDetail.isEmpty()) {
      int used = drawWrapped(s.preAlarmDetail, MARGIN, y, W - 2 * MARGIN, 1, 3, TFT_WHITE, bodyBg);
      y += used * 11 + 8;
    }
    int sy = BODY_Y + BODY_H - 24;
    int maxLines = (sy - 4 - y) / 11;
    if (maxLines > 0) {
      drawWrapped("Bao dong tai phong. Cho truc ban xac minh va nang cap (Escalate).",
                  MARGIN, y, W - 2 * MARGIN, 1, maxLines, C(240, 205, 205), bodyBg);
    }
    if (s.preAlarmSilenced) {
      drawCentered("DA TAT COI TAI CHO", W / 2, sy, 2, C(130, 255, 160), bodyBg);
    } else {
      drawCentered("COI DANG KEU", W / 2, sy, 2, TFT_YELLOW, bodyBg);
    }
    return;
  }

  InboxAlert* a = s.alert;
  if (!a) {
    lcd.fillRect(0, BODY_Y, W, BODY_H, TFT_BLACK);
    drawCentered("Khong co canh bao", W / 2, BODY_Y + 18, 2, TFT_GREEN, TFT_BLACK);
    int y = BODY_Y + 46;
    if (!s.zoneLabel.isEmpty()) {
      String zf = fold(s.zoneLabel);
      zf.trim();
      lcd.setTextSize(2);
      if (lcd.textWidth(zf) <= W - 2 * MARGIN) {
        drawCentered(zf, W / 2, y, 2, C(120, 220, 255), TFT_BLACK);
        y += 24;
      } else {
        int used = drawWrapped(zf, MARGIN, y, W - 2 * MARGIN, 2, 2, C(120, 220, 255), TFT_BLACK);
        y += used * 19 + 6;
      }
    }
    lcd.setTextSize(1);
    lcd.setTextColor(TFT_DARKGREY, TFT_BLACK);
    y = max(y + 10, BODY_Y + 94);
    lcd.setCursor(MARGIN, y);
    if (!s.zoneCode.isEmpty() && s.floorNumber > 0) {
      lcd.printf("Khu vuc  : %s (Tang %d)", s.zoneCode.c_str(), s.floorNumber);
    } else if (!s.zoneCode.isEmpty()) {
      lcd.printf("Khu vuc  : %s", s.zoneCode.c_str());
    } else if (s.floorNumber > 0) {
      lcd.printf("Khu vuc  : Tang %d", s.floorNumber);
    } else {
      lcd.print("Khu vuc  : (chua xac thuc)");
    }
    lcd.setCursor(MARGIN, y + 16);  lcd.printf("Thiet bi : %s", AEGIS_DEVICE_CODE);
    lcd.setCursor(MARGIN, y + 32);  lcd.printf("May chu  : %s", s.host.isEmpty() ? "(chua tim thay)" : s.host.c_str());
    lcd.setCursor(MARGIN, y + 48);  lcd.printf("IP       : %s", s.ip.isEmpty() ? "(chua co)" : s.ip.c_str());
    if (!s.sensorStatus.isEmpty()) {
      lcd.setCursor(MARGIN, y + 64);
      lcd.printf("Cam bien : %s", s.sensorStatus.c_str());
    }
    return;
  }

  bool allClear = isAllClear(*a);
  uint32_t bodyBg = allClear ? C(0, 36, 16) : TFT_BLACK;
  lcd.fillRect(0, BODY_Y, W, BODY_H, bodyBg);

  int y = BODY_Y;
  if (allClear) {
    uint32_t bannerBg = C(0, 160, 60);
    lcd.fillRect(0, BODY_Y, W, 40, bannerBg);
    drawCentered("ALL CLEAR", W / 2, BODY_Y + 3, 2, TFT_WHITE, bannerBg);
    drawCentered("DA AN TOAN", W / 2, BODY_Y + 22, 2, TFT_WHITE, bannerBg);
    y = BODY_Y + 46;
    int used = drawWrapped(a->title, MARGIN, y, W - 2 * MARGIN, 2, 2, TFT_WHITE, bodyBg);
    y += used * 19 + 4;
  } else {
    const char* label;
    uint32_t bg, fg;
    priorityStyle(a->priority, label, bg, fg);
    lcd.fillRect(0, BODY_Y, W, 26, bg);
    drawCentered(label, W / 2, BODY_Y + 5, 2, fg, bg);
    y = BODY_Y + 32;
    int used = drawWrapped(a->title, MARGIN, y, W - 2 * MARGIN, 2, 3, TFT_WHITE, bodyBg);
    y += used * 19 + 4;
  }

  // Dòng trạng thái xác nhận ở đáy vùng nội dung.
  int sy = BODY_Y + BODY_H - 24;
  // Hướng dẫn sơ tán dùng cỡ chữ size=1 (11 px/dòng, ~37 ký tự/dòng) để đọc trọn vẹn câu dài.
  static constexpr int INST_LH = 8 * 1 + 3;
  int maxLines = (sy - 4 - y) / INST_LH;
  uint32_t instFg = allClear ? C(220, 250, 225) : C(215, 215, 215);
  if (maxLines > 0 && !a->instruction.isEmpty()) {
    drawWrapped(a->instruction, MARGIN, y, W - 2 * MARGIN, 1, maxLines, instFg, bodyBg);
  }

  if (a->userAcked) {
    drawCentered("DA XAC NHAN", W / 2, sy, 2, allClear ? C(130, 255, 160) : TFT_GREEN, bodyBg);
  } else {
    String t = "CHO XAC NHAN";
    if (s.otherUnacked > 0) t += " (+" + String(s.otherUnacked) + ")";
    drawCentered(t, W / 2, sy, 2, TFT_YELLOW, bodyBg);
  }
}

static bool footerHasButton = false;

static void drawFooter(const DisplayState& s) {
  lcd.fillRect(0, FOOT_Y, W, FOOT_H, TFT_BLACK);
  footerHasButton = false;
  int cy = FOOT_Y + (FOOT_H - 16) / 2;
  if (s.sosHoldMs > 0 && s.sosMode == 0) {
    int bar = (int)min<uint32_t>(s.sosHoldMs, 3000) * (W - 2 * MARGIN) / 3000;
    lcd.drawRect(MARGIN, FOOT_Y + 4, W - 2 * MARGIN, 14, TFT_RED);
    lcd.fillRect(MARGIN, FOOT_Y + 4, bar, 14, TFT_RED);
    drawCentered(s.sosHoldMs >= 3000 ? "DA KICH HOAT SOS" : "GIU NUT SOS...", W / 2, FOOT_Y + 24, 2,
                 TFT_WHITE, TFT_BLACK);
  } else if (s.preAlarm && !s.preAlarmSilenced) {
    lcd.fillRect(4, FOOT_Y + 2, W - 8, FOOT_H - 4, C(0, 150, 60));
    drawCentered("CHAM DE TAT COI", W / 2, cy, 2, TFT_WHITE, C(0, 150, 60));
    footerHasButton = true;
  } else if (s.sosMode == 1) {
    lcd.fillRect(0, FOOT_Y, W, FOOT_H, C(220, 110, 0));
    drawCentered("DANG GUI SOS...", W / 2, cy, 2, TFT_WHITE, C(220, 110, 0));
  } else if (s.sosMode == 2) {
    lcd.fillRect(0, FOOT_Y, W, FOOT_H, C(200, 0, 0));
    drawCentered("DA GUI SOS", W / 2, cy, 2, TFT_WHITE, C(200, 0, 0));
  } else if (s.preAlarm && s.preAlarmSilenced) {
    drawCentered("Nhan ACK de dong khung canh bao", W / 2, cy + 4, 1, TFT_LIGHTGREY, TFT_BLACK);
  } else if (s.alert && !s.alert->userAcked) {
    lcd.fillRect(4, FOOT_Y + 2, W - 8, FOOT_H - 4, C(0, 150, 60));
    drawCentered("CHAM DE XAC NHAN", W / 2, cy, 2, TFT_WHITE, C(0, 150, 60));
    footerHasButton = true;
  } else {
    drawCentered("Giu nut SOS 3 giay = bao khan", W / 2, cy + 4, 1, TFT_DARKGREY, TFT_BLACK);
  }
}

// ---------- API ----------
void displayBegin() {
  lcd.init();
  lcd.setRotation(0);
  uint16_t cal[8];
  touchCalibrated = loadTouchCalibration(cal);
  if (touchCalibrated) lcd.setTouchCalibrate(cal);  // do bài thử buoc7-man-hinh hoặc self-test lưu
  lcd.fillScreen(TFT_BLACK);
  drawHeader(0, true);
  drawNet(NetState::Booting);
  ready = true;
}

void displayInvalidate() {
  displayNeedsFullRedraw = true;
  touchWasDown = true;  // prevent finger lift after exiting self-test from triggering main UI
}

LGFX& displayLcd() { return lcd; }
bool displayReady() { return ready; }
bool displayTouchCalibrated() { return touchCalibrated; }
void displaySetTouchCalibrated(bool calibrated) { touchCalibrated = calibrated; }

void displayUpdate(const DisplayState& s) {
  if (!ready) return;
  static int headKey = -1;
  static String netKey, bodyKey, footKey;

  if (displayNeedsFullRedraw) {
    lcd.fillScreen(TFT_BLACK);
    headKey = -1;
    netKey = "";
    bodyKey = "";
    footKey = "";
    displayNeedsFullRedraw = false;
  }

  int mode = s.preAlarm ? 2 : (s.alert && isAllClear(*s.alert)) ? 1 : 0;
  bool showPill = !s.preAlarm && (!s.alert || s.alert->userAcked) && s.sosHoldMs == 0 && s.sosMode == 0;
  int hk = (mode << 1) | (showPill ? 1 : 0);
  if (hk != headKey) { headKey = hk; drawHeader(mode, showPill); }

  String nk = String((int)s.net);
  if (nk != netKey) { netKey = nk; drawNet(s.net); }

  String bk;
  if (s.preAlarm) {
    bk = "PA|" + String((int)s.net) + "|" + s.sosMode + "|" + (s.preAlarmSilenced ? "s" : "a") +
         "|" + s.preAlarmKind + "|" + s.preAlarmDetail;
  } else {
    bk = String((int)s.net) + "|" + s.host + "|" + s.ip + "|" + s.zoneCode + "|" +
         s.zoneLabel + "|" + s.floorNumber + "|" + s.otherUnacked + "|";
    if (s.alert) {
      bk += s.alert->alertId + ":" + s.alert->revision + ":" + s.alert->category + ":" +
            s.alert->userAcked;
    } else {
      bk += s.sensorStatus;
    }
  }
  if (bk != bodyKey) { bodyKey = bk; drawBody(s); }

  int bucket = s.sosHoldMs ? (int)min<uint32_t>(s.sosHoldMs / 150, 20) + 1 : 0;
  String fk = String(bucket) + "|" + s.sosMode + "|" +
              (s.preAlarm ? (s.preAlarmSilenced ? "ps" : "pa") : "pn") + "|" +
              (s.alert ? (s.alert->userAcked ? "a" : "u") : "n");
  if (fk != footKey) { footKey = fk; drawFooter(s); }
}

DisplayTouch displayPollTouch() {
  static uint32_t lastPoll = 0;
  uint32_t now = millis();
  if (!ready || now - lastPoll < 25) return DisplayTouch::None;
  lastPoll = now;
  int32_t x, y;
  bool touching = lcd.getTouch(&x, &y);
  DisplayTouch result = DisplayTouch::None;
  if (touching && !touchWasDown) {
    if (footerHasButton && y >= FOOT_Y) {
      result = DisplayTouch::Ack;
    } else if (headerHasTestPill && x >= TEST_PILL_X - 12 && y <= HEAD_H + 10) {
      result = DisplayTouch::TestPill;
    }
  }
  touchWasDown = touching;
  return result;
}

bool displayTouchedAck() {
  return displayPollTouch() == DisplayTouch::Ack;
}
