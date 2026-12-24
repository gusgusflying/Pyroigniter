/*
 * PyroLink — USB radio for the PyroIgniter desktop app, firmware v1.4
 * -----------------------------------------------------------------------------
 * Plug this ESP32 into the PC with a USB cable. The desktop app talks to it over
 * the serial port; it talks to every PyroIgniter v4 box over 2.4 GHz ESP-NOW and,
 * on a Heltec WiFi LoRa 32 V3, over 915 MHz LoRa as a backup. It has NO firing
 * hardware of its own.
 *
 *  - Relays the desktop app's v3 text commands to a box, acknowledged + retried.
 *  - Relays every box's JSON status/events back to the app, prefixed "@<box> ".
 *  - Runs the MASTER SHOW CLOCK. The app sends "CLK <ms>" every 50 ms (the music
 *    position as board time); this board slews toward it and beacons it to the boxes.
 *    Each box reports how far it was off ("sy" in its status): the timing check.
 *  - LoRa BACKUP (mode AUTO): every box uses ESP-NOW while it can. When a box's
 *    ESP-NOW link goes quiet or weak, THAT box moves to LoRa (commands, heartbeat,
 *    clock, status) and the app gets a warning; it moves back once ESP-NOW has been
 *    strong for 5 s. Mode ON puts every box on LoRa; OFF never uses LoRa.
 *  - Heartbeat: the app sends PING every 500 ms. If it goes quiet for HOST_TIMEOUT_MS
 *    every box the desktop armed disarms within ~3 s, like losing the phone in v3.
 *  - The PRG button (Heltec) / BOOT button (DevKit) is an ABORT button for every box.
 *
 * SERIAL PROTOCOL (460800 baud, lines end in \n)
 *   PC -> link
 *     PING                        host heartbeat (every 500 ms)
 *     INFO                        -> {"t":"link",...} right away
 *     @<box>:<id> <command>       relay one v3 command -> {"t":"ack","id":<id>,"ok":1|0}
 *     CLK <ms> | CLK STOP         master clock target (board ms) / stop
 *     ABORT                       SHOW ABORT + DISARM to every box
 *     LORA OFF | LORA AUTO | LORA ON
 *   link -> PC
 *     @<box> {json}               a box's v3 status / events (LoRa ones are rebuilt from binary)
 *     {"t":"link","fw":1,"wch":6,"run":0,"ms":0,"host":1,"lora":"auto","lok":1,
 *      "boxes":[{"b":1,"via":"espnow","rssi":-48,"nr":-48,"lr":-70,"ls":8,"age":40,"fw":4,"ch":8,"q":0}]}
 *     {"t":"ack","id":<id>,"ok":1|0}
 *     {"t":"evt","evt":"box_join|box_lost|box_conflict|abort_button|link_boot|lora_mode","b":n}
 *     {"t":"evt","evt":"path","b":n,"via":"lora|espnow","why":"weak|lost|unreachable|recovered|mode"}
 *
 * BUILD: ESP32 Arduino core 3.3.x, libraries U8g2 + RadioLib (Heltec). Board "Heltec
 * WiFi LoRa 32(V3)", or "ESP32 Dev Module" (ESP-NOW only). Set PN_KEY and
 * PN_WIFI_CHANNEL in PyroNet.h — same on every box. LoRa needs the 915 MHz antenna on.
 */

#include <Arduino.h>
#include <esp_task_wdt.h>
#include "PyroNet.h"

#if defined(ARDUINO_HELTEC_WIFI_LORA_32_V3)
#define HAS_OLED 1
constexpr int PIN_ABORT    = 0;    // PRG button (to GND)
constexpr int PIN_LED      = 35;
#else
#define HAS_OLED 0
constexpr int PIN_ABORT    = 0;    // BOOT button (to GND)
constexpr int PIN_LED      = 2;
#endif

constexpr int      FW_VERSION       = 1;      // protocol generation
#define FW_RELEASE "1.5.1"                     // this build (the desktop updater compares it)
constexpr uint32_t SERIAL_BAUD      = 460800;
constexpr int      MAX_BOXES        = 16;     // box numbers 1..16
constexpr uint32_t HOST_TIMEOUT_MS  = 3000;
constexpr uint32_t BOX_TIMEOUT_MS   = 1500;   // ESP-NOW: no frame this long = ESP-NOW link lost
constexpr uint32_t BEACON_RUN_MS    = 50;
constexpr uint32_t BEACON_IDLE_MS   = 250;
constexpr uint32_t PING_FWD_MS      = 1000;
constexpr uint32_t RETRY_MS         = 30;
constexpr int      RETRY_MAX        = 12;
constexpr uint32_t REPORT_MS        = 250;
constexpr int32_t  CLK_SLEW_MAX_MS  = 20;
constexpr int32_t  CLK_JUMP_MS      = 3000;
constexpr uint32_t CLK_STALE_MS     = 1500;
constexpr int      QUEUE_LEN        = 40;
// --- path switching (mode AUTO)
constexpr uint32_t NET_SILENT_MS    = 700;    // no ESP-NOW frame this long counts as a dropout
constexpr int      NET_WEAK_DBM     = -88;    // ESP-NOW weaker than this (averaged) = weak
constexpr int      NET_GOOD_DBM     = -80;    // ...and must be this strong to come back
constexpr uint32_t SWITCH_TO_LORA_MS = 600;   // bad this long -> LoRa
constexpr uint32_t BACK_TO_NET_MS   = 5000;   // good this long -> back to ESP-NOW
// --- LoRa schedule
constexpr uint32_t LORA_LIVE_MS     = 4000;   // a box answered LoRa within this = reachable on LoRa
constexpr uint32_t LORA_KEEPALIVE_MS = 2000;  // AUTO: check LoRa to ESP-NOW boxes this often
constexpr uint32_t LORA_DISCOVER_MS = 3000;   // look for boxes only reachable on LoRa
constexpr int      LORA_MAX_BOX     = 8;      // discovery covers box numbers 1..8

enum Path : uint8_t { VIA_NET = 0, VIA_LORA = 1 };
enum LoraMode : uint8_t { LORA_OFF = 0, LORA_AUTO = 1, LORA_ON = 2 };
static LoraMode loraMode = LORA_OFF;

// ============================== STATE =======================================
struct Pending { uint16_t seq; uint32_t hostId; uint8_t len; char text[64]; };
struct Box {
  // ESP-NOW session
  bool     used = false;          // has an ESP-NOW session (MAC known)
  uint8_t  mac[6] = {0};
  uint32_t nonce = 0, rxCtr = 0, txCtr = 0;
  uint32_t netLastRx = 0;
  int8_t   nrssi = 0;
  float    nrssiAvg = -60;
  uint8_t  fw = 0, channels = 0;
  // shared command queue (one sequence counter for both radios)
  uint16_t seq = 0;
  Pending  q[QUEUE_LEN];
  int      qHead = 0, qCount = 0, tries = 0;
  uint32_t sentAt = 0;
  // path
  Path     path = VIA_NET;
  uint32_t badSince = 0, goodSince = 0;
  bool     reported = false;      // the app has been told this box is live
  // LoRa
  uint32_t lNonce = 0;            // box's next nonce (0 = ask with LHELLO)
  uint32_t lLastRx = 0, lLastPoll = 0;
  bool     lHeard = false;
  int8_t   lCap = -1;             // box has working LoRa: 1 yes, 0 no (DevKit / radio failed), -1 not told yet
  char     info[200] = {0};       // the box's last {"t":"info"} line (re-sent for LoRa-path boxes)
  uint32_t infoSent = 0;
  int8_t   lrssi = 0, lsnr = 0;
  bool     lHave = false;         // `last` is a valid baseline for building events
  PnLReply last = {};
};
static Box boxes[MAX_BOXES + 1];

