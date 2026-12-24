/*
 * PyroNet.h — shared 2.4 GHz link between the PyroLink USB radio and the igniter boxes.
 * -----------------------------------------------------------------------------
 * IDENTICAL COPY in firmware-link/PyroLink/ and firmware-v4/PyroIgniter/.
 * If you change it, copy it to both folders and re-flash every board.
 *
 * Transport: ESP-NOW (Wi-Fi radio, no access point, ~1 ms latency) on a fixed
 * Wi-Fi channel. Every frame is authenticated with HMAC-SHA256 (truncated to
 * 12 bytes) keyed by PN_KEY and bound to the RECEIVER's random session nonce,
 * plus a strictly increasing counter, so frames can't be forged, and frames
 * recorded earlier can't be replayed (old nonce / old counter = dropped).
 *
 * Pairing is automatic: a box that isn't linked broadcasts HELLO{its nonce}.
 * The link answers JOIN{its own nonce}. From then on:
 *   link -> box : TEXT (the v3 command text, e.g. "SHOW ADD 3 1500"), BEACON
 *   box -> link : TEXT (the v3 JSON status/events), ACK
 * TEXT frames with seq != 0 are acknowledged and retried until acknowledged.
 */
#pragma once
#include <Arduino.h>
#include <WiFi.h>
#include <esp_wifi.h>
#include <esp_now.h>
#include <esp_random.h>
#include <mbedtls/md.h>

// ============================== NETWORK CONFIG ==============================
// The desktop app's firmware updater writes PyroConfig.h next to the sketch with the
// settings it keeps for you (network key, Wi-Fi channel, box number, passkey). Without
// that file (Arduino IDE builds) the defaults below are used.
#if __has_include("PyroConfig.h")
#include "PyroConfig.h"
#endif
// !!! CHANGE PN_KEY (any 32 random bytes) before use — same on every board !!!
#ifdef PYRO_NET_KEY
static const uint8_t PN_KEY[32] = PYRO_NET_KEY;
#else
static const uint8_t PN_KEY[32] = {
  0x3a, 0x91, 0x5c, 0x07, 0xe2, 0x4f, 0xb8, 0x16, 0xd3, 0x6a, 0x29, 0xf0, 0x85, 0x1e, 0xc7, 0x52,
  0x9b, 0x04, 0x6d, 0xe8, 0x31, 0xaf, 0x72, 0x5b, 0xc0, 0x17, 0x8e, 0x43, 0xfa, 0x26, 0xb9, 0x60 };
#endif
#ifdef PYRO_WIFI_CHANNEL
constexpr uint8_t PN_WIFI_CHANNEL = PYRO_WIFI_CHANNEL;
#else
constexpr uint8_t PN_WIFI_CHANNEL = 6;     // 1..13, same on every board. Pick a quiet one.
#endif
constexpr bool    PN_LONG_RANGE   = false; // true = Espressif LR mode (more range, every board must match)

// ============================== FRAME FORMAT ================================
constexpr uint8_t PN_MAGIC = 0xB7;
constexpr uint8_t PN_VER   = 1;
enum : uint8_t { PN_HELLO = 1, PN_JOIN = 2, PN_TEXT = 3, PN_BEACON = 4, PN_ACK = 5, PN_OTA = 6, PN_OTA_ACK = 7 };

struct __attribute__((packed)) PnHdr {
  uint8_t  magic, ver, type, box;   // box = the box's number (1..99) in both directions
  uint32_t ctr;                     // strictly increasing per sender per link
  uint16_t seq;                     // TEXT: 0 = no ack wanted; ACK: seq being acknowledged
  uint8_t  len;                     // payload bytes
};
constexpr int PN_MAC_LEN  = 12;
constexpr int PN_MAX_PAY  = 250 - (int)sizeof(PnHdr) - PN_MAC_LEN;   // 227 bytes

