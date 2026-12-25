/*
 * ESP32 BLE Pyro Firing System — firmware v3.0 (multi-box shows, fuse guard, countdown)
 * -----------------------------------------------------------------------------
 * 8 firing channels (16 also supported) driven through 74HC595 shift registers,
 * per-channel continuity through a 74HC4067 analog mux, and an on-board show
 * runner: the phone uploads a cue list, the board verifies it and runs the
 * timing itself, so Bluetooth latency never affects cue accuracy.
 *
 * SAFETY MODEL (outermost first):
 *   1. Physical ARM KEY in series with the firing battery. Key out = no fire.
 *   2. 74HC595 /OE pin has a 10k pull-UP: outputs are high-impedance (and each
 *      MOSFET gate's 10k pull-down holds it OFF) from power-on until firmware
 *      deliberately enables them — and /OE is only driven LOW while a channel
 *      is actually in its fire pulse.
 *   3. Boot hold-off; encrypted + passkey-authenticated BLE (bonded).
 *   4. ARM returns a random session token; every FIRE / SHOW START must quote it.
 *   5. ARM requires: phone connected, key ON, at least one channel with continuity.
 *      SHOW START requires: show loaded + verified, every show channel has continuity.
 *   6. Auto-disarm / show abort on: DISARM, SHOW ABORT, BLE disconnect, key OFF,
 *      missed heartbeat (app PINGs every 1 s), or 60 s idle while manually armed.
 *      A lost link during a show STOPS the show — remaining cues never fire.
 *   7. Each channel pulse is time-limited; outputs are forced off in every
 *      loop pass unless armed and pulsing; task watchdog resets on a hang.
 *   8. FUSE GUARD: at most MAX_CONCURRENT_FIRE (4) channels pulse at once. Extra
 *      channels wait in a queue and fire the moment a pulse ends (≤ FIRE_PULSE_MS
 *      later), earliest-due first, so the 10 A battery fuse never sees >4 matches.
 *
 * BLE PROTOCOL (Nordic-UART-style text; TX notifications are JSON):
 *   ARM | DISARM | PING | STATUS
 *   FIRE <token> <ch>                 manual fire, ch = 1..NUM_CHANNELS
 *   SHOW CLEAR                        (SAFE only)
 *   SHOW ADD <ch> <ms>                one cue; each channel at most once
 *   SHOW END <count>                  verify count -> {"evt":"show_loaded",...}
 *   SHOW START <token> [cdMs]         (ARMED) countdown (default 5000 ms,
 *                                     3000..600000), then runs the show
 *   CD <token> <cdMs> <chMask>        (ARMED) countdown fire: fires every channel in
 *                                     chMask (bit0 = ch1) at T=0. Replaces the loaded show.
 *   SHOW ABORT
 *
 * MULTI-BOX: give every box its own DEVICE_NAME ending in its box number
 * ("PyroIgniter-1", "PyroIgniter-2", ...). The app reads the number from the
 * name, uploads each box its own cues and starts them together; each box runs
 * its own clock and still aborts on its own if it loses the phone.
 *
 * BOARDS (picked automatically from the board you select in the Arduino IDE):
 *   - "Heltec WiFi LoRa 32(V3)": Heltec pin map + the built-in 0.96" OLED shows
 *     live status; the PRG button flips between screens (it never fires anything).
 *     The LoRa radio is not used and is held idle.
 *   - "ESP32 Dev Module": generic DevKit V1 pin map, no screen.
 *
 * BUILD: ESP32 Arduino core 3.3.x (compiled against 3.3.13). The Heltec build
 *        also needs the "U8g2" library (Library Manager).
 *        Core 4.0 replaced the BLE API — pin 3.3.x in Boards Manager.
 */

#include <Arduino.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <BLE2902.h>
#include <BLESecurity.h>
#include <esp_task_wdt.h>
#include <esp_random.h>

// ============================== HARDWARE ====================================
constexpr int NUM_CHANNELS = 8;    // 8 (one 74HC595) or 16 (two, daisy-chained)
static_assert(NUM_CHANNELS == 8 || NUM_CHANNELS == 16, "NUM_CHANNELS must be 8 or 16");

