/*
 * PyroIgniter — Arduino Uno / Nano + HM-10 firmware v3.0-avr
 * -----------------------------------------------------------------------------
 * Fork of the ESP32 firmware v3.0 for ATmega328P boards (Uno, Nano) with an
 * HM-10 Bluetooth LE module. It speaks the SAME text protocol, so the same app
 * works with both; the app detects the board type when it connects.
 *
 * Differences from the ESP32 build:
 *   - Bluetooth is the HM-10 on the hardware serial port (D0/D1). The HM-10
 *     sends data in 20-byte packets, so every message is ONE LINE ending '\n'.
 *   - Pairing/encryption is done by the HM-10 itself (AT+TYPE3: PIN + bond).
 *     The firmware configures the module at boot while nothing is connected.
 *   - Connection state comes from the HM-10 STATE pin (set to "high when
 *     connected" with AT+PIO11).
 *   - Status is sent every 1 s (the link is slower), through a non-blocking
 *     send queue so serial output never stalls cue timing.
 *
 * SAFETY MODEL — identical to the ESP32 firmware:
 *   arm key in the + rail · 74HC595 /OE pull-up + gate pull-downs · boot
 *   hold-off · PIN-paired link · session token on ARM / FIRE / SHOW START ·
 *   pre-arm and pre-show continuity checks · auto-disarm on DISARM, SHOW ABORT,
 *   disconnect, key out, missed heartbeat (3 s) or 60 s idle · 500 ms pulses ·
 *   outputs forced off unless armed · hardware watchdog (2 s) · fuse guard:
 *   at most 4 channels pulse at once, extras wait for a free slot.
 *
 * PROTOCOL (one command per line from the app, one JSON object per line back):
 *   ARM | DISARM | PING | STATUS | FIRE <token> <ch>
 *   SHOW CLEAR | SHOW ADD <ch> <ms> | SHOW END <n> | SHOW START <token> [cdMs] | SHOW ABORT
 *   CD <token> <cdMs> <chMask>   countdown fire (fires every channel in chMask at T=0)
 *
 * MULTI-BOX: end each box's name in its number ("PyroIgniter1", "PyroIgniter2").
 *
 * BUILD: Arduino IDE, board "Arduino Uno" or "Arduino Nano" (ATmega328P).
 *   On a Nano, if the board resets forever after the first watchdog test, burn
 *   the new (Optiboot) bootloader — old Nano bootloaders mishandle watchdog resets.
 * UPLOADING: the HM-10 shares D0/D1 with USB. Unplug the HM-10's TX/RX jumpers
 *   while uploading, then plug them back in.
 */

#include <Arduino.h>
#include <avr/wdt.h>

// ============================== HARDWARE ====================================
constexpr uint8_t NUM_CHANNELS = 8;

// 74HC595 (gates). /MR tied to 5 V. /OE has a 10k pull-UP to 5 V.
constexpr uint8_t PIN_SR_DATA  = 11;
constexpr uint8_t PIN_SR_CLK   = 12;
constexpr uint8_t PIN_SR_LATCH = 10;
constexpr uint8_t PIN_SR_OE    = 9;

// 74HC4067 continuity mux (only C0–C7 used). EN tied to GND.
constexpr uint8_t PIN_MUX_S0 = 5;
constexpr uint8_t PIN_MUX_S1 = 6;
constexpr uint8_t PIN_MUX_S2 = 7;
constexpr uint8_t PIN_MUX_S3 = 8;      // held LOW on the 8-channel build
constexpr uint8_t PIN_MUX_SIG = A0;

constexpr uint8_t PIN_KEY       = A1;  // key-sense divider
constexpr uint8_t PIN_BUZZER    = A2;  // via 2N3904
constexpr uint8_t PIN_SEED      = A5;  // leave unconnected (random seed noise)
constexpr uint8_t PIN_BLE_STATE = 4;   // HM-10 STATE: HIGH while connected
constexpr uint8_t PIN_LED       = 13;  // on-board LED
// HM-10 TXD -> D0 (RX).  D1 (TX) -> 1k/2k divider -> HM-10 RXD (3.3 V input).