struct RxItem { uint8_t mac[6]; int8_t rssi; uint8_t len; uint32_t atMs; uint8_t data[250]; };
static QueueHandle_t rxQueue;
static uint32_t myNonce = 0;

static bool     hostAlive = false;
static uint32_t lastHostPing = 0, lastPingFwd = 0, lastReport = 0, lastBeacon = 0;

static bool     clkRun = false;
static int64_t  clkT0us = 0;
static uint32_t lastClkAt = 0;
static int32_t  lastClkErr = 0;

static int64_t nowUs() { return esp_timer_get_time(); }
static int32_t masterMs() { return clkRun ? (int32_t)((nowUs() - clkT0us) / 1000) : 0; }

static char lineBuf[1280];            // long enough for one OTA DATA line (800 bytes, base64)
static int  lineLen = 0;

static bool netLive(const Box& x) { return x.used && x.netLastRx && millis() - x.netLastRx < BOX_TIMEOUT_MS; }
/** Could this box be reached on LoRa? Boxes that said they have no LoRa radio never move to LoRa. */
static bool loraMaybe(const Box& x) { return x.lHeard || x.lCap != 0; }
static bool loraLive(const Box& x) { return loraMode != LORA_OFF && x.lHeard && millis() - x.lLastRx < LORA_LIVE_MS; }
static bool boxLive(const Box& x) { return netLive(x) || loraLive(x); }

// ============================== OUTPUT TO PC ================================
static void hostLine(const char* s) { Serial.print(s); Serial.print('\n'); }

static void hostEvt(const char* evt, int b) {
  char buf[80]; snprintf(buf, sizeof(buf), "{\"t\":\"evt\",\"evt\":\"%s\",\"b\":%d}", evt, b); hostLine(buf);
}

static void hostAck(uint32_t id, bool ok) {
  if (!id) return;
  char buf[48]; snprintf(buf, sizeof(buf), "{\"t\":\"ack\",\"id\":%lu,\"ok\":%d}", (unsigned long)id, ok ? 1 : 0); hostLine(buf);
}

static const char* modeName() { return loraMode == LORA_ON ? "on" : loraMode == LORA_AUTO ? "auto" : "off"; }

static void report() {
  char buf[1400];
#if PN_HAS_LORA
  const int lok = pnLoraOk ? 1 : 0;
#else
  const int lok = 0;
#endif
  int n = snprintf(buf, sizeof(buf), "{\"t\":\"link\",\"dev\":\"link\",\"ver\":\"" FW_RELEASE "\",\"hw\":\"" PN_HW_NAME "\",\"fw\":%d,\"wch\":%d,\"run\":%d,\"ms\":%ld,\"host\":%d,\"lora\":\"%s\",\"lok\":%d,\"boxes\":[",
                   FW_VERSION, PN_WIFI_CHANNEL, clkRun ? 1 : 0, (long)masterMs(), hostAlive ? 1 : 0, modeName(), lok);
  bool first = true;
  const uint32_t now = millis();
  for (int b = 1; b <= MAX_BOXES; b++) {
    const Box& x = boxes[b];
    if (!boxLive(x)) continue;
    const bool viaLora = x.path == VIA_LORA;
    const uint32_t age = now - (viaLora ? x.lLastRx : x.netLastRx);
    n += snprintf(buf + n, sizeof(buf) - n,
                  "%s{\"b\":%d,\"via\":\"%s\",\"rssi\":%d,\"nr\":%d,\"lr\":%d,\"ls\":%d,\"age\":%lu,\"fw\":%u,\"ch\":%u,\"q\":%d,\"lc\":%d}",
                  first ? "" : ",", b, viaLora ? "lora" : "espnow", viaLora ? x.lrssi : x.nrssi,
                  netLive(x) ? (int)x.nrssiAvg : 0, x.lHeard ? x.lrssi : 0, x.lsnr,
                  (unsigned long)age, x.fw, x.channels, x.qCount, x.lCap);
    first = false;
    if (n > (int)sizeof(buf) - 160) break;
  }
  snprintf(buf + n, sizeof(buf) - n, "]}");
  hostLine(buf);
}

// ============================== COMMAND QUEUE ===============================
static void sendRaw(int b, uint8_t type, uint16_t seq, const void* p, uint8_t len) {
  Box& x = boxes[b];
  pnSend(x.mac, type, (uint8_t)b, ++x.txCtr, seq, p, len, x.nonce);
}

static void sendHeadNet(int b) {
  Box& x = boxes[b];
  Pending& m = x.q[x.qHead];
  sendRaw(b, PN_TEXT, m.seq, m.text, m.len);
  x.sentAt = millis(); x.tries++;
}

static bool enqueue(int b, const char* text, uint32_t hostId) {
  Box& x = boxes[b];
  if (!boxLive(x) || x.qCount == QUEUE_LEN) { hostAck(hostId, false); return false; }
  Pending& m = x.q[(x.qHead + x.qCount) % QUEUE_LEN];
  if (++x.seq == 0) x.seq = 1;
  m.seq = x.seq; m.hostId = hostId;
  m.len = (uint8_t)min<size_t>(strlen(text), sizeof(m.text) - 1);
  memcpy(m.text, text, m.len); m.text[m.len] = 0;
  x.qCount++;
  if (x.qCount == 1) { x.tries = 0; if (x.path == VIA_NET) sendHeadNet(b); }
  return true;
}

static void popHead(int b, bool ok) {
  Box& x = boxes[b];
  if (!x.qCount) return;
  hostAck(x.q[x.qHead].hostId, ok);
  x.qHead = (x.qHead + 1) % QUEUE_LEN; x.qCount--; x.tries = 0; x.sentAt = 0;
  if (x.qCount && x.path == VIA_NET) sendHeadNet(b);
}

static void flushQueue(int b) { while (boxes[b].qCount) popHead(b, false); }

// Heartbeat PINGs only travel on ESP-NOW: a LoRa request is itself the heartbeat.
static void broadcastCmd(const char* text, bool netOnly) {
  for (int b = 1; b <= MAX_BOXES; b++)
    if (boxLive(boxes[b]) && (!netOnly || boxes[b].path == VIA_NET)) enqueue(b, text, 0);
}

static void abortAll(const char* why) {
  for (int b = 1; b <= MAX_BOXES; b++) {
    if (!boxLive(boxes[b])) continue;
    flushQueue(b);
    enqueue(b, "SHOW ABORT", 0);
    enqueue(b, "DISARM", 0);
  }
  clkRun = false;
  hostEvt(why, 0);
}