#if defined(ARDUINO_HELTEC_WIFI_LORA_32_V3)
// ---- Heltec WiFi LoRa 32 V3 (ESP32-S3) — header pins ----
#define HAS_OLED 1
constexpr int PIN_SR_DATA  = 38;   // 74HC595 SER
constexpr int PIN_SR_CLK   = 39;   // SRCLK
constexpr int PIN_SR_LATCH = 40;   // RCLK
constexpr int PIN_SR_OE    = 41;   // /OE: 10k pull-UP to 3.3 V on the board
constexpr int PIN_MUX_S0   = 42;
constexpr int PIN_MUX_S1   = 47;
constexpr int PIN_MUX_S2   = 48;
constexpr int PIN_MUX_S3   = -1;   // tie the 4067's S3 to GND (8 channels)
constexpr int PIN_MUX_SIG  = 4;    // ADC1
constexpr int PIN_KEY      = 5;    // ADC1: battery after arm key, 100k/20k divider
constexpr int PIN_BUZZER   = 6;
constexpr int PIN_LED      = 35;   // white on-board LED
constexpr int PIN_BUTTON   = 0;    // PRG button: screen pages only
constexpr int PIN_LORA_NSS = 8;    // SX1262 chip select: held high (radio unused)
static_assert(NUM_CHANNELS == 8, "Heltec V3 pin map supports 8 channels");
#else
// ---- Generic ESP32 DevKit V1 ----
#define HAS_OLED 0
constexpr int PIN_SR_DATA  = 23;
constexpr int PIN_SR_CLK   = 18;
constexpr int PIN_SR_LATCH = 19;
constexpr int PIN_SR_OE    = 21;   // active LOW, 10k pull-UP to 3.3 V on the board
constexpr int PIN_MUX_S0   = 25;
constexpr int PIN_MUX_S1   = 26;
constexpr int PIN_MUX_S2   = 27;
constexpr int PIN_MUX_S3   = 32;
constexpr int PIN_MUX_SIG  = 34;   // ADC1
constexpr int PIN_KEY      = 35;   // ADC1: battery after arm key, 100k/20k divider
constexpr int PIN_BUZZER   = 33;
constexpr int PIN_LED      = 2;
#endif

// ============================== CONFIG ======================================
constexpr uint32_t BLE_PASSKEY = 482913;          // !!! CHANGE THIS before use !!!
const char*        DEVICE_NAME = "PyroIgniter-1";

// Sense dividers: 100k top, 20k bottom -> Vin = Vadc * 6 (12 V reads 2.0 V at the pin)
constexpr float DIVIDER_RATIO     = (100.0f + 20.0f) / 20.0f;
constexpr float KEY_ON_MIN_V      = 6.0f;
constexpr float CONT_MIN_FRACTION = 0.80f;

constexpr uint32_t BOOT_HOLDOFF_MS      = 3000;
constexpr uint32_t ARM_IDLE_TIMEOUT_MS  = 60000;   // manual mode only
constexpr uint32_t HEARTBEAT_TIMEOUT_MS = 3000;
constexpr uint32_t FIRE_PULSE_MS        = 500;     // e-matches fire in a few ms
constexpr uint32_t SHOW_COUNTDOWN_MS    = 5000;    // default if the app sends none
constexpr uint32_t COUNTDOWN_MIN_MS     = 3000;
constexpr uint32_t COUNTDOWN_MAX_MS     = 600000;  // 10 min
constexpr int      MAX_CONCURRENT_FIRE  = 4;       // fuse guard (10 A fuse, ~3.5 A/channel)
constexpr uint32_t SHOW_MAX_MS          = 60UL * 60UL * 1000UL;  // 1 hour
constexpr uint32_t CONT_SCAN_MS         = 100;
constexpr uint32_t STATUS_INTERVAL_MS   = 500;
constexpr uint32_t WDT_TIMEOUT_S        = 5;

#define SERVICE_UUID "6e400001-b5a3-f393-e0a9-e50e24dcca9e"
#define RX_UUID      "6e400002-b5a3-f393-e0a9-e50e24dcca9e"
#define TX_UUID      "6e400003-b5a3-f393-e0a9-e50e24dcca9e"

// ============================== STATE =======================================
enum class State : uint8_t { SAFE, ARMED, COUNTDOWN, SHOW };

static State    state          = State::SAFE;
static uint32_t stateSince     = 0;
static uint32_t lastActivity   = 0;
static uint32_t lastHeartbeat  = 0;
static uint32_t lastStatus     = 0;
static uint32_t lastContScan   = 0;
static char     armToken[7]    = {0};

static volatile bool bleConnected      = false;
static volatile bool bleJustDisconnect = false;
static BLEServer*         server = nullptr;
static BLECharacteristic* txChar = nullptr;

struct Cmd { char text[48]; };
static QueueHandle_t cmdQueue;

// Sensors
static float    vKey     = 0.0f;
static bool     keyOn    = false;
static uint32_t contMask = 0;      // bit (ch-1) set = continuity GOOD

// Outputs
static uint32_t outMask = 0;       // channels currently in their fire pulse
static uint32_t fireUntil[NUM_CHANNELS] = {0};
// Fuse-guard queue: channels waiting for a free slot
static uint32_t pendingMask = 0;
static uint32_t pendingDue[NUM_CHANNELS] = {0};   // when it was supposed to fire (millis)
static int16_t  pendingCue[NUM_CHANNELS];         // show cue index, or -1 = manual FIRE

// Show
struct Cue { uint32_t ms; uint8_t ch; };
static Cue      show[NUM_CHANNELS];
static uint8_t  showCount  = 0;
static bool     showLoaded = false;
static uint8_t  showNext   = 0;
static uint32_t showT0     = 0;    // millis() at T = 0
static uint32_t lastBeepSec = 0xFFFFFFFF;
static uint32_t countdownMs = SHOW_COUNTDOWN_MS;  // length of the current countdown