// ============================== CONFIG ======================================
const char     BLE_PASSKEY[] = "482913";        // !!! CHANGE THIS (6 digits) !!!
const char     DEVICE_NAME[] = "PyroIgniter1";  // HM-10 names are max 12 characters
constexpr long HM10_BAUD = 9600;                // HM-10 factory default

constexpr float VREF_MV       = 5000.0f;   // measure your 5 V pin and put it here
constexpr float DIVIDER_RATIO = (100.0f + 20.0f) / 20.0f;   // 100k / 20k
constexpr float KEY_ON_MIN_V  = 6.0f;
constexpr float CONT_MIN_FRACTION = 0.80f;

constexpr uint32_t BOOT_HOLDOFF_MS      = 3000;
constexpr uint32_t ARM_IDLE_TIMEOUT_MS  = 60000;
constexpr uint32_t HEARTBEAT_TIMEOUT_MS = 3000;
constexpr uint32_t FIRE_PULSE_MS        = 500;
constexpr uint32_t SHOW_COUNTDOWN_MS    = 5000;
constexpr uint32_t COUNTDOWN_MIN_MS     = 3000;
constexpr uint32_t COUNTDOWN_MAX_MS     = 600000UL;
constexpr uint8_t  MAX_CONCURRENT_FIRE  = 4;       // fuse guard
constexpr uint32_t SHOW_MAX_MS          = 3600000UL;
constexpr uint32_t CONT_SCAN_MS         = 100;
constexpr uint32_t STATUS_INTERVAL_MS   = 1000;
constexpr uint32_t CONNECT_DEBOUNCE_MS  = 150;
constexpr uint32_t DISCONNECT_DEBOUNCE_MS = 700;   // covers a blinking STATE pin

// ============================== STATE =======================================
enum State : uint8_t { ST_SAFE, ST_ARMED, ST_COUNTDOWN, ST_SHOW };

static State    state = ST_SAFE;
static uint32_t lastActivity = 0, lastHeartbeat = 0, lastStatus = 0, lastContScan = 0;
static char     armToken[7] = {0};

static bool     bleConnected = false;
static uint32_t bleStateSince = 0;
static bool     bleRawLast = false;

static float    vKey = 0;
static bool     keyOn = false;
static uint8_t  contMask = 0;

static uint8_t  outMask = 0;
static uint32_t fireUntil[NUM_CHANNELS];
static uint8_t  pendingMask = 0;                  // fuse-guard queue
static uint32_t pendingDue[NUM_CHANNELS];
static int8_t   pendingCue[NUM_CHANNELS];         // cue index or -1 = manual

struct Cue { uint32_t ms; uint8_t ch; };
static Cue      show[NUM_CHANNELS];
static uint8_t  showCount = 0, showNext = 0;
static bool     showLoaded = false;
static uint32_t showT0 = 0;

static char     rxLine[48];
static uint8_t  rxLen = 0;

// ============================== SEND QUEUE ==================================
// Lines are queued and drained into the 64-byte hardware serial buffer only as
// fast as it empties, so loop() never blocks on a slow 9600-baud link.
static char     txq[256];
static uint8_t  txHead = 0, txTail = 0;     // uint8_t wraps at 256 by itself

static uint8_t txFree() { return (uint8_t)(txHead - txTail - 1); }

static void txPump() {
  while (txHead != txTail && Serial.availableForWrite() > 0) {
    Serial.write(txq[txHead]);
    txHead++;
  }
}

// Status lines may be dropped when the queue is full; events never are.
static void sendLine(const char* s, bool important) {
  if (!bleConnected) return;
  uint16_t n = strlen(s) + 1;
  if (n > 255) return;
  if (n > txFree()) {
    if (!important) return;
    while (n > txFree()) { Serial.write(txq[txHead]); txHead++; wdt_reset(); }
  }
  for (const char* p = s; *p; p++) txq[txTail++] = *p;
  txq[txTail++] = '\n';
  txPump();
}