struct __attribute__((packed)) PnHello  { uint32_t nonce; uint8_t fw; uint8_t channels; };
struct __attribute__((packed)) PnJoin   { uint32_t nonce; };
struct __attribute__((packed)) PnBeacon { uint8_t running; int32_t masterMs; uint8_t hostAlive; };

// ---- Firmware update over the air (box 4.7+, PyroLink 1.5+). Same authenticated session as TEXT.
// link -> box: PN_OTA { op, ... }   box -> link: PN_OTA_ACK { op, status, next }
// The box takes bytes strictly in order: DATA at `next` is written, anything else is ignored
// and answered with `next` so the link resends from there.
enum : uint8_t { PN_OTA_BEGIN = 1, PN_OTA_DATA = 2, PN_OTA_END = 3, PN_OTA_ABORT = 4 };
enum : uint8_t {
  PN_OTA_OK = 0, PN_OTA_NOT_SAFE = 1, PN_OTA_KEY_IN = 2, PN_OTA_NO_ROOM = 3, PN_OTA_FLASH = 4,
  PN_OTA_BAD_HASH = 5, PN_OTA_WRONG_BOX = 6, PN_OTA_BAD_IMAGE = 7, PN_OTA_NO_SESSION = 8, PN_OTA_SHORT = 9 };
struct __attribute__((packed)) PnOtaBegin { uint8_t op; uint32_t size; uint8_t sha[32]; };
struct __attribute__((packed)) PnOtaData  { uint8_t op; uint8_t ackNow; uint32_t off; };   // + up to PN_OTA_CHUNK bytes
struct __attribute__((packed)) PnOtaAck   { uint8_t op; uint8_t status; uint32_t next; };
constexpr int PN_OTA_CHUNK = 200;          // bytes per DATA frame (fits PN_MAX_PAY with the header)

static const uint8_t PN_BROADCAST[6] = {0xFF, 0xFF, 0xFF, 0xFF, 0xFF, 0xFF};

// HMAC-SHA256(PN_KEY, nonce || frame-without-mac), truncated.
static void pnMac(uint32_t nonce, const uint8_t* data, size_t len, uint8_t out[PN_MAC_LEN]) {
  uint8_t full[32];
  mbedtls_md_context_t ctx;
  mbedtls_md_init(&ctx);
  mbedtls_md_setup(&ctx, mbedtls_md_info_from_type(MBEDTLS_MD_SHA256), 1);
  mbedtls_md_hmac_starts(&ctx, PN_KEY, sizeof(PN_KEY));
  mbedtls_md_hmac_update(&ctx, (const uint8_t*)&nonce, 4);
  mbedtls_md_hmac_update(&ctx, data, len);
  mbedtls_md_hmac_finish(&ctx, full);
  mbedtls_md_free(&ctx);
  memcpy(out, full, PN_MAC_LEN);
}

// Builds one authenticated frame into buf (>= 250 bytes). Returns its length, 0 if too long.
static int pnBuild(uint8_t* buf, uint8_t type, uint8_t box, uint32_t ctr, uint16_t seq,
                   const void* payload, uint8_t len, uint32_t receiverNonce) {
  if (len > PN_MAX_PAY) return 0;
  PnHdr h = { PN_MAGIC, PN_VER, type, box, ctr, seq, len };
  memcpy(buf, &h, sizeof(h));
  if (len) memcpy(buf + sizeof(h), payload, len);
  pnMac(receiverNonce, buf, sizeof(h) + len, buf + sizeof(h) + len);
  return sizeof(h) + len + PN_MAC_LEN;
}

// Builds and sends one frame over ESP-NOW. Returns true if ESP-NOW accepted it.
static bool pnSend(const uint8_t* dest, uint8_t type, uint8_t box, uint32_t ctr, uint16_t seq,
                   const void* payload, uint8_t len, uint32_t receiverNonce) {
  uint8_t buf[250];
  const int n = pnBuild(buf, type, box, ctr, seq, payload, len, receiverNonce);
  return n > 0 && esp_now_send(dest, buf, n) == ESP_OK;
}