// ============================== HELPERS =====================================
static const char* stateName(State s) {
  switch (s) {
    case State::SAFE:      return "SAFE";
    case State::ARMED:     return "ARMED";
    case State::COUNTDOWN: return "COUNTDOWN";
    case State::SHOW:      return "SHOW";
  }
  return "?";
}

static void notify(const char* json) {
  Serial.println(json);
  if (bleConnected && txChar) {
    txChar->setValue((uint8_t*)json, strlen(json));
    txChar->notify();
  }
}

static void sendEvent(const char* evt, const char* key = nullptr, const char* val = nullptr) {
  char buf[128];
  if (key && val)
    snprintf(buf, sizeof(buf), "{\"t\":\"evt\",\"evt\":\"%s\",\"%s\":\"%s\"}", evt, key, val);
  else
    snprintf(buf, sizeof(buf), "{\"t\":\"evt\",\"evt\":\"%s\"}", evt);
  notify(buf);
}

// Screen helpers (no-ops without a screen); defined in the DISPLAY section.
static uint32_t firedMask = 0;     // channels fired since the last ARM
static void lcdNote(const char* prefix, const char* text);

static void reject(const char* reason) { lcdNote("Refused: ", reason); sendEvent("rejected", "reason", reason); }

static uint32_t showDurationMs() { return showCount ? show[showCount - 1].ms : 0; }

static void sendStatus() {
  const uint32_t now = millis();
  uint32_t armLeft = 0;
  if (state == State::ARMED) {
    uint32_t idle = now - lastActivity;
    armLeft = idle < ARM_IDLE_TIMEOUT_MS ? ARM_IDLE_TIMEOUT_MS - idle : 0;
  }
  long showMs = 0;
  if (state == State::COUNTDOWN || state == State::SHOW) showMs = (long)(now - showT0);
  char buf[240];
  snprintf(buf, sizeof(buf),
           "{\"t\":\"status\",\"state\":\"%s\",\"key\":%d,\"vbat\":%.2f,\"ch\":%d,\"cont\":%lu,"
           "\"loaded\":%d,\"showN\":%u,\"showDur\":%lu,\"showMs\":%ld,\"next\":%u,\"armLeftMs\":%lu,"
           "\"q\":%d,\"fw\":3}",
           stateName(state), keyOn ? 1 : 0, vKey, NUM_CHANNELS, (unsigned long)contMask,
           showLoaded ? 1 : 0, showCount, (unsigned long)showDurationMs(), showMs, showNext,
           (unsigned long)armLeft, __builtin_popcount(pendingMask));
  notify(buf);
}

// ---------------------------------------------------------------- outputs
static void shiftOutMask(uint32_t mask) {
  digitalWrite(PIN_SR_LATCH, LOW);
  // MSB first: channel N ends up on the last chip's QH, channel 1 on the first chip's QA.
  for (int b = NUM_CHANNELS - 1; b >= 0; b--) {
    digitalWrite(PIN_SR_DATA, (mask >> b) & 1);
    digitalWrite(PIN_SR_CLK, HIGH);
    digitalWrite(PIN_SR_CLK, LOW);
  }
  digitalWrite(PIN_SR_LATCH, HIGH);
}

static void allOutputsOff() {
  digitalWrite(PIN_SR_OE, HIGH);   // outputs high-Z first, then clear the register
  outMask = 0;
  pendingMask = 0;
  shiftOutMask(0);
}

static void startFire(int ch /*1-based*/) {
  const int i = ch - 1;
  outMask |= (1UL << i);
  fireUntil[i] = millis() + FIRE_PULSE_MS;
  firedMask |= (1UL << i);
  shiftOutMask(outMask);
  digitalWrite(PIN_SR_OE, LOW);
}

// Report a channel that has just started its pulse.
static void emitFired(int ch, int cueIdx, uint32_t dueAt, bool queued) {
  char buf[112];
  const uint32_t now = millis();
  if (cueIdx >= 0) {
    snprintf(buf, sizeof(buf), "{\"t\":\"evt\",\"evt\":\"cue\",\"i\":%d,\"ch\":%d,\"ms\":%lu,\"at\":%lu,\"q\":%d}",
             cueIdx, ch, (unsigned long)show[cueIdx].ms, (unsigned long)(now - showT0), queued ? 1 : 0);
  } else {
    snprintf(buf, sizeof(buf), "{\"t\":\"evt\",\"evt\":\"fired\",\"ch\":%d,\"q\":%d,\"waitMs\":%lu}",
             ch, queued ? 1 : 0, (unsigned long)(now - dueAt));
  }
  notify(buf);
}

// Fire now if fewer than MAX_CONCURRENT_FIRE channels are pulsing, otherwise queue.
static void requestFire(int ch /*1-based*/, int cueIdx) {
  const int i = ch - 1;
  if (__builtin_popcount(outMask) < MAX_CONCURRENT_FIRE) {
    startFire(ch);
    emitFired(ch, cueIdx, millis(), false);
  } else {
    pendingMask |= (1UL << i);
    pendingDue[i] = millis();
    pendingCue[i] = cueIdx;
  }
}