static void sendBeacons() {
  PnBeacon bc = { (uint8_t)(clkRun ? 1 : 0), 0, (uint8_t)(hostAlive ? 1 : 0) };
  for (int b = 1; b <= MAX_BOXES; b++) {
    if (!netLive(boxes[b])) continue;
    bc.masterMs = masterMs();
    sendRaw(b, PN_BEACON, 0, &bc, sizeof(bc));
  }
}

// ============================== PATH SWITCHING ==============================
static void setPath(int b, Path p, const char* why) {
  Box& x = boxes[b];
  if (x.path == p) return;
  x.path = p;
  x.badSince = x.goodSince = 0;
  x.tries = 0; x.sentAt = 0;                // resend whatever is pending on the new radio
  x.lHave = false;                          // next LoRa status is the baseline for events
  char buf[112];
  snprintf(buf, sizeof(buf), "{\"t\":\"evt\",\"evt\":\"path\",\"b\":%d,\"via\":\"%s\",\"why\":\"%s\"}",
           b, p == VIA_LORA ? "lora" : "espnow", why);
  hostLine(buf);
}

static void updatePaths() {
  const uint32_t now = millis();
  for (int b = 1; b <= MAX_BOXES; b++) {
    Box& x = boxes[b];
    if (loraMode == LORA_OFF) { if (x.path == VIA_LORA) setPath(b, VIA_NET, "mode"); continue; }
    if (loraMode == LORA_ON)  { if (x.path == VIA_NET && (x.used || x.lHeard) && loraMaybe(x)) setPath(b, VIA_LORA, "mode"); continue; }
    // AUTO
    if (!x.used && !x.lHeard) continue;
    if (x.path == VIA_NET && !loraMaybe(x)) continue;   // no LoRa radio on this box: ESP-NOW or nothing
    const bool live = netLive(x) && now - x.netLastRx < NET_SILENT_MS;
    if (x.path == VIA_NET) {
      const bool ok = live && x.nrssiAvg >= NET_WEAK_DBM;
      if (ok) { x.badSince = 0; continue; }
      if (!x.badSince) x.badSince = now;
      if (now - x.badSince >= SWITCH_TO_LORA_MS && (loraLive(x) || !netLive(x)))
        setPath(b, VIA_LORA, !x.used ? "unreachable" : (live ? "weak" : "lost"));
    } else {
      const bool good = live && x.nrssiAvg >= NET_GOOD_DBM;
      if (!good) { x.goodSince = 0; continue; }
      if (!x.goodSince) x.goodSince = now;
      if (now - x.goodSince >= BACK_TO_NET_MS) setPath(b, VIA_NET, "recovered");
    }
  }
}

// ============================== LoRa BACKUP =================================
#if PN_HAS_LORA
enum LState : uint8_t { L_IDLE, L_TX, L_RX };
static LState   lState = L_IDLE;
static int      lBox = 0;
static uint32_t lChal = 0, lDeadline = 0, lIdleUntil = 0;
static uint16_t lSentSeq = 0;
static int      rrCmd = 0, rrPoll = 0, rrKeep = 0, rrDisc = 0;
static uint32_t lastDiscover = 0;

static int nextIn(int& rr, bool (*want)(int)) {
  for (int k = 1; k <= MAX_BOXES; k++) { int b = (rr + k - 1) % MAX_BOXES + 1; if (want(b)) { rr = b; return b; } }
  return 0;
}
static bool wantCmd(int b)  { const Box& x = boxes[b]; return x.path == VIA_LORA && x.qCount > 0 && (x.lHeard || x.used); }
static bool wantPoll(int b) { const Box& x = boxes[b]; return x.path == VIA_LORA && (x.lHeard || x.used) && millis() - x.lLastPoll >= 60; }
static bool wantKeep(int b) { const Box& x = boxes[b]; return x.path == VIA_NET && x.used && loraMaybe(x) && millis() - x.lLastPoll >= LORA_KEEPALIVE_MS; }
static bool wantDisc(int b) { const Box& x = boxes[b]; return b <= LORA_MAX_BOX && !x.used && !x.lHeard; }

static void loraStart(int b) {
  Box& x = boxes[b];
  uint8_t pay[sizeof(PnLReq) + 63];
  uint8_t buf[250];
  int n;
  lChal = pnNewNonce();
  lSentSeq = 0;
  if (x.lNonce == 0) {
    n = pnBuild(buf, PN_LHELLO, (uint8_t)b, 0, 0, &lChal, 4, 0);
  } else {
    PnLReq q = { lChal, masterMs(), (uint8_t)(clkRun ? 1 : 0), (uint8_t)(hostAlive ? 1 : 0) };
    memcpy(pay, &q, sizeof(q));
    uint8_t len = sizeof(q);
    if (x.path == VIA_LORA && x.qCount) {
      const Pending& m = x.q[x.qHead];
      memcpy(pay + len, m.text, m.len); len += m.len;
      lSentSeq = m.seq;
    }
    q.masterMs = masterMs();                    // stamp as late as possible
    memcpy(pay, &q, sizeof(q));
    n = pnBuild(buf, PN_LREQ, (uint8_t)b, 0, lSentSeq, pay, len, x.lNonce);
  }
  x.lLastPoll = millis();
  lBox = b;
  if (pnLoraSend(buf, n)) lState = L_TX;
}

// Rebuild the v3 JSON the app expects from a LoRa status, plus the events implied by
// what changed since the last one.
static void boxJson(int b, const char* json) {
  char out[300]; snprintf(out, sizeof(out), "@%d %s", b, json); hostLine(out);
}