static void sendEvent(const char* evt, const char* key = nullptr, const char* val = nullptr) {
  char buf[96];
  if (key && val) snprintf_P(buf, sizeof(buf), PSTR("{\"t\":\"evt\",\"evt\":\"%s\",\"%s\":\"%s\"}"), evt, key, val);
  else            snprintf_P(buf, sizeof(buf), PSTR("{\"t\":\"evt\",\"evt\":\"%s\"}"), evt);
  sendLine(buf, true);
}

static void reject(const char* reason) { sendEvent("rejected", "reason", reason); }

static const char* stateName() {
  switch (state) {
    case ST_SAFE: return "SAFE";
    case ST_ARMED: return "ARMED";
    case ST_COUNTDOWN: return "COUNTDOWN";
    default: return "SHOW";
  }
}

static uint32_t showDurationMs() { return showCount ? show[showCount - 1].ms : 0; }

static void sendStatus() {
  const uint32_t now = millis();
  uint32_t armLeft = 0;
  if (state == ST_ARMED) {
    uint32_t idle = now - lastActivity;
    armLeft = idle < ARM_IDLE_TIMEOUT_MS ? ARM_IDLE_TIMEOUT_MS - idle : 0;
  }
  long showMs = (state == ST_COUNTDOWN || state == ST_SHOW) ? (long)(now - showT0) : 0;
  int cv = (int)(vKey * 100.0f + 0.5f);       // AVR printf has no %f
  char buf[200];
  snprintf_P(buf, sizeof(buf), PSTR("{\"t\":\"status\",\"state\":\"%s\",\"key\":%d,\"vbat\":%d.%02d,\"ch\":%u,\"cont\":%u,"
           "\"loaded\":%d,\"showN\":%u,\"showDur\":%lu,\"showMs\":%ld,\"next\":%u,\"armLeftMs\":%lu,"
           "\"q\":%u,\"fw\":3}"),
           stateName(), keyOn ? 1 : 0, cv / 100, cv % 100, NUM_CHANNELS, contMask,
           showLoaded ? 1 : 0, showCount, (unsigned long)showDurationMs(), showMs, showNext,
           (unsigned long)armLeft, (unsigned)__builtin_popcount(pendingMask));
  sendLine(buf, false);
}

// ============================== OUTPUTS =====================================
static void shiftOutMask(uint8_t mask) {
  digitalWrite(PIN_SR_LATCH, LOW);
  for (int8_t b = NUM_CHANNELS - 1; b >= 0; b--) {
    digitalWrite(PIN_SR_DATA, (mask >> b) & 1);
    digitalWrite(PIN_SR_CLK, HIGH);
    digitalWrite(PIN_SR_CLK, LOW);
  }
  digitalWrite(PIN_SR_LATCH, HIGH);
}

static void allOutputsOff() {
  digitalWrite(PIN_SR_OE, HIGH);
  outMask = 0;
  pendingMask = 0;
  shiftOutMask(0);
}

static void startFire(uint8_t ch) {
  const uint8_t i = ch - 1;
  outMask |= (1 << i);
  fireUntil[i] = millis() + FIRE_PULSE_MS;
  shiftOutMask(outMask);
  digitalWrite(PIN_SR_OE, LOW);
}

static void emitFired(uint8_t ch, int8_t cueIdx, uint32_t dueAt, bool queued) {
  char buf[96];
  const uint32_t now = millis();
  if (cueIdx >= 0)
    snprintf_P(buf, sizeof(buf), PSTR("{\"t\":\"evt\",\"evt\":\"cue\",\"i\":%d,\"ch\":%u,\"ms\":%lu,\"at\":%lu,\"q\":%d}"),
               cueIdx, ch, (unsigned long)show[cueIdx].ms, (unsigned long)(now - showT0), queued ? 1 : 0);
  else
    snprintf_P(buf, sizeof(buf), PSTR("{\"t\":\"evt\",\"evt\":\"fired\",\"ch\":%u,\"q\":%d,\"waitMs\":%lu}"),
               ch, queued ? 1 : 0, (unsigned long)(now - dueAt));
  sendLine(buf, true);
}

static void requestFire(uint8_t ch, int8_t cueIdx) {
  const uint8_t i = ch - 1;
  if (__builtin_popcount(outMask) < MAX_CONCURRENT_FIRE) {
    startFire(ch);
    emitFired(ch, cueIdx, millis(), false);
  } else {
    pendingMask |= (1 << i);
    pendingDue[i] = millis();
    pendingCue[i] = cueIdx;
  }
}