// Start queued channels while slots are free: earliest-due first, then lowest channel.
static void servicePending() {
  while (pendingMask && __builtin_popcount(outMask) < MAX_CONCURRENT_FIRE) {
    int best = -1;
    for (int i = 0; i < NUM_CHANNELS; i++) {
      if (!(pendingMask & (1UL << i))) continue;
      if (best < 0 || (int32_t)(pendingDue[i] - pendingDue[best]) < 0) best = i;
    }
    pendingMask &= ~(1UL << best);
    startFire(best + 1);
    emitFired(best + 1, pendingCue[best], pendingDue[best], true);
  }
}

static void updateOutputs() {
  const bool mayFire = (state == State::ARMED || state == State::SHOW) && keyOn;
  if (!mayFire) { if (outMask || pendingMask || digitalRead(PIN_SR_OE) == LOW) allOutputsOff(); return; }
  const uint32_t now = millis();
  uint32_t m = outMask;
  for (int i = 0; i < NUM_CHANNELS; i++)
    if ((m & (1UL << i)) && (int32_t)(now - fireUntil[i]) >= 0) m &= ~(1UL << i);
  if (m != outMask) {
    outMask = m;
    if (!outMask) { digitalWrite(PIN_SR_OE, HIGH); shiftOutMask(0); }
    else shiftOutMask(outMask);
  }
  servicePending();
  if (!outMask) digitalWrite(PIN_SR_OE, HIGH);
}

// ---------------------------------------------------------------- sensors
static float readVolts(int pin, int samples = 8) {
  uint32_t mv = 0;
  for (int i = 0; i < samples; i++) mv += analogReadMilliVolts(pin);
  return (mv / (float)samples) / 1000.0f * DIVIDER_RATIO;
}

static void readKey() {
  vKey  = readVolts(PIN_KEY);
  keyOn = vKey >= KEY_ON_MIN_V;
}

static void scanContinuity() {
  uint32_t m = 0;
  if (keyOn) {
    for (int i = 0; i < NUM_CHANNELS; i++) {
      if (outMask & (1UL << i)) continue;         // reading is meaningless while pulsing
      digitalWrite(PIN_MUX_S0, i & 1);
      digitalWrite(PIN_MUX_S1, (i >> 1) & 1);
      digitalWrite(PIN_MUX_S2, (i >> 2) & 1);
      if (PIN_MUX_S3 >= 0) digitalWrite(PIN_MUX_S3, (i >> 3) & 1);
      delayMicroseconds(60);
      analogReadMilliVolts(PIN_MUX_SIG);          // discard first sample after switching
      if (readVolts(PIN_MUX_SIG, 4) >= vKey * CONT_MIN_FRACTION) m |= (1UL << i);
    }
  }
  contMask = m;
}

// ---------------------------------------------------------------- state
static void setState(State s) { state = s; stateSince = millis(); }

static void disarm(const char* reason) {
  allOutputsOff();
  const bool wasLive = (state != State::SAFE);
  const bool wasShow = (state == State::COUNTDOWN || state == State::SHOW);
  setState(State::SAFE);
  memset(armToken, 0, sizeof(armToken));
  showNext = 0;
  digitalWrite(PIN_BUZZER, LOW);
  if (wasShow && strcmp(reason, "show_complete") != 0) sendEvent("show_aborted", "reason", reason);
  if (wasLive) lcdNote("Disarmed: ", reason);
  if (wasLive) sendEvent("disarmed", "reason", reason);
}

// ============================== COMMANDS ====================================
// Shared by SHOW START and CD: checks key + continuity of every show channel,
// then starts the countdown. The show itself runs in loop().
static void startCountdown(unsigned long cd) {
  if (cd < COUNTDOWN_MIN_MS || cd > COUNTDOWN_MAX_MS) { reject("bad_countdown"); return; }
  readKey(); scanContinuity();
  if (!keyOn)                            { disarm("key_off"); return; }
  uint32_t need = 0;
  for (int i = 0; i < showCount; i++) need |= 1UL << (show[i].ch - 1);
  uint32_t missing = need & ~contMask;
  if (missing) {
    char m[12]; snprintf(m, sizeof(m), "%lu", (unsigned long)missing);
    sendEvent("rejected", "missing", m);
    return;
  }
  showNext = 0;
  countdownMs = cd;
  showT0 = millis() + cd;
  lastBeepSec = 0xFFFFFFFF;
  setState(State::COUNTDOWN);
  char buf[64];
  snprintf(buf, sizeof(buf), "{\"t\":\"evt\",\"evt\":\"countdown\",\"cdMs\":%lu}", cd);
  notify(buf);
}

