// Host test for the box OTA receiver + PyroLink OTA relay (see build.sh).
#include <cstdio>
#include <cstdint>
#include <cstring>
#include <cstdlib>
#include <string>
#include <vector>
#include <deque>
#include <algorithm>
#include <mbedtls/sha256.h>
#include <mbedtls/base64.h>
using std::min; using std::max;

static uint32_t g_ms = 1000;
static uint32_t millis() { return g_ms; }
static void delay(int) {}
static double g_loss = 0.0;
static bool lost() { return g_loss > 0 && (rand() / (double)RAND_MAX) < g_loss; }
struct Frame { uint8_t type; std::vector<uint8_t> p; };
static std::deque<Frame> toBox, toLink;

enum : uint8_t { PN_OTA = 6, PN_OTA_ACK = 7 };
#include "net.inc"

// ------------------------------------------------------------------ the box
namespace box {
  enum class State { SAFE, ARMED };
  static State state = State::SAFE;
  static bool chkActive = false, testMode = false, keyOn = false, linked = true, bleConnected = false, blePaired = false;
  static uint8_t condMac[6]; static uint32_t txCtr = 0, condNonce = 0, selMask = 0;
  constexpr uint8_t BOX_NUMBER = 3;
  #define FW_RELEASE "4.7.0"
  static const char PYRO_ID[] = "\x02PYRO-ID;box=3;hw=devkit;\x03";
  static void readKey() {}
  static void allOutputsOff() {}
  static void esp_restart() { std::printf("  box: restart\n"); }
  static void esp_task_wdt_reset() {}
  static std::vector<std::string> notes;
  static void lcdNote(const char* a, const char* b) { notes.push_back(std::string(a) + b); }
  static void sendEvent(const char* e, const char* = nullptr, const char* v = nullptr) { std::printf("  box evt %s %s\n", e, v ? v : ""); }
  static bool pnSend(const uint8_t*, uint8_t type, uint8_t, uint32_t, uint16_t, const void* p, uint8_t len, uint32_t) {
    if (!lost()) toLink.push_back({type, std::vector<uint8_t>((const uint8_t*)p, (const uint8_t*)p + len)}); return true;
  }
  // fake flash
  typedef int esp_err_t; typedef uint32_t esp_ota_handle_t; enum { ESP_OK = 0, ESP_FAIL = -1 };
  struct esp_partition_t { uint32_t size; };
  static esp_partition_t slot = { 0x1E0000 };
  static std::vector<uint8_t> flash; static bool bootSet = false; static int otaOpen = 0;
  #define OTA_WITH_SEQUENTIAL_WRITES 0xfffffffe
  static const esp_partition_t* esp_ota_get_next_update_partition(void*) { return &slot; }
  static esp_err_t esp_ota_begin(const esp_partition_t*, uint32_t, esp_ota_handle_t* h) { flash.clear(); *h = 1; otaOpen++; return ESP_OK; }
  static esp_err_t esp_ota_write(esp_ota_handle_t, const void* d, size_t n) { flash.insert(flash.end(), (const uint8_t*)d, (const uint8_t*)d + n); return ESP_OK; }
  static esp_err_t esp_ota_end(esp_ota_handle_t) { otaOpen--; return !flash.empty() && flash[0] == 0xE9 ? ESP_OK : ESP_FAIL; }
  static esp_err_t esp_ota_abort(esp_ota_handle_t) { otaOpen--; return ESP_OK; }
  static esp_err_t esp_ota_set_boot_partition(const esp_partition_t*) { bootSet = true; return ESP_OK; }
  static void esp_ota_mark_app_valid_cancel_rollback() {}
  static void esp_ota_mark_app_invalid_rollback_and_reboot() {}
  static bool otaActive = false, otaPendingVerify = false;
  static bool desktopLinked() { return linked; }
  #define verifyRollbackLater verifyRollbackLater_box
  #include "box.inc"
  #undef verifyRollbackLater
}

