// Host stand-in for the bits of Arduino + U8g2 the box/link display code uses (renders into a bitmap).
#include <cstdio>
#include <cstdint>
#include <cstring>
#include <cmath>
extern "C" {
#include "u8g2.h"
}
static uint32_t g_ms = 100000;
static uint32_t millis() { return g_ms; }
static void delay(int) {}
#define LOW 0
#define HIGH 1
#define OUTPUT 1
#define INPUT_PULLUP 2
static int  digitalRead(int) { return HIGH; }
static void digitalWrite(int, int) {}
static void pinMode(int, int) {}
static const int Vext = 36, RST_OLED = 21, SCL_OLED = 18, SDA_OLED = 17;
struct U8G2_SSD1306_128X64_NONAME_F_HW_I2C {
  u8g2_t u;
  U8G2_SSD1306_128X64_NONAME_F_HW_I2C(const void*, int, int, int) { u8g2_Setup_ssd1306_128x64_noname_f(&u, U8G2_R0, u8x8_dummy_cb, u8x8_dummy_cb); u8g2_SetFontPosBaseline(&u); }
  void begin() {}
  void setBusClock(long) {}
  void clearBuffer() { u8g2_ClearBuffer(&u); }
  void sendBuffer() {}
  void setFont(const uint8_t* f) { u8g2_SetFont(&u, f); }
  int  drawStr(int x, int y, const char* s) { return u8g2_DrawStr(&u, x, y, s); }
  int  getStrWidth(const char* s) { return u8g2_GetStrWidth(&u, s); }
  void drawBox(int x, int y, int w, int h) { u8g2_DrawBox(&u, x, y, w, h); }
  void drawFrame(int x, int y, int w, int h) { u8g2_DrawFrame(&u, x, y, w, h); }
  void drawHLine(int x, int y, int w) { u8g2_DrawHLine(&u, x, y, w); }
  void drawLine(int a, int b, int c, int d) { u8g2_DrawLine(&u, a, b, c, d); }
  void drawPixel(int x, int y) { if (x >= 0 && y >= 0 && x < 128 && y < 64) u8g2_DrawPixel(&u, x, y); }
  void drawDisc(int x, int y, int r) { u8g2_DrawDisc(&u, x, y, r, U8G2_DRAW_ALL); }
  void drawCircle(int x, int y, int r) { u8g2_DrawCircle(&u, x, y, r, U8G2_DRAW_ALL); }
  void setDrawColor(int c) { u8g2_SetDrawColor(&u, c); }
  void dump(const char* path) {
    const uint8_t* b = u8g2_GetBufferPtr(&u);      // SSD1306 page layout: 8 rows per byte, bit = y % 8
    FILE* f = fopen(path, "w"); fprintf(f, "P1\n128 64\n");
    for (int y = 0; y < 64; y++) { for (int x = 0; x < 128; x++) fprintf(f, "%d ", (b[(y / 8) * 128 + x] >> (y % 8)) & 1); fprintf(f, "\n"); }
    fclose(f);
  }
};