static void handleShowCommand(const char* args) {
  if (strcmp(args, "CLEAR") == 0) {
    if (state != State::SAFE) { reject("not_safe_state"); return; }
    showCount = 0; showLoaded = false; showNext = 0;
    sendEvent("show_cleared");
    return;
  }
  if (strncmp(args, "ADD ", 4) == 0) {
    if (state != State::SAFE) { reject("not_safe_state"); return; }
    int ch = 0; unsigned long ms = 0;
    if (sscanf(args + 4, "%d %lu", &ch, &ms) != 2) { reject("bad_cue"); return; }
    if (ch < 1 || ch > NUM_CHANNELS)               { reject("bad_channel"); return; }
    if (ms > SHOW_MAX_MS)                          { reject("cue_too_late"); return; }
    if (showCount >= NUM_CHANNELS)                 { reject("show_full"); return; }
    for (int i = 0; i < showCount; i++)
      if (show[i].ch == ch)                        { reject("channel_reused"); return; }
    show[showCount++] = { (uint32_t)ms, (uint8_t)ch };
    showLoaded = false;
    return;
  }
  if (strncmp(args, "END ", 4) == 0) {
    if (state != State::SAFE) { reject("not_safe_state"); return; }
    int n = atoi(args + 4);
    if (n != showCount || n == 0) { showCount = 0; showLoaded = false; reject("count_mismatch"); return; }
    // insertion sort by time (tiny list)
    for (int i = 1; i < showCount; i++) {
      Cue c = show[i]; int j = i - 1;
      while (j >= 0 && show[j].ms > c.ms) { show[j + 1] = show[j]; j--; }
      show[j + 1] = c;
    }
    uint32_t chMask = 0;
    for (int i = 0; i < showCount; i++) chMask |= 1UL << (show[i].ch - 1);
    showLoaded = true; showNext = 0;
    char buf[120];
    snprintf(buf, sizeof(buf), "{\"t\":\"evt\",\"evt\":\"show_loaded\",\"n\":%u,\"durMs\":%lu,\"chMask\":%lu}",
             showCount, (unsigned long)showDurationMs(), (unsigned long)chMask);
    notify(buf);
    return;
  }
  if (strncmp(args, "START ", 6) == 0) {
    char tok[8] = {0}; unsigned long cd = SHOW_COUNTDOWN_MS;
    if (sscanf(args + 6, "%7s %lu", tok, &cd) < 1) { reject("bad_start"); return; }
    if (state != State::ARMED)             { reject("not_armed"); return; }
    if (strcmp(tok, armToken) != 0)        { disarm("bad_token"); return; }
    if (!showLoaded)                       { reject("no_show_loaded"); return; }
    startCountdown(cd);
    return;
  }
  if (strcmp(args, "ABORT") == 0) {
    if (state == State::COUNTDOWN || state == State::SHOW) disarm("user_abort");
    return;
  }
  reject("unknown_show_command");
}

static void handleCommand(char* cmd) {
  size_t n = strlen(cmd);
  while (n && (cmd[n - 1] == '\r' || cmd[n - 1] == '\n' || cmd[n - 1] == ' ')) cmd[--n] = 0;

  lastHeartbeat = millis();

  if (strcmp(cmd, "PING") == 0)   return;
  if (strcmp(cmd, "STATUS") == 0) { sendStatus(); return; }
  if (strcmp(cmd, "DISARM") == 0) { if (state != State::SAFE) disarm("user"); else sendStatus(); return; }
  if (strncmp(cmd, "SHOW ", 5) == 0) { handleShowCommand(cmd + 5); return; }

  if (strcmp(cmd, "ARM") == 0) {
    if (millis() < BOOT_HOLDOFF_MS) { reject("boot_holdoff");   return; }
    if (state != State::SAFE)       { reject("not_safe_state"); return; }
    if (!bleConnected)              { reject("not_connected");  return; }
    readKey(); scanContinuity();
    if (!keyOn)                     { reject("key_off");        return; }
    if (!contMask)                  { reject("no_continuity");  return; }
    snprintf(armToken, sizeof(armToken), "%06lu", (unsigned long)(esp_random() % 1000000UL));
    setState(State::ARMED);
    firedMask = 0;
    lastActivity = lastHeartbeat = millis();
    sendEvent("armed", "token", armToken);
    return;
  }

  if (strncmp(cmd, "CD ", 3) == 0) {
    char tok[8] = {0}; unsigned long cd = 0, mask = 0;
    if (sscanf(cmd + 3, "%7s %lu %lu", tok, &cd, &mask) != 3) { reject("bad_cd"); return; }
    if (state != State::ARMED)                    { reject("not_armed"); return; }
    if (strcmp(tok, armToken) != 0)               { disarm("bad_token"); return; }
    if (!mask || (mask >> NUM_CHANNELS))          { reject("bad_channel"); return; }
    showCount = 0;
    for (int i = 0; i < NUM_CHANNELS; i++)
      if (mask & (1UL << i)) show[showCount++] = { 0, (uint8_t)(i + 1) };
    showLoaded = true;      // the countdown-fire list replaces any uploaded show
    lastActivity = millis();
    startCountdown(cd);
    if (state != State::COUNTDOWN) { showCount = 0; showLoaded = false; }
    return;
  }

  if (strncmp(cmd, "FIRE ", 5) == 0) {
    char tok[8] = {0}; int ch = 0;
    if (sscanf(cmd + 5, "%7s %d", tok, &ch) != 2) { reject("bad_fire"); return; }
    if (state != State::ARMED)                    { reject("not_armed"); return; }
    if (strcmp(tok, armToken) != 0)               { disarm("bad_token"); return; }
    if (ch < 1 || ch > NUM_CHANNELS)              { reject("bad_channel"); return; }
    readKey(); scanContinuity();
    if (!keyOn)                                   { disarm("key_off"); return; }
    if (!(contMask & (1UL << (ch - 1))))          { reject("no_continuity"); return; }
    if ((outMask | pendingMask) & (1UL << (ch - 1))) { reject("already_firing"); return; }
    requestFire(ch, -1);    // fuse guard may hold it until a slot is free
    lastActivity = millis();
    return;
  }

  reject("unknown_command");
}