static void servicePending() {
  while (pendingMask && __builtin_popcount(outMask) < MAX_CONCURRENT_FIRE) {
    int8_t best = -1;
    for (uint8_t i = 0; i < NUM_CHANNELS; i++) {
      if (!(pendingMask & (1 << i))) continue;
      if (best < 0 || (int32_t)(pendingDue[i] - pendingDue[best]) < 0) best = i;
    }
    pendingMask &= ~(1 << best);
    startFire(best + 1);
    emitFired(best + 1, pendingCue[best], pendingDue[best], true);
  }
}

static void updateOutputs() {
  const bool mayFire = (state == ST_ARMED || state == ST_SHOW) && keyOn;
  if (!mayFire) { if (outMask || pendingMask || digitalRead(PIN_SR_OE) == LOW) allOutputsOff(); return; }
  const uint32_t now = millis();
  uint8_t m = outMask;
  for (uint8_t i = 0; i < NUM_CHANNELS; i++)
    if ((m & (1 << i)) && (int32_t)(now - fireUntil[i]) >= 0) m &= ~(1 << i);
  if (m != outMask) {
    outMask = m;
    if (!outMask) { digitalWrite(PIN_SR_OE, HIGH); shiftOutMask(0); } else shiftOutMask(outMask);
  }
  servicePending();
  if (!outMask) digitalWrite(PIN_SR_OE, HIGH);
}

// ============================== SENSORS =====================================
static float readVolts(uint8_t pin, uint8_t samples) {
  uint32_t sum = 0;
  for (uint8_t i = 0; i < samples; i++) sum += analogRead(pin);
  return (sum / (float)samples) * (VREF_MV / 1023.0f) / 1000.0f * DIVIDER_RATIO;
}

static void readKey() {
  vKey = readVolts(PIN_KEY, 4);
  keyOn = vKey >= KEY_ON_MIN_V;
}

static void scanContinuity() {
  uint8_t m = 0;
  if (keyOn) {
    for (uint8_t i = 0; i < NUM_CHANNELS; i++) {
      if (outMask & (1 << i)) continue;
      digitalWrite(PIN_MUX_S0, i & 1);
      digitalWrite(PIN_MUX_S1, (i >> 1) & 1);
      digitalWrite(PIN_MUX_S2, (i >> 2) & 1);
      delayMicroseconds(100);
      analogRead(PIN_MUX_SIG);                 // discard: ADC sample cap settles
      if (readVolts(PIN_MUX_SIG, 3) >= vKey * CONT_MIN_FRACTION) m |= (1 << i);
    }
  }
  contMask = m;
}

// ============================== STATE =======================================
static void disarm(const char* reason) {
  allOutputsOff();
  const bool wasLive = (state != ST_SAFE);
  const bool wasShow = (state == ST_COUNTDOWN || state == ST_SHOW);
  state = ST_SAFE;
  memset(armToken, 0, sizeof(armToken));
  showNext = 0;
  digitalWrite(PIN_BUZZER, LOW);
  if (wasShow && strcmp_P(reason, PSTR("show_complete")) != 0) sendEvent("show_aborted", "reason", reason);
  if (wasLive) sendEvent("disarmed", "reason", reason);
}

static void newToken() {
  unsigned long r = (unsigned long)random(0x7FFFFFFFL) ^ micros() ^ ((unsigned long)analogRead(PIN_SEED) << 12);
  snprintf_P(armToken, sizeof(armToken), PSTR("%06lu"), r % 1000000UL);
}

