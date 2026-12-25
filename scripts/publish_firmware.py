#!/usr/bin/env python3
"""Builds a firmware release that installed desktop apps fetch by themselves (no app update).

    python3 scripts/publish_firmware.py --notes "What changed, in a sentence or two"

It packs the box and PyroLink sources into firmware-updates/PyroIgniter-firmware-src-<box>-<link>.zip and
writes firmware-updates/latest.json. Nothing goes live until both files are on main. Before running it:

  1. change firmware-v4/ or firmware-link/, and raise FW_RELEASE in the sketch;
  2. copy the changed files to desktop/src/main/resources/firmware/ and raise manifest.properties there;
  3. compile for every board and bench test with bulbs or 2 ohm loads.

Use --min-desktop when the firmware needs something only a newer desktop app has.
"""
import argparse, hashlib, io, json, re, sys, zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
BUNDLED = ROOT / "desktop/src/main/resources/firmware"
SOURCES = {"PyroIgniter": ROOT / "firmware-v4/PyroIgniter", "PyroLink": ROOT / "firmware-link/PyroLink"}
FIRST_DESKTOP = "2.6.5"         # the first desktop app that reads this feed
VERSION = re.compile(r"\d{1,4}(\.\d{1,4}){1,3}")


def fail(msg):
    sys.exit(f"✗ {msg}")


def key(v):
    n = [int(x) for x in v.split(".")]
    return n + [0] * (4 - len(n))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--notes", required=True)
    ap.add_argument("--min-desktop", default=FIRST_DESKTOP)
    ap.add_argument("--out", type=Path, default=ROOT / "firmware-updates")
    a = ap.parse_args()

    manifest = {}
    for line in (BUNDLED / "manifest.properties").read_text().splitlines():
        if "=" in line:
            k, v = line.split("=", 1)
            manifest[k.strip()] = v.strip()
    manifest["minDesktop"] = a.min_desktop
    for k in ("box", "link", "esp32Core", "u8g2", "radiolib", "minDesktop"):
        if not VERSION.fullmatch(manifest.get(k, "")):
            fail(f"{k} has no valid version")
    if key(a.min_desktop) < key(FIRST_DESKTOP):
        fail(f"--min-desktop can't be older than {FIRST_DESKTOP}")

    files = {}
    for name, src in SOURCES.items():
        want = {p.name: p.read_bytes() for p in src.iterdir() if p.suffix in (".ino", ".h", ".cpp") and p.name.lower() != "pyroconfig.h"}
        have = {p.name: p.read_bytes() for p in (BUNDLED / name).iterdir() if p.is_file() and p.name.lower() != "pyroconfig.h"}
        if want != have:
            fail(f"{src.relative_to(ROOT)} and {(BUNDLED / name).relative_to(ROOT)} differ: copy the changed files first")
        release = manifest["link" if name == "PyroLink" else "box"]
        m = re.search(rb'^\s*#define\s+FW_RELEASE\s+"([^"]+)"', want[f"{name}.ino"], re.M)
        if not m or m.group(1).decode() != release:
            fail(f"{name}.ino's FW_RELEASE isn't {release} (manifest.properties)")
        files.update({f"{name}/{n}": b for n, b in want.items()})
    if files["PyroIgniter/PyroNet.h"] != files["PyroLink/PyroNet.h"]:
        fail("the box and the PyroLink have different PyroNet.h files: they wouldn't understand each other")
    files["manifest.properties"] = "".join(f"{k}={v}\n" for k, v in manifest.items()).encode()

    # Fixed dates and order, so the same sources always give the same zip.
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", zipfile.ZIP_DEFLATED) as z:
        for n in sorted(files):
            info = zipfile.ZipInfo(n, (2020, 1, 1, 0, 0, 0))
            info.compress_type = zipfile.ZIP_DEFLATED
            info.external_attr = 0o644 << 16
            z.writestr(info, files[n])
    data = buf.getvalue()

    a.out.mkdir(parents=True, exist_ok=True)
    feed = a.out / "latest.json"
    out = a.out / f"PyroIgniter-firmware-src-{manifest['box']}-{manifest['link']}.zip"
    if out.exists() and out.read_bytes() != data:
        fail(f"{out.name} is already published with other contents: raise FW_RELEASE")
    if feed.exists():
        old = json.loads(feed.read_text())
        if key(manifest["box"]) < key(old["box"]) or key(manifest["link"]) < key(old["link"]):
            fail(f"older than what's published (box {old['box']}, PyroLink {old['link']})")
    out.write_bytes(data)
    feed.write_text(json.dumps({
        "box": manifest["box"], "link": manifest["link"],
        "file": f"firmware-updates/{out.name}", "size": len(data), "sha256": hashlib.sha256(data).hexdigest(),
        "minDesktop": a.min_desktop, "notes": a.notes,
    }, indent=2, ensure_ascii=False) + "\n")
    print(f"✓ {out.name} ({len(data) / 1000:.0f} kB) and latest.json. They go live when they reach main.")


if __name__ == "__main__":
    main()