// Checks shape + MAC. On success fills hdr and points payload into data.
static bool pnVerify(const uint8_t* data, int len, uint32_t myNonce, PnHdr& hdr, const uint8_t*& payload) {
  if (len < (int)sizeof(PnHdr) + PN_MAC_LEN) return false;
  memcpy(&hdr, data, sizeof(hdr));
  if (hdr.magic != PN_MAGIC || hdr.ver != PN_VER) return false;
  if ((int)sizeof(PnHdr) + hdr.len + PN_MAC_LEN != len) return false;
  uint8_t mac[PN_MAC_LEN];
  pnMac(myNonce, data, sizeof(hdr) + hdr.len, mac);
  uint8_t diff = 0;
  for (int i = 0; i < PN_MAC_LEN; i++) diff |= mac[i] ^ data[sizeof(hdr) + hdr.len + i];
  if (diff) return false;
  payload = data + sizeof(hdr);
  return true;
}

static uint32_t pnNewNonce() { uint32_t n; do { n = esp_random(); } while (n == 0); return n; }

static bool pnAddPeer(const uint8_t* mac) {
  if (esp_now_is_peer_exist(mac)) return true;
  esp_now_peer_info_t p = {};
  memcpy(p.peer_addr, mac, 6);
  p.channel = PN_WIFI_CHANNEL;
  p.ifidx = WIFI_IF_STA;
  p.encrypt = false;          // authenticity comes from the HMAC above (no 7-peer limit)
  return esp_now_add_peer(&p) == ESP_OK;
}

// Radio up on the fixed channel. Works alongside BLE on the boxes (Wi-Fi/BLE coexistence).
// sharesWithBle: the boxes also run Bluetooth for the phone. Espressif's coexistence
// scheduler needs Wi-Fi modem sleep on for that; with power save forced off, a busy
// ESP-NOW link (a PyroLink plugged in) starves Bluetooth and phones drop or re-pair.
// We never join an access point, so modem sleep adds no ESP-NOW receive delay here.
static bool pnBegin(bool sharesWithBle = false) {
  WiFi.persistent(false);                        // keep Wi-Fi settings out of flash (NVS also holds the Bluetooth pairings)
  WiFi.mode(WIFI_STA);
  WiFi.disconnect();
  esp_wifi_set_ps(sharesWithBle ? WIFI_PS_MIN_MODEM : WIFI_PS_NONE);
  if (PN_LONG_RANGE) esp_wifi_set_protocol(WIFI_IF_STA, WIFI_PROTOCOL_LR);
  esp_wifi_set_channel(PN_WIFI_CHANNEL, WIFI_SECOND_CHAN_NONE);
  esp_wifi_set_max_tx_power(80);                 // 20 dBm
  if (esp_now_init() != ESP_OK) return false;
  return pnAddPeer(PN_BROADCAST);
}

// CRC-32 (IEEE) over the sorted cue list "ch@ms;" text — the PC app computes the same.
static uint32_t pnCrc32(const uint8_t* d, size_t n, uint32_t crc = 0) {
  crc = ~crc;
  while (n--) { crc ^= *d++; for (int k = 0; k < 8; k++) crc = (crc >> 1) ^ (0xEDB88320u & (0u - (crc & 1u))); }
  return ~crc;
}

