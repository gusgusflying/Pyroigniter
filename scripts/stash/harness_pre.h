// Host stand-ins for the bits of the ESP32 world the box's show-mailbox code uses.
#include <cstdio>
#include <cstdint>
#include <cstring>
#include <cstdlib>
#include <cstdarg>
#include <string>
#include <iostream>
#include <algorithm>
#include <mbedtls/base64.h>
using std::min;
typedef int esp_err_t;
#define ESP_OK 0
enum { ESP_PARTITION_TYPE_DATA = 1 };
enum { ESP_PARTITION_SUBTYPE_DATA_SPIFFS = 0x82 };
struct esp_partition_t { uint32_t size; uint8_t* mem; };
static esp_partition_t g_part;
static const esp_partition_t* esp_partition_find_first(int, int, const char*) { return &g_part; }
static esp_err_t esp_partition_read(const esp_partition_t* p, size_t off, void* d, size_t n) {
  if (off + n > p->size) { return 1; }
  memcpy(d, p->mem + off, n); return ESP_OK; }
static esp_err_t esp_partition_write(const esp_partition_t* p, size_t off, const void* s, size_t n) {
  if (off + n > p->size) return 1;
  for (size_t i = 0; i < n; i++) p->mem[off + i] &= ((const uint8_t*)s)[i];   // flash can only clear bits
  return ESP_OK; }
static esp_err_t esp_partition_erase_range(const esp_partition_t* p, size_t off, size_t n) {
  if (off % 4096 || n % 4096 || off + n > p->size) { fprintf(stderr, "bad erase %zu %zu\n", off, n); exit(3); }
  memset(p->mem + off, 0xFF, n); return ESP_OK; }
static void esp_task_wdt_reset() {}
static uint32_t pnCrc32(const uint8_t* d, size_t n, uint32_t crc = 0) {
  crc = ~crc;
  while (n--) { crc ^= *d++; for (int k = 0; k < 8; k++) crc = (crc >> 1) ^ (0xEDB88320u & (0u - (crc & 1u))); }
  return ~crc; }
enum class State { SAFE, ARMED, COUNTDOWN, SHOW };
static State state = State::SAFE;
static bool bleConnected = true;
// Everything the box sends: USB lines go to stdout as "USB <line>", BLE notifies as "BLE <line>".
struct FakeChar { std::string v; void setValue(uint8_t* d, size_t n) { v.assign((char*)d, n); } void notify() { printf("BLE %s\n", v.c_str()); fflush(stdout); } };
static FakeChar g_char; static FakeChar* txChar = &g_char;
struct FakeSerial {
  std::string in;
  bool available() { return !in.empty(); }
  char read() { char c = in[0]; in.erase(0, 1); return c; }
  void println(const char* s) { ::printf("USB %s\n", s); fflush(stdout); }
  void printf(const char* f, ...) { char b[512]; va_list a; va_start(a, f); vsnprintf(b, sizeof b, f, a); va_end(a); ::printf("USB %s", b); fflush(stdout); }
};
static FakeSerial Serial;
static void lcdNote(const char*, const char*) {}
static void reject(const char* r) { printf("BLE {\"t\":\"evt\",\"evt\":\"rejected\",\"reason\":\"%s\"}\n", r); fflush(stdout); }