static void synthesize(int b, const PnLReply& r) {
  static const char* ST[] = {"SAFE", "ARMED", "COUNTDOWN", "SHOW"};
  Box& x = boxes[b];
  char j[300];
  const char* st = ST[r.state & 3];
  snprintf(j, sizeof(j),
           "{\"t\":\"status\",\"state\":\"%s\",\"key\":%d,\"vbat\":%.2f,\"ch\":%u,\"cont\":%u,\"loaded\":%d,\"showN\":%u,"
           "\"showDur\":%lu,\"showMs\":%ld,\"next\":%u,\"armLeftMs\":%lu,\"q\":%u,\"fw\":%u,\"sy\":%d,\"own\":%u,\"tm\":%d,\"ck\":%d,\"pfo\":%u,\"pfs\":%u,\"bat\":%.2f,\"via\":\"lora\"}",
           st, r.flags & 1, r.vbat_cV / 100.0f, r.ch, r.cont, (r.flags & 2) ? 1 : 0, r.showN, (unsigned long)r.showDur,
           (long)r.showMs, r.next, (unsigned long)r.armLeftS * 1000UL, r.q, r.fw, r.sy, r.own,
           (r.flags & 8) ? 1 : 0, (r.flags & 16) ? 1 : 0, r.pfOpen, r.pfStuck, r.bat_cV < 0 ? -1.0f : r.bat_cV / 100.0f);
  if (x.lHave) {
    const PnLReply& p = x.last;
    if (r.state == 1 && r.token && (p.state != 1 || p.token != r.token)) {
      char e[96]; snprintf(e, sizeof(e), "{\"t\":\"evt\",\"evt\":\"armed\",\"token\":\"%06lu\"}", (unsigned long)r.token);
      boxJson(b, e);
    }
    if ((p.flags ^ r.flags) & 8) {
      char e[80]; snprintf(e, sizeof(e), "{\"t\":\"evt\",\"evt\":\"test_mode\",\"on\":%d,\"why\":\"lora\"}", (r.flags & 8) ? 1 : 0); boxJson(b, e);
    }
    if ((p.flags & 16) && !(r.flags & 16)) {
      char e[96]; snprintf(e, sizeof(e), "{\"t\":\"evt\",\"evt\":\"cont_check\",\"mask\":%u,\"ch\":%u}", r.cont, r.ch); boxJson(b, e);
    }
    if (p.state != 0 && r.state == 0 && r.disarmCode == pnReasonCode("match_detected")) {
      char e[80]; snprintf(e, sizeof(e), "{\"t\":\"evt\",\"evt\":\"match_detected\",\"mask\":%u}", r.missing); boxJson(b, e);
    }
    if (p.state <= 1 && r.state == 2) { char e[80]; snprintf(e, sizeof(e), "{\"t\":\"evt\",\"evt\":\"countdown\",\"cdMs\":%ld}", (long)-r.showMs); boxJson(b, e); }
    if (p.state <= 2 && r.state == 3) boxJson(b, "{\"t\":\"evt\",\"evt\":\"show_started\"}");
    const uint16_t newly = r.fired & ~p.fired;
    for (int c = 0; c < 16; c++) {
      if (!(newly & (1u << c))) continue;
      char e[120];
      if (p.state >= 2 || r.state >= 2)
        snprintf(e, sizeof(e), "{\"t\":\"evt\",\"evt\":\"cue\",\"i\":-1,\"ch\":%d,\"ms\":-1,\"at\":%ld,\"q\":0}", c + 1, (long)r.showMs);
      else
        snprintf(e, sizeof(e), "{\"t\":\"evt\",\"evt\":\"fired\",\"ch\":%d,\"q\":0,\"waitMs\":0}", c + 1);
      boxJson(b, e);
    }
    // Post-fire continuity results (the box's "fire_check" event over ESP-NOW).
    const uint16_t pfo = r.pfOpen & ~p.pfOpen, pfs = r.pfStuck & ~p.pfStuck;
    for (int c = 0; c < 16; c++) {
      if (!((pfo | pfs) & (1u << c))) continue;
      char e[96]; snprintf(e, sizeof(e), "{\"t\":\"evt\",\"evt\":\"fire_check\",\"ch\":%d,\"res\":\"%s\"}",
                           c + 1, (pfo & (1u << c)) ? "open" : "closed");
      boxJson(b, e);
    }
    if (p.state != 0 && r.state == 0) {
      const char* why = pnReasonName(r.disarmCode);
      char e[112];
      if (p.state >= 2) {
        if (strcmp(why, "show_complete") == 0) boxJson(b, "{\"t\":\"evt\",\"evt\":\"show_complete\"}");
        else { snprintf(e, sizeof(e), "{\"t\":\"evt\",\"evt\":\"show_aborted\",\"reason\":\"%s\"}", why); boxJson(b, e); }
      }
      snprintf(e, sizeof(e), "{\"t\":\"evt\",\"evt\":\"disarmed\",\"reason\":\"%s\"}", why); boxJson(b, e);
    }
  }
  boxJson(b, j);
  x.last = r; x.lHave = true;
}

static void onLoraReply(int b, const PnLReply& r, uint16_t echoSeq, int8_t rssi, int8_t snr) {
  Box& x = boxes[b];
  const bool wasLive = boxLive(x);
  x.lNonce = r.nextNonce;
  x.lLastRx = millis(); x.lHeard = true; x.lCap = 1; x.lrssi = rssi; x.lsnr = snr;
  x.channels = r.ch; x.fw = r.fw;
  if (!wasLive && !x.reported) { x.reported = true; hostEvt("box_join", b); }
  if (x.path != VIA_LORA) return;               // keepalive only: ESP-NOW is carrying this box
  // The command we sent (or one ESP-NOW delivered before the switch) is done.
  if (x.qCount && x.q[x.qHead].seq == r.seqDone) {
    const bool endCmd = strncmp(x.q[x.qHead].text, "SHOW END", 8) == 0;
    if (r.result) {
      char e[120];
      if (strcmp(pnReasonName(r.result), "match_detected") == 0)
        snprintf(e, sizeof(e), "{\"t\":\"evt\",\"evt\":\"rejected\",\"reason\":\"match_detected\",\"mask\":%u}", r.missing);
      else if (strcmp(pnReasonName(r.result), "missing") == 0)
        snprintf(e, sizeof(e), "{\"t\":\"evt\",\"evt\":\"rejected\",\"missing\":\"%u\"}", r.missing);
      else
        snprintf(e, sizeof(e), "{\"t\":\"evt\",\"evt\":\"rejected\",\"reason\":\"%s\"}", pnReasonName(r.result));
      boxJson(b, e);
    } else if (endCmd && (r.flags & 2)) {
      char e[140];
      snprintf(e, sizeof(e), "{\"t\":\"evt\",\"evt\":\"show_loaded\",\"n\":%u,\"durMs\":%lu,\"crc\":%lu}",
               r.showN, (unsigned long)r.showDur, (unsigned long)r.crc);
      boxJson(b, e);
    }
    popHead(b, true);
  }
  synthesize(b, r);
}

static void serviceLora() {
  if (!pnLoraOk) return;
  uint8_t buf[250]; int len = 0; uint32_t atMs = 0; int8_t rssi = 0, snr = 0;
  const int ev = pnLoraPoll(buf, len, atMs, rssi, snr);
  const uint32_t now = millis();
  if (lState == L_TX && ev == 1) {
    lState = L_RX;
    lDeadline = now + pnLoraToaMs(sizeof(PnHdr) + sizeof(PnLReply) + PN_MAC_LEN) + 60;
    return;
  }
  if (lState == L_RX) {
    if (ev == 2) {
      PnHdr h; const uint8_t* p;
      if (buf[2] == PN_LREPLY && buf[3] == lBox && pnVerify(buf, len, lChal, h, p) &&
          h.len <= sizeof(PnLReply) && h.len >= PN_LREPLY_MIN) {   // older boxes send shorter replies
        PnLReply r = {}; r.bat_cV = -1; r.batPct = -1; memcpy(&r, p, h.len);
        lState = L_IDLE; lIdleUntil = now + 4;
        onLoraReply(lBox, r, h.seq, rssi, snr);
      }
      return;
    }
    if ((int32_t)(now - lDeadline) > 0) {         // no answer
      boxes[lBox].lNonce = 0;                     // its nonce may have moved on: ask again
      lState = L_IDLE; lIdleUntil = now + 4;
    }
    return;
  }
  if (lState != L_IDLE || (int32_t)(now - lIdleUntil) < 0) return;
  if (loraMode == LORA_OFF) return;
  // Only transmit while the PC is there, or to deliver something (an abort) already queued.
  bool anyCmd = false;
  for (int b = 1; b <= MAX_BOXES; b++) if (wantCmd(b)) { anyCmd = true; break; }
  if (!hostAlive && !anyCmd) return;
  int b = nextIn(rrCmd, wantCmd);
  if (!b) b = nextIn(rrPoll, wantPoll);
  if (!b && loraMode == LORA_AUTO) b = nextIn(rrKeep, wantKeep);
  if (!b && now - lastDiscover >= LORA_DISCOVER_MS) { b = nextIn(rrDisc, wantDisc); lastDiscover = now; }
  if (b) loraStart(b);
}
#else
static void serviceLora() {}
#endif