// ============================== LoRa BACKUP PATH ============================
/*
 * Heltec WiFi LoRa 32 V3 only (SX1262, 915 MHz). When a box's ESP-NOW link drops or
 * gets weak, the PyroLink talks to that box over LoRa instead. The same v3 command
 * text goes over the air; the box answers every request with a compact binary
 * status (PnLReply) that the PyroLink turns back into the v3 JSON the app reads.
 *
 * Polled, half-duplex: only the PyroLink starts an exchange.
 *   PyroLink -> box  LHELLO {chal}                    MAC key only (gets the box's nonce)
 *   PyroLink -> box  LREQ   {chal, clock, [command]}  MAC'd with the box's CURRENT nonce
 *   box -> PyroLink  LREPLY {nextNonce, status}       MAC'd with chal
 * The box draws a new nonce for every reply, so every request can be used once only
 * (no replays). Commands keep the same sequence number on both radios, so a command
 * that moved from ESP-NOW to LoRa mid-delivery is never run twice.
 *
 * !!! Every board must have its 915 MHz antenna attached before LoRa is turned on. !!!
 */
#if defined(ARDUINO_HELTEC_WIFI_LORA_32_V3)
#define PN_HAS_LORA 1
#else
#define PN_HAS_LORA 0
#endif

#if PN_HAS_LORA
#define PN_HW_NAME "heltec_v3"
#else
#define PN_HW_NAME "devkit"
#endif

constexpr uint32_t PN_LORA_FREQ_HZ   = 915000000;   // US 902–928 MHz band
constexpr uint32_t PN_LORA_BW_HZ     = 500000;      // 500 kHz: digital-modulation rules (FCC 15.247)
constexpr uint8_t  PN_LORA_SF        = 8;           // 7 = faster, 9/10 = more range (all boards must match)
constexpr uint8_t  PN_LORA_CR        = 5;           // coding rate 4/5
constexpr uint8_t  PN_LORA_SYNC      = 0x12;        // private network
constexpr int8_t   PN_LORA_POWER_DBM = 20;          // 100 mW

enum : uint8_t { PN_LHELLO = 6, PN_LREQ = 7, PN_LREPLY = 8 };

struct __attribute__((packed)) PnLReq {          // + up to 63 bytes of command text
  uint32_t chal; int32_t masterMs; uint8_t running; uint8_t hostAlive;
};

struct __attribute__((packed)) PnLReply {
  uint32_t nextNonce;
  uint16_t seqDone;     // last command sequence the box has run
  uint8_t  result;      // reason code of that command (0 = ok)
  uint8_t  state;       // 0 SAFE, 1 ARMED, 2 COUNTDOWN, 3 SHOW
  uint8_t  flags;       // bit0 key in, bit1 show loaded, bit2 phone connected, bit3 test mode, bit4 key-on check running
  uint8_t  ch;
  uint16_t vbat_cV;
  uint16_t cont, fired, missing;
  uint16_t armLeftS;
  uint8_t  own, fw;
  uint32_t token;       // arm token while armed by the desktop, else 0
  uint8_t  disarmCode;  // why it last disarmed
  uint8_t  showN, next, q;
  uint32_t showDur, crc;
  int32_t  showMs;
  int16_t  sy;
  uint16_t pfOpen;      // post-fire check: channels that lost continuity after firing (confirmed)
  uint16_t pfStuck;     // post-fire check: channels that still had continuity after firing
  int16_t  bat_cV;      // firing battery in 0.01 V (box 4.3+); -1 = can't tell
  int8_t   batPct;      // its charge %, -1 = can't tell
};
constexpr size_t PN_LREPLY_MIN = sizeof(PnLReply) - 7;   // box 4.1 replies (no post-fire masks, no battery)

// Reason / disarm codes (index = code). Unknown reasons map to "other".
static const char* const PN_REASONS[] = {
  "", "boot_holdoff", "not_safe_state", "not_connected", "key_off", "no_continuity", "bad_token",
  "not_armed", "bad_channel", "already_firing", "bad_fire", "unknown_command", "other_controller",
  "bad_countdown", "no_show_loaded", "bad_start", "bad_cue", "cue_too_late", "show_full",
  "channel_reused", "count_mismatch", "unknown_show_command", "bad_cd", "missing",
  "user", "user_abort", "heartbeat", "timeout", "link_lost", "disconnected", "show_complete",
  "match_detected", "test_mode", "checking", "fire_check",
  "charging", "wrong_board", "other" };   // new names go before "other" so older builds still decode them as "other"
