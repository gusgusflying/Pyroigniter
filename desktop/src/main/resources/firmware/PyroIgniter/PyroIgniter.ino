/*
 * PyroIgniter — igniter box firmware v4.6 (Bluetooth + 2.4 GHz)
 * -----------------------------------------------------------------------------
 * Same box as firmware v3 (8/16 channels, 74HC595 outputs, 74HC4067 continuity,
 * fuse guard, on-board show runner, Heltec OLED), now with TWO radio links that
 * carry the SAME v3 text protocol (see firmware/README.md):
 *   - Bluetooth LE: the PyroIgniter phone app, unchanged (passkey-paired, bonded).
 *   - PyroNet 2.4 GHz (ESP-NOW): the PyroIgniter desktop app, through a PyroLink
 *     USB radio plugged into the PC.
 *
 * ONE CONTROLLER AT A TIME: whichever link ARMs the box owns it until it is SAFE
 * again. While it's live, the other link can only make it safe (DISARM, SHOW
 * ABORT); everything else from it is refused with "other_controller". Only the
 * owner's PINGs count as the heartbeat, and losing the owner's link disarms.
 *
 * MUSIC-SYNCED SHOWS (desktop): the PyroLink beacons a master show clock that
 * follows the music on the PC. During the countdown the box snaps to it; during
 * the show it slews toward it (at most 20 ms per beacon). Each status reports the
 * last sync error ("sy", ms) back: the timing check. If beacons stop, the box keeps
 * running on its own crystal; if the whole 2.4 GHz link goes quiet for
 * LINK_TIMEOUT_MS the show stops, like a lost Bluetooth link.
 *
 * PHONE ADVANCED MODE (v4.5): the same, over Bluetooth. The phone sends PROBE <n>;
 * the box answers {"t":"pk","n","c":<its show clock in µs when PROBE arrived>,"r","p"}.
 * From the round trip the phone works out the offset and sends NUDGE <ms>, applied
 * like a beacon (snap in the countdown, slew a quarter / max 20 ms in the show).
 *
 * SHOW MAILBOX (v4.4): see "SHOW MAILBOX" below (desktop -> USB -> box -> Bluetooth -> phone).
 *
 * SAFETY MODEL (v3, both links):
 *   1. Physical ARM KEY in series with the firing battery. Key out = no fire.
 *   2. 74HC595 /OE pulled UP (outputs high-Z) until a channel is in its pulse.
 *   3. Boot hold-off. BLE: encrypted + passkey bonded. 2.4 GHz: HMAC-authenticated,
 *      replay-protected frames (PN_KEY in PyroNet.h).
 *   4. ARM returns a random session token; FIRE / SHOW START / CD must quote it.
 *   5. ARM needs: that link connected, key ON, at least one channel with continuity.
 *      SHOW START needs: show loaded + verified, every show channel has continuity.
 *   6. Auto-disarm / abort on: DISARM, SHOW ABORT, owner's link lost, key OFF,
 *      no PING from the owner for 3 s, 60 s idle while manually armed.
 *   7. Pulse time limit, outputs forced off every loop unless armed, watchdog.
 *   8. Fuse guard: at most MAX_CONCURRENT_FIRE channels pulse at once.
 *
 * SET BEFORE FLASHING EACH BOX: BOX_NUMBER (1, 2, 3 ...; the Bluetooth name becomes
 * "PyroIgniter-<n>"), BLE_PASSKEY, and PN_KEY + PN_WIFI_CHANNEL in PyroNet.h (same
 * on every board, PyroLink included).
 *
 * BUILD: ESP32 Arduino core 3.3.x (not 4.x: BLE API changed). Heltec build needs
 * the U8g2 library. Generic ESP32 Dev Module: Tools -> Partition Scheme ->
 * "Huge APP (3MB No OTA)" (Bluetooth + Wi-Fi don't fit the default 1.3 MB).
 */

#include <Arduino.h>
#include <esp_task_wdt.h>
#include <esp_random.h>
#include <BLEDevice.h>
#include <BLEServer.h>
#include <BLEUtils.h>
#include <BLE2902.h>
#include <BLESecurity.h>
#if defined(CONFIG_BLUEDROID_ENABLED)
#include <esp_gap_ble_api.h>      // ESP32 (DevKit): Bluedroid stack
#elif defined(CONFIG_NIMBLE_ENABLED)
#include "host/ble_hs.h"          // ESP32-S3 (Heltec V3): NimBLE stack
#include "host/ble_store.h"
#endif
#include <esp_partition.h>
#include <esp_coexist.h>
#include <esp_ota_ops.h>
#include <mbedtls/sha256.h>
#include <mbedtls/base64.h>
#include "PyroNet.h"
extern "C" bool verifyRollbackLater();   // declared here so the Arduino prototype pass leaves it alone
static void otaAck(uint8_t op, uint8_t st);

// Show-mailbox header (defined up here so the Arduino-generated prototypes can see it)
struct StashHdr { uint32_t magic, len, crc; char name[52]; };

// ============================== HARDWARE ====================================
// FB-16 PCB build (desktop updater: board "FB-16 PCB"). Only for the custom 16-channel board: it adds
// the panel bus (LED drivers, cell-voltage ADC, LCD, charger status) and refuses to arm without it.
#ifdef PYRO_HW_FB16
#define FB16 1
#else
#define FB16 0
#endif
#if FB16 && !defined(ARDUINO_HELTEC_WIFI_LORA_32_V3)
#error "The FB-16 build is for the Heltec WiFi LoRa 32 V3 only"
#endif
#if FB16
#define BOX_HW_NAME "fb16"
#else
#define BOX_HW_NAME PN_HW_NAME
#endif

#if FB16
constexpr int NUM_CHANNELS = 16;
#elif defined(PYRO_NUM_CHANNELS)
constexpr int NUM_CHANNELS = PYRO_NUM_CHANNELS;
#else
constexpr int NUM_CHANNELS = 8;    // 8 (one 74HC595) or 16 (two, daisy-chained)
#endif
static_assert(NUM_CHANNELS == 8 || NUM_CHANNELS == 16, "NUM_CHANNELS must be 8 or 16");

#if defined(ARDUINO_HELTEC_WIFI_LORA_32_V3)
#define HAS_OLED 1
constexpr int PIN_SR_DATA  = 38;
constexpr int PIN_SR_CLK   = 39;
constexpr int PIN_SR_LATCH = 40;
constexpr int PIN_SR_OE    = 41;   // /OE: 10k pull-UP to 3.3 V on the board
constexpr int PIN_MUX_S0   = 42;
constexpr int PIN_MUX_S1   = 47;
constexpr int PIN_MUX_S2   = 48;
#if FB16
constexpr int PIN_MUX_S3   = 33;   // FB-16: fourth mux line (channels 9-16)
constexpr int PIN_I2C_SDA  = 2;    // FB-16 panel bus
constexpr int PIN_I2C_SCL  = 3;
#else
constexpr int PIN_MUX_S3   = -1;
#endif
constexpr int PIN_MUX_SIG  = 4;
constexpr int PIN_KEY      = 5;
constexpr int PIN_BAT      = 7;    // battery sense: 100k from BAT+ (before the arm key) / 20k to GND (optional)
constexpr int PIN_BUZZER   = 6;
constexpr int PIN_LED      = 35;
constexpr int PIN_BUTTON   = 0;    // PRG button: screen pages; hold 5 s (SAFE) = forget paired phones
constexpr int PIN_LORA_NSS = 8;
static_assert(FB16 || NUM_CHANNELS == 8, "Heltec V3 perfboard pin map supports 8 channels (use the FB-16 build for 16)");
#else
#define HAS_OLED 0
constexpr int PIN_BUTTON   = 0;    // BOOT button (after start-up): hold 5 s while SAFE = forget paired phones
constexpr int PIN_SR_DATA  = 23;
constexpr int PIN_SR_CLK   = 18;
constexpr int PIN_SR_LATCH = 19;
constexpr int PIN_SR_OE    = 21;
constexpr int PIN_MUX_S0   = 25;
constexpr int PIN_MUX_S1   = 26;
constexpr int PIN_MUX_S2   = 27;
constexpr int PIN_MUX_S3   = 32;
constexpr int PIN_MUX_SIG  = 34;
constexpr int PIN_KEY      = 35;
constexpr int PIN_BAT      = 36;   // battery sense: 100k from BAT+ (before the arm key) / 20k to GND (optional)
constexpr int PIN_BUZZER   = 33;
constexpr int PIN_LED      = 2;
#endif

// ============================== CONFIG ======================================
#ifdef PYRO_BOX_NUMBER
constexpr uint8_t  BOX_NUMBER  = PYRO_BOX_NUMBER;
constexpr uint32_t BLE_PASSKEY = PYRO_BLE_PASSKEY;
#else
constexpr uint8_t  BOX_NUMBER  = 1;               // !!! 1, 2, 3 ... one per box !!!
constexpr uint32_t BLE_PASSKEY = 482913;          // !!! CHANGE THIS before use !!!
#endif
// Identity marker. Every build carries it; an update sent over the air must carry OUR
// marker (same box number and board), so one box's firmware can't land on another box.
#define PYRO_S2(x) #x
#define PYRO_S(x) PYRO_S2(x)
#ifdef PYRO_BOX_NUMBER
#define PYRO_ID_BOX PYRO_S(PYRO_BOX_NUMBER)
#else
#define PYRO_ID_BOX "1"
#endif
static const char PYRO_ID[] = "\x02PYRO-ID;box=" PYRO_ID_BOX ";hw=" BOX_HW_NAME ";\x03";
static char        DEVICE_NAME[24];               // "PyroIgniter-<BOX_NUMBER>"
constexpr int     FW_VERSION = 4;               // protocol generation (the apps check this)
#define FW_RELEASE "4.8.1"                        // this build (the desktop updater compares it)

constexpr float DIVIDER_RATIO     = (100.0f + 20.0f) / 20.0f;
constexpr float KEY_ON_MIN_V      = 6.0f;
constexpr float CONT_MIN_FRACTION = 0.80f;

constexpr uint32_t BOOT_HOLDOFF_MS      = 3000;
constexpr uint32_t ARM_IDLE_TIMEOUT_MS  = 60000;
constexpr uint32_t HEARTBEAT_TIMEOUT_MS = 3000;
constexpr uint32_t FIRE_PULSE_MS        = 500;
constexpr uint32_t SHOW_COUNTDOWN_MS    = 5000;
constexpr uint32_t COUNTDOWN_MIN_MS     = 3000;
constexpr uint32_t COUNTDOWN_MAX_MS     = 600000;
constexpr int      MAX_CONCURRENT_FIRE  = 4;
constexpr uint32_t SHOW_MAX_MS          = 60UL * 60UL * 1000UL;
constexpr uint32_t CONT_SCAN_MS         = 100;
constexpr uint32_t STATUS_INTERVAL_MS   = 500;
constexpr uint32_t INFO_INTERVAL_MS     = 3000;
constexpr uint32_t WDT_TIMEOUT_S        = 5;

#define SERVICE_UUID "6e400001-b5a3-f393-e0a9-e50e24dcca9e"
#define RX_UUID      "6e400002-b5a3-f393-e0a9-e50e24dcca9e"
#define TX_UUID      "6e400003-b5a3-f393-e0a9-e50e24dcca9e"

// 2.4 GHz link
constexpr uint32_t LINK_TIMEOUT_MS   = 1500;  // no valid conductor frame this long = link lost
constexpr uint32_t HELLO_INTERVAL_MS = 300;
constexpr uint32_t RETRY_MS          = 40;    // resend an unacknowledged event
constexpr int      RETRY_MAX         = 12;
// Clock sync
constexpr int32_t  SYNC_LATENCY_MS   = 1;     // radio + processing delay of a beacon
constexpr int32_t  SYNC_SLEW_MAX_MS  = 20;    // per beacon, during the show
constexpr int32_t  SYNC_JUMP_MS      = 2000;  // larger errors during the show: ignore (bad beacon)
// Key-on continuity check: when the arm key goes in, every channel is checked one at a
// time with a beep: a short chirp = continuity, a long low tone = open.
constexpr uint32_t CHECK_START_MS    = 400;   // key must be in this long first (debounce)
constexpr uint32_t CHECK_STEP_MS     = 800;   // one channel per step
constexpr uint32_t BEEP_OK_MS        = 80;
constexpr uint32_t BEEP_OPEN_MS      = 500;
constexpr bool     BUZZER_IS_PASSIVE = false; // true = passive piezo: OK and OPEN get different pitches
constexpr uint32_t TONE_OK_HZ        = 2700;
constexpr uint32_t TONE_OPEN_HZ      = 400;
// No-match test mode (desktop): outputs are energized with NOTHING connected. Every
// channel must read open, checked again before every pulse; it ends on key-out, reboot,
// TESTMODE 0 or after this long unused.
constexpr uint32_t TEST_MODE_MAX_IDLE_MS = 15UL * 60UL * 1000UL;
// LoRa backup path (Heltec only): the desktop counts as connected while EITHER radio
// has heard from the PyroLink recently.
constexpr uint32_t LORA_ALIVE_MS     = 3500;
// Post-fire check (real firing only): after a channel's pulse ends, watch its continuity.
// Open for 2 scans in a row = the bridgewire burned through (confirmed). Still closed at the
// end of the window = "closed": MJG matches are made to fire in series and often stay closed
// after a good ignition, so the box only REPORTS this; the desktop decides what it means.
constexpr uint32_t POSTFIRE_DELAY_MS  = 250;  // after the pulse ends, before the first look
constexpr uint32_t POSTFIRE_WINDOW_MS = 1500; // how long to wait for it to open

