#include <initializer_list>
#include "shim.h"
#define FW_RELEASE "1.4.0"
#define PN_WIFI_CHANNEL 6
static const int MAX_BOXES = 16;
enum Path : uint8_t { VIA_NET = 0, VIA_LORA = 1 };
enum LoraMode : uint8_t { LORA_OFF, LORA_AUTO, LORA_ON };
struct Box { bool live = false; Path path = VIA_NET; float nrssiAvg = -60; int lrssi = 0; };
static Box boxes[MAX_BOXES + 1];
static bool boxLive(const Box& x) { return x.live; }
static bool hostAlive = true, clkRun = false; static LoraMode loraMode = LORA_AUTO;
static long g_master = 0; static long masterMs() { return g_master; }
static int32_t lastClkErr = 4;
#include "link_display.inc"
static void frame(const char* n) { lastDraw = 0; displayUpdate(); oled.dump(n); }
int main() {
  bootAnimAt = 0;
  for (uint32_t t : {900u, 2000u}) { g_ms = t; char n[32]; snprintf(n, sizeof n, "link_boot_%04u.pbm", t); frame(n); }
  g_ms = 100000; hostAlive = false; loraMode = LORA_OFF; frame("link_nopc.pbm");
  hostAlive = true; loraMode = LORA_AUTO;
  boxes[1] = { true, VIA_NET, -52, 0 }; boxes[2] = { true, VIA_NET, -74, 0 }; boxes[3] = { true, VIA_LORA, -90, -97 };
  frame("link_ready.pbm");
  clkRun = true; g_master = 42300; frame("link_show.pbm");
}