// ============================== FROM PC =====================================
// ============================== FIRMWARE RELAY (OTA) ========================
// The desktop sends a box's new firmware in blocks over USB; this relays each block to the
// box over ESP-NOW (PN_OTA frames, 200 bytes each), resending until the box confirms it,
// then answers the desktop with where the box is: {"t":"ota","b":N,"op":...,"st":S,"next":X}.
// One box at a time. st: 0 ok, 1..9 the box's own codes (PyroNet.h), 20 not reachable
// on ESP-NOW, 21 no answer, 22 another update is running, 23 bad request.
#include <mbedtls/base64.h>
constexpr int      OTA_BLOCK        = 800;
constexpr uint32_t OTA_DATA_WAIT_MS = 150;
constexpr int      OTA_DATA_TRIES   = 15;
enum OtaPhase : uint8_t { OTA_IDLE = 0, OTA_BEGIN_WAIT, OTA_DATA_SEND, OTA_DATA_WAIT, OTA_END_WAIT };
static struct {
  int      b = 0;                 // box being updated (0 = none)
  OtaPhase phase = OTA_IDLE;
  PnOtaBegin begin = {};
  uint8_t  buf[OTA_BLOCK];
  uint32_t off = 0, len = 0, cursor = 0, boxNext = 0;
  uint32_t sentAt = 0, lastRx = 0;
  uint32_t rewoundTo = 0xFFFFFFFF, rewoundAt = 0;
  int      tries = 0;
} ota;

static void otaReply(int b, const char* op, int st, uint32_t next) {
  char o[96];
  snprintf(o, sizeof(o), "{\"t\":\"ota\",\"b\":%d,\"op\":\"%s\",\"st\":%d,\"next\":%lu}", b, op, st, (unsigned long)next);
  hostLine(o);
}

static bool otaReachable(int b) { return b >= 1 && b <= MAX_BOXES && netLive(boxes[b]) && boxes[b].path == VIA_NET; }

static void otaSendCtl(uint8_t op) {
  if (op == PN_OTA_BEGIN) sendRaw(ota.b, PN_OTA, 0, &ota.begin, sizeof(ota.begin));
  else { uint8_t o = op; sendRaw(ota.b, PN_OTA, 0, &o, 1); }
  ota.sentAt = millis();
}

// One DATA frame from ota.cursor. Returns false if ESP-NOW was busy (try again next pass).
static bool otaSendFrame() {
  const uint32_t end = ota.off + ota.len;
  const uint32_t n = min<uint32_t>(PN_OTA_CHUNK, end - ota.cursor);
  uint8_t f[sizeof(PnOtaData) + PN_OTA_CHUNK];
  PnOtaData d = { PN_OTA_DATA, (uint8_t)(ota.cursor + n >= end ? 1 : 0), ota.cursor };
  memcpy(f, &d, sizeof(d));
  memcpy(f + sizeof(d), ota.buf + (ota.cursor - ota.off), n);
  Box& x = boxes[ota.b];
  if (!pnSend(x.mac, PN_OTA, (uint8_t)ota.b, ++x.txCtr, 0, f, sizeof(d) + n, x.nonce)) return false;
  ota.cursor += n;
  return true;
}

static void otaFinish(const char* op, int st) { otaReply(ota.b, op, st, ota.boxNext); if (st != 0 || strcmp(op, "end") == 0 || strcmp(op, "abort") == 0) ota.b = 0; ota.phase = OTA_IDLE; }

static int hexNib(char c) { return c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1; }

static void onOtaLine(char* p) {
  int b = (int)strtol(p, &p, 10);
  while (*p == ' ') p++;
  if (b < 1 || b > MAX_BOXES) { otaReply(b, "?", 23, 0); return; }
  if (ota.b && ota.b != b) { otaReply(b, "?", 22, 0); return; }
  if (strncmp(p, "ABORT", 5) == 0) {
    ota.b = b;
    if (otaReachable(b)) otaSendCtl(PN_OTA_ABORT);
    otaFinish("abort", 0); return;
  }
  if (!otaReachable(b)) { otaReply(b, "?", 20, 0); ota.b = 0; ota.phase = OTA_IDLE; return; }
  if (ota.phase != OTA_IDLE) { otaReply(b, "?", 22, ota.boxNext); return; }
  if (strncmp(p, "BEGIN ", 6) == 0) {
    char* q = p + 6;
    const uint32_t size = strtoul(q, &q, 10);
    while (*q == ' ') q++;
    if (strlen(q) < 64) { otaReply(b, "begin", 23, 0); return; }
    PnOtaBegin bg = { PN_OTA_BEGIN, size, {0} };
    for (int i = 0; i < 32; i++) {
      const int hi = hexNib(q[2 * i]), lo = hexNib(q[2 * i + 1]);
      if (hi < 0 || lo < 0) { otaReply(b, "begin", 23, 0); return; }
      bg.sha[i] = (uint8_t)(hi << 4 | lo);
    }
    ota.b = b; ota.begin = bg; ota.boxNext = 0; ota.tries = 1; ota.phase = OTA_BEGIN_WAIT;
    otaSendCtl(PN_OTA_BEGIN);
    return;
  }
  if (strncmp(p, "DATA ", 5) == 0 && ota.b == b) {
    char* q = p + 5;
    const uint32_t off = strtoul(q, &q, 10);
    while (*q == ' ') q++;
    size_t n = 0;
    if (mbedtls_base64_decode(ota.buf, sizeof(ota.buf), &n, (const uint8_t*)q, strlen(q)) != 0 || n == 0) { otaReply(b, "data", 23, ota.boxNext); return; }
    ota.off = off; ota.len = n; ota.cursor = max(off, min(ota.boxNext, off + (uint32_t)n)); ota.tries = 1;
    if (ota.cursor >= off + n) ota.cursor = off;      // the box says it has it all: send the last frame again to hear so
    ota.phase = OTA_DATA_SEND;
    return;
  }
  if (strncmp(p, "END", 3) == 0 && ota.b == b) { ota.tries = 1; ota.phase = OTA_END_WAIT; otaSendCtl(PN_OTA_END); return; }
  otaReply(b, "?", 23, ota.boxNext);
}