// Battery readout. With the sense divider on PIN_BAT the battery is measured all the time;
// without it, only while the arm key is in (from the key-sense divider).
enum class BatteryType : uint8_t { SLA_12V, LIFEPO4_4S, LIPO_3S };
#if FB16
constexpr BatteryType BATTERY_TYPE = BatteryType::LIPO_3S;   // FB-16 runs on a 3S LiPo
#else
constexpr BatteryType BATTERY_TYPE = BatteryType::SLA_12V;   // !!! set to your firing battery !!!
#endif
constexpr float  BAT_SENSE_MIN_V  = 4.0f;    // below this on PIN_BAT = divider not fitted
constexpr int    BAT_LOW_PCT      = 20;      // OLED flashes LOW BAT, apps warn

// ============================== FB-16 PANEL STATE ===========================
#if FB16
static bool  fbOk = false;                 // TCA9555 x2 + ADS1115 answered at boot: this really is an FB-16
static bool  fbCharging = false, fbChgDone = false, fbPdIn = false;
static float fbCell[3] = {-1, -1, -1};     // volts per cell, -1 = balance lead not plugged in
static float fbPack = -1, fbVbus = -1;
#endif

// ============================== STATE =======================================
enum class State : uint8_t { SAFE, ARMED, COUNTDOWN, SHOW };

static State    state          = State::SAFE;
static uint32_t stateSince     = 0;
static uint32_t lastActivity   = 0;
static uint32_t lastHeartbeat  = 0;
static uint32_t lastStatus     = 0;
static uint32_t lastContScan   = 0;
static char     armToken[7]    = {0};

// Which link sent a command / owns the box while it's live.
enum Src : uint8_t { SRC_NONE = 0, SRC_BLE = 1, SRC_NET = 2 };
static Src owner = SRC_NONE;
static const char* srcName(Src s) { return s == SRC_BLE ? "phone" : s == SRC_NET ? "desktop" : "none"; }

static volatile bool bleConnected      = false;
static volatile bool bleJustDisconnect = false;
static volatile bool blePaired = false;
// Firmware update over the air (see OVER-THE-AIR UPDATE): receiving now / new firmware not yet confirmed.
static bool otaActive = false, otaPendingVerify = false;          // link encrypted (paired / bond restored)
static BLEServer*         server = nullptr;
static BLECharacteristic* txChar = nullptr;

struct Cmd { char text[64]; Src src; int64_t atUs; };   // atUs: when it arrived (Bluetooth timing probes)
static QueueHandle_t cmdQueue;
static void applySyncErr(int32_t err);
static int64_t       cmdAtUs = 0;    // arrival time of the command being handled

static float    vKey     = 0.0f;
static float    vBat     = -1.0f;   // firing battery, volts (smoothed); -1 = can't tell right now
static bool     batSense = false;   // the PIN_BAT divider is fitted
static int      batPct   = -1;
static bool     keyOn    = false;
static uint32_t contMask = 0;

static uint32_t outMask = 0;
static uint32_t fireUntil[NUM_CHANNELS] = {0};
static uint32_t pendingMask = 0;
static uint32_t pendingDue[NUM_CHANNELS] = {0};
static int16_t  pendingCue[NUM_CHANNELS];

struct Cue { uint32_t ms; uint8_t ch; };
static Cue      show[NUM_CHANNELS];
static uint8_t  showCount  = 0;
static bool     showLoaded = false;
static uint8_t  showNext   = 0;
static uint32_t showT0     = 0;    // millis() at T = 0 (moved by clock sync)
static uint32_t lastBeepSec = 0xFFFFFFFF;
static uint32_t countdownMs = SHOW_COUNTDOWN_MS;

// ---- radio link
struct RxItem { uint8_t mac[6]; int8_t rssi; uint8_t len; uint32_t atMs; uint8_t data[250]; };
static QueueHandle_t rxQueue;
static bool     linked        = false;
static uint8_t  condMac[6]    = {0};
static uint32_t myNonce       = 0;     // conductor frames must be MAC'd with this
static uint32_t condNonce     = 0;     // our frames are MAC'd with this
static uint32_t rxCtr         = 0;     // last counter accepted from the conductor
static uint32_t txCtr         = 0;
static uint32_t lastLinkRx    = 0;
static uint32_t lastHello     = 0;
static uint16_t lastExecSeq   = 0;
static int8_t   linkRssi      = 0;
// LoRa backup path
static uint32_t loraNonce     = 0;     // the PyroLink's next LoRa request must be MAC'd with this
static uint32_t lastLoraRx    = 0;
static bool     loraSeen      = false;
static int8_t   loraRssi      = 0;
static uint8_t  lastRejectCode = 0, lastDisarmCode = 0;
static uint32_t lastMissing   = 0;
static bool loraAlive() { return loraSeen && millis() - lastLoraRx < LORA_ALIVE_MS; }
/** The desktop (via the PyroLink) can reach us on at least one radio. */
static bool desktopLinked();
// clock sync
static bool     synced        = false; // this countdown/show has taken the master clock
static int32_t  lastSyncErr   = 0;
static uint32_t lastBeaconAt  = 0;
static bool     masterRunning = false;

// reliable outbox (events): one in flight, FIFO
constexpr int OUTBOX = 12;
struct OutMsg { uint16_t seq; uint8_t len; char text[PN_MAX_PAY]; };
static OutMsg   outbox[OUTBOX];
static int      obHead = 0, obCount = 0;
static uint16_t obSeq = 0;
static uint32_t obSentAt = 0;
static int      obTries = 0;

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

static void sendTextNow(const char* t, uint8_t len, uint16_t seq) {
  pnSend(condMac, PN_TEXT, BOX_NUMBER, ++txCtr, seq, t, len, condNonce);
}

// Status lines: best effort (a fresh one follows in 500 ms). Events: acknowledged + retried.
static void notify(const char* json, bool reliable = true) {
  Serial.println(json);
  if (bleConnected && txChar) {
    txChar->setValue((uint8_t*)json, strlen(json));
    txChar->notify();
  }
  if (!linked) return;
  size_t n = strlen(json);
  if (n > (size_t)PN_MAX_PAY) n = PN_MAX_PAY;
  if (!reliable) { sendTextNow(json, n, 0); return; }
  if (obCount == OUTBOX) { obHead = (obHead + 1) % OUTBOX; obCount--; }   // drop oldest
  OutMsg& m = outbox[(obHead + obCount) % OUTBOX];
  if (++obSeq == 0) obSeq = 1;
  m.seq = obSeq; m.len = n; memcpy(m.text, json, n);
  obCount++;
  if (obCount == 1) { sendTextNow(m.text, m.len, m.seq); obSentAt = millis(); obTries = 1; }
}

static void serviceOutbox() {
  if (!obCount || !linked) return;
  if (millis() - obSentAt < RETRY_MS) return;
  if (obTries >= RETRY_MAX) {                 // give up on this one, move to the next
    obHead = (obHead + 1) % OUTBOX; obCount--; obTries = 0;
    if (!obCount) return;
  }
  OutMsg& m = outbox[obHead];
  sendTextNow(m.text, m.len, m.seq); obSentAt = millis(); obTries++;
}

static void onAck(uint16_t seq) {
  if (!obCount || outbox[obHead].seq != seq) return;
  obHead = (obHead + 1) % OUTBOX; obCount--; obTries = 0;
  if (obCount) { OutMsg& m = outbox[obHead]; sendTextNow(m.text, m.len, m.seq); obSentAt = millis(); obTries = 1; }
}

static void sendEvent(const char* evt, const char* key = nullptr, const char* val = nullptr) {
  char buf[128];
  if (key && val)
    snprintf(buf, sizeof(buf), "{\"t\":\"evt\",\"evt\":\"%s\",\"%s\":\"%s\"}", evt, key, val);
  else
    snprintf(buf, sizeof(buf), "{\"t\":\"evt\",\"evt\":\"%s\"}", evt);
  notify(buf);
}

static uint32_t firedMask = 0;
// Channels picked in an app (SEL <mask>), shown on the screen only. Cleared on disarm / disconnect / after 2 min.
static uint32_t selMask = 0, selAt = 0;
static Src      selSrc = SRC_NONE;
static void lcdNote(const char* prefix, const char* text);

// buzzer (active buzzer: on/off; passive piezo: tones)
static uint32_t beepUntil = 0;
static bool     buzzerReady = false;
static void buzzerTone(uint32_t hz) {
  if (BUZZER_IS_PASSIVE) {
    if (!buzzerReady) { ledcAttach(PIN_BUZZER, 2000, 8); buzzerReady = true; }
    ledcWriteTone(PIN_BUZZER, hz);
  } else buzzerSet(hz ? HIGH : LOW);
}
static void buzzerSet(int on) { buzzerTone(on ? TONE_OK_HZ : 0); }
static void beep(uint32_t ms, uint32_t hz) { buzzerTone(hz); beepUntil = millis() + ms; if (!beepUntil) beepUntil = 1; }

// key-on continuity check
static bool     chkActive = false, chkDone = false, keyWasOn = false;
static int      chkIdx = 0;
static uint32_t chkNextAt = 0, chkMask = 0, keyOnAt = 0;

// post-fire check
static uint32_t pfWatch = 0, pfOpen = 0, pfStuck = 0;
static uint32_t pfEndAt[NUM_CHANNELS] = {0};
static uint8_t  pfOpenRun[NUM_CHANNELS] = {0};

// no-match test mode
static bool     testMode = false;
static uint32_t testModeAt = 0;

static void reject(const char* reason) { lastRejectCode = pnReasonCode(reason); lcdNote("Refused: ", reason); sendEvent("rejected", "reason", reason); }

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
           "\"q\":%d,\"fw\":%d,\"sy\":%ld,\"own\":%d,\"tm\":%d,\"ck\":%d,\"bat\":%.2f}",
           stateName(state), keyOn ? 1 : 0, vKey, NUM_CHANNELS, (unsigned long)contMask,
           showLoaded ? 1 : 0, showCount, (unsigned long)showDurationMs(), showMs, showNext,
           (unsigned long)armLeft, __builtin_popcount(pendingMask), FW_VERSION,
           (long)(synced ? lastSyncErr : 0), (int)owner, testMode ? 1 : 0, chkActive ? 1 : 0, vBat);
  notify(buf, false);
}

// Who we are (every INFO_INTERVAL_MS, separate from status so status stays one frame):
// box number, board, release, and whether this box can use the LoRa backup.
static void sendInfo() {
  char buf[280];
  int n = snprintf(buf, sizeof(buf),
           "{\"t\":\"info\",\"dev\":\"box\",\"box\":%u,\"hw\":\"%s\",\"ver\":\"%s\",\"fw\":%d,\"ch\":%d,\"lora\":%d,\"pfo\":%lu,\"pfs\":%lu,\"bp\":%d,\"bt\":\"%s\",\"bs\":%d,\"ota\":%d}",
           BOX_NUMBER, BOX_HW_NAME, FW_RELEASE, FW_VERSION, NUM_CHANNELS, (PN_HAS_LORA && pnLoraOk) ? 1 : 0,
           (unsigned long)pfOpen, (unsigned long)pfStuck, batPct, batteryTypeName(), batSense ? 1 : 0,
           esp_ota_get_next_update_partition(nullptr) ? 1 : 0);
#if FB16
  // FB-16 extras: per-cell volts (-1 = balance lead not plugged in), charging, USB-C power, panel bus found
  if (n > 0 && n < (int)sizeof(buf) - 90) {
    snprintf(buf + n - 1, sizeof(buf) - n + 1, ",\"cells\":[%.2f,%.2f,%.2f],\"chg\":%d,\"usb\":%d,\"pnl\":%d}",
             fbCell[0], fbCell[1], fbCell[2], fbCharging ? 1 : 0, fbPdIn ? 1 : 0, fbOk ? 1 : 0);
  }
#endif
  (void)n;
  notify(buf, false);
}

