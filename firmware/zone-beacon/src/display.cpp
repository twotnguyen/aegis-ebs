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
  uint32_t bg = mode == 4 ? C(0, 115, 165)
              : mode == 3 ? C(200, 110, 0)
              : mode == 2 ? C(185, 0, 0)
              : mode == 1 ? C(0, 115, 45) : TFT_NAVY;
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
  const char* title = mode == 4 ? "CAI DAT WI-FI"
                    : mode == 3 ? "XAC MINH CAM BIEN"
                    : mode == 2 ? "AEGIS - KHAN CAP"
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
  if (s.portalActive) {
    uint32_t bg = C(12, 32, 52);
    lcd.fillRect(0, BODY_Y, W, BODY_H, bg);
    lcd.fillRect(0, BODY_Y, W, 32, C(0, 130, 185));
    drawCentered("CHE DO CAI DAT AP", W / 2, BODY_Y + 8, 2, TFT_WHITE, C(0, 130, 185));
    drawWrapped("1. Ket noi Wi-Fi (WPA2):", MARGIN, BODY_Y + 40, W - 2 * MARGIN, 1, 1, C(200, 230, 255), bg);
    drawCentered(s.portalSsid, W / 2, BODY_Y + 56, 2, TFT_YELLOW, bg);
    drawWrapped("Mat khau WPA2:", MARGIN, BODY_Y + 82, W - 2 * MARGIN, 1, 1, C(200, 230, 255), bg);
    drawCentered(s.portalPass, W / 2, BODY_Y + 96, 2, C(255, 210, 120), bg);
    drawWrapped("2. Mo trinh duyet truy cap:", MARGIN, BODY_Y + 124, W - 2 * MARGIN, 1, 1, C(200, 230, 255), bg);
    drawCentered("http://" + s.portalIp, W / 2, BODY_Y + 140, 2, C(120, 255, 180), bg);
    drawWrapped("Nhap Wi-Fi, IP/Domain Server & Ma thiet bi. Tu thu lai Wi-Fi cu sau 3 phut.",
                MARGIN, BODY_Y + 168, W - 2 * MARGIN, 1, 3, C(185, 205, 225), bg);
    return;
  }

  if (!s.alertUrgentUnacked && s.sensorStage == SensorStage::Verifying) {
    uint32_t bg = C(46, 28, 0);
    uint32_t banner = C(215, 130, 0);
    lcd.fillRect(0, BODY_Y, W, BODY_H, bg);
    lcd.fillRect(0, BODY_Y, W, 42, banner);
    drawCentered("PHAT HIEN CAM BIEN", W / 2, BODY_Y + 3, 2, TFT_BLACK, banner);
    drawCentered(s.preAlarmKind == "SENSOR_GAS" ? "KHI GAS (MQ-2)" : "LUA (KY-026)",
                 W / 2, BODY_Y + 22, 2, TFT_BLACK, banner);
    float sec = s.verifyElapsedMs / 1000.0f;
    float tgt = max<uint32_t>(s.verifyTargetMs, 1000) / 1000.0f;
    char prog[32];
    snprintf(prog, sizeof(prog), "XAC MINH: %.1fs / %.0fs", sec, tgt);
    drawCentered(prog, W / 2, BODY_Y + 56, 2, TFT_YELLOW, bg);

    int barW = W - 2 * MARGIN;
    int fillW = (int)(min<uint32_t>(s.verifyElapsedMs, s.verifyTargetMs) * (uint32_t)barW /
                      max<uint32_t>(s.verifyTargetMs, 1));
    lcd.drawRect(MARGIN, BODY_Y + 84, barW, 18, TFT_YELLOW);
    lcd.fillRect(MARGIN + 2, BODY_Y + 86, max(0, fillW - 4), 14, C(255, 190, 0));

    drawWrapped(s.preAlarmDetail, MARGIN, BODY_Y + 114, W - 2 * MARGIN, 1, 3, TFT_WHITE, bg);
    drawWrapped("Chua gui phong Admin. Se tu huy neu lua/gas bien mat truoc 5 giay.",
                MARGIN, BODY_Y + 154, W - 2 * MARGIN, 1, 3, C(255, 220, 165), bg);
    return;
  }

  if (!s.alertUrgentUnacked && s.sensorStage == SensorStage::WaitingAdmin) {
    uint32_t bg = C(58, 14, 0);
    uint32_t banner = C(220, 65, 0);
    lcd.fillRect(0, BODY_Y, W, BODY_H, bg);
    lcd.fillRect(0, BODY_Y, W, 42, banner);
    drawCentered("CHO ADMIN XAC NHAN", W / 2, BODY_Y + 3, 2, TFT_WHITE, banner);
    drawCentered(s.preAlarmKind == "SENSOR_GAS" ? "KHI GAS >= 5s" : "LUA >= 5s",
                 W / 2, BODY_Y + 22, 2, TFT_YELLOW, banner);

    char cdBuf[24];
    snprintf(cdBuf, sizeof(cdBuf), "%lus", (unsigned long)s.adminRemSec);
    drawCentered(cdBuf, W / 2, BODY_Y + 56, 4, TFT_YELLOW, bg);
    drawWrapped(s.preAlarmDetail, MARGIN, BODY_Y + 104, W - 2 * MARGIN, 1, 2, TFT_WHITE, bg);
    drawWrapped("Da gui ve phong Admin. Tu dong phat CRITICAL (coi lien tuc + chop do) neu khong phan hoi.",
                MARGIN, BODY_Y + 136, W - 2 * MARGIN, 1, 4, C(255, 210, 190), bg);
    return;
  }

  if (!s.alertUrgentUnacked && s.sensorStage == SensorStage::Dismissed) {
    uint32_t bg = C(0, 46, 20);
    lcd.fillRect(0, BODY_Y, W, BODY_H, bg);
    lcd.fillRect(0, BODY_Y, W, 42, C(0, 150, 65));
    drawCentered("ADMIN DA HUY", W / 2, BODY_Y + 3, 2, TFT_WHITE, C(0, 150, 65));
    drawCentered("(BAO GIA)", W / 2, BODY_Y + 22, 2, TFT_WHITE, C(0, 150, 65));
    drawWrapped(s.dismissNote.isEmpty() ? "Phong Admin da xac nhan bao gia. Khong phat canh bao." : s.dismissNote,
                MARGIN, BODY_Y + 66, W - 2 * MARGIN, 2, 4, C(180, 255, 200), bg);
    return;
  }

  if (s.preAlarm) {
    uint32_t bodyBg = C(58, 0, 0);
    uint32_t bannerBg = C(210, 0, 0);
    lcd.fillRect(0, BODY_Y, W, BODY_H, bodyBg);
    lcd.fillRect(0, BODY_Y, W, 42, bannerBg);
    drawCentered("KHAN CAP - CRITICAL", W / 2, BODY_Y + 3, 2, TFT_WHITE, bannerBg);
    drawCentered(s.preAlarmKind == "MANUAL_EVAC"
                     ? "SO TAN TOAN TOA (OFFLINE)"
                     : (s.preAlarmKind == "SENSOR_GAS" ? "KHI GAS (OFFLINE)" : "CHAY (OFFLINE)"),
                 W / 2, BODY_Y + 22, 2, TFT_YELLOW, bannerBg);

    int y = BODY_Y + 54;
    if (!s.preAlarmDetail.isEmpty()) {
      int used = drawWrapped(s.preAlarmDetail, MARGIN, y, W - 2 * MARGIN, 1, 3, TFT_WHITE, bodyBg);
      y += used * 11 + 8;
    }
    int sy = BODY_Y + BODY_H - 24;
    int maxLines = (sy - 4 - y) / 11;
    if (maxLines > 0) {
      drawWrapped("Tu dong bao dong cuc bo (mat mang/het 10s). Bam nut ACK hoac cho Admin tat.",
                  MARGIN, y, W - 2 * MARGIN, 1, maxLines, C(240, 205, 205), bodyBg);
    }
    if (s.preAlarmSilenced) {
      drawCentered("DA XAC NHAN (TAT COI)", W / 2, sy, 2, C(130, 255, 160), bodyBg);
    } else {
      drawCentered("COI KEU LIEN TUC!", W / 2, sy, 2, TFT_YELLOW, bodyBg);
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
    lcd.setCursor(MARGIN, y + 16);
    lcd.printf("Thiet bi : %s", s.deviceCode.isEmpty() ? AEGIS_DEVICE_CODE : s.deviceCode.c_str());
    lcd.setCursor(MARGIN, y + 32);  lcd.printf("May chu  : %s", s.host.isEmpty() ? "(chua tim thay)" : s.host.c_str());
    lcd.setCursor(MARGIN, y + 48);  lcd.printf("IP       : %s", s.ip.isEmpty() ? "(chua co)" : s.ip.c_str());
    if (!s.sensorStatus.isEmpty()) {
      lcd.setCursor(MARGIN, y + 64);
      lcd.printf("Cam bien : %s", s.sensorStatus.c_str());
    }
    return;
  }

  bool allClear = isAllClear(*a);
  bool isCriticalEvac = !allClear && (a->category == "EMERGENCY_EVAC" || priorityRank(a->priority) >= 4);
  uint32_t bodyBg = allClear ? C(0, 36, 16) : (isCriticalEvac ? C(58, 0, 0) : TFT_BLACK);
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
  } else if (a->category == "EMERGENCY_EVAC") {
    uint32_t bannerBg = C(210, 0, 0);
    lcd.fillRect(0, BODY_Y, W, 40, bannerBg);
    drawCentered("SO TAN KHAN CAP", W / 2, BODY_Y + 3, 2, TFT_WHITE, bannerBg);
    drawCentered("TOAN TOA NHA", W / 2, BODY_Y + 22, 2, TFT_YELLOW, bannerBg);
    y = BODY_Y + 46;
    int used = drawWrapped(a->title, MARGIN, y, W - 2 * MARGIN, 2, 3, TFT_WHITE, bodyBg);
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
  uint32_t instFg = allClear ? C(220, 250, 225) : (isCriticalEvac ? C(255, 220, 220) : C(215, 215, 215));
  if (maxLines > 0 && !a->instruction.isEmpty()) {
    drawWrapped(a->instruction, MARGIN, y, W - 2 * MARGIN, 1, maxLines, instFg, bodyBg);
  }

  if (a->userAcked) {
    if (isCriticalEvac) {
      drawCentered("CHO ADMIN BAO XANH", W / 2, sy, 2, TFT_YELLOW, bodyBg);
    } else {
      drawCentered("DA XAC NHAN", W / 2, sy, 2, allClear ? C(130, 255, 160) : TFT_GREEN, bodyBg);
    }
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
  if (s.portalActive) {
    drawCentered("Bam nut BOOT de huy & quay lai", W / 2, cy + 4, 1, C(160, 215, 255), TFT_BLACK);
  } else if (s.bootHoldMs >= 500) {
    int bar = (int)min<uint32_t>(s.bootHoldMs, 6000) * (W - 2 * MARGIN) / 6000;
    lcd.drawRect(MARGIN, FOOT_Y + 4, W - 2 * MARGIN, 14, TFT_CYAN);
    lcd.fillRect(MARGIN, FOOT_Y + 4, bar, 14, TFT_CYAN);
    drawCentered("GIU BOOT 6s: CAI WI-FI", W / 2, FOOT_Y + 24, 1, TFT_WHITE, TFT_BLACK);
  } else if (s.sosHoldMs > 0 && s.sosMode == 0) {
    int bar = (int)min<uint32_t>(s.sosHoldMs, 3000) * (W - 2 * MARGIN) / 3000;
    lcd.drawRect(MARGIN, FOOT_Y + 4, W - 2 * MARGIN, 14, TFT_RED);
    lcd.fillRect(MARGIN, FOOT_Y + 4, bar, 14, TFT_RED);
    drawCentered(s.sosHoldMs >= 3000 ? "DA PHAT SO TAN!" : "GIU SOS 3s: SO TAN", W / 2, FOOT_Y + 24, 2,
                 TFT_WHITE, TFT_BLACK);
  } else if (!s.alertUrgentUnacked && s.sensorStage == SensorStage::Verifying) {
    drawCentered("Dang xac minh 5s (chua bao dong)", W / 2, cy + 4, 1, TFT_YELLOW, TFT_BLACK);
  } else if (!s.alertUrgentUnacked && s.sensorStage == SensorStage::WaitingAdmin) {
    drawCentered("Cho phong Admin xac nhan/huy...", W / 2, cy + 4, 1, C(255, 180, 110), TFT_BLACK);
  } else if (!s.alertUrgentUnacked && s.sensorStage == SensorStage::Dismissed) {
    drawCentered("Admin da huy bao gia", W / 2, cy + 4, 1, C(130, 255, 160), TFT_BLACK);
  } else if (s.preAlarm && !s.preAlarmSilenced) {
    lcd.fillRect(4, FOOT_Y + 2, W - 8, FOOT_H - 4, C(0, 150, 60));
    drawCentered("CHAM DE XAC NHAN", W / 2, cy, 2, TFT_WHITE, C(0, 150, 60));
    footerHasButton = true;
  } else if (s.sosMode == 1) {
    lcd.fillRect(0, FOOT_Y, W, FOOT_H, C(220, 110, 0));
    drawCentered("DANG PHAT SO TAN...", W / 2, cy, 2, TFT_WHITE, C(220, 110, 0));
  } else if (s.sosMode == 2 && !s.alert) {
    lcd.fillRect(0, FOOT_Y, W, FOOT_H, C(200, 0, 0));
    drawCentered("DA PHAT SO TAN", W / 2, cy, 2, TFT_WHITE, C(200, 0, 0));
  } else if (s.preAlarm && s.preAlarmSilenced) {
    drawCentered("Chi xanh lai khi Admin bao an toan", W / 2, cy + 4, 1, TFT_YELLOW, TFT_BLACK);
  } else if (s.alert && !s.alert->userAcked) {
    lcd.fillRect(4, FOOT_Y + 2, W - 8, FOOT_H - 4, C(0, 150, 60));
    drawCentered("CHAM DE XAC NHAN", W / 2, cy, 2, TFT_WHITE, C(0, 150, 60));
    footerHasButton = true;
  } else if (s.alert && !isAllClear(*s.alert) && priorityRank(s.alert->priority) >= 4) {
    drawCentered("Chi xanh lai khi Admin bao an toan", W / 2, cy + 4, 1, TFT_YELLOW, TFT_BLACK);
  } else {
    drawCentered("SOS 3s: So tan | BOOT 6s: Wi-Fi", W / 2, cy + 4, 1, TFT_DARKGREY, TFT_BLACK);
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

  bool activeCritical = s.alert && !isAllClear(*s.alert) && priorityRank(s.alert->priority) >= 4;
  int mode = s.portalActive ? 4
           : (!s.alertUrgentUnacked && s.sensorStage == SensorStage::Verifying) ? 3
           : (s.preAlarm || activeCritical || (!s.alertUrgentUnacked && s.sensorStage == SensorStage::WaitingAdmin)) ? 2
           : ((!s.alertUrgentUnacked && s.sensorStage == SensorStage::Dismissed) || (s.alert && isAllClear(*s.alert))) ? 1
           : 0;
  bool showPill = !s.portalActive && !s.preAlarm && !activeCritical && s.sensorStage == SensorStage::Idle &&
                  (!s.alert || s.alert->userAcked) && s.sosHoldMs == 0 && s.sosMode == 0;
  int hk = (mode << 1) | (showPill ? 1 : 0);
  if (hk != headKey) { headKey = hk; drawHeader(mode, showPill); }

  String nk = s.portalActive ? "PORTAL" : String((int)s.net);
  if (nk != netKey) { netKey = nk; drawNet(s.net); }

  String bk;
  if (s.portalActive) {
    bk = "AP|" + s.portalSsid + "|" + s.portalPass + "|" + s.portalIp;
  } else if (!s.alertUrgentUnacked && s.sensorStage == SensorStage::Verifying) {
    uint32_t vb = s.verifyElapsedMs / 200;
    bk = "VER|" + s.preAlarmKind + "|" + String(vb) + "|" + s.preAlarmDetail;
  } else if (!s.alertUrgentUnacked && s.sensorStage == SensorStage::WaitingAdmin) {
    bk = "WAIT|" + s.preAlarmKind + "|" + String(s.adminRemSec) + "|" + s.preAlarmDetail;
  } else if (!s.alertUrgentUnacked && s.sensorStage == SensorStage::Dismissed) {
    bk = "DIS|" + s.dismissNote;
  } else if (s.preAlarm) {
    bk = "PA|" + String((int)s.net) + "|" + s.sosMode + "|" + (s.preAlarmSilenced ? "s" : "a") +
         "|" + s.preAlarmKind + "|" + s.preAlarmDetail;
  } else {
    bk = String((int)s.net) + "|" + s.deviceCode + "|" + s.host + "|" + s.ip + "|" + s.zoneCode + "|" +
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
  int bBucket = s.bootHoldMs >= 500 ? (int)min<uint32_t>(s.bootHoldMs / 300, 20) + 1 : 0;
  String fk = String(s.portalActive ? 1 : 0) + "|" + String(bucket) + "|" + String(bBucket) + "|" +
              String((int)s.sensorStage) + "|" + s.sosMode + "|" +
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