// ============================== COMMANDS ====================================
static void startCountdown(unsigned long cd) {
  if (cd < COUNTDOWN_MIN_MS || cd > COUNTDOWN_MAX_MS) { reject("bad_countdown"); return; }
  readKey(); scanContinuity();
  if (!keyOn)                          { disarm("key_off"); return; }
  uint8_t need = 0;
  for (uint8_t i = 0; i < showCount; i++) need |= 1 << (show[i].ch - 1);
  uint8_t missing = need & ~contMask;
  if (missing) {
    char m[6]; snprintf_P(m, sizeof(m), PSTR("%u"), missing);
    sendEvent("rejected", "missing", m);
    return;
  }
  showNext = 0;
  showT0 = millis() + cd;
  state = ST_COUNTDOWN;
  char buf[56];
  snprintf_P(buf, sizeof(buf), PSTR("{\"t\":\"evt\",\"evt\":\"countdown\",\"cdMs\":%lu}"), cd);
  sendLine(buf, true);
}

static void handleShowCommand(char* args) {
  if (strcmp_P(args, PSTR("CLEAR")) == 0) {
    if (state != ST_SAFE) { reject("not_safe_state"); return; }
    showCount = 0; showLoaded = false; showNext = 0;
    sendEvent("show_cleared");
    return;
  }
  if (strncmp_P(args, PSTR("ADD "), 4) == 0) {
    if (state != ST_SAFE) { reject("not_safe_state"); return; }
    int ch = 0; unsigned long ms = 0;
    if (sscanf(args + 4, "%d %lu", &ch, &ms) != 2) { reject("bad_cue"); return; }
    if (ch < 1 || ch > NUM_CHANNELS)  { reject("bad_channel"); return; }
    if (ms > SHOW_MAX_MS)             { reject("cue_too_late"); return; }
    if (showCount >= NUM_CHANNELS)    { reject("show_full"); return; }
    for (uint8_t i = 0; i < showCount; i++)
      if (show[i].ch == ch)           { reject("channel_reused"); return; }
    show[showCount].ms = ms; show[showCount].ch = ch; showCount++;
    showLoaded = false;
    return;
  }
  if (strncmp_P(args, PSTR("END "), 4) == 0) {
    if (state != ST_SAFE) { reject("not_safe_state"); return; }
    int n = atoi(args + 4);
    if (n != showCount || n == 0) { showCount = 0; showLoaded = false; reject("count_mismatch"); return; }
    for (uint8_t i = 1; i < showCount; i++) {
      Cue c = show[i]; int8_t j = i - 1;
      while (j >= 0 && show[j].ms > c.ms) { show[j + 1] = show[j]; j--; }
      show[j + 1] = c;
    }
    uint8_t chMask = 0;
    for (uint8_t i = 0; i < showCount; i++) chMask |= 1 << (show[i].ch - 1);
    showLoaded = true; showNext = 0;
    char buf[96];
    snprintf_P(buf, sizeof(buf), PSTR("{\"t\":\"evt\",\"evt\":\"show_loaded\",\"n\":%u,\"durMs\":%lu,\"chMask\":%u}"),
             showCount, (unsigned long)showDurationMs(), chMask);
    sendLine(buf, true);
    return;
  }
  if (strncmp_P(args, PSTR("START "), 6) == 0) {
    char tok[8] = {0}; unsigned long cd = SHOW_COUNTDOWN_MS;
    if (sscanf(args + 6, "%7s %lu", tok, &cd) < 1) { reject("bad_start"); return; }
    if (state != ST_ARMED)               { reject("not_armed"); return; }
    if (strcmp(tok, armToken) != 0)      { disarm("bad_token"); return; }
    if (!showLoaded)                     { reject("no_show_loaded"); return; }
    startCountdown(cd);
    return;
  }
  if (strcmp_P(args, PSTR("ABORT")) == 0) {
    if (state == ST_COUNTDOWN || state == ST_SHOW) disarm("user_abort");
    return;
  }
  reject("unknown_show_command");
}