// ============================== BLE =========================================
class ServerCB : public BLEServerCallbacks {
  void onConnect(BLEServer*) override { bleConnected = true; }
  void onDisconnect(BLEServer*) override { bleConnected = false; bleJustDisconnect = true; }
};

class RxCB : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic* c) override {
    Cmd cmd = {};
    strncpy(cmd.text, c->getValue().c_str(), sizeof(cmd.text) - 1);
    xQueueSend(cmdQueue, &cmd, 0);
  }
};

static void setupBLE() {
  BLEDevice::init(DEVICE_NAME);
  BLEDevice::setMTU(247);              // status JSON is ~200 bytes

  BLESecurity* sec = new BLESecurity();
  sec->setPassKey(true, BLE_PASSKEY);
  sec->setCapability(ESP_IO_CAP_OUT);
  sec->setAuthenticationMode(true, true, true);
  sec->setForceAuthentication(true);

  server = BLEDevice::createServer();
  server->setCallbacks(new ServerCB());
  BLEService* svc = server->createService(SERVICE_UUID);

  txChar = svc->createCharacteristic(TX_UUID, BLECharacteristic::PROPERTY_NOTIFY |
                                              BLECharacteristic::PROPERTY_READ);
  txChar->setAccessPermissions(ESP_GATT_PERM_READ_ENC_MITM);
  BLE2902* cccd = new BLE2902();
  cccd->setAccessPermissions(ESP_GATT_PERM_READ_ENC_MITM | ESP_GATT_PERM_WRITE_ENC_MITM);
  txChar->addDescriptor(cccd);

  BLECharacteristic* rxChar = svc->createCharacteristic(RX_UUID, BLECharacteristic::PROPERTY_WRITE);
  rxChar->setAccessPermissions(ESP_GATT_PERM_WRITE_ENC_MITM);
  rxChar->setCallbacks(new RxCB());
  svc->start();

  BLEAdvertising* adv = BLEDevice::getAdvertising();
  adv->addServiceUUID(SERVICE_UUID);
  adv->setScanResponse(true);
  BLEDevice::startAdvertising();
}

static void setupWatchdog() {
  esp_task_wdt_config_t cfg = { .timeout_ms = WDT_TIMEOUT_S * 1000, .idle_core_mask = 0, .trigger_panic = true };
  esp_task_wdt_reconfigure(&cfg);
  esp_task_wdt_add(NULL);
}

// ============================== DISPLAY =====================================
static char     lcdMsg[26] = {0};
static uint32_t lcdMsgAt = 0;
static void lcdNote(const char* prefix, const char* text) {
  snprintf(lcdMsg, sizeof(lcdMsg), "%s%s", prefix, text);
  lcdMsgAt = millis();
}

#if HAS_OLED
#include <Wire.h>
#include <U8g2lib.h>

// 0.96" SSD1306 on the Heltec's internal I2C (SDA 17, SCL 18, reset 21).
static U8G2_SSD1306_128X64_NONAME_F_HW_I2C oled(U8G2_R0, RST_OLED, SCL_OLED, SDA_OLED);
static uint8_t  page = 0;                 // 0 = status, 1 = channel list
static uint32_t lastDraw = 0;
static bool     btnWasDown = false;
static uint32_t btnChangedAt = 0;
constexpr uint32_t DRAW_INTERVAL_MS = 150;

static void displayBegin() {
  pinMode(Vext, OUTPUT);
  digitalWrite(Vext, LOW);                // LOW = power on the OLED (Heltec "Vext")
  delay(50);
  oled.begin();
  oled.setBusClock(400000);
  oled.clearBuffer();
  oled.setFont(u8g2_font_helvB10_tr);
  oled.drawStr(0, 14, "PyroIgniter");
  oled.setFont(u8g2_font_6x10_tr);
  oled.drawStr(0, 30, "Firmware v3.0");
  oled.drawStr(0, 42, DEVICE_NAME);
  oled.drawStr(0, 58, "Starting up...");
  oled.sendBuffer();
}

static const char* channelWord(int i) {
  if (firedMask & (1UL << i)) return "FIRED";
  if (outMask & (1UL << i))   return "PULSE";
  return (contMask & (1UL << i)) ? "OK" : "open";
}