static void onOtaAck(int b, const PnOtaAck& a) {
  if (b != ota.b) return;
  ota.lastRx = millis();
  ota.boxNext = a.next;
  switch (ota.phase) {
    case OTA_BEGIN_WAIT: if (a.op == PN_OTA_BEGIN) otaFinish("begin", a.status); break;
    case OTA_END_WAIT:   if (a.op == PN_OTA_END)   otaFinish("end", a.status); break;
    case OTA_DATA_SEND:
    case OTA_DATA_WAIT: {
      if (a.op != PN_OTA_DATA) break;
      if (a.status != PN_OTA_OK) { otaFinish("data", a.status); break; }
      const uint32_t end = ota.off + ota.len;
      if (a.next >= end || a.next < ota.off) { otaFinish("data", 0); break; }   // done, or the desktop must resend from `next`
      // A frame was lost: resend from there (once per gap; later frames report the same gap).
      if (a.next < ota.cursor && (a.next != ota.rewoundTo || millis() - ota.rewoundAt > 60)) {
        ota.cursor = a.next; ota.phase = OTA_DATA_SEND; ota.rewoundTo = a.next; ota.rewoundAt = millis();
      }
      break;
    }
    default: break;
  }
}

static void serviceOta() {
  if (!ota.b) return;
  const uint32_t now = millis();
  if (ota.phase != OTA_IDLE && !otaReachable(ota.b)) { otaFinish(ota.phase == OTA_END_WAIT ? "end" : ota.phase == OTA_BEGIN_WAIT ? "begin" : "data", 20); return; }
  switch (ota.phase) {
    case OTA_BEGIN_WAIT:
      if (now - ota.sentAt > 400) { if (++ota.tries > 8) otaFinish("begin", 21); else otaSendCtl(PN_OTA_BEGIN); }
      break;
    case OTA_END_WAIT:
      if (now - ota.sentAt > 2500) { if (++ota.tries > 4) otaFinish("end", 21); else otaSendCtl(PN_OTA_END); }
      break;
    case OTA_DATA_SEND:
      for (int k = 0; k < 2 && ota.cursor < ota.off + ota.len; k++) if (!otaSendFrame()) break;
      if (ota.cursor >= ota.off + ota.len) { ota.phase = OTA_DATA_WAIT; ota.sentAt = now; }
      break;
    case OTA_DATA_WAIT:
      if (now - ota.sentAt > OTA_DATA_WAIT_MS) {
        if (++ota.tries > OTA_DATA_TRIES) { otaFinish("data", 21); break; }
        // No answer: resend from where the box last said it was (or the last frame, to ask again).
        const uint32_t end = ota.off + ota.len;
        ota.cursor = (ota.boxNext >= ota.off && ota.boxNext < end) ? ota.boxNext : (end - min<uint32_t>(ota.len, PN_OTA_CHUNK));
        ota.phase = OTA_DATA_SEND;
      }
      break;
    default:
      if (now - ota.lastRx > 30000 && now - ota.sentAt > 30000) ota.b = 0;   // the desktop went away mid-update
      break;
  }
}

static void onClk(const char* arg) {
  if (strcmp(arg, "STOP") == 0) { clkRun = false; return; }
  const long target = atol(arg);
  lastClkAt = millis();
  if (!clkRun) {
    clkT0us = nowUs() - (int64_t)target * 1000;
    clkRun = true; lastClkErr = 0;
    return;
  }
  const int32_t err = (int32_t)(target - masterMs());
  lastClkErr = err;
  if (err > CLK_JUMP_MS || err < -CLK_JUMP_MS) return;
  int32_t c = err / 2;
  if (c >  CLK_SLEW_MAX_MS) c =  CLK_SLEW_MAX_MS;
  if (c < -CLK_SLEW_MAX_MS) c = -CLK_SLEW_MAX_MS;
  clkT0us -= (int64_t)c * 1000;
}

static void onHostLine(char* s) {
  size_t n = strlen(s);
  while (n && (s[n - 1] == '\r' || s[n - 1] == ' ')) s[--n] = 0;
  if (!n) return;
  if (strcmp(s, "PING") == 0) {
    lastHostPing = millis();
    if (!hostAlive) { hostAlive = true; lastPingFwd = 0; }
    return;
  }
  if (strcmp(s, "INFO") == 0) { report(); return; }
  if (strncmp(s, "CLK ", 4) == 0) { onClk(s + 4); return; }
  if (strcmp(s, "ABORT") == 0) { abortAll("abort_host"); return; }
  if (strncmp(s, "LORA ", 5) == 0) {
    const char* m = s + 5;
    loraMode = strcmp(m, "ON") == 0 ? LORA_ON : strcmp(m, "AUTO") == 0 ? LORA_AUTO : LORA_OFF;
#if !PN_HAS_LORA
    loraMode = LORA_OFF;                         // no LoRa radio on this board
#endif
    hostEvt("lora_mode", (int)loraMode);
    report();
    return;
  }
  if (strncmp(s, "OTA ", 4) == 0) { onOtaLine(s + 4); return; }
  if (s[0] == '@') {
    char* p = s + 1;
    int b = (int)strtol(p, &p, 10);
    uint32_t id = 0;
    if (*p == ':') id = strtoul(p + 1, &p, 10);
    while (*p == ' ') p++;
    if (b < 1 || b > MAX_BOXES || !*p) { hostAck(id, false); return; }
    enqueue(b, p, id);
    return;
  }
}

static void readHost() {
  while (Serial.available()) {
    int c = Serial.read();
    if (c == '\n') { lineBuf[lineLen] = 0; onHostLine(lineBuf); lineLen = 0; }
    else if (lineLen < (int)sizeof(lineBuf) - 1) lineBuf[lineLen++] = (char)c;
    else lineLen = 0;
  }
}

// ============================== ESP-NOW =====================================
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

static void handleHello(const RxItem& it, const PnHdr& h, const uint8_t* p) {
  const int b = h.box;
  if (b < 1 || b > MAX_BOXES || h.len != sizeof(PnHello)) return;
  PnHello hello; memcpy(&hello, p, sizeof(hello));
  Box& x = boxes[b];
  if (netLive(x) && memcmp(x.mac, it.mac, 6) != 0) { hostEvt("box_conflict", b); return; }
  if (netLive(x) && x.nonce == hello.nonce) return;
  if (memcmp(x.mac, it.mac, 6) != 0 && !x.lHeard) { x.lCap = -1; x.info[0] = 0; }   // different board: ask again
  memcpy(x.mac, it.mac, 6);
  pnAddPeer(x.mac);
  x.used = true; x.nonce = hello.nonce; x.rxCtr = 0; x.fw = hello.fw; x.channels = hello.channels;
  x.nrssi = it.rssi;
  PnJoin j = { myNonce };
  sendRaw(b, PN_JOIN, 0, &j, sizeof(j));
}