constexpr uint8_t PN_REASON_COUNT = sizeof(PN_REASONS) / sizeof(PN_REASONS[0]);
static uint8_t pnReasonCode(const char* r) {
  for (uint8_t i = 1; i < PN_REASON_COUNT; i++) if (strcmp(r, PN_REASONS[i]) == 0) return i;
  return PN_REASON_COUNT - 1;
}
static const char* pnReasonName(uint8_t c) { return c < PN_REASON_COUNT ? PN_REASONS[c] : "other"; }

#if PN_HAS_LORA
#include <SPI.h>
#include <RadioLib.h>
// Heltec V3 SX1262 wiring: NSS 8, SCK 9, MOSI 10, MISO 11, RST 12, BUSY 13, DIO1 14.
static SPIClass pnLoraSpi(FSPI);
static SX1262   pnRadio = new Module(8, 14, 12, 13, pnLoraSpi);
static volatile bool     pnLoraIrq   = false;
static volatile uint32_t pnLoraIrqMs = 0;
static bool pnLoraOk = false, pnLoraTxBusy = false;
static void IRAM_ATTR pnLoraIsr() { pnLoraIrq = true; pnLoraIrqMs = millis(); }

static bool pnLoraBegin() {
  pnLoraSpi.begin(9, 11, 10, 8);
  pnRadio.tcxoVoltage = Voltage1V8;                 // Heltec V3: 1.8 V TCXO on DIO3
  ConfigLoRa_t c;
  c.frequency = PN_LORA_FREQ_HZ; c.bandwidth = PN_LORA_BW_HZ; c.spreadingFactor = PN_LORA_SF;
  c.codingRate = PN_LORA_CR; c.syncWord = PN_LORA_SYNC; c.power = PN_LORA_POWER_DBM; c.preambleLength = 8;
  if (pnRadio.begin(c) != RADIOLIB_ERR_NONE) return false;
  pnRadio.setCurrentLimit(140);
  pnRadio.setCRC(2);
  pnRadio.setDio1Action(pnLoraIsr);
  pnRadio.startReceive();
  pnLoraOk = true;
  return true;
}

// Milliseconds a frame of `len` bytes spends on the air.
static uint32_t pnLoraToaMs(size_t len) { return (pnRadio.getTimeOnAir(len) + 999) / 1000; }

static bool pnLoraSend(const uint8_t* buf, int len) {
  if (!pnLoraOk || len <= 0) return false;
  pnLoraIrq = false;
  pnLoraTxBusy = true;
  if (pnRadio.startTransmit(buf, len) != RADIOLIB_ERR_NONE) { pnLoraTxBusy = false; pnRadio.startReceive(); return false; }
  return true;
}

/* Call often. Returns: 0 nothing, 1 a transmit finished (radio is listening again),
 * 2 a packet arrived (copied to buf/len, atMs = when it finished arriving). */
static int pnLoraPoll(uint8_t* buf, int& len, uint32_t& atMs, int8_t& rssi, int8_t& snr) {
  if (!pnLoraOk || !pnLoraIrq) return 0;
  pnLoraIrq = false;
  if (pnLoraTxBusy) { pnRadio.finishTransmit(); pnLoraTxBusy = false; pnRadio.startReceive(); return 1; }
  atMs = pnLoraIrqMs;
  size_t n = pnRadio.getPacketLength();
  int st = (n > 0 && n <= 250) ? pnRadio.readData(buf, n) : -1;
  rssi = (int8_t)pnRadio.getRSSI(); snr = (int8_t)pnRadio.getSNR();
  pnRadio.startReceive();
  if (st != RADIOLIB_ERR_NONE) return 0;
  len = (int)n;
  return 2;
}
#endif
#if !PN_HAS_LORA
static const bool pnLoraOk = false;   // no LoRa radio on this board
#endif