static void drawHeader(const char* title, bool live) {
  const bool blink = (millis() / 300) % 2;
  if (live && blink) { oled.drawBox(0, 0, 128, 13); oled.setDrawColor(0); }
  oled.setFont(u8g2_font_6x10_tr);
  oled.drawStr(2, 10, "PYRO");
  oled.drawStr(128 - 2 - oled.getStrWidth(title), 10, title);
  oled.setDrawColor(1);
  if (!live) oled.drawHLine(0, 13, 128);
}

static void drawShowClock() {
  const long t = (long)(millis() - showT0);
  char big[16];
  if (t < 0) {
    const long s = (-t + 999) / 1000;
    if (s >= 60) snprintf(big, sizeof(big), "T-%ld:%02ld", s / 60, s % 60);
    else         snprintf(big, sizeof(big), "T-%ld", s);
  }
  else       snprintf(big, sizeof(big), "T+%ld.%ld", t / 1000, (t % 1000) / 100);
  drawHeader(state == State::COUNTDOWN ? "COUNTDOWN" : "SHOW", true);
  oled.setFont(u8g2_font_logisoso22_tr);
  oled.drawStr((128 - oled.getStrWidth(big)) / 2, 42, big);
  oled.setFont(u8g2_font_6x10_tr);
  char line[32];
  if (pendingMask)
    snprintf(line, sizeof(line), "Fuse guard: %d queued", __builtin_popcount(pendingMask));
  else if (showNext < showCount)
    snprintf(line, sizeof(line), "Cue %u/%u  next CH%u", showNext, showCount, show[showNext].ch);
  else
    snprintf(line, sizeof(line), "Cue %u/%u  finishing", showNext, showCount);
  oled.drawStr(0, 60, line);
}

static void drawStatusPage() {
  char line[32];
  if (state == State::ARMED) {
    uint32_t idle = millis() - lastActivity;
    uint32_t left = idle < ARM_IDLE_TIMEOUT_MS ? (ARM_IDLE_TIMEOUT_MS - idle + 999) / 1000 : 0;
    snprintf(line, sizeof(line), "ARMED %lus", (unsigned long)left);
    drawHeader(line, true);
  } else {
    drawHeader("SAFE", false);
  }
  oled.setFont(u8g2_font_6x10_tr);
  oled.drawStr(0, 25, bleConnected ? "Phone: connected" : "Phone: waiting");
  if (keyOn) snprintf(line, sizeof(line), "Key: IN    %.1f V", vKey);
  else       snprintf(line, sizeof(line), "Key: OUT (safe)");
  oled.drawStr(0, 36, line);

  // One box per channel: filled = continuity, X = fired this session.
  const int w = 15, y = 39;
  for (int i = 0; i < NUM_CHANNELS; i++) {
    const int x = i * (w + 1);
    char n[3]; snprintf(n, sizeof(n), "%d", i + 1);
    if (firedMask & (1UL << i)) {
      oled.drawFrame(x, y, w, 12);
      oled.drawLine(x, y, x + w - 1, y + 11);
      oled.drawLine(x, y + 11, x + w - 1, y);
    } else if (contMask & (1UL << i)) {
      oled.drawBox(x, y, w, 12);
      oled.setDrawColor(0);
      oled.drawStr(x + (w - oled.getStrWidth(n)) / 2, y + 10, n);
      oled.setDrawColor(1);
    } else {
      oled.drawFrame(x, y, w, 12);
      oled.drawStr(x + (w - oled.getStrWidth(n)) / 2, y + 10, n);
    }
  }

  if (lcdMsg[0] && millis() - lcdMsgAt < 8000) {
    oled.drawStr(0, 63, lcdMsg);
  } else if (showLoaded) {
    uint32_t d = showDurationMs() / 1000;
    snprintf(line, sizeof(line), "Show: %u cues %lu:%02lu", showCount,
             (unsigned long)(d / 60), (unsigned long)(d % 60));
    oled.drawStr(0, 63, line);
  } else {
    oled.drawStr(0, 63, "No show loaded");
  }
}

static void drawChannelPage() {
  drawHeader(state == State::ARMED ? "ARMED" : "CHANNELS", state == State::ARMED);
  oled.setFont(u8g2_font_6x10_tr);
  char line[24];
  for (int i = 0; i < NUM_CHANNELS; i++) {
    const int col = i / 4, row = i % 4;
    snprintf(line, sizeof(line), "CH%d %s", i + 1, channelWord(i));
    oled.drawStr(col * 66, 26 + row * 12, line);
  }
}

static void displayUpdate() {
  const uint32_t now = millis();

  // PRG button flips pages (debounced). It has no other function.
  const bool down = digitalRead(PIN_BUTTON) == LOW;
  if (down != btnWasDown && now - btnChangedAt > 40) {
    btnWasDown = down; btnChangedAt = now;
    if (down) { page = (page + 1) % 2; lastDraw = 0; }
  }

  if (now - lastDraw < DRAW_INTERVAL_MS) return;
  // A redraw takes ~25 ms of I2C: never start one just before a cue is due.
  if (state == State::SHOW && showNext < showCount) {
    const long untilCue = (long)show[showNext].ms - (long)(now - showT0);
    if (untilCue >= 0 && untilCue < 60) return;
  }
  lastDraw = now;

  oled.clearBuffer();
  if (state == State::COUNTDOWN || state == State::SHOW) drawShowClock();
  else if (page == 1) drawChannelPage();
  else drawStatusPage();
  oled.sendBuffer();
}
#else
static void displayBegin() {}
static void displayUpdate() {}
#endif

