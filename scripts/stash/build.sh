#!/bin/sh
# Builds the box show-mailbox code (cut straight out of PyroIgniter.ino) for this computer.
set -e
INO=${1:-/home/claude/pyro/firmware-v4/PyroIgniter/PyroIgniter.ino}
OUT=${2:-/tmp/stash-box}
D=$(dirname "$0")
sed -n '/^\/\/ =* SHOW MAILBOX/,/^static void handleCommand(char\* cmd, Src src) {/p' "$INO" | sed '$d' > "$D/stash_extract.inc"
grep -q "STASH_MAGIC" "$D/stash_extract.inc"
echo "struct StashHdr { uint32_t magic, len, crc; char name[52]; };" | cat - "$D/stash_extract.inc" > "$D/x.inc" && mv "$D/x.inc" "$D/stash_extract.inc"
g++ -O1 -Wall -Wno-unused-function -I"$D" -o "$OUT" "$D/harness_main.cpp" -lmbedcrypto
echo built "$OUT"