static void handleCommand(char* cmd) {
  // Ignore HM-10 chatter ("OK+...") that may arrive right after its config.
  if (strncmp_P(cmd, PSTR("OK"), 2) == 0 || cmd[0] == 0) return;

  lastHeartbeat = millis();

  if (strcmp_P(cmd, PSTR("PING")) == 0)   return;
  if (strcmp_P(cmd, PSTR("STATUS")) == 0) { sendStatus(); return; }
  if (strcmp_P(cmd, PSTR("DISARM")) == 0) { if (state != ST_SAFE) disarm("user"); else sendStatus(); return; }
  if (strncmp_P(cmd, PSTR("SHOW "), 5) == 0) { handleShowCommand(cmd + 5); return; }

  if (strcmp_P(cmd, PSTR("ARM")) == 0) {
    if (millis() < BOOT_HOLDOFF_MS) { reject("boot_holdoff");   return; }
    if (state != ST_SAFE)           { reject("not_safe_state"); return; }
    if (!bleConnected)              { reject("not_connected");  return; }
    readKey(); scanContinuity();
    if (!keyOn)                     { reject("key_off");        return; }
    if (!contMask)                  { reject("no_continuity");  return; }
    newToken();
    state = ST_ARMED;
    lastActivity = lastHeartbeat = millis();
    sendEvent("armed", "token", armToken);
    return;
  }

  if (strncmp_P(cmd, PSTR("CD "), 3) == 0) {
    char tok[8] = {0}; unsigned long cd = 0, mask = 0;
    if (sscanf(cmd + 3, "%7s %lu %lu", tok, &cd, &mask) != 3) { reject("bad_cd"); return; }
    if (state != ST_ARMED)                        { reject("not_armed"); return; }
    if (strcmp(tok, armToken) != 0)               { disarm("bad_token"); return; }
    if (!mask || (mask >> NUM_CHANNELS))          { reject("bad_channel"); return; }
    showCount = 0;
    for (uint8_t i = 0; i < NUM_CHANNELS; i++)
      if (mask & (1UL << i)) { show[showCount].ms = 0; show[showCount].ch = i + 1; showCount++; }
    showLoaded = true;
    lastActivity = millis();
    startCountdown(cd);
    if (state != ST_COUNTDOWN) { showCount = 0; showLoaded = false; }
    return;
  }

  if (strncmp_P(cmd, PSTR("FIRE "), 5) == 0) {
    char tok[8] = {0}; int ch = 0;
    if (sscanf(cmd + 5, "%7s %d", tok, &ch) != 2) { reject("bad_fire"); return; }
    if (state != ST_ARMED)                        { reject("not_armed"); return; }
    if (strcmp(tok, armToken) != 0)               { disarm("bad_token"); return; }
    if (ch < 1 || ch > NUM_CHANNELS)              { reject("bad_channel"); return; }
    readKey(); scanContinuity();
    if (!keyOn)                                   { disarm("key_off"); return; }
    if (!(contMask & (1 << (ch - 1))))            { reject("no_continuity"); return; }
    if ((outMask | pendingMask) & (1 << (ch - 1))) { reject("already_firing"); return; }
    requestFire(ch, -1);
    lastActivity = millis();
    return;
  }

  reject("unknown_command");
}

static void pollSerial() {
  while (Serial.available()) {
    char c = Serial.read();
    if (c == '\r') continue;
    if (c == '\n') {
      rxLine[rxLen] = 0;
      if (rxLen) handleCommand(rxLine);
      rxLen = 0;
    } else if (rxLen < sizeof(rxLine) - 1) {
      rxLine[rxLen++] = c;
    } else {
      rxLen = 0;                      // overlong line: drop it
    }
  }
}

// ============================== HM-10 =======================================
static void hm10Cmd(const char* cmd) {
  Serial.print(cmd);
  Serial.flush();
  uint32_t t = millis();
  while (millis() - t < 300) { while (Serial.available()) Serial.read(); }  // discard "OK+..."
}

// Configure the module only while nothing is connected (otherwise the text
// would be sent over the air instead of being read as AT commands).
static void configureHm10() {
  if (digitalRead(PIN_BLE_STATE) == HIGH) return;
  char buf[32];
  hm10Cmd("AT");                                   // break any idle state
  snprintf_P(buf, sizeof(buf), PSTR("AT+NAME%s"), DEVICE_NAME); hm10Cmd(buf);
  snprintf_P(buf, sizeof(buf), PSTR("AT+PASS%s"), BLE_PASSKEY); hm10Cmd(buf);
  hm10Cmd("AT+TYPE3");                             // PIN pairing + bonding required
  hm10Cmd("AT+PIO11");                             // STATE/PIO1: HIGH only while connected
  hm10Cmd("AT+NOTI0");                             // no "OK+CONN" text in the data stream
  hm10Cmd("AT+RESET");                             // apply
  delay(800);
  while (Serial.available()) Serial.read();
}