// ------------------------------------------------------------------ the PyroLink
namespace lnk {
  constexpr int MAX_BOXES = 16;
  enum Path { VIA_NET, VIA_LORA };
  struct Box { bool used = true; uint8_t mac[6] = {0}; uint32_t txCtr = 0, nonce = 0; Path path = VIA_NET; };
  static Box boxes[MAX_BOXES + 1];
  static bool netLive(const Box& x) { return x.used; }
  static std::vector<std::string> host;
  static void hostLine(const char* s) { host.push_back(s); }
  static bool pnSend(const uint8_t*, uint8_t type, uint8_t, uint32_t, uint16_t, const void* p, uint8_t len, uint32_t) {
    if (!lost()) toBox.push_back({type, std::vector<uint8_t>((const uint8_t*)p, (const uint8_t*)p + len)}); return true;
  }
  static void sendRaw(int b, uint8_t type, uint16_t seq, const void* p, uint8_t len) { pnSend(boxes[b].mac, type, b, 0, seq, p, len, 0); }
  #include "link.inc"
}

// one "loop pass" of both boards (1 ms)
static void step() {
  g_ms++;
  // radio delivery, a frame or two per ms each way
  for (int k = 0; k < 3 && !toBox.empty(); k++) { Frame f = toBox.front(); toBox.pop_front(); if (f.type == PN_OTA) box::otaFrame(f.p.data(), (uint8_t)f.p.size()); }
  for (int k = 0; k < 3 && !toLink.empty(); k++) {
    Frame f = toLink.front(); toLink.pop_front();
    if (f.type == PN_OTA_ACK && f.p.size() == sizeof(PnOtaAck)) { PnOtaAck a; memcpy(&a, f.p.data(), sizeof(a)); lnk::onOtaAck(3, a); }
  }
  lnk::serviceOta();
  box::otaService(g_ms);
}

static bool hostCmd(const std::string& cmd) { std::vector<char> b(cmd.begin(), cmd.end()); b.push_back(0); lnk::onOtaLine(b.data() + 4); return true; }

// Waits for the link's answer to op; returns st, fills next. -1 = none within ms.
static int await(const char* op, uint32_t ms, long& next) {
  const uint32_t until = g_ms + ms;
  while (g_ms < until) {
    step();
    while (!lnk::host.empty()) {
      std::string l = lnk::host.front(); lnk::host.erase(lnk::host.begin());
      if (l.find(std::string("\"op\":\"") + op + "\"") == std::string::npos && l.find("\"op\":\"?\"") == std::string::npos) continue;
      int st = atoi(l.c_str() + l.find("\"st\":") + 5); next = atol(l.c_str() + l.find("\"next\":") + 7);
      return st;
    }
  }
  return -1;
}

// What the desktop does (RadioOta.kt), in C++. Returns the END status.
static int sendImage(const std::vector<uint8_t>& img, bool breakSha = false) {
  uint8_t sha[32]; mbedtls_sha256(img.data(), img.size(), sha, 0);
  if (breakSha) sha[0] ^= 1;
  char hex[65]; for (int i = 0; i < 32; i++) snprintf(hex + 2 * i, 3, "%02x", sha[i]);
  long next = 0;
  hostCmd("OTA 3 BEGIN " + std::to_string(img.size()) + " " + hex);
  int st = await("begin", 6000, next);
  if (st != 0) return 100 + st;
  next = 0; int stuck = 0;
  while (next < (long)img.size()) {
    const size_t n = min<size_t>(800, img.size() - next);
    unsigned char b64[1200]; size_t bl = 0;
    mbedtls_base64_encode(b64, sizeof(b64), &bl, img.data() + next, n); b64[bl] = 0;
    hostCmd("OTA 3 DATA " + std::to_string(next) + " " + (char*)b64);
    long got = next;
    st = await("data", 4000, got);
    if (st == -1) { if (++stuck > 6) return 200; continue; }
    if (st != 0) return 300 + st;
    stuck = got > next ? 0 : stuck + 1;
    if (stuck > 6) return 201;
    next = got;
  }
  hostCmd("OTA 3 END");
  st = await("end", 15000, next);
  return st;
}

static int fails = 0;
static void expect(bool ok, const char* what) { std::printf("%s %s\n", ok ? "PASS" : "FAIL", what); if (!ok) fails++; }

static void settle() { for (int i = 0; i < 3000; i++) step(); toBox.clear(); toLink.clear(); lnk::host.clear(); box::notes.clear(); box::otaRebootAt = 0; box::otaEndOk = false; }