// ---------------------------------------------------------------- outputs
static void shiftOutMask(uint32_t mask) {
  digitalWrite(PIN_SR_LATCH, LOW);
  for (int b = NUM_CHANNELS - 1; b >= 0; b--) {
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

static void disarm(const char* reason);
static void matchDetected(uint32_t mask);
static void setTestMode(bool on, const char* why);

#if FB16
static void fbShortCheck(int i);
#endif
static bool startFire(int ch) {
  if (!(state == State::ARMED || state == State::SHOW)) return false;
  if (testMode) {
    // No-match test: prove every (idle) channel is still open right before the pulse.
    readKey(); scanContinuity();
    if (contMask) { matchDetected(contMask); return false; }
  }
  const int i = ch - 1;
  outMask |= (1UL << i);
  fireUntil[i] = millis() + FIRE_PULSE_MS;
  firedMask |= (1UL << i);
  pfOpen &= ~(1UL << i); pfStuck &= ~(1UL << i);
  if (!testMode) {                       // nothing is connected in test mode: nothing to confirm
    pfWatch |= (1UL << i);
    pfEndAt[i] = fireUntil[i] + POSTFIRE_DELAY_MS + POSTFIRE_WINDOW_MS;
    pfOpenRun[i] = 0;
  }
  shiftOutMask(outMask);
  digitalWrite(PIN_SR_OE, LOW);
#if FB16
  if (!testMode) fbShortCheck(i);
#endif
  return true;
}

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

static void requestFire(int ch, int cueIdx) {
  const int i = ch - 1;
  if (__builtin_popcount(outMask) < MAX_CONCURRENT_FIRE) {
    if (startFire(ch)) emitFired(ch, cueIdx, millis(), false);
  } else {
    pendingMask |= (1UL << i);
    pendingDue[i] = millis();
    pendingCue[i] = cueIdx;
  }
}

static void servicePending() {
  while (pendingMask && __builtin_popcount(outMask) < MAX_CONCURRENT_FIRE) {
    int best = -1;
    for (int i = 0; i < NUM_CHANNELS; i++) {
      if (!(pendingMask & (1UL << i))) continue;
      if (best < 0 || (int32_t)(pendingDue[i] - pendingDue[best]) < 0) best = i;
    }
    pendingMask &= ~(1UL << best);
    if (!startFire(best + 1)) return;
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

/** Resting-voltage state of charge for the battery type. Rough under load. */
static int batteryPercent(float v) {
  if (v <= 0) return -1;
  static const float SLA[][2]  = {{10.50f,0},{11.51f,10},{11.66f,20},{11.81f,30},{11.96f,40},{12.10f,50},{12.24f,60},{12.37f,70},{12.50f,80},{12.62f,90},{12.73f,100}};
  static const float LFP[][2]  = {{10.0f,0},{12.0f,10},{12.8f,20},{12.9f,30},{13.0f,40},{13.05f,50},{13.1f,60},{13.15f,70},{13.2f,80},{13.3f,90},{13.6f,100}};
  static const float LIPO[][2] = {{9.0f,0},{10.5f,10},{11.1f,20},{11.3f,30},{11.4f,40},{11.5f,50},{11.6f,60},{11.8f,70},{12.0f,80},{12.3f,90},{12.6f,100}};
  const float (*t)[2] = BATTERY_TYPE == BatteryType::LIFEPO4_4S ? LFP : BATTERY_TYPE == BatteryType::LIPO_3S ? LIPO : SLA;
  if (v <= t[0][0]) return 0;
  for (int i = 1; i < 11; i++)
    if (v <= t[i][0]) return (int)(t[i - 1][1] + (v - t[i - 1][0]) / (t[i][0] - t[i - 1][0]) * (t[i][1] - t[i - 1][1]) + 0.5f);
  return 100;
}
static const char* batteryTypeName() {
  return BATTERY_TYPE == BatteryType::LIFEPO4_4S ? "lifepo4" : BATTERY_TYPE == BatteryType::LIPO_3S ? "lipo3s" : "sla";
}

/** Every 500 ms. Skipped during a pulse (the voltage sags for 0.5 s; that's not the battery's charge). */
static void readBattery() {
  if (outMask) return;
  const float raw = readVolts(PIN_BAT, 8);
  batSense = raw >= BAT_SENSE_MIN_V;
  const float v = batSense ? raw : (keyOn ? vKey : -1.0f);
  if (v < 0) { vBat = -1; batPct = -1; return; }
  vBat = (vBat < 0 || fabsf(v - vBat) > 1.0f) ? v : vBat * 0.8f + v * 0.2f;
  batPct = batteryPercent(vBat);
}
static bool batteryLow() { return batPct >= 0 && batPct < BAT_LOW_PCT; }

static void readKey() {
  vKey  = readVolts(PIN_KEY);
  keyOn = vKey >= KEY_ON_MIN_V;
}

// One channel's continuity. Only meaningful with the key in (the sense current comes
// from the battery rail after the key), so with the key out nothing is measured at all.
static bool readChannel(int i) {
  if (!keyOn) return false;
  digitalWrite(PIN_MUX_S0, i & 1);
  digitalWrite(PIN_MUX_S1, (i >> 1) & 1);
  digitalWrite(PIN_MUX_S2, (i >> 2) & 1);
  if (PIN_MUX_S3 >= 0) digitalWrite(PIN_MUX_S3, (i >> 3) & 1);
  delayMicroseconds(60);
  analogReadMilliVolts(PIN_MUX_SIG);
  return readVolts(PIN_MUX_SIG, 4) >= vKey * CONT_MIN_FRACTION;
}

static void scanContinuity() {
  uint32_t m = 0;
  if (keyOn) {
    for (int i = 0; i < NUM_CHANNELS; i++) {
      if (outMask & (1UL << i)) continue;
      if (readChannel(i)) m |= (1UL << i);
    }
  }
  contMask = m;
}

static void emitFireCheck(int i, const char* res) {
  char b[96];
  snprintf(b, sizeof(b), "{\"t\":\"evt\",\"evt\":\"fire_check\",\"ch\":%d,\"res\":\"%s\"}", i + 1, res);
  notify(b);
}

// Runs right after every background continuity scan (fresh contMask).
static void servicePostFire(uint32_t now) {
  if (!pfWatch) return;
  for (int i = 0; i < NUM_CHANNELS; i++) {
    const uint32_t bit = 1UL << i;
    if (!(pfWatch & bit)) continue;
    if (outMask & bit) continue;                                         // still pulsing
    if ((int32_t)(now - (fireUntil[i] + POSTFIRE_DELAY_MS)) < 0) continue;
    if (!keyOn) { pfWatch &= ~bit; emitFireCheck(i, "unknown"); continue; }   // no sense voltage
    if (contMask & bit) pfOpenRun[i] = 0;
    else if (++pfOpenRun[i] >= 2) { pfWatch &= ~bit; pfOpen |= bit; emitFireCheck(i, "open"); continue; }
    if ((int32_t)(now - pfEndAt[i]) >= 0) {
      pfWatch &= ~bit; pfStuck |= bit; emitFireCheck(i, "closed");
      lcdNote("Fired, still: ", "closed");
    }
  }
}

// ---------------------------------------------------------------- state
static void setState(State s) { state = s; stateSince = millis(); }

static void disarm(const char* reason) {
  allOutputsOff();
  selMask = 0;
  const bool wasLive = (state != State::SAFE);
  const bool wasShow = (state == State::COUNTDOWN || state == State::SHOW);
  setState(State::SAFE);
  memset(armToken, 0, sizeof(armToken));
  showNext = 0;
  synced = false;
  owner = SRC_NONE;
  if (wasLive) lastDisarmCode = pnReasonCode(reason);
  buzzerSet(LOW);
  if (wasShow && strcmp(reason, "show_complete") != 0) sendEvent("show_aborted", "reason", reason);
  if (wasLive) lcdNote("Disarmed: ", reason);
  if (wasLive) sendEvent("disarmed", "reason", reason);
}

// A channel showed continuity in no-match test mode: something may be connected.
static void rejectMatch(uint32_t mask) {
  lastRejectCode = pnReasonCode("match_detected"); lastMissing = mask;
  lcdNote("TEST: ", "match found!");
  char b[96]; snprintf(b, sizeof(b), "{\"t\":\"evt\",\"evt\":\"rejected\",\"reason\":\"match_detected\",\"mask\":%lu}", (unsigned long)mask);
  notify(b);
}
static void matchDetected(uint32_t mask) {
  char b[96]; snprintf(b, sizeof(b), "{\"t\":\"evt\",\"evt\":\"match_detected\",\"mask\":%lu}", (unsigned long)mask);
  notify(b);
  lastMissing = mask;
  disarm("match_detected");
  setTestMode(false, "match_detected");
  beep(1500, TONE_OPEN_HZ);
}
static void setTestMode(bool on, const char* why) {
  if (testMode == on) return;
  testMode = on; testModeAt = millis();
  lcdNote(on ? "TEST MODE " : "Test mode off: ", on ? "no matches" : why);
  char b[80]; snprintf(b, sizeof(b), "{\"t\":\"evt\",\"evt\":\"test_mode\",\"on\":%d,\"why\":\"%s\"}", on ? 1 : 0, why);
  notify(b);
}

// ============================== COMMANDS (v3 protocol) ======================
static void startCountdown(unsigned long cd) {
  if (cd < COUNTDOWN_MIN_MS || cd > COUNTDOWN_MAX_MS) { reject("bad_countdown"); return; }
  readKey(); scanContinuity();
  if (!keyOn)                            { disarm("key_off"); return; }
  if (testMode && contMask) { rejectMatch(contMask); return; }
  uint32_t need = 0;
  for (int i = 0; i < showCount; i++) need |= 1UL << (show[i].ch - 1);
  uint32_t missing = testMode ? 0 : (need & ~contMask);
  if (missing) {
    char m[12]; snprintf(m, sizeof(m), "%lu", (unsigned long)missing);
    lastRejectCode = pnReasonCode("missing"); lastMissing = missing;
    sendEvent("rejected", "missing", m);
    return;
  }
  showNext = 0;
  countdownMs = cd;
  showT0 = millis() + cd;
  synced = false;
  lastBeepSec = 0xFFFFFFFF;
  setState(State::COUNTDOWN);
  char buf[64];
  snprintf(buf, sizeof(buf), "{\"t\":\"evt\",\"evt\":\"countdown\",\"cdMs\":%lu}", cd);
  notify(buf);
}

static uint32_t showCrc() {
  char t[16]; uint32_t crc = 0;
  for (int i = 0; i < showCount; i++) {
    int n = snprintf(t, sizeof(t), "%u@%lu;", show[i].ch, (unsigned long)show[i].ms);
    crc = pnCrc32((const uint8_t*)t, n, crc);
  }
  return crc;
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
    for (int i = 1; i < showCount; i++) {   // sort by time, then channel
      Cue c = show[i]; int j = i - 1;
      while (j >= 0 && (show[j].ms > c.ms || (show[j].ms == c.ms && show[j].ch > c.ch))) { show[j + 1] = show[j]; j--; }
      show[j + 1] = c;
    }
    uint32_t chMask = 0;
    for (int i = 0; i < showCount; i++) chMask |= 1UL << (show[i].ch - 1);
    showLoaded = true; showNext = 0;
    char buf[140];
    snprintf(buf, sizeof(buf), "{\"t\":\"evt\",\"evt\":\"show_loaded\",\"n\":%u,\"durMs\":%lu,\"chMask\":%lu,\"crc\":%lu}",
             showCount, (unsigned long)showDurationMs(), (unsigned long)chMask, (unsigned long)showCrc());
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

// ============================== SHOW MAILBOX (desktop -> phone) ==============
// The desktop app can leave ONE show for the phone in this box: it writes it over USB
// (the box only takes it while SAFE), and the phone downloads it over Bluetooth the
// next time it connects, then clears it. It's plain data: nothing here can arm or fire.
// Storage: the flash "spiffs" data partition every partition scheme has (the box uses
// no filesystem). Sector 0 = header, from 4096 = the bytes (gzip'd show JSON).
constexpr uint32_t STASH_MAGIC = 0x31485350;   // "PSH1"
constexpr size_t   STASH_MAX   = 60 * 1024;
constexpr size_t   STASH_DATA  = 4096;
static const esp_partition_t* stashPart = nullptr;
static bool     stashWriting = false;
static uint32_t stashLen = 0, stashCrc = 0, stashGot = 0, stashRunCrc = 0;
static char     stashName[52] = {0};

static const esp_partition_t* stashPartition() {
  if (!stashPart) stashPart = esp_partition_find_first(ESP_PARTITION_TYPE_DATA, ESP_PARTITION_SUBTYPE_DATA_SPIFFS, nullptr);
  return (stashPart && stashPart->size >= STASH_DATA + STASH_MAX) ? stashPart : nullptr;
}

static bool stashHeader(StashHdr& h) {
  const esp_partition_t* p = stashPartition();
  if (!p || esp_partition_read(p, 0, &h, sizeof(h)) != ESP_OK) return false;
  h.name[sizeof(h.name) - 1] = 0;
  return h.magic == STASH_MAGIC && h.len > 0 && h.len <= STASH_MAX;
}

static void stashErase() {
  stashWriting = false;
  if (const esp_partition_t* p = stashPartition()) esp_partition_erase_range(p, 0, 4096);
}

// Names only keep characters that are safe inside JSON.
static void stashCleanName(char* out, size_t cap, const char* in) {
  size_t k = 0;
  for (; *in && k + 1 < cap; in++) { char c = *in; out[k++] = (c < 32 || c == '"' || c == '\\' || c > 126) ? '_' : c; }
  out[k] = 0;
}

static void stashInfoJson(char* b, size_t cap, bool evt) {
  StashHdr h;
  if (stashHeader(h))
    snprintf(b, cap, "{\"t\":\"%s\",%s\"has\":1,\"len\":%lu,\"crc\":%lu,\"name\":\"%s\"}", evt ? "evt" : "stash",
             evt ? "\"evt\":\"stash\"," : "", (unsigned long)h.len, (unsigned long)h.crc, h.name);
  else
    snprintf(b, cap, "{\"t\":\"%s\",%s\"has\":0,\"ok\":%d}", evt ? "evt" : "stash", evt ? "\"evt\":\"stash\"," : "", stashPartition() ? 1 : 0);
}

// ---- USB side (desktop app). Answers are single JSON lines: {"t":"stash",...}
static void usbStashReply(bool ok, const char* why, uint32_t off = 0) {
  if (ok) Serial.printf("{\"t\":\"stash\",\"ok\":1,\"off\":%lu}\n", (unsigned long)off);
  else    Serial.printf("{\"t\":\"stash\",\"ok\":0,\"err\":\"%s\"}\n", why);
}

static void handleUsbStash(char* a) {
  if (strcmp(a, "INFO") == 0) { char b[160]; stashInfoJson(b, sizeof(b), false); Serial.println(b); return; }
  if (state != State::SAFE) { usbStashReply(false, "not_safe"); return; }
  const esp_partition_t* p = stashPartition();
  if (!p) { usbStashReply(false, "no_storage"); return; }
  if (strcmp(a, "CLEAR") == 0) { stashErase(); usbStashReply(true, nullptr); return; }
  if (strncmp(a, "BEGIN ", 6) == 0) {
    unsigned long len = 0, crc = 0; int used = 0;
    if (sscanf(a + 6, "%lu %lu %n", &len, &crc, &used) < 2 || !len || len > STASH_MAX) { usbStashReply(false, "bad_size"); return; }
    stashErase();
    stashCleanName(stashName, sizeof(stashName), a + 6 + used);
    stashLen = len; stashCrc = crc; stashGot = 0; stashRunCrc = 0; stashWriting = true;
    lcdNote("Show for phone: ", "receiving");
    usbStashReply(true, nullptr, 0);
    return;
  }
  if (strncmp(a, "DATA ", 5) == 0) {
    if (!stashWriting) { usbStashReply(false, "no_begin"); return; }
    char* sp = nullptr;
    unsigned long off = strtoul(a + 5, &sp, 10);
    if (!sp || *sp != ' ' || off != stashGot) { usbStashReply(false, "bad_offset", stashGot); return; }
    uint8_t buf[256]; size_t n = 0;
    if (mbedtls_base64_decode(buf, sizeof(buf), &n, (const uint8_t*)sp + 1, strlen(sp + 1)) != 0 || !n || stashGot + n > stashLen) {
      usbStashReply(false, "bad_data", stashGot); return;
    }
    // erase each 4 KB sector the first time it's written to
    uint32_t a0 = STASH_DATA + stashGot, a1 = a0 + n - 1;
    for (uint32_t sec = (a0 + 4095) / 4096 * 4096; sec <= a1; sec += 4096) esp_partition_erase_range(p, sec, 4096);
    if (esp_partition_write(p, a0, buf, n) != ESP_OK) { usbStashReply(false, "write_failed", stashGot); return; }
    stashRunCrc = pnCrc32(buf, n, stashRunCrc);
    stashGot += n;
    usbStashReply(true, nullptr, stashGot);
    return;
  }
  if (strcmp(a, "END") == 0) {
    if (!stashWriting || stashGot != stashLen) { usbStashReply(false, "incomplete", stashGot); return; }
    stashWriting = false;
    // read back what's actually in flash and check it
    uint32_t crc = 0; uint8_t buf[256];
    for (uint32_t o = 0; o < stashLen; o += sizeof(buf)) {
      size_t n = min((size_t)(stashLen - o), sizeof(buf));
      esp_partition_read(p, STASH_DATA + o, buf, n);
      crc = pnCrc32(buf, n, crc);
      esp_task_wdt_reset();
    }
    if (crc != stashCrc || stashRunCrc != stashCrc) { stashErase(); usbStashReply(false, "crc_mismatch"); return; }
    StashHdr h = {}; h.magic = STASH_MAGIC; h.len = stashLen; h.crc = stashCrc;
    strncpy(h.name, stashName, sizeof(h.name) - 1);
    if (esp_partition_write(p, 0, &h, sizeof(h)) != ESP_OK) { usbStashReply(false, "write_failed"); return; }
    lcdNote("Show for phone: ", "ready");
    usbStashReply(true, nullptr, stashLen);
    char b[160]; stashInfoJson(b, sizeof(b), true);
    if (bleConnected && txChar) { txChar->setValue((uint8_t*)b, strlen(b)); txChar->notify(); }
    return;
  }
  usbStashReply(false, "unknown");
}

// USB serial: ONLY the show mailbox is accepted here. Nothing on this port can arm or fire.
static char     usbLine[400];
static uint16_t usbLen = 0;
static void pollUsb() {
  while (Serial.available()) {
    char c = Serial.read();
    if (c == '\r') continue;
    if (c == '\n') {
      usbLine[usbLen] = 0;
      if (strncmp(usbLine, "STASH ", 6) == 0) handleUsbStash(usbLine + 6);
      usbLen = 0;
    } else if (usbLen < sizeof(usbLine) - 1) usbLine[usbLen++] = c;
    else usbLen = 0;                              // overlong line: drop it
  }
}

// ---- Bluetooth side (phone). STASH INFO / STASH GET <offset> / STASH CLEAR, SAFE only.
static void bleSend(const char* json) {
  if (bleConnected && txChar) { txChar->setValue((uint8_t*)json, strlen(json)); txChar->notify(); }
}

static void handleBleStash(const char* a) {
  if (state != State::SAFE) { reject("not_safe_state"); return; }
  if (strcmp(a, "INFO") == 0) { char b[160]; stashInfoJson(b, sizeof(b), true); bleSend(b); return; }
  if (strcmp(a, "CLEAR") == 0) { stashErase(); lcdNote("Show for phone: ", "taken"); bleSend("{\"t\":\"evt\",\"evt\":\"stash\",\"has\":0,\"ok\":1}"); return; }
  if (strncmp(a, "GET ", 4) == 0) {
    StashHdr h;
    unsigned long off = strtoul(a + 4, nullptr, 10);
    if (!stashHeader(h) || off >= h.len) { bleSend("{\"t\":\"evt\",\"evt\":\"stash_data\",\"err\":1}"); return; }
    uint8_t raw[96]; size_t n = min((size_t)(h.len - off), sizeof(raw));
    esp_partition_read(stashPartition(), STASH_DATA + off, raw, n);
    char b64[132]; size_t bl = 0;
    mbedtls_base64_encode((uint8_t*)b64, sizeof(b64), &bl, raw, n); b64[bl] = 0;
    char b[230];
    snprintf(b, sizeof(b), "{\"t\":\"evt\",\"evt\":\"stash_data\",\"off\":%lu,\"d\":\"%s\"}", off, b64);
    bleSend(b);
    return;
  }
  reject("unknown_command");
}

static void handleCommand(char* cmd, Src src) {
  size_t n = strlen(cmd);
  while (n && (cmd[n - 1] == '\r' || cmd[n - 1] == '\n' || cmd[n - 1] == ' ')) cmd[--n] = 0;

  // Making the box safe is always allowed, from either link.
  if (strcmp(cmd, "STATUS") == 0) { sendStatus(); return; }
  if (strcmp(cmd, "DISARM") == 0) { if (state != State::SAFE) disarm(src == owner ? "user" : "other_controller"); else sendStatus(); return; }
  if (strcmp(cmd, "SHOW ABORT") == 0) { if (state == State::COUNTDOWN || state == State::SHOW) disarm("user_abort"); return; }
  // The desktop's post-fire rule failed on this box (a fired channel kept continuity).
  if (strcmp(cmd, "SHOW ABORT FIRECHK") == 0) { if (state != State::SAFE) disarm("fire_check"); return; }
  if (strcmp(cmd, "TESTMODE 0") == 0) { setTestMode(false, "user"); sendStatus(); return; }
  // LOST: the PyroLink lost the desktop app. Only matters if the desktop owns us.
  if (strcmp(cmd, "LOST") == 0)   { if (state != State::SAFE && owner == src) disarm("disconnected"); return; }

  // SEL <mask>: which channels the app has picked. Screen only, never affects firing (v4.6).
  if (strncmp(cmd, "SEL ", 4) == 0) {
    selMask = strtoul(cmd + 4, nullptr, 10) & ((NUM_CHANNELS >= 32) ? 0xFFFFFFFFUL : ((1UL << NUM_CHANNELS) - 1));
    selAt = millis(); selSrc = src;
    return;
  }

  // While live, only the controller that armed us is listened to.
  if (state != State::SAFE && src != owner) {
    if (strcmp(cmd, "PING") != 0) reject("other_controller");
    return;
  }
  lastHeartbeat = millis();
  if (strcmp(cmd, "PING") == 0)   return;
  if (strncmp(cmd, "STASH ", 6) == 0) { if (src == SRC_BLE) handleBleStash(cmd + 6); return; }
  // Phone advanced mode (v4.5): Bluetooth clock sync. PROBE <n> answers with this box's show
  // clock at the moment the command arrived, so the phone can measure the offset from the
  // round trip; NUDGE <ms> then corrects the clock like a PyroLink beacon.
  if (strncmp(cmd, "PROBE ", 6) == 0) {
    if (src != SRC_BLE) return;
    const bool running = state == State::COUNTDOWN || state == State::SHOW;
    const int64_t c = running ? cmdAtUs - (int64_t)showT0 * 1000 : 0;
    if (running && owner == SRC_BLE) { lastBeaconAt = millis(); masterRunning = true; }   // OLED: "sync" not "OWN CLOCK"
    char b[120];
    snprintf(b, sizeof(b), "{\"t\":\"pk\",\"n\":%lu,\"c\":%lld,\"r\":%d,\"p\":%lld}",
             strtoul(cmd + 6, nullptr, 10), (long long)c, running ? 1 : 0, (long long)(esp_timer_get_time() - cmdAtUs));
    bleSend(b);
    return;
  }
  if (strncmp(cmd, "NUDGE ", 6) == 0) {
    if (src != SRC_BLE || owner != SRC_BLE || !(state == State::COUNTDOWN || state == State::SHOW)) return;
    const long e = strtol(cmd + 6, nullptr, 10);
    if (e > 10000 || e < -10000) return;          // a correction that big is a bad measurement
    lastBeaconAt = millis(); masterRunning = true;
    applySyncErr((int32_t)e);
    return;
  }
  // Nothing gets loaded, armed or tested while new firmware is coming in, or before a new
  // firmware has proven itself (the box would go back to the old one by itself).
  if (otaActive)        { reject("updating");              return; }
  if (otaPendingVerify && (strcmp(cmd, "ARM") == 0 || strcmp(cmd, "TESTMODE 1") == 0)) { reject("firmware_unconfirmed"); return; }
  if (strncmp(cmd, "SHOW ", 5) == 0) { handleShowCommand(cmd + 5); return; }

#if FB16
  if (strcmp(cmd, "ARM") == 0 || strcmp(cmd, "TESTMODE 1") == 0) {
    if (!fbOk)      { reject("wrong_board"); return; }   // FB-16 build on a board without the panel bus
    if (fbCharging) { reject("charging");    return; }   // never armed while the charger is running
  }
#endif
  if (strcmp(cmd, "ARM") == 0) {
    if (millis() < BOOT_HOLDOFF_MS) { reject("boot_holdoff");   return; }
    if (state != State::SAFE)       { reject("not_safe_state"); return; }
    if (src == SRC_BLE ? !bleConnected : !desktopLinked()) { reject("not_connected"); return; }
    if (chkActive)                  { reject("checking");       return; }
    readKey(); scanContinuity();
    if (!keyOn)                     { reject("key_off");        return; }
    if (testMode) {
      if (src != SRC_NET)           { reject("test_mode");      return; }   // desktop only
      if (contMask)                 { rejectMatch(contMask);    return; }   // something is connected
      testModeAt = millis();
    } else if (!contMask)           { reject("no_continuity");  return; }
    snprintf(armToken, sizeof(armToken), "%06lu", (unsigned long)(esp_random() % 1000000UL));
    setState(State::ARMED);
    owner = src;
    firedMask = 0; pfWatch = pfOpen = pfStuck = 0;
    lastActivity = lastHeartbeat = millis();
    sendEvent("armed", "token", armToken);
    lcdNote("Armed by ", srcName(src));
    return;
  }

  if (strcmp(cmd, "TESTMODE 1") == 0) {
    if (src != SRC_NET)             { reject("test_mode");      return; }
    if (state != State::SAFE)       { reject("not_safe_state"); return; }
    if (chkActive)                  { reject("checking");       return; }
    readKey();
    if (!keyOn)                     { reject("key_off");        return; }   // can't prove "open" without sense voltage
    scanContinuity();
    if (contMask)                   { rejectMatch(contMask);    return; }
    setTestMode(true, "user");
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
    showLoaded = true;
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
    if (testMode) {
      if (contMask)                               { matchDetected(contMask); return; }
      testModeAt = millis();
    } else if (!(contMask & (1UL << (ch - 1))))   { reject("no_continuity"); return; }
    if ((outMask | pendingMask) & (1UL << (ch - 1))) { reject("already_firing"); return; }
    requestFire(ch, -1);
    lastActivity = millis();
    return;
  }

  reject("unknown_command");
}

// ============================== OVER-THE-AIR UPDATE =========================
// The desktop app builds this box's firmware, the PyroLink sends it over ESP-NOW (PN_OTA).
// Rules: only while SAFE with the arm key OUT and nothing running; nothing can be armed
// while bytes are coming in; the whole image is checked (SHA-256 from the desktop, our own
// identity marker, Espressif's image check) before the box switches to it. The new firmware
// must then link back to the PyroLink (or a phone) within 2 minutes, or the box goes back
// to the old firmware on its own (see otaServiceVerify). USB flashing always still works.
static bool     otaEndOk = false;
static const esp_partition_t* otaPart = nullptr;
static esp_ota_handle_t otaH = 0;
static uint32_t otaSize = 0, otaNext = 0, otaLastRx = 0, otaRebootAt = 0;
static uint8_t  otaSha[32];
static mbedtls_sha256_context otaShaCtx;
static size_t   otaIdPos = 0;          // how much of PYRO_ID the stream has matched so far
static bool     otaIdOk = false;
static int      otaPctShown = -1;
constexpr uint32_t OTA_IDLE_MS = 20000;
constexpr uint32_t OTA_VERIFY_MS = 120000;

// Our own check (the core would otherwise accept a new firmware as soon as it boots).
extern "C" bool verifyRollbackLater() { return true; }

static void otaAck(uint8_t op, uint8_t st) {
  if (!linked) return;
  PnOtaAck a = { op, st, otaNext };
  pnSend(condMac, PN_OTA_ACK, BOX_NUMBER, ++txCtr, 0, &a, sizeof(a), condNonce);
}

static void otaStop(const char* why) {
  if (!otaActive) return;
  esp_ota_abort(otaH);
  mbedtls_sha256_free(&otaShaCtx);
  otaActive = false; otaH = 0;
  lcdNote("Update stopped: ", why);
  sendEvent("ota_stopped", "why", why);
}

static void otaScanId(const uint8_t* d, size_t n) {
  const size_t L = sizeof(PYRO_ID) - 1;          // PYRO_ID[0] occurs once in it, so this simple match is exact
  for (size_t i = 0; i < n && !otaIdOk; i++) {
    if (d[i] == (uint8_t)PYRO_ID[otaIdPos]) { if (++otaIdPos == L) otaIdOk = true; }
    else otaIdPos = d[i] == (uint8_t)PYRO_ID[0] ? 1 : 0;
  }
}

static void otaBegin(const PnOtaBegin& b) {
  if (otaActive && b.size == otaSize && memcmp(b.sha, otaSha, 32) == 0 && otaNext == 0) { otaAck(PN_OTA_BEGIN, PN_OTA_OK); return; }   // a retry
  if (otaActive) otaStop("restarted");
  otaEndOk = false;
  if (state != State::SAFE || chkActive || testMode) { otaAck(PN_OTA_BEGIN, PN_OTA_NOT_SAFE); return; }
  readKey();
  if (keyOn) { otaAck(PN_OTA_BEGIN, PN_OTA_KEY_IN); return; }
  otaPart = esp_ota_get_next_update_partition(nullptr);
  if (!otaPart || b.size == 0 || b.size > otaPart->size) { otaAck(PN_OTA_BEGIN, PN_OTA_NO_ROOM); return; }
  if (esp_ota_begin(otaPart, OTA_WITH_SEQUENTIAL_WRITES, &otaH) != ESP_OK) { otaAck(PN_OTA_BEGIN, PN_OTA_FLASH); return; }
  otaActive = true; otaSize = b.size; otaNext = 0; otaLastRx = millis();
  memcpy(otaSha, b.sha, 32);
  mbedtls_sha256_init(&otaShaCtx); mbedtls_sha256_starts(&otaShaCtx, 0);
  otaIdPos = 0; otaIdOk = false; otaPctShown = -1;
  selMask = 0;
  lcdNote("Updating: ", "0%");
  sendEvent("ota_begin");
  otaAck(PN_OTA_BEGIN, PN_OTA_OK);
}

static void otaData(const uint8_t* p, uint8_t len) {
  if (len < sizeof(PnOtaData)) return;
  PnOtaData d; memcpy(&d, p, sizeof(d));
  const uint8_t* bytes = p + sizeof(d);
  const uint32_t n = len - sizeof(d);
  if (!otaActive) { otaAck(PN_OTA_DATA, PN_OTA_NO_SESSION); return; }
  otaLastRx = millis();
  if (d.off != otaNext || n == 0 || otaNext + n > otaSize) {
    if (d.off > otaNext || d.ackNow) otaAck(PN_OTA_DATA, PN_OTA_OK);   // gap: tell the link where we are
    return;                                                           // (behind = a resend we already have)
  }
  if (esp_ota_write(otaH, bytes, n) != ESP_OK) { otaAck(PN_OTA_DATA, PN_OTA_FLASH); otaStop("flash error"); return; }
  mbedtls_sha256_update(&otaShaCtx, bytes, n);
  otaScanId(bytes, n);
  otaNext += n;
  if (d.ackNow || otaNext == otaSize) otaAck(PN_OTA_DATA, PN_OTA_OK);
  const int pct = (int)((uint64_t)otaNext * 100 / otaSize);
  if (pct / 5 != otaPctShown / 5) { otaPctShown = pct; char t[8]; snprintf(t, sizeof(t), "%d%%", pct); lcdNote("Updating: ", t); }
}

static void otaEnd() {
  if (otaEndOk) { otaAck(PN_OTA_END, PN_OTA_OK); return; }        // a retry: already done, restarting
  if (!otaActive) { otaAck(PN_OTA_END, PN_OTA_NO_SESSION); return; }
  if (otaNext != otaSize) { otaAck(PN_OTA_END, PN_OTA_SHORT); return; }
  uint8_t got[32];
  mbedtls_sha256_finish(&otaShaCtx, got);
  uint8_t diff = 0; for (int i = 0; i < 32; i++) diff |= got[i] ^ otaSha[i];
  if (diff)     { otaAck(PN_OTA_END, PN_OTA_BAD_HASH);  otaStop("bad data"); return; }
  if (!otaIdOk) { otaAck(PN_OTA_END, PN_OTA_WRONG_BOX); otaStop("not this box"); return; }
  esp_task_wdt_reset();
  if (esp_ota_end(otaH) != ESP_OK) {                   // Espressif's own image check (chip, layout, checksum)
    otaActive = false; otaH = 0; mbedtls_sha256_free(&otaShaCtx);
    otaAck(PN_OTA_END, PN_OTA_BAD_IMAGE); lcdNote("Update stopped: ", "bad image"); sendEvent("ota_stopped", "why", "bad image"); return;
  }
  otaActive = false; otaH = 0; mbedtls_sha256_free(&otaShaCtx);
  if (esp_ota_set_boot_partition(otaPart) != ESP_OK) { otaAck(PN_OTA_END, PN_OTA_FLASH); lcdNote("Update stopped: ", "flash error"); return; }
  otaEndOk = true;
  otaAck(PN_OTA_END, PN_OTA_OK);
  sendEvent("ota_done");
  lcdNote("Updated: ", "restarting");
  otaRebootAt = millis() + 800;                         // let the acknowledgement go out first
}

static void otaFrame(const uint8_t* p, uint8_t len) {
  if (!len) return;
  switch (p[0]) {
    case PN_OTA_BEGIN: if (len == sizeof(PnOtaBegin)) { PnOtaBegin b; memcpy(&b, p, sizeof(b)); otaBegin(b); } break;
    case PN_OTA_DATA:  otaData(p, len); break;
    case PN_OTA_END:   otaEnd(); break;
    case PN_OTA_ABORT: otaStop("cancelled"); otaAck(PN_OTA_ABORT, PN_OTA_OK); break;
    default: break;
  }
}

static void otaService(uint32_t now) {
  if (otaRebootAt && (int32_t)(now - otaRebootAt) >= 0) { allOutputsOff(); delay(50); esp_restart(); }
  if (!otaActive) return;
  if (state != State::SAFE) { otaStop("not safe"); return; }
  if (keyOn) { otaStop("key in"); return; }
  // Fresh millis(): processRadio() may have set otaLastRx after `now` was read.
  if (millis() - otaLastRx > OTA_IDLE_MS) otaStop("no data");
}

// A firmware that came over the air keeps its place once it has proven it can talk to a
// controller again; if it can't within OTA_VERIFY_MS (or it crashes first), the box
// returns to the firmware it had before.
static void otaServiceVerify(uint32_t now) {
  if (!otaPendingVerify) return;
  if (now > 8000 && (desktopLinked() || (bleConnected && blePaired))) {
    esp_ota_mark_app_valid_cancel_rollback();
    otaPendingVerify = false;
    lcdNote("New firmware ", "OK");
    sendEvent("ota_confirmed", "ver", FW_RELEASE);
    return;
  }
  if (now > OTA_VERIFY_MS) {
    lcdNote("No link: ", "old firmware back");
    delay(500);
    esp_ota_mark_app_invalid_rollback_and_reboot();
  }
}

// ============================== RADIO =======================================
// Runs in the Wi-Fi task: copy the frame and get out. Everything else is in loop().
static void onRecv(const esp_now_recv_info_t* info, const uint8_t* data, int len) {
  if (len <= 0 || len > 250) return;
  RxItem it;
  memcpy(it.mac, info->src_addr, 6);
  it.rssi = info->rx_ctrl ? info->rx_ctrl->rssi : 0;
  it.len = (uint8_t)len;
  it.atMs = millis();
  memcpy(it.data, data, len);
  xQueueSend(rxQueue, &it, 0);
}

static void linkDown() {
  if (linked) {
    linked = false;
    lcdNote("2.4GHz: ", loraAlive() ? "lost, LoRa on" : "lost");
  }
  linked = false;
  obCount = 0; obHead = 0;
  myNonce = pnNewNonce();          // old frames can never be accepted again
  masterRunning = false;
}

static void applyBeacon(const PnBeacon& b, uint32_t atMs) {
  lastBeaconAt = atMs;
  masterRunning = b.running;
  if (!b.running || owner != SRC_NET || !(state == State::COUNTDOWN || state == State::SHOW)) return;
  const int32_t local = (int32_t)(atMs - showT0);
  const int32_t err = (b.masterMs + SYNC_LATENCY_MS) - local;    // + = master is ahead of us
  applySyncErr(err);
}

// Moves this box's show clock toward the controller's: snap during the countdown, then
// slew (a quarter of the error, at most 20 ms per correction) once cues are firing.
static void applySyncErr(int32_t err) {
  lastSyncErr = err;
  if (state == State::COUNTDOWN) {
    showT0 -= err;                 // countdown: take the master clock exactly
    synced = true;
    return;
  }
  if (err > SYNC_JUMP_MS || err < -SYNC_JUMP_MS) return;           // nonsense: keep own clock
  int32_t c = (err >= 0 ? err + 2 : err - 2) / 4;        // a quarter, rounded, and never less than 1 ms
  if (c == 0) c = (err > 0) - (err < 0);
  if (c >  SYNC_SLEW_MAX_MS) c =  SYNC_SLEW_MAX_MS;
  if (c < -SYNC_SLEW_MAX_MS) c = -SYNC_SLEW_MAX_MS;
  showT0 -= c;
  synced = true;
}

static void processRadio() {
  RxItem it;
  while (xQueueReceive(rxQueue, &it, 0) == pdTRUE) {
    PnHdr h; const uint8_t* p;
    if (!linked) {
      // Only a JOIN for us, MAC'd with our current nonce, gets us linked.
      if (!pnVerify(it.data, it.len, myNonce, h, p)) continue;
      if (h.type != PN_JOIN || h.box != BOX_NUMBER || h.len != sizeof(PnJoin)) continue;
      PnJoin j; memcpy(&j, p, sizeof(j));
      memcpy(condMac, it.mac, 6);
      pnAddPeer(condMac);
      condNonce = j.nonce;
      rxCtr = h.ctr; txCtr = 0; lastExecSeq = 0;
      linked = true; lastLinkRx = it.atMs; linkRssi = it.rssi;
      lcdNote("2.4GHz: ", "PC linked");
      sendStatus();
      continue;
    }
    if (memcmp(it.mac, condMac, 6) != 0) continue;
    if (!pnVerify(it.data, it.len, myNonce, h, p)) continue;
    if (h.box != BOX_NUMBER || h.ctr <= rxCtr) continue;   // not ours, or a replay
    rxCtr = h.ctr;
    lastLinkRx = it.atMs;
    linkRssi = it.rssi;
    switch (h.type) {
      case PN_TEXT: {
        if (h.seq) pnSend(condMac, PN_ACK, BOX_NUMBER, ++txCtr, h.seq, nullptr, 0, condNonce);
        if (h.seq && h.seq == lastExecSeq) break;            // a retry we already ran
        if (h.seq) { lastExecSeq = h.seq; lastRejectCode = 0; lastMissing = 0; }
        Cmd c = {};
        c.src = SRC_NET;
        memcpy(c.text, p, h.len < sizeof(c.text) - 1 ? h.len : sizeof(c.text) - 1);
        xQueueSend(cmdQueue, &c, 0);
        break;
      }
      case PN_BEACON:
        if (h.len == sizeof(PnBeacon)) { PnBeacon b; memcpy(&b, p, sizeof(b)); applyBeacon(b, it.atMs); }
        break;
      case PN_ACK:
        onAck(h.seq);
        break;
      case PN_OTA:
        otaFrame(p, h.len);
        break;
      default: break;
    }
  }
  const uint32_t now = millis();
  if (linked && now - lastLinkRx > LINK_TIMEOUT_MS) linkDown();
  if (!linked && now - lastHello > HELLO_INTERVAL_MS) {
    lastHello = now;
    PnHello hello = { myNonce, (uint8_t)FW_VERSION, (uint8_t)NUM_CHANNELS };
    pnSend(PN_BROADCAST, PN_HELLO, BOX_NUMBER, 0, 0, &hello, sizeof(hello), 0);
  }
  serviceOutbox();
}

static bool desktopLinked() { return linked || loraAlive(); }

// ============================== LoRa BACKUP ==================================
#if PN_HAS_LORA
static void loraReply(uint32_t chal, uint16_t seq) {
  PnLReply r = {};
  loraNonce = pnNewNonce();
  r.nextNonce = loraNonce;
  r.seqDone = lastExecSeq;
  r.result = lastRejectCode;
  r.state = (uint8_t)state;
  r.flags = (keyOn ? 1 : 0) | (showLoaded ? 2 : 0) | (bleConnected ? 4 : 0) | (testMode ? 8 : 0) | (chkActive ? 16 : 0);
  r.ch = NUM_CHANNELS;
  r.vbat_cV = (uint16_t)(vKey * 100.0f + 0.5f);
  r.cont = (uint16_t)contMask; r.fired = (uint16_t)firedMask; r.missing = (uint16_t)lastMissing;
  if (state == State::ARMED) {
    uint32_t idle = millis() - lastActivity;
    r.armLeftS = idle < ARM_IDLE_TIMEOUT_MS ? (ARM_IDLE_TIMEOUT_MS - idle) / 1000 : 0;
  }
  r.own = (uint8_t)owner; r.fw = FW_VERSION;
  r.token = (state != State::SAFE && owner == SRC_NET) ? (uint32_t)atol(armToken) : 0;
  r.disarmCode = lastDisarmCode;
  r.showN = showCount; r.next = showNext; r.q = __builtin_popcount(pendingMask);
  r.showDur = showDurationMs(); r.crc = showLoaded ? showCrc() : 0;
  r.showMs = (state == State::COUNTDOWN || state == State::SHOW) ? (int32_t)(millis() - showT0) : 0;
  r.sy = (int16_t)(synced ? lastSyncErr : 0);
  r.pfOpen = (uint16_t)pfOpen; r.pfStuck = (uint16_t)pfStuck;
  r.bat_cV = vBat < 0 ? -1 : (int16_t)(vBat * 100.0f + 0.5f); r.batPct = (int8_t)batPct;
  uint8_t buf[250];
  const int n = pnBuild(buf, PN_LREPLY, BOX_NUMBER, 0, seq, &r, sizeof(r), chal);
  pnLoraSend(buf, n);
}

static void processLora() {
  uint8_t buf[250]; int len = 0; uint32_t atMs = 0; int8_t rssi = 0, snr = 0;
  if (pnLoraPoll(buf, len, atMs, rssi, snr) != 2) return;
  PnHdr h; const uint8_t* p;
  if (len < (int)sizeof(PnHdr) || buf[3] != BOX_NUMBER) return;          // not for us
  if (buf[2] == PN_LHELLO) {
    if (!pnVerify(buf, len, 0, h, p) || h.len != 4) return;
    uint32_t chal; memcpy(&chal, p, 4);
    loraReply(chal, 0);                                                    // hands out a fresh nonce
    return;
  }
  if (buf[2] != PN_LREQ || loraNonce == 0) return;
  if (!pnVerify(buf, len, loraNonce, h, p) || h.len < sizeof(PnLReq)) return;   // stale or forged
  PnLReq q; memcpy(&q, p, sizeof(q));
  const bool first = !loraAlive();
  loraSeen = true; lastLoraRx = atMs; loraRssi = rssi;
  if (first) lcdNote("LoRa: ", "PC linked");
  // The request doubles as a clock beacon: it left the PyroLink at masterMs and
  // finished arriving one time-on-air later.
  PnBeacon b = { q.running, (int32_t)(q.masterMs + (int32_t)pnLoraToaMs(len)), q.hostAlive };
  applyBeacon(b, atMs);
  // ...and as the desktop's heartbeat while the PyroLink still hears the PC.
  if (q.hostAlive && owner == SRC_NET) lastHeartbeat = millis();
  const int textLen = h.len - (int)sizeof(PnLReq);
  if (h.seq && h.seq != lastExecSeq && textLen > 0) {
    char text[64] = {0};
    memcpy(text, p + sizeof(PnLReq), textLen < 63 ? textLen : 63);
    lastExecSeq = h.seq;                          // shared with ESP-NOW: never runs twice
    lastRejectCode = 0; lastMissing = 0;
    handleCommand(text, SRC_NET);                 // LoRa and ESP-NOW are both "the desktop"
  }
  loraReply(q.chal, h.seq);
}
#else
static void processLora() {}
#endif

static void setupRadio() {
  myNonce = pnNewNonce();
  if (!pnBegin(true)) { Serial.println("{\"t\":\"evt\",\"evt\":\"radio_failed\"}"); return; }
  esp_now_register_recv_cb(onRecv);
#if PN_HAS_LORA
  // Always listening on LoRa; it only ever transmits to answer the PyroLink.
  if (!pnLoraBegin()) Serial.println("{\"t\":\"evt\",\"evt\":\"lora_failed\"}");
#endif
}

// ============================== BLE (phone) =================================
class ServerCB : public BLEServerCallbacks {
  void onConnect(BLEServer*) override { bleConnected = true; blePaired = false; }
  void onDisconnect(BLEServer*) override { bleConnected = false; blePaired = false; bleJustDisconnect = true; }
};

class RxCB : public BLECharacteristicCallbacks {
  void onWrite(BLECharacteristic* c) override {
    Cmd cmd = {};
    cmd.src = SRC_BLE;
    cmd.atUs = esp_timer_get_time();
    strncpy(cmd.text, c->getValue().c_str(), sizeof(cmd.text) - 1);
    xQueueSend(cmdQueue, &cmd, 0);
  }
};

// Pairing results come in on the Bluetooth task; the loop shows them (screen / log).
static volatile uint8_t pairEvent = 0;            // 1 = paired, 2 = failed
class SecCB : public BLESecurityCallbacks {
  uint32_t onPassKeyRequest() override { return BLE_PASSKEY; }
  void onPassKeyNotify(uint32_t) override {}
  bool onSecurityRequest() override { return true; }
  bool onConfirmPIN(uint32_t) override { return false; }   // no numeric comparison: passkey entry only (as before)
  // A failed pairing is shown on the screen. We don't delete the bond here: a radio
  // timeout is not a key mismatch, and dropping a good bond makes the phone re-pair.
  // Stale pairings are cleared by holding PRG / BOOT 5 s (forgetAllPhones).
#if defined(CONFIG_BLUEDROID_ENABLED)
  void onAuthenticationComplete(esp_ble_auth_cmpl_t d) override {
    if (d.success) { blePaired = true; pairEvent = 1; return; }
    pairEvent = 2;
  }
#elif defined(CONFIG_NIMBLE_ENABLED)
  void onAuthenticationComplete(ble_gap_conn_desc*, int status) override {
    if (status == 0) { blePaired = true; pairEvent = 1; return; }
    pairEvent = 2;
  }
#endif
};

/** Forget every paired phone (hold the PRG / BOOT button 5 s while SAFE). */
static void forgetAllPhones() {
  int n = 0;
#if defined(CONFIG_BLUEDROID_ENABLED)
  n = esp_ble_get_bond_device_num();
  if (n > 0) {
    esp_ble_bond_dev_t* list = (esp_ble_bond_dev_t*)malloc(sizeof(esp_ble_bond_dev_t) * n);
    if (list && esp_ble_get_bond_device_list(&n, list) == ESP_OK)
      for (int i = 0; i < n; i++) esp_ble_remove_bond_device(list[i].bd_addr);
    free(list);
  }
#elif defined(CONFIG_NIMBLE_ENABLED)
  ble_addr_t peers[16]; int cnt = 0;
  if (ble_store_util_bonded_peers(peers, &cnt, 16) == 0) n = cnt;
  ble_store_clear();
#endif
  if (bleConnected && server) server->disconnect(server->getConnId());
  char b[80]; snprintf(b, sizeof(b), "{\"t\":\"evt\",\"evt\":\"pairings_cleared\",\"n\":%d}", n < 0 ? 0 : n);
  Serial.println(b);
}

static void setupBLE() {
  BLEDevice::init(DEVICE_NAME);
  BLEDevice::setMTU(247);

  BLESecurity* sec = new BLESecurity();
  sec->setPassKey(true, BLE_PASSKEY);
  sec->setCapability(ESP_IO_CAP_OUT);
  sec->setAuthenticationMode(true, true, true);
  sec->setForceAuthentication(true);
  BLEDevice::setSecurityCallbacks(new SecCB());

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

static U8G2_SSD1306_128X64_NONAME_F_HW_I2C oled(U8G2_R0, RST_OLED, SCL_OLED, SDA_OLED);
static uint8_t  page = 0;
static uint32_t lastDraw = 0;
static bool     btnWasDown = false;
static uint32_t btnChangedAt = 0;
static uint32_t bootAnimAt = 0;
constexpr uint32_t DRAW_INTERVAL_MS = 150;
constexpr uint32_t BOOT_ANIM_MS     = 2400;
constexpr uint32_t SEL_SHOW_MS      = 120000;

// ---- 8x8 status icons ('#' = lit). Drawn only while the thing they stand for is true.
static const char* const ICON_PHONE[8] = { "..####..", "..#..#..", "..#..#..", "..#..#..", "..#..#..", "..#..#..", "..####..", "........" };
static const char* const ICON_KEY[8]   = { "........", ".##.....", "#..#####", "#..#.#.#", ".##.....", "........", "........", "........" };
static const char* const ICON_SHOW[8]  = { "########", "#......#", "#.####.#", "#......#", "#.###..#", "#......#", "########", "........" };
static const char* const ICON_SYNC[8]  = { "..####..", ".#....#.", "#...#..#", "#...#..#", "#..##..#", "#......#", ".#....#.", "..####.." };
static const char* const ICON_TEST[8]  = { "..###...", "...#....", "...#....", "..#.#...", ".#...#..", "#.###.#.", "#######.", "........" };
static const char* const ICON_WARN[8]  = { "...##...", "..#..#..", "..#..#..", ".#.##.#.", ".#.##.#.", "#......#", "#..##..#", "########" };
static const char* const ICON_LORA[8]  = { ".#...#..", "#..#..#.", "#.###.#.", ".#.#.#..", "...#....", "...#....", "...#....", "..###..." };

static void drawIcon(int x, int y, const char* const* rows) {
  for (int r = 0; r < 8; r++) for (int c = 0; c < 8 && rows[r][c]; c++) if (rows[r][c] == '#') oled.drawPixel(x + c, y + r);
}

/** Signal bars (1..4) for the 2.4 GHz link to the PyroLink. */
static void drawBars(int x, int y, int rssi) {
  const int n = rssi > -60 ? 4 : rssi > -70 ? 3 : rssi > -80 ? 2 : 1;
  for (int i = 0; i < 4; i++) {
    const int h = 2 + i * 2;
    if (i < n) oled.drawBox(x + i * 2, y + 8 - h, 1, h); else oled.drawPixel(x + i * 2, y + 7);
  }
}

// ---- boot animation: a shell climbs, bursts, then the name (non-blocking, first ~2.4 s)
static void drawBootAnim(uint32_t t) {
  const int cx = 64, cy = 22;
  if (t < 650) {                                   // rocket climbing with a sparkly trail
    const int y = 63 - (int)(t * (63 - cy) / 650);
    oled.drawBox(cx - 1, y - 1, 2, 3);
    for (int k = 1; k < 6; k++) if ((t / 40 + k) % 2) oled.drawPixel(cx + ((k * 7) % 3) - 1, y + 3 + k * 3);
    return;
  }
  const uint32_t b = t - 650;
  if (b < 1100) {                                  // the burst: 16 trails flying out, then sagging
    const float r = 4 + b * 0.034f;
    const float sag = b * b * 0.000006f;
    for (int i = 0; i < 16; i++) {
      const float a = i * 0.3927f;
      const float x1 = cx + cosf(a) * r, y1 = cy + sinf(a) * r + sag;
      const float x0 = cx + cosf(a) * r * 0.55f, y0 = cy + sinf(a) * r * 0.55f + sag * 0.5f;
      if (b < 700) oled.drawLine((int)x0, (int)y0, (int)x1, (int)y1);
      else if ((i + b / 60) % 3) oled.drawPixel((int)x1, (int)y1);   // twinkling out
    }
    if (b < 120) oled.drawDisc(cx, cy, 5 - b / 30);
  }
  if (t > 1450) {                                  // name slides up as the burst fades, then details
    oled.setFont(u8g2_font_helvB14_tr);
    const char* n = "PyroIgniter";
    oled.drawStr((128 - oled.getStrWidth(n)) / 2, t > 1750 ? 30 : 30 + (int)(1750 - t) / 10, n);
    if (t > 1700) {
      oled.setFont(u8g2_font_6x10_tr);
      char l[32]; snprintf(l, sizeof(l), "Box %u  fw %s", BOX_NUMBER, FW_RELEASE);
      oled.drawStr((128 - oled.getStrWidth(l)) / 2, 46, l);
      snprintf(l, sizeof(l), "BLE + 2.4G ch%d%s", PN_WIFI_CHANNEL, (PN_HAS_LORA && pnLoraOk) ? " + LoRa" : "");
      oled.drawStr((128 - oled.getStrWidth(l)) / 2, 58, l);
    }
  }
}

static void displayBegin() {
  pinMode(Vext, OUTPUT);
  digitalWrite(Vext, LOW);
  delay(50);
  oled.begin();
  oled.setBusClock(400000);
  bootAnimAt = millis();
  oled.clearBuffer(); drawBootAnim(0); oled.sendBuffer();
}

static const char* channelWord(int i) {
  if (pfStuck & (1UL << i))   return "FIRED?";
  if (firedMask & (1UL << i)) return "FIRED";
  if (outMask & (1UL << i))   return "PULSE";
  return (contMask & (1UL << i)) ? "OK" : "open";
}

static uint32_t showChMask() { uint32_t m = 0; for (int i = 0; i < showCount; i++) m |= 1UL << (show[i].ch - 1); return m; }
static uint32_t selNow() { return (selMask && millis() - selAt < SEL_SHOW_MS) ? selMask : 0; }

/** Top line: live status icons on the left, battery (icon, volts, %) always at the top right. */
static void drawStatusBar() {
  int x = 0;
  if (bleConnected) { drawIcon(x, 1, ICON_PHONE); x += 9; }
  if (linked) { drawBars(x, 1, linkRssi); x += 9; }
  else if (loraAlive()) { drawIcon(x, 1, ICON_LORA); x += 9; }
  if (keyOn) { drawIcon(x, 1, ICON_KEY); x += 9; }
  if (showLoaded) { drawIcon(x, 1, ICON_SHOW); x += 9; }
  if ((state == State::COUNTDOWN || state == State::SHOW) && synced && millis() - lastBeaconAt < 1500) { drawIcon(x, 1, ICON_SYNC); x += 9; }
  if (testMode) { drawIcon(x, 1, ICON_TEST); x += 9; }
  if (pfStuck || (batteryLow() && (millis() / 500) % 2)) { drawIcon(x, 1, ICON_WARN); x += 9; }

  oled.setFont(u8g2_font_5x7_tr);
  char t[16];
  if (vBat < 0) snprintf(t, sizeof(t), "--.-V");
  else if (batPct >= 0) snprintf(t, sizeof(t), "%.1fV %d%%", vBat, batPct);
  else snprintf(t, sizeof(t), "%.1fV", vBat);
  const int tw = oled.getStrWidth(t);
  const int bx = 128 - tw - 16;
  const bool blinkOff = batteryLow() && (millis() / 400) % 2;
  oled.drawFrame(bx, 1, 12, 7); oled.drawBox(bx + 12, 3, 1, 3);
  if (batPct >= 0 && !blinkOff) { const int w = (batPct * 10 + 50) / 100; if (w > 0) oled.drawBox(bx + 1, 2, w, 5); }
  oled.drawStr(128 - tw, 8, t);
  oled.drawHLine(0, 10, 128);
}

/** One row of channel boxes. Only the channels in [show] are drawn; [ring] gets a bracket (picked in an app). */
static void drawChannels(uint32_t showMaskCh, uint32_t ring, int y) {
  const int cols = NUM_CHANNELS < 8 ? NUM_CHANNELS : 8;
  const int rows = (NUM_CHANNELS + 7) / 8;
  const int w = 15, h = rows == 1 ? 11 : 5;
  oled.setFont(u8g2_font_6x10_tr);
  for (int i = 0; i < NUM_CHANNELS; i++) {
    const uint32_t bit = 1UL << i;
    if (!(showMaskCh & bit)) continue;
    const int x = (i % cols) * (w + 1), yy = y + (i / cols) * (h + 1);
    char n[3]; snprintf(n, sizeof(n), "%d", i + 1);
    if (firedMask & bit) {
      oled.drawFrame(x, yy, w, h); oled.drawLine(x, yy, x + w - 1, yy + h - 1); oled.drawLine(x, yy + h - 1, x + w - 1, yy);
    } else if ((outMask & bit) && (millis() / 80) % 2) {
      oled.drawBox(x, yy, w, h);                                   // pulsing right now
    } else if (contMask & bit) {
      oled.drawBox(x, yy, w, h);
      if (rows == 1) { oled.setDrawColor(0); oled.drawStr(x + (w - oled.getStrWidth(n)) / 2, yy + 9, n); oled.setDrawColor(1); }
    } else {
      oled.drawFrame(x, yy, w, h);
      if (rows == 1) oled.drawStr(x + (w - oled.getStrWidth(n)) / 2, yy + 9, n);
    }
    if (ring & bit) { oled.drawHLine(x, yy - 2, w); oled.drawHLine(x, yy + h + 1, w); }
  }
}

/** Big centred word, optionally on a blinking black-on-white bar (live states). */
static void drawBigState(const char* word, bool live) {
  oled.setFont(u8g2_font_helvB12_tr);
  const int w = oled.getStrWidth(word);
  if (live && (millis() / 300) % 2) { oled.drawBox(0, 13, 128, 17); oled.setDrawColor(0); }
  oled.drawStr((128 - w) / 2, 27, word);
  oled.setDrawColor(1);
}

static void drawBottom(const char* fallback) {
  oled.setFont(u8g2_font_6x10_tr);
  if (lcdMsg[0] && millis() - lcdMsgAt < 8000) oled.drawStr(0, 63, lcdMsg);
  else oled.drawStr(0, 63, fallback);
}

static void drawShowClock() {
  drawStatusBar();
  const long t = (long)(int32_t)(millis() - showT0);
  char big[16];
  if (t < 0) {
    const long s = (-t + 999) / 1000;
    if (s >= 60) snprintf(big, sizeof(big), "T-%ld:%02ld", s / 60, s % 60);
    else         snprintf(big, sizeof(big), "T-%ld", s);
  }
  else snprintf(big, sizeof(big), "T+%ld.%ld", t / 1000, (t % 1000) / 100);
  oled.setFont(u8g2_font_logisoso18_tr);
  oled.drawStr((128 - oled.getStrWidth(big)) / 2, 32, big);
  drawChannels(showChMask(), showNext < showCount ? 1UL << (show[showNext].ch - 1) : 0, 39);
  char line[32];
  if (pendingMask)
    snprintf(line, sizeof(line), "Fuse guard: %d waiting", __builtin_popcount(pendingMask));
  else if (synced && millis() - lastBeaconAt < 1500)
    snprintf(line, sizeof(line), "Cue %u/%u  sync %+ldms", showNext, showCount, (long)lastSyncErr);
  else
    snprintf(line, sizeof(line), "Cue %u/%u  next CH%u", showNext, showCount, showNext < showCount ? show[showNext].ch : 0);
  oled.setFont(u8g2_font_6x10_tr);
  oled.drawStr(0, 63, line);
}

static void drawStatusPage() {
  drawStatusBar();
  char line[32], word[24];
  const uint32_t all = NUM_CHANNELS >= 32 ? 0xFFFFFFFFUL : ((1UL << NUM_CHANNELS) - 1);
  const uint32_t sel = selNow();
  if (state == State::ARMED) {
    uint32_t idle = millis() - lastActivity;
    uint32_t left = idle < ARM_IDLE_TIMEOUT_MS ? (ARM_IDLE_TIMEOUT_MS - idle + 999) / 1000 : 0;
    drawBigState(testMode ? "TEST ARMED" : "ARMED", true);
    snprintf(line, sizeof(line), "by %s  off in %lus", srcName(owner), (unsigned long)left);
    oled.setFont(u8g2_font_6x10_tr);
    oled.drawStr((128 - oled.getStrWidth(line)) / 2, 38, line);
    drawChannels(all, sel, 41);                    // armed: every channel, picked ones bracketed
  } else {
    if (chkActive) snprintf(word, sizeof(word), "CHECK CH%d", chkIdx + 1);
    else snprintf(word, sizeof(word), testMode ? "SAFE  TEST" : "SAFE");
    drawBigState(word, false);
    oled.setFont(u8g2_font_6x10_tr);
    if (!keyOn) snprintf(line, sizeof(line), "Key OUT");
    else snprintf(line, sizeof(line), "Key IN  %d/%d connected", __builtin_popcount(contMask & all), NUM_CHANNELS);
    oled.drawStr((128 - oled.getStrWidth(line)) / 2, 38, line);
    if (sel) drawChannels(sel, 0, 41);             // safe: only what's been picked in an app
  }
  char tail[32];
  if (showLoaded) {
    uint32_t d = showDurationMs() / 1000;
    snprintf(tail, sizeof(tail), "BOX %u   %u cues  %lu:%02lu", BOX_NUMBER, showCount, (unsigned long)(d / 60), (unsigned long)(d % 60));
  } else snprintf(tail, sizeof(tail), "BOX %u", BOX_NUMBER);
  drawBottom(tail);
}

/** PRG button: every channel's state in words. */
static void drawChannelPage() {
  drawStatusBar();
  oled.setFont(u8g2_font_6x10_tr);
  char line[24];
  const int n = NUM_CHANNELS > 8 ? 8 : NUM_CHANNELS;
  for (int i = 0; i < n; i++) {
    const int col = i / 4, row = i % 4;
    snprintf(line, sizeof(line), "CH%d %s", i + 1, channelWord(i));
    oled.drawStr(col * 66, 22 + row * 11, line);
  }
  oled.drawStr(0, 63, "PRG: back");
}

static void displayUpdate() {
  const uint32_t now = millis();
  const bool down = digitalRead(PIN_BUTTON) == LOW;
  if (down != btnWasDown && now - btnChangedAt > 40) {
    const uint32_t heldFor = now - btnChangedAt;
    btnWasDown = down; btnChangedAt = now;
    if (!down && heldFor < 1000) { page = (page + 1) % 2; lastDraw = 0; }   // short press: next page
  }
  const bool anim = now - bootAnimAt < BOOT_ANIM_MS && state == State::SAFE;
  if (now - lastDraw < (anim ? 30 : DRAW_INTERVAL_MS)) return;
  if (state == State::SHOW && showNext < showCount) {
    const long untilCue = (long)show[showNext].ms - (long)(now - showT0);
    if (untilCue >= 0 && untilCue < 60) return;   // never hold the I2C bus right before a cue
  }
  lastDraw = now;
  oled.clearBuffer();
  if (anim) drawBootAnim(now - bootAnimAt);
  else if (state == State::COUNTDOWN || state == State::SHOW) drawShowClock();
  else if (page == 1) drawChannelPage();
  else drawStatusPage();
  oled.sendBuffer();
}
#else
static void displayBegin() {}
static void displayUpdate() {}
#endif

// ============================== PAIRING HOUSEKEEPING ========================
static uint32_t btnDownAt = 0;
static int      btnStage = 0;
// Radio sharing: while a phone is connecting / pairing, Bluetooth gets first call on the
// antenna so pairing finishes even with a busy ESP-NOW link (PyroLink beacons). Once the
// link is encrypted, back to balanced so ESP-NOW commands keep their full share.
static void serviceCoex() {
  static int8_t cur = -1;
  const int8_t want = (bleConnected && !blePaired) ? 1 : 0;
  if (want == cur) return;
  cur = want;
  esp_coex_preference_set(want ? ESP_COEX_PREFER_BT : ESP_COEX_PREFER_BALANCE);
}

static void servicePairing(uint32_t now) {
  serviceCoex();
  if (pairEvent) {
    const uint8_t e = pairEvent; pairEvent = 0;
    if (e == 1) { lcdNote("Phone ", "paired"); Serial.println("{\"t\":\"evt\",\"evt\":\"paired\"}"); }
    else { lcdNote("Pairing failed: ", "retry"); Serial.println("{\"t\":\"evt\",\"evt\":\"pair_failed\"}"); }
  }
  // Hold the button 5 s while SAFE: forget all paired phones (they pair again with the passkey).
  const bool down = digitalRead(PIN_BUTTON) == LOW;
  if (!down || state != State::SAFE) { btnDownAt = 0; btnStage = 0; return; }
  if (!btnDownAt) { btnDownAt = now ? now : 1; return; }
  const uint32_t held = now - btnDownAt;
  if (btnStage < 1 && held > 1500) { btnStage = 1; lcdNote("Hold to forget ", "phones..."); }
  if (btnStage == 1 && held > 5000) {
    btnStage = 2;
    forgetAllPhones();
    lcdNote("Forgot phones: ", "pair again");
    beep(400, TONE_OK_HZ);
  }
}

// ============================== SETUP / LOOP ================================

// ============================== FB-16 PANEL =================================
#if FB16
// Panel bus on Wire1 (GPIO2 SDA / GPIO3 SCL):
//   0x20 TCA9555: channel LEDs 1-16 (P00-P17)
//   0x21 TCA9555: P00 board LED, P01 armed LED, P02 balance-tap enable, P03 /CHRG, P04 /DONE, P05 USB-C power good
//   0x48 ADS1115: AIN0 cell 1 (x2), AIN1 cells 1-2 (x4), AIN2 pack (x5.7), AIN3 USB-C input (x11)
//   0x3C SH1106 1.3" LCD on the LCD plug
// The LED anodes sit on 5 V, so a LED is switched on by making its pin an output (driven low) and
// off by making it an input; that keeps 5 V off the 3.3 V expander outputs.
#include <Wire.h>
#include <U8g2lib.h>
constexpr uint8_t TCA_LED = 0x20, TCA_SYS = 0x21, ADS_ADDR = 0x48;
constexpr uint16_t SYS_TAP_EN = 1 << 2, SYS_BRD = 1 << 0, SYS_ARM = 1 << 1;
constexpr uint16_t SYS_CHRG = 1 << 3, SYS_DONE = 1 << 4, SYS_PG = 1 << 5;
constexpr float SHORT_RATIO = 0.92f;      // channel side >= 92 % of the rail while firing = dead short
constexpr uint32_t SHORT_CHECK_US = 3000; // look this long after the gate opens
static TwoWire& pbus = Wire1;
static U8G2_SH1106_128X64_NONAME_F_2ND_HW_I2C panel(U8G2_R0, U8X8_PIN_NONE);
static bool fbLcd = false;
static uint16_t fbLedCfg = 0xFFFF, fbSysCfg = 0xFFFF;
static uint32_t fbFiredAt[NUM_CHANNELS] = {0};
static uint32_t fbLastIo = 0, fbLastAdc = 0, fbLastLcd = 0;
static int fbAdcCh = 0; static bool fbAdcBusy = false;
static float fbRaw[4] = {-1, -1, -1, -1};

static bool fbPing(uint8_t a) { pbus.beginTransmission(a); return pbus.endTransmission() == 0; }
static bool fbW16(uint8_t a, uint8_t reg, uint16_t v) {
  pbus.beginTransmission(a); pbus.write(reg); pbus.write(v & 0xFF); pbus.write(v >> 8); return pbus.endTransmission() == 0;
}
static int fbR16(uint8_t a, uint8_t reg, bool msbFirst = false) {
  pbus.beginTransmission(a); pbus.write(reg);
  if (pbus.endTransmission(false) != 0) return -1;
  if (pbus.requestFrom(a, (uint8_t)2) != 2) return -1;
  const int b0 = pbus.read(), b1 = pbus.read();
  return msbFirst ? ((b0 << 8) | b1) : (b0 | (b1 << 8));
}
static void fbAdsStart(int ch) {           // single shot, +-4.096 V, 128 SPS, comparator off
  const uint16_t cfg = 0x8000 | ((4 + ch) << 12) | (1 << 9) | (1 << 8) | (4 << 5) | 3;
  pbus.beginTransmission(ADS_ADDR); pbus.write(1); pbus.write(cfg >> 8); pbus.write(cfg & 0xFF); pbus.endTransmission();
}

static void fbBegin() {
  pbus.begin(PIN_I2C_SDA, PIN_I2C_SCL, 400000);
  fbOk = fbPing(TCA_LED) && fbPing(TCA_SYS) && fbPing(ADS_ADDR);
  if (fbOk) {
    fbW16(TCA_LED, 2, 0x0000); fbW16(TCA_LED, 6, 0xFFFF);               // all channel LEDs off
    fbW16(TCA_SYS, 2, SYS_TAP_EN);                                      // tap enable high, LEDs low when enabled
    fbSysCfg = 0xFFFF & ~SYS_TAP_EN; fbW16(TCA_SYS, 6, fbSysCfg);       // only tap enable is an output for now
  } else {
    lcdNote("Wrong board: ", "FB-16 firmware");
    Serial.println("{\"t\":\"evt\",\"evt\":\"wrong_board\",\"need\":\"fb16\"}");
  }
  fbLcd = fbPing(0x3C);
  if (fbLcd) { panel.setBusClock(400000); panel.begin(); panel.setContrast(160); }
}

/** Called right after a channel's gate opens: a dead short pulls the channel side up to the rail. */
static void fbShortCheck(int i) {
  delayMicroseconds(SHORT_CHECK_US);
  digitalWrite(PIN_MUX_S0, i & 1); digitalWrite(PIN_MUX_S1, (i >> 1) & 1);
  digitalWrite(PIN_MUX_S2, (i >> 2) & 1); digitalWrite(PIN_MUX_S3, (i >> 3) & 1);
  delayMicroseconds(60);
  const float vCh = readVolts(PIN_MUX_SIG, 2), vRail = readVolts(PIN_KEY, 2);
  if (vRail >= KEY_ON_MIN_V && vCh >= vRail * SHORT_RATIO) {
    const uint32_t bit = 1UL << i;
    outMask &= ~bit; fireUntil[i] = millis();
    shiftOutMask(outMask);
    if (!outMask) digitalWrite(PIN_SR_OE, HIGH);
    pfWatch &= ~bit;
    emitFireCheck(i, "short");
    lcdNote("Short: ch ", String(i + 1).c_str());
  }
  fbFiredAt[i] = millis();
}

static void fbDrawPanel() {
  panel.clearBuffer();
  panel.setFont(u8g2_font_6x10_tf);
  char l[32];
  snprintf(l, sizeof(l), "Box %u  FB-16  %s", BOX_NUMBER, FW_RELEASE); panel.drawStr(0, 9, l);
  snprintf(l, sizeof(l), "%-9s key %s", stateName(state), keyOn ? "IN" : "out"); panel.drawStr(0, 20, l);
  if (vBat > 0) snprintf(l, sizeof(l), "Bat %.1fV %d%%%s", vBat, batPct, fbCharging ? " CHG" : (fbChgDone ? " FULL" : ""));
  else snprintf(l, sizeof(l), "Bat --");
  panel.drawStr(0, 31, l);
  if (fbCell[0] > 0) snprintf(l, sizeof(l), "%.2f %.2f %.2f V", fbCell[0], fbCell[1], fbCell[2]);
  else snprintf(l, sizeof(l), "cells: plug in BAL");
  panel.drawStr(0, 42, l);
  const char* lk = (linked && bleConnected) ? "radio+phone" : linked ? "radio" : bleConnected ? "phone" : "no link";
#if PN_HAS_LORA
  snprintf(l, sizeof(l), "%s%s", lk, pnLoraOk ? " LoRa" : "");
#else
  snprintf(l, sizeof(l), "%s", lk);
#endif
  panel.drawStr(0, 52, l);
  for (int i = 0; i < NUM_CHANNELS; i++) {                      // continuity: filled = match connected
    const int x = i * 8, y = 55;
    if (contMask & (1UL << i)) panel.drawBox(x, y, 7, 8); else panel.drawFrame(x, y, 7, 8);
  }
  panel.sendBuffer();
}

static void fbService(uint32_t now) {
  if (!fbOk) {
    if (fbLcd && now - fbLastLcd >= 1000) {
      fbLastLcd = now; panel.clearBuffer(); panel.setFont(u8g2_font_6x10_tf);
      panel.drawStr(0, 12, "FB-16 firmware, but"); panel.drawStr(0, 24, "no FB-16 panel bus."); panel.drawStr(0, 40, "Will not arm."); panel.sendBuffer();
    }
    return;
  }
  const bool busy = outMask || state == State::COUNTDOWN || state == State::SHOW;
  // ADC: one channel per step, a conversion takes ~8 ms (skipped while firing or running a show)
  if (!busy && now - fbLastAdc >= 25) {
    fbLastAdc = now;
    if (fbAdcBusy) {
      const int raw = fbR16(ADS_ADDR, 0, true);
      if (raw >= 0) fbRaw[fbAdcCh] = (int16_t)raw * 4.096f / 32768.0f;
      fbAdcCh = (fbAdcCh + 1) % 4; fbAdcBusy = false;
      if (fbAdcCh == 0) {
        const float c1 = fbRaw[0] * 2.0f, c12 = fbRaw[1] * 4.0f;
        fbPack = fbRaw[2] * 5.7f; fbVbus = fbRaw[3] * 11.0f;
        if (c1 > 2.0f && c12 > c1 && fbPack > c12) { fbCell[0] = c1; fbCell[1] = c12 - c1; fbCell[2] = fbPack - c12; }
        else fbCell[0] = fbCell[1] = fbCell[2] = -1;
      }
    } else { fbAdsStart(fbAdcCh); fbAdcBusy = true; }
  }
  // expanders every 100 ms: charger status in, LEDs out
  if (now - fbLastIo >= 100) {
    fbLastIo = now;
    const int in = fbR16(TCA_SYS, 0);
    if (in >= 0) { fbCharging = !(in & SYS_CHRG); fbChgDone = !(in & SYS_DONE); fbPdIn = !(in & SYS_PG); }
    uint16_t led = 0;
    for (int i = 0; i < NUM_CHANNELS; i++) {
      const bool recent = fbFiredAt[i] && millis() - fbFiredAt[i] < 3000;
      const bool on = recent ? ((now / 125) % 2) : (contMask >> i) & 1;
      if (on) led |= 1 << i;
    }
    const uint16_t ledCfg = ~led;                                   // 0 = output (driven low) = LED on
    if (ledCfg != fbLedCfg) { fbLedCfg = ledCfg; fbW16(TCA_LED, 6, ledCfg); }
    const bool brd = fbCharging ? ((now / 500) % 2) : true;
    const bool arm = state != State::SAFE;
    uint16_t sysCfg = 0xFFFF & ~SYS_TAP_EN;
    if (brd) sysCfg &= ~SYS_BRD;
    if (arm) sysCfg &= ~SYS_ARM;
    if (sysCfg != fbSysCfg) { fbSysCfg = sysCfg; fbW16(TCA_SYS, 6, sysCfg); }
  }
  // the LCD refresh blocks for ~25 ms, so it never runs while a channel is live or a show runs
  const uint32_t lcdEvery = state == State::SAFE ? 500 : 2000;
  if (fbLcd && !busy && now - fbLastLcd >= lcdEvery) { fbLastLcd = now; fbDrawPanel(); }
}
#endif

void setup() {
  digitalWrite(PIN_SR_OE, HIGH);
  pinMode(PIN_SR_OE, OUTPUT);
  digitalWrite(PIN_SR_OE, HIGH);
  pinMode(PIN_SR_DATA, OUTPUT);
  pinMode(PIN_SR_CLK, OUTPUT);
  pinMode(PIN_SR_LATCH, OUTPUT);
  digitalWrite(PIN_SR_CLK, LOW);
  allOutputsOff();

  for (int p : {PIN_MUX_S0, PIN_MUX_S1, PIN_MUX_S2, PIN_MUX_S3}) if (p >= 0) { pinMode(p, OUTPUT); digitalWrite(p, LOW); }
  pinMode(PIN_BUZZER, OUTPUT); buzzerSet(LOW);
  pinMode(PIN_LED, OUTPUT);    digitalWrite(PIN_LED, LOW);

  Serial.setRxBufferSize(1024);
  Serial.begin(115200);
  pinMode(PIN_BUTTON, INPUT_PULLUP);
#if HAS_OLED
  displayBegin();
#endif
#if FB16
  fbBegin();
#endif
  analogReadResolution(12);
  analogSetPinAttenuation(PIN_KEY, ADC_11db);
  analogSetPinAttenuation(PIN_BAT, ADC_11db);
  analogSetPinAttenuation(PIN_MUX_SIG, ADC_11db);

  snprintf(DEVICE_NAME, sizeof(DEVICE_NAME), "PyroIgniter-%u", BOX_NUMBER);
  cmdQueue = xQueueCreate(32, sizeof(Cmd));
  rxQueue  = xQueueCreate(16, sizeof(RxItem));
  setupRadio();
  setupBLE();
  setupWatchdog();
  setState(State::SAFE);
  {
    esp_ota_img_states_t st;
    if (esp_ota_get_state_partition(esp_ota_get_running_partition(), &st) == ESP_OK && st == ESP_OTA_IMG_PENDING_VERIFY) {
      otaPendingVerify = true;
      lcdNote("New firmware: ", "linking...");
    }
  }
  Serial.println("{\"t\":\"evt\",\"evt\":\"boot\"}");
}

// Key-on channel check: one channel per step, a beep for each. Runs when the key goes
// in (box SAFE); a new check runs every time the key is put back in.
static void serviceKeyCheck(uint32_t now) {
  if (keyOn && !keyWasOn) { keyOnAt = now; chkDone = false; }
  if (!keyOn && keyWasOn) {
    if (chkActive) { chkActive = false; beepUntil = 0; buzzerTone(0); }
    setTestMode(false, "key_off");
  }
  keyWasOn = keyOn;
  if (keyOn && !chkDone && !chkActive && state == State::SAFE && now - keyOnAt >= CHECK_START_MS) {
    chkActive = true; chkIdx = 0; chkMask = 0; chkNextAt = now;
    lcdNote("Key in: ", "checking...");
  }
  if (!chkActive || (int32_t)(now - chkNextAt) < 0) return;
  if (state != State::SAFE) { chkActive = false; return; }
  if (chkIdx >= NUM_CHANNELS) {
    chkActive = false; chkDone = true;
    contMask = chkMask;
    char b[96];
    snprintf(b, sizeof(b), "{\"t\":\"evt\",\"evt\":\"cont_check\",\"mask\":%lu,\"ch\":%d}", (unsigned long)chkMask, NUM_CHANNELS);
    notify(b);
    snprintf(b, sizeof(b), "%d of %d OK", __builtin_popcount(chkMask), NUM_CHANNELS);
    lcdNote("Check: ", b);
    sendStatus();
    return;
  }
  const bool ok = readChannel(chkIdx);
  if (ok) chkMask |= 1UL << chkIdx;
  beep(ok ? BEEP_OK_MS : BEEP_OPEN_MS, ok ? TONE_OK_HZ : TONE_OPEN_HZ);
  char n[20]; snprintf(n, sizeof(n), "CH%d %s", chkIdx + 1, ok ? "OK" : "OPEN");
  lcdNote("Check ", n);
  chkIdx++;
  chkNextAt = now + CHECK_STEP_MS;
}

void loop() {
  esp_task_wdt_reset();
  const uint32_t now = millis();

  readKey();
  updateOutputs();

  serviceKeyCheck(now);
  if (!chkActive && now - lastContScan >= CONT_SCAN_MS) { lastContScan = now; scanContinuity(); servicePostFire(now); }
  if (beepUntil && (int32_t)(now - beepUntil) >= 0) { beepUntil = 0; buzzerTone(0); }
  // No-match test: anything showing continuity, armed or not, ends the test (and disarms).
  if (testMode && contMask) matchDetected(contMask);
  if (testMode && state == State::SAFE && millis() - testModeAt > TEST_MODE_MAX_IDLE_MS) setTestMode(false, "timeout");

  processRadio();
  processLora();
  pollUsb();
  servicePairing(now);
  otaService(now);
  otaServiceVerify(now);
  Cmd cmd;
  while (xQueueReceive(cmdQueue, &cmd, 0) == pdTRUE) { cmdAtUs = cmd.atUs ? cmd.atUs : esp_timer_get_time(); handleCommand(cmd.text, cmd.src); }

  if (bleJustDisconnect) {
    bleJustDisconnect = false;
    if (selSrc == SRC_BLE) selMask = 0;
    if (state != State::SAFE && owner == SRC_BLE) disarm("disconnected");
    delay(50);
    BLEDevice::startAdvertising();
  }

  // Desktop-armed: stop if neither radio has heard the PyroLink (v3: lost Bluetooth link).
  if (state != State::SAFE && owner == SRC_NET && !desktopLinked()) disarm("link_lost");

#if FB16
  if (state != State::SAFE && fbCharging) disarm("charging");
#endif
  if (state != State::SAFE) {
    if (!keyOn)                                          disarm("key_off");
    else if (millis() - lastHeartbeat > HEARTBEAT_TIMEOUT_MS) disarm("heartbeat");
  }

  switch (state) {
    case State::SAFE:
      if (!beepUntil) buzzerSet(LOW);
      digitalWrite(PIN_LED, (linked || bleConnected) ? HIGH : ((now / 1000) % 2));
      break;

    case State::ARMED: {
      // Fresh millis(), not `now`: a command handled earlier in this pass can set lastActivity
      // after `now` was read, and the unsigned difference would wrap and disarm at once.
      if (millis() - lastActivity > ARM_IDLE_TIMEOUT_MS) { disarm("timeout"); break; }
      // test mode: double chirp every second instead of the fast armed beep
      bool on = testMode ? ((now % 1000) < 60 || ((now % 1000) > 160 && (now % 1000) < 220)) : (now / 150) % 2;
      buzzerSet(on);
      digitalWrite(PIN_LED, on);
      break;
    }

    case State::COUNTDOWN: {
      const uint32_t n2 = millis();
      if ((int32_t)(n2 - showT0) >= 0) {
        setState(State::SHOW);
        sendEvent("show_started");
        break;
      }
      uint32_t left = showT0 - n2;
      uint32_t sec = left / 1000;
      if (sec != lastBeepSec) lastBeepSec = sec;
      bool on = left < 10000 ? (left % 1000) > 800 : (left % 10000) > 9880;
      buzzerSet(on);
      digitalWrite(PIN_LED, on);
      break;
    }

    case State::SHOW: {
      if (state != State::SHOW) break;
      // Signed: clock sync can move T=0 a few ms after we entered SHOW.
      const int32_t t = (int32_t)(millis() - showT0);
      while (t >= 0 && state == State::SHOW && showNext < showCount && show[showNext].ms <= (uint32_t)t) {
        requestFire(show[showNext].ch, showNext);   // regardless of continuity (cut leads)
        showNext++;
      }
      digitalWrite(PIN_LED, HIGH);
      buzzerSet(LOW);
      if (showNext >= showCount && !outMask && !pendingMask) {
        sendEvent("show_complete");
        disarm("show_complete");
      }
      break;
    }
  }

  if (now - lastStatus >= STATUS_INTERVAL_MS) { lastStatus = now; readBattery(); sendStatus(); }
  static uint32_t lastInfo = 0;
  if (now - lastInfo >= INFO_INTERVAL_MS || !lastInfo) { lastInfo = now ? now : 1; sendInfo(); }
  displayUpdate();
#if FB16
  fbService(now);
#endif
  delay(2);
}