static void updateBleState() {
  const bool raw = digitalRead(PIN_BLE_STATE) == HIGH;
  const uint32_t now = millis();
  if (raw != bleRawLast) { bleRawLast = raw; bleStateSince = now; }
  if (raw && !bleConnected && now - bleStateSince >= CONNECT_DEBOUNCE_MS) {
    bleConnected = true;
    txHead = txTail = 0;
    lastHeartbeat = now;
  } else if (!raw && bleConnected && now - bleStateSince >= DISCONNECT_DEBOUNCE_MS) {
    bleConnected = false;
    txHead = txTail = 0;
    if (state != ST_SAFE) disarm("disconnected");
  }
}

// ============================== SETUP / LOOP ================================
void setup() {
  MCUSR = 0;
  wdt_disable();

  // FIRST: outputs disabled and register cleared.
  digitalWrite(PIN_SR_OE, HIGH);
  pinMode(PIN_SR_OE, OUTPUT);
  digitalWrite(PIN_SR_OE, HIGH);
  pinMode(PIN_SR_DATA, OUTPUT);
  pinMode(PIN_SR_CLK, OUTPUT);
  pinMode(PIN_SR_LATCH, OUTPUT);
  digitalWrite(PIN_SR_CLK, LOW);
  allOutputsOff();

  pinMode(PIN_MUX_S0, OUTPUT); pinMode(PIN_MUX_S1, OUTPUT);
  pinMode(PIN_MUX_S2, OUTPUT); pinMode(PIN_MUX_S3, OUTPUT);
  digitalWrite(PIN_MUX_S3, LOW);
  pinMode(PIN_BUZZER, OUTPUT); digitalWrite(PIN_BUZZER, LOW);
  pinMode(PIN_LED, OUTPUT);    digitalWrite(PIN_LED, LOW);
  pinMode(PIN_BLE_STATE, INPUT);

  randomSeed(analogRead(PIN_SEED) ^ (analogRead(PIN_SEED) << 5) ^ micros());

  Serial.begin(HM10_BAUD);
  delay(400);                                      // HM-10 boot time
  configureHm10();

  wdt_enable(WDTO_2S);
}

void loop() {
  wdt_reset();
  const uint32_t now = millis();

  readKey();
  updateOutputs();
  if (now - lastContScan >= CONT_SCAN_MS) { lastContScan = now; scanContinuity(); }

  updateBleState();
  pollSerial();
  txPump();

  if (state != ST_SAFE) {
    if (!keyOn)                                          disarm("key_off");
    else if (millis() - lastHeartbeat > HEARTBEAT_TIMEOUT_MS) disarm("heartbeat");
  }

  switch (state) {
    case ST_SAFE:
      digitalWrite(PIN_BUZZER, LOW);
      digitalWrite(PIN_LED, bleConnected ? HIGH : ((now / 1000) % 2));
      break;

    case ST_ARMED: {
      // Fresh millis(), not `now`: a command handled earlier in this pass can set lastActivity
      // after `now` was read, and the unsigned difference would wrap and disarm at once.
      if (millis() - lastActivity > ARM_IDLE_TIMEOUT_MS) { disarm("timeout"); break; }
      bool on = (now / 150) % 2;
      digitalWrite(PIN_BUZZER, on);
      digitalWrite(PIN_LED, on);
      break;
    }

    case ST_COUNTDOWN: {
      if ((int32_t)(now - showT0) >= 0) { state = ST_SHOW; sendEvent("show_started"); break; }
      const uint32_t left = showT0 - now;
      bool on = left < 10000 ? (left % 1000) > 800 : (left % 10000) > 9880;
      digitalWrite(PIN_BUZZER, on);
      digitalWrite(PIN_LED, on);
      break;
    }

    case ST_SHOW: {
      const uint32_t t = now - showT0;
      while (showNext < showCount && show[showNext].ms <= t) {
        requestFire(show[showNext].ch, showNext);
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
}