int main(int argc, char** argv) {
  if (argc < 2) { std::fprintf(stderr, "usage: ota-test <firmware.bin>\n"); return 2; }
  FILE* f = fopen(argv[1], "rb"); if (!f) { perror(argv[1]); return 2; }
  std::vector<uint8_t> img; int c; while ((c = fgetc(f)) != EOF) img.push_back((uint8_t)c); fclose(f);
  // Our test box is Box 3 on a DevKit: put its marker into the image in place of the one it was built with.
  const std::string want = box::PYRO_ID;
  auto at = std::search(img.begin(), img.end(), (const uint8_t*)"\x02PYRO-ID;", (const uint8_t*)"\x02PYRO-ID;" + 9);
  std::vector<uint8_t> mine = img;
  if (at != img.end()) { size_t i = at - img.begin(); size_t j = i; while (j < img.size() && img[j] != 0x03) j++;
    mine.erase(mine.begin() + i, mine.begin() + j + 1); mine.insert(mine.begin() + i, want.begin(), want.end()); }
  std::printf("image %zu bytes\n", mine.size());

  uint32_t t0 = g_ms; int st = sendImage(mine);
  expect(st == 0 && box::flash == mine && box::bootSet, "clean radio: whole image written, checked, boot switched");
  std::printf("  took %.1f s (simulated)\n", (g_ms - t0) / 1000.0);
  settle();

  g_loss = 0.05; box::bootSet = false; t0 = g_ms; st = sendImage(mine);
  expect(st == 0 && box::flash == mine && box::bootSet, "5% of frames lost both ways: still exact");
  std::printf("  took %.1f s (simulated)\n", (g_ms - t0) / 1000.0);
  settle();

  g_loss = 0.20; box::bootSet = false; t0 = g_ms; st = sendImage(mine);
  expect(st == 0 && box::flash == mine && box::bootSet, "20% lost: still exact");
  std::printf("  took %.1f s (simulated)\n", (g_ms - t0) / 1000.0);
  settle(); g_loss = 0;

  box::bootSet = false; st = sendImage(img.size() ? std::vector<uint8_t>(img) : img);
  { // the image as built (box 1) must be refused by box 3
    const bool hasOther = at != img.end();
    expect(!hasOther || (st == PN_OTA_WRONG_BOX && !box::bootSet), "image built for another box: refused, boot not switched");
  }
  settle();

  box::bootSet = false; st = sendImage(mine, true);
  expect(st == 100 + 0 || st == PN_OTA_BAD_HASH, "checksum mismatch: refused");
  expect(!box::bootSet, "  ...and boot not switched");
  settle();

  box::keyOn = true; st = sendImage(mine);
  expect(st == 100 + PN_OTA_KEY_IN, "arm key in: refused at BEGIN");
  box::keyOn = false; settle();

  box::state = box::State::ARMED; st = sendImage(mine);
  expect(st == 100 + PN_OTA_NOT_SAFE, "armed: refused at BEGIN");
  box::state = box::State::SAFE; settle();

  // key goes in halfway: the box stops, the relay reports it
  {
    uint8_t sha[32]; mbedtls_sha256(mine.data(), mine.size(), sha, 0);
    char hex[65]; for (int i = 0; i < 32; i++) snprintf(hex + 2 * i, 3, "%02x", sha[i]);
    long next = 0; hostCmd("OTA 3 BEGIN " + std::to_string(mine.size()) + " " + hex); await("begin", 6000, next);
    unsigned char b64[1200]; size_t bl = 0; mbedtls_base64_encode(b64, sizeof(b64), &bl, mine.data(), 800); b64[bl] = 0;
    hostCmd(std::string("OTA 3 DATA 0 ") + (char*)b64); await("data", 4000, next);
    box::keyOn = true; for (int i = 0; i < 5; i++) step();
    mbedtls_base64_encode(b64, sizeof(b64), &bl, mine.data() + 800, 800); b64[bl] = 0;
    hostCmd(std::string("OTA 3 DATA 800 ") + (char*)b64); const int s2 = await("data", 4000, next);
    expect(!box::otaActive && box::otaOpen == 0 && s2 == PN_OTA_NO_SESSION, "key in mid-update: box stops, flash session closed, relay says no session");
    box::keyOn = false; settle();
  }
  std::printf(fails ? "%d FAILED\n" : "all passed\n", fails);
  return fails ? 1 : 0;
}