static void processRadio() {
  RxItem it;
  while (xQueueReceive(rxQueue, &it, 0) == pdTRUE) {
    PnHdr h; const uint8_t* p;
    if (it.len >= (int)sizeof(PnHdr) && it.data[2] == PN_HELLO) {
      if (pnVerify(it.data, it.len, 0, h, p)) handleHello(it, h, p);
      continue;
    }
    if (!pnVerify(it.data, it.len, myNonce, h, p)) continue;
    const int b = h.box;
    if (b < 1 || b > MAX_BOXES) continue;
    Box& x = boxes[b];
    if (!x.used || memcmp(x.mac, it.mac, 6) != 0 || h.ctr <= x.rxCtr) continue;
    const bool wasLive = boxLive(x);
    x.rxCtr = h.ctr; x.netLastRx = it.atMs; x.nrssi = it.rssi;
    x.nrssiAvg = x.nrssiAvg * 0.8f + it.rssi * 0.2f;
    if (!wasLive && !x.reported) { x.reported = true; hostEvt("box_join", b); }
    if (h.type == PN_OTA_ACK) {
      if (h.len == sizeof(PnOtaAck)) { PnOtaAck a; memcpy(&a, p, sizeof(a)); onOtaAck(b, a); }
    } else if (h.type == PN_ACK) {
      if (x.qCount && x.q[x.qHead].seq == h.seq) popHead(b, true);
    } else if (h.type == PN_TEXT) {
      if (h.seq) sendRaw(b, PN_ACK, h.seq, nullptr, 0);
      if (h.len > 10 && memcmp(p, "{\"t\":\"info\"", 11) == 0) {
        const int n = h.len < (int)sizeof(x.info) - 1 ? h.len : (int)sizeof(x.info) - 1;
        memcpy(x.info, p, n); x.info[n] = 0;
        const char* lc = strstr(x.info, "\"lora\":");
        if (lc) x.lCap = lc[7] == '1' ? 1 : 0;
      }
      if (x.path == VIA_LORA) continue;          // LoRa is reporting this box; avoid two voices
      char out[PN_MAX_PAY + 8];
      int n = snprintf(out, sizeof(out), "@%d ", b);
      memcpy(out + n, p, h.len); out[n + h.len] = 0;
      hostLine(out);
    }
  }
}

static void serviceBoxes() {
  const uint32_t now = millis();
  for (int b = 1; b <= MAX_BOXES; b++) {
    Box& x = boxes[b];
    if (x.reported && !boxLive(x)) {
      x.reported = false; flushQueue(b); x.lHave = false; hostEvt("box_lost", b);
      continue;
    }
    if (x.path == VIA_LORA && x.info[0] && boxLive(x) && now - x.infoSent >= 3000) { x.infoSent = now; char o[216]; snprintf(o, sizeof(o), "@%d %s", b, x.info); hostLine(o); }
    if (x.path == VIA_NET && netLive(x) && x.qCount && now - x.sentAt >= RETRY_MS) {
      if (x.tries >= RETRY_MAX) {
        // ESP-NOW can't get it through. With the LoRa backup on, hand it to LoRa instead of failing.
        if (loraMode == LORA_AUTO && loraLive(x)) setPath(b, VIA_LORA, "lost");
        else popHead(b, false);
      } else sendHeadNet(b);
    }
    // a LoRa-path command that never gets answered fails after ~3 s, like the ESP-NOW retries
    if (x.path == VIA_LORA && x.qCount) {
      if (!x.sentAt) x.sentAt = now;
      if (now - x.sentAt > 3000) { popHead(b, false); x.sentAt = now; }
    }
  }
}

// ============================== DISPLAY =====================================
#if HAS_OLED
#include <Wire.h>
#include <U8g2lib.h>
static U8G2_SSD1306_128X64_NONAME_F_HW_I2C oled(U8G2_R0, RST_OLED, SCL_OLED, SDA_OLED);
static uint32_t lastDraw = 0;
static uint32_t bootAnimAt = 0;
constexpr uint32_t BOOT_ANIM_MS = 2400;

// ---- 8x8 status icons ('#' = lit), shown only while true
static const char* const ICON_PC[8]    = { "########", "#......#", "#......#", "#......#", "########", "...##...", "..####..", "........" };
static const char* const ICON_LORA[8]  = { ".#...#..", "#..#..#.", "#.###.#.", ".#.#.#..", "...#....", "...#....", "...#....", "..###..." };
static const char* const ICON_SYNC[8]  = { "..####..", ".#....#.", "#...#..#", "#...#..#", "#..##..#", "#......#", ".#....#.", "..####.." };
static const char* const ICON_BOX[8]   = { "........", "########", "#......#", "#.#..#.#", "#......#", "#......#", "########", "........" };

static void drawIcon(int x, int y, const char* const* rows) {
  for (int r = 0; r < 8; r++) for (int c = 0; c < 8 && rows[r][c]; c++) if (rows[r][c] == '#') oled.drawPixel(x + c, y + r);
}

static void drawBars(int x, int y, int rssi) {
  const int n = rssi > -60 ? 4 : rssi > -70 ? 3 : rssi > -80 ? 2 : 1;
  for (int i = 0; i < 4; i++) {
    const int h = 2 + i * 2;
    if (i < n) oled.drawBox(x + i * 2, y + 8 - h, 1, h); else oled.drawPixel(x + i * 2, y + 7);
  }
}

static void drawBootAnim(uint32_t t) {
  const int cx = 64, cy = 22;
  if (t < 650) {
    const int y = 63 - (int)(t * (63 - cy) / 650);
    oled.drawBox(cx - 1, y - 1, 2, 3);
    for (int k = 1; k < 6; k++) if ((t / 40 + k) % 2) oled.drawPixel(cx + ((k * 7) % 3) - 1, y + 3 + k * 3);
    return;
  }
  const uint32_t b = t - 650;
  if (b < 1100) {
    const float r = 4 + b * 0.034f;
    const float sag = b * b * 0.000006f;
    for (int i = 0; i < 16; i++) {
      const float a = i * 0.3927f;
      const float x1 = cx + cosf(a) * r, y1 = cy + sinf(a) * r + sag;
      const float x0 = cx + cosf(a) * r * 0.55f, y0 = cy + sinf(a) * r * 0.55f + sag * 0.5f;
      if (b < 700) oled.drawLine((int)x0, (int)y0, (int)x1, (int)y1);
      else if ((i + b / 60) % 3) oled.drawPixel((int)x1, (int)y1);
    }
    if (b < 120) oled.drawDisc(cx, cy, 5 - b / 30);
  }
  if (t > 1450) {
    oled.setFont(u8g2_font_helvB14_tr);
    const char* n = "PyroLink";
    oled.drawStr((128 - oled.getStrWidth(n)) / 2, t > 1750 ? 30 : 30 + (int)(1750 - t) / 10, n);
    if (t > 1700) {
      oled.setFont(u8g2_font_6x10_tr);
      char l[32]; snprintf(l, sizeof(l), "fw %s  Wi-Fi ch%d", FW_RELEASE, PN_WIFI_CHANNEL);
      oled.drawStr((128 - oled.getStrWidth(l)) / 2, 46, l);
      oled.drawStr((128 - oled.getStrWidth("PRG = ABORT ALL")) / 2, 58, "PRG = ABORT ALL");
    }
  }
}

