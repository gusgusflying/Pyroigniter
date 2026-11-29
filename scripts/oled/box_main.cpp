#include <initializer_list>
#include "shim.h"
// ---- the box firmware globals the display reads
#define BOX_NUMBER 1
#define FW_RELEASE "4.6.0"
#define PN_WIFI_CHANNEL 6
#define PN_HAS_LORA 1
static bool pnLoraOk = true;
static const int NUM_CHANNELS = 8;
static const int PIN_BUTTON = 0;
enum class State { SAFE, ARMED, COUNTDOWN, SHOW };
enum Src : uint8_t { SRC_NONE = 0, SRC_BLE = 1, SRC_NET = 2 };
static const char* srcName(Src s) { return s == SRC_BLE ? "phone" : s == SRC_NET ? "desktop" : "none"; }
static State state = State::SAFE; static Src owner = SRC_NONE;
static bool bleConnected = true, linked = true, keyOn = true, showLoaded = false, synced = false, testMode = false, chkActive = false, lowBat = false, loraUp = false;
static int8_t linkRssi = -55; static int chkIdx = 0;
static float vBat = 12.6f; static int batPct = 93;
static uint32_t firedMask = 0, outMask = 0, contMask = 0xBF, selMask = 0, selAt = 0, pfStuck = 0, pendingMask = 0;
static uint32_t lastBeaconAt = 0, lastActivity = 0, showT0 = 0; static int32_t lastSyncErr = 0;
static const uint32_t ARM_IDLE_TIMEOUT_MS = 60000;
struct Cue { uint32_t ms; uint8_t ch; };
static Cue show[NUM_CHANNELS]; static uint8_t showCount = 0, showNext = 0;
static bool loraAlive() { return loraUp; }
static bool batteryLow() { return lowBat; }
static uint32_t showDurationMs() { return showCount ? show[showCount - 1].ms : 0; }
#include "box_display.inc"
static void frame(const char* name) { lastDraw = 0; displayUpdate(); oled.dump(name); }
int main() {
  bootAnimAt = 0;
  for (uint32_t t : {300u, 800u, 1250u, 1600u, 2000u}) { g_ms = t; char n[32]; snprintf(n, sizeof n, "boot_%04u.pbm", t); frame(n); }
  g_ms = 100000; bootAnimAt = 0;
  bleConnected = false; linked = false; keyOn = false; vBat = -1; batPct = -1; frame("safe_keyout.pbm");
  bleConnected = true; linked = true; keyOn = true; vBat = 12.6f; batPct = 93; frame("safe_keyin.pbm");
  selMask = 0x04; selAt = g_ms; frame("safe_selected.pbm");
  showLoaded = true; showCount = 5; for (int i = 0; i < 5; i++) show[i] = { (uint32_t)(i * 4000), (uint8_t)(i + 1) };
  selMask = 0; state = State::ARMED; owner = SRC_BLE; lastActivity = g_ms - 15000; frame("armed.pbm");
  selMask = 0x24; selAt = g_ms; g_ms += 300; frame("armed_selected.pbm");
  selMask = 0; state = State::SHOW; showT0 = g_ms - 9300; showNext = 3; firedMask = 0x07; synced = true; lastBeaconAt = g_ms; lastSyncErr = 3; frame("show.pbm");
  state = State::COUNTDOWN; showT0 = g_ms + 7000; firedMask = 0; showNext = 0; frame("countdown.pbm");
  state = State::SAFE; firedMask = 0; lowBat = true; vBat = 11.7f; batPct = 16; testMode = false; pfStuck = 0x02; g_ms = 100400; frame("safe_lowbat.pbm");
  lowBat = false; pfStuck = 0; vBat = 12.6f; batPct = 93; page = 1; frame("channel_page.pbm");
}
