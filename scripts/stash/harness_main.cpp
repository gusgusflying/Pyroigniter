#include "harness_pre.h"
#include "stash_extract.inc"
// stdin lines:  "USB <text>" -> box USB serial;  "BLE <cmd>" -> phone command;
//               "STATE SAFE|ARMED"; "PART <bytes>" resizes the partition (fresh, erased)
int main() {
  static uint8_t mem[0xE0000]; memset(mem, 0xFF, sizeof mem); g_part = { sizeof mem, mem };
  std::string line;
  while (std::getline(std::cin, line)) {
    if (line.rfind("USB ", 0) == 0) { Serial.in += line.substr(4) + "\n"; pollUsb(); }
    else if (line.rfind("BLE ", 0) == 0) { std::string c = line.substr(4); if (c.rfind("STASH ", 0) == 0) handleBleStash(c.c_str() + 6); }
    else if (line == "STATE SAFE") state = State::SAFE;
    else if (line == "STATE ARMED") state = State::ARMED;
    else if (line.rfind("PART ", 0) == 0) { g_part.size = atoi(line.c_str() + 5); memset(mem, 0xFF, sizeof mem); stashPart = nullptr; }
    else if (line == "QUIT") break;
  }
}
