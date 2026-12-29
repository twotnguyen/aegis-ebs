#pragma once
#include <Arduino.h>

// Nút nhấn có chống dội (debounce). Nối nút giữa chân GPIO và GND.
class Button {
 public:
  explicit Button(int pin, uint32_t debounceMs = 30) : pin_(pin), debounceMs_(debounceMs) {}

  void begin() {
    pinMode(pin_, INPUT_PULLUP);
    syncState();
  }

  // Re-sync debounced state without firing an edge (e.g., when leaving self-test mode).
  void syncState() {
    stable_ = raw_ = digitalRead(pin_) == LOW;
    changedAt_ = pressedAt_ = millis();
  }

  // Gọi liên tục trong loop(). Trả về true đúng một lần mỗi khi trạng thái ổn định thay đổi.
  bool update() {
    bool now = digitalRead(pin_) == LOW;
    uint32_t t = millis();
    if (now != raw_) {
      raw_ = now;
      changedAt_ = t;
    }
    if (raw_ != stable_ && t - changedAt_ >= debounceMs_) {
      stable_ = raw_;
      if (stable_) pressedAt_ = t;
      return true;
    }
    return false;
  }

  bool pressed() const { return stable_; }
  // Thời gian đã giữ nút (ms); 0 nếu không nhấn.
  uint32_t heldMs() const { return stable_ ? millis() - pressedAt_ : 0; }
  // Thời gian giữ của lần nhấn vừa kết thúc.
  uint32_t lastPressMs() const { return millis() - pressedAt_; }

 private:
  int pin_;
  uint32_t debounceMs_;
  bool raw_ = false, stable_ = false;
  uint32_t changedAt_ = 0, pressedAt_ = 0;
};
