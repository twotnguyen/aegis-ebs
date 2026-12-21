#pragma once
// Cấu hình LovyanGFX cho màn hình TFT 2.4" ILI9341 (240x320) + cảm ứng điện trở XPT2046.
// Màn hình và cảm ứng dùng chung một bus SPI, mỗi chip có chân CS riêng.
#define LGFX_USE_V1
#include <LovyanGFX.hpp>
#include <Preferences.h>
#include "pins.h"

class LGFX : public lgfx::LGFX_Device {
  lgfx::Panel_ILI9341 panel_;
  lgfx::Bus_SPI bus_;
  lgfx::Touch_XPT2046 touch_;

 public:
  LGFX() {
    {
      auto cfg = bus_.config();
      cfg.spi_host = SPI2_HOST;
      cfg.spi_mode = 0;
      // Dây cắm breadboard dài 20 cm: giữ tốc độ vừa phải cho ổn định.
      cfg.freq_write = 20000000;
      cfg.freq_read = 8000000;
      cfg.spi_3wire = false;
      cfg.use_lock = true;
      cfg.dma_channel = SPI_DMA_CH_AUTO;
      cfg.pin_sclk = PIN_SPI_SCK;
      cfg.pin_mosi = PIN_SPI_MOSI;
      cfg.pin_miso = PIN_SPI_MISO;
      cfg.pin_dc = PIN_TFT_DC;
      bus_.config(cfg);
      panel_.setBus(&bus_);
    }
    {
      auto cfg = panel_.config();
      cfg.pin_cs = PIN_TFT_CS;
      cfg.pin_rst = PIN_TFT_RST;
      cfg.pin_busy = -1;
      cfg.panel_width = 240;
      cfg.panel_height = 320;
      cfg.offset_x = 0;
      cfg.offset_y = 0;
      cfg.offset_rotation = 0;
      cfg.dummy_read_pixel = 8;
      cfg.dummy_read_bits = 1;
      cfg.readable = true;
      cfg.invert = false;
      cfg.rgb_order = false;
      cfg.dlen_16bit = false;
      cfg.bus_shared = true;  // chung bus với cảm ứng
      panel_.config(cfg);
    }
    {
      auto cfg = touch_.config();
      // Giá trị thô mặc định; bài thử bước 7 sẽ hiệu chỉnh lại và lưu vào flash.
      cfg.x_min = 300;
      cfg.x_max = 3900;
      cfg.y_min = 3700;
      cfg.y_max = 200;
      cfg.pin_int = PIN_TOUCH_IRQ;
      cfg.bus_shared = true;
      cfg.offset_rotation = 0;
      cfg.spi_host = SPI2_HOST;
      cfg.freq = 1000000;
      cfg.pin_sclk = PIN_SPI_SCK;
      cfg.pin_mosi = PIN_SPI_MOSI;
      cfg.pin_miso = PIN_SPI_MISO;
      cfg.pin_cs = PIN_TOUCH_CS;
      touch_.config(cfg);
      panel_.setTouch(&touch_);
    }
    setPanel(&panel_);
  }
};

// Lưu / đọc 8 giá trị hiệu chỉnh cảm ứng trong NVS (namespace "hwtest").
inline bool loadTouchCalibration(uint16_t cal[8]) {
  Preferences p;
  if (!p.begin("hwtest", true)) return false;
  size_t n = p.getBytes("touchcal", cal, 8 * sizeof(uint16_t));
  p.end();
  return n == 8 * sizeof(uint16_t);
}

inline void saveTouchCalibration(const uint16_t cal[8]) {
  Preferences p;
  p.begin("hwtest", false);
  p.putBytes("touchcal", cal, 8 * sizeof(uint16_t));
  p.end();
}