// ============================== SETUP / LOOP ================================
void setup() {
  // FIRST: outputs disabled and register cleared.
  digitalWrite(PIN_SR_OE, HIGH);
  pinMode(PIN_SR_OE, OUTPUT);
  digitalWrite(PIN_SR_OE, HIGH);
  pinMode(PIN_SR_DATA, OUTPUT);
  pinMode(PIN_SR_CLK, OUTPUT);
  pinMode(PIN_SR_LATCH, OUTPUT);
  digitalWrite(PIN_SR_CLK, LOW);
  allOutputsOff();

  for (int p : {PIN_MUX_S0, PIN_MUX_S1, PIN_MUX_S2, PIN_MUX_S3}) if (p >= 0) { pinMode(p, OUTPUT); digitalWrite(p, LOW); }
  pinMode(PIN_BUZZER, OUTPUT); digitalWrite(PIN_BUZZER, LOW);
  pinMode(PIN_LED, OUTPUT);    digitalWrite(PIN_LED, LOW);

  Serial.begin(115200);
#if HAS_OLED
  pinMode(PIN_LORA_NSS, OUTPUT); digitalWrite(PIN_LORA_NSS, HIGH);   // keep the radio deselected
  pinMode(PIN_BUTTON, INPUT_PULLUP);
  displayBegin();
#endif
  analogReadResolution(12);
  analogSetPinAttenuation(PIN_KEY, ADC_11db);
  analogSetPinAttenuation(PIN_MUX_SIG, ADC_11db);

  cmdQueue = xQueueCreate(24, sizeof(Cmd));   // show upload sends a burst of ADDs
  setupBLE();
  setupWatchdog();
  setState(State::SAFE);
  Serial.println("{\"t\":\"evt\",\"evt\":\"boot\"}");
}

void loop() {
  esp_task_wdt_reset();
  const uint32_t now = millis();

  readKey();
  updateOutputs();   // also the hard "outputs off unless armed" guard

  if (now - lastContScan >= CONT_SCAN_MS) { lastContScan = now; scanContinuity(); }

  Cmd cmd;
  while (xQueueReceive(cmdQueue, &cmd, 0) == pdTRUE) handleCommand(cmd.text);

  if (bleJustDisconnect) {
    bleJustDisconnect = false;
    if (state != State::SAFE) disarm("disconnected");
    delay(200);
    BLEDevice::startAdvertising();
  }

  // Abort conditions common to every live state
  if (state != State::SAFE) {
    if (!keyOn)                                         disarm("key_off");
    else if (millis() - lastHeartbeat > HEARTBEAT_TIMEOUT_MS) disarm("heartbeat");
  }

  switch (state) {
    case State::SAFE:
      digitalWrite(PIN_BUZZER, LOW);
      digitalWrite(PIN_LED, bleConnected ? HIGH : ((now / 1000) % 2));
      break;

    case State::ARMED: {
      // Fresh millis(), not `now`: a command handled earlier in this pass can set lastActivity
      // after `now` was read, and the unsigned difference would wrap and disarm at once.
      if (millis() - lastActivity > ARM_IDLE_TIMEOUT_MS) { disarm("timeout"); break; }
      bool on = (now / 150) % 2;
      digitalWrite(PIN_BUZZER, on);
      digitalWrite(PIN_LED, on);
      break;
    }

    case State::COUNTDOWN: {
      if ((int32_t)(now - showT0) >= 0) {
        setState(State::SHOW);
        sendEvent("show_started");
        break;
      }
      // Last 10 s: a 200 ms beep every second. Before that: one short beep every 10 s.
      uint32_t left = showT0 - now;
      uint32_t sec = left / 1000;
      if (sec != lastBeepSec) lastBeepSec = sec;
      bool on = left < 10000 ? (left % 1000) > 800 : (left % 10000) > 9880;
      digitalWrite(PIN_BUZZER, on);
      digitalWrite(PIN_LED, on);
      break;
    }

    case State::SHOW: {
      const uint32_t t = now - showT0;
      while (showNext < showCount && show[showNext].ms <= t) {
        const Cue& c = show[showNext];
        // Fire regardless of continuity: debris may have cut a lead.
        requestFire(c.ch, showNext);
        showNext++;
      }
      digitalWrite(PIN_LED, HIGH);
      digitalWrite(PIN_BUZZER, LOW);
      if (showNext >= showCount && !outMask && !pendingMask) {
        sendEvent("show_complete");
        disarm("show_complete");
      }
      break;
    }
  }

  if (now - lastStatus >= STATUS_INTERVAL_MS) { lastStatus = now; sendStatus(); }
  displayUpdate();
  delay(5);
}