static void displayBegin() {
  pinMode(Vext, OUTPUT); digitalWrite(Vext, LOW); delay(50);
  oled.begin(); oled.setBusClock(400000);
  bootAnimAt = millis();
  oled.clearBuffer(); drawBootAnim(0); oled.sendBuffer();
}

/** Top line: icons on the left (PC, LoRa, show clock), box count + radio channel on the right. */
static void drawStatusBar(int live) {
  int x = 0;
  if (hostAlive) { drawIcon(x, 1, ICON_PC); x += 9; }
  if (loraMode != LORA_OFF && ((loraMode == LORA_ON) || (millis() / 600) % 4)) { drawIcon(x, 1, ICON_LORA); x += 9; }
  if (clkRun) { drawIcon(x, 1, ICON_SYNC); x += 9; }
  oled.setFont(u8g2_font_5x7_tr);
  char t[16]; snprintf(t, sizeof(t), "%d  ch%d", live, PN_WIFI_CHANNEL);
  const int tw = oled.getStrWidth(t);
  drawIcon(128 - tw - 10, 1, ICON_BOX);
  oled.drawStr(128 - tw, 8, t);
  oled.drawHLine(0, 10, 128);
}

static void displayUpdate() {
  const uint32_t now = millis();
  const bool anim = now - bootAnimAt < BOOT_ANIM_MS && !clkRun;
  if (now - lastDraw < (anim ? 30 : 200)) return;
  lastDraw = now;
  oled.clearBuffer();
  if (anim) { drawBootAnim(now - bootAnimAt); oled.sendBuffer(); return; }
  int live = 0;
  for (int b = 1; b <= MAX_BOXES; b++) if (boxLive(boxes[b])) live++;
  drawStatusBar(live);
  char l[32];
  int top;
  if (clkRun) {
    const long t = masterMs();
    if (t < 0) snprintf(l, sizeof(l), "T-%ld", (-t + 999) / 1000);
    else       snprintf(l, sizeof(l), "T+%ld.%ld", t / 1000, (t % 1000) / 100);
    oled.setFont(u8g2_font_logisoso18_tr);
    oled.drawStr((128 - oled.getStrWidth(l)) / 2, 32, l);
    oled.setFont(u8g2_font_6x10_tr);
    snprintf(l, sizeof(l), "music %+ldms", (long)lastClkErr);
    oled.drawStr((128 - oled.getStrWidth(l)) / 2, 63, l);
    top = 36;
  } else {
    oled.setFont(u8g2_font_helvB12_tr);
    const char* w = hostAlive ? "READY" : "NO PC";
    oled.drawStr((128 - oled.getStrWidth(w)) / 2, 27, w);
    top = 31;
  }
  // boxes: number, then signal bars (ESP-NOW) or the LoRa antenna, two columns
  oled.setFont(u8g2_font_6x10_tr);
  int slot = 0;
  const int maxSlots = clkRun ? 2 : 6;                  // during a show: one row under the clock
  for (int b = 1; b <= MAX_BOXES && slot < maxSlots; b++) {
    const Box& x = boxes[b];
    if (!boxLive(x)) continue;
    const int cx = (slot % 2) * 64, cy = top + (slot / 2) * 10;
    if (clkRun && slot / 2 > 0) break;
    snprintf(l, sizeof(l), "B%d", b);
    oled.drawStr(cx, cy + 8, l);
    const int ix = cx + oled.getStrWidth(l) + 3;
    if (x.path == VIA_LORA) { drawIcon(ix, cy, ICON_LORA); snprintf(l, sizeof(l), "%d", x.lrssi); }
    else { drawBars(ix, cy, (int)x.nrssiAvg); snprintf(l, sizeof(l), "%d", (int)x.nrssiAvg); }
    oled.drawStr(ix + 11, cy + 8, l);
    slot++;
  }
  if (!live && !clkRun) {
    const char* m = "No boxes heard yet";
    oled.drawStr((128 - oled.getStrWidth(m)) / 2, 45, m);
  } else if (slot < live && !clkRun) {
    snprintf(l, sizeof(l), "+%d more", live - slot);
    oled.drawStr(128 - oled.getStrWidth(l), 63, l);
  }
  oled.sendBuffer();
}
#else
static void displayBegin() {}
static void displayUpdate() {}
#endif

// ============================== SETUP / LOOP ================================
void setup() {
  Serial.setRxBufferSize(4096);
  Serial.begin(SERIAL_BAUD);
  pinMode(PIN_ABORT, INPUT_PULLUP);
  pinMode(PIN_LED, OUTPUT); digitalWrite(PIN_LED, LOW);
  displayBegin();
  rxQueue = xQueueCreate(24, sizeof(RxItem));
  myNonce = pnNewNonce();
  if (!pnBegin()) hostLine("{\"t\":\"evt\",\"evt\":\"radio_failed\",\"b\":0}");
  esp_now_register_recv_cb(onRecv);
#if PN_HAS_LORA
  // Listening only; nothing is transmitted on LoRa until the app turns the backup on.
  if (!pnLoraBegin()) hostLine("{\"t\":\"evt\",\"evt\":\"lora_failed\",\"b\":0}");
#endif
  esp_task_wdt_config_t cfg = { .timeout_ms = 5000, .idle_core_mask = 0, .trigger_panic = true };
  esp_task_wdt_reconfigure(&cfg);
  esp_task_wdt_add(NULL);
  hostLine("{\"t\":\"evt\",\"evt\":\"link_boot\",\"b\":0}");
}

void loop() {
  esp_task_wdt_reset();
  const uint32_t now = millis();

  readHost();
  processRadio();
  serviceLora();

  // Fresh millis(), not `now`: readHost() may have set these after `now` was read, and the
  // unsigned difference would wrap and tell every box the computer is gone.
  if (hostAlive && millis() - lastHostPing > HOST_TIMEOUT_MS) {
    hostAlive = false;
    clkRun = false;
    broadcastCmd("LOST", true);                // ESP-NOW boxes now; LoRa boxes stop hearing polls
  }
  if (hostAlive && now - lastPingFwd >= PING_FWD_MS) { lastPingFwd = now; broadcastCmd("PING", true); }

  static uint32_t downSince = 0; static bool fired = false;
  if (digitalRead(PIN_ABORT) == LOW) {
    if (!downSince) downSince = now;
    if (!fired && now - downSince > 50) { fired = true; abortAll("abort_button"); }
  } else { downSince = 0; fired = false; }

  if (clkRun && millis() - lastClkAt > CLK_STALE_MS) lastClkErr = 0;

  if (now - lastBeacon >= (clkRun ? BEACON_RUN_MS : BEACON_IDLE_MS)) { lastBeacon = now; sendBeacons(); }
  updatePaths();
  serviceBoxes();
  serviceOta();
  if (now - lastReport >= REPORT_MS) { lastReport = now; report(); }

  digitalWrite(PIN_LED, clkRun ? ((now / 100) % 2) : (hostAlive ? HIGH : ((now / 1000) % 2)));
  displayUpdate();
  delay(1);
}
