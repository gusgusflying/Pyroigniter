# PyroIgniter desktop v2.4: plan, fire, and play shows to music

> **v2.4.6:**
> - **Firmware:** carries box firmware **4.6.0** and PyroLink **1.4.0** (new screens with start-up animations and status icons). Channels picked in the firing overlay also light up on that box's screen.
> - **Dry run fix:** the switch now really turns it off, and the log starts fresh each time it goes on or off. There's also an **End dry run** button on the Fire tab, and the DRY RUN badge opens the setting.
>
> **v2.4.5:** carries box firmware **4.5.0** (Bluetooth clock sync for the phone app's advanced mode; slightly finer clock slewing for PyroLink shows too).
>
> **v2.4.4:** **Send to phone** without a PyroLink. The show goes into a box over USB, and the phone app imports it over Bluetooth the next time it connects to that box (box firmware 4.4).
>
> **v2.4.3:** single channels now fire from a **firing overlay**: arm switch → pick a channel → type **FIRE** + Enter → 0.7 s fire buzzer → fire. The phone app's **voice and warning sounds** are on the desktop too. No-match test and dry run moved to **Settings → Testing / dry run**.
>
> **v2.4 adds:** the panel is split into **Connect · Fire · Settings** tabs. The app opens on **Fire** when it finds a PyroLink on USB (it connects by itself), otherwise on **Connect**. There are progress bars and full logs for the compiler install and firmware flashing, and **app updates without reinstalling** (small `.pyroupdate` files). It also fixes "Install compiler" doing nothing in the installed app (a missing Java module).

> **v2.3 adds:** post-fire continuity check (with an optional strict rule that aborts the failing box), periodic continuity logging with stacked log lines, LoRa options only for boards that have LoRa, and **firmware updates from inside the app**. Needs box firmware 4.2 and PyroLink 1.2 for all of it. The app can flash those itself.

The desktop app now **plans and fires**. It plans shows like before, fires single channels, and runs shows **in time with their MP3** from the new **Player** tab. It reaches the boxes through a **PyroLink**, an ESP32 plugged in by USB that talks to every **v4 box** over 2.4 GHz (see `firmware-link/` and `firmware-v4/`).

The phone app is unchanged and still works with the same v4 boxes over Bluetooth as a lighter controller. Whichever app arms a box controls it until it's safe again.

## Install on Linux Mint / Ubuntu (one click)
Double-click **`pyroigniter_2.4.3_amd64.deb`** → **Install Package** → enter your password. That's it:
- It brings its own Java, so nothing else to install. Works on Mint 21 and 22 (and Ubuntu 22.04 / 24.04).
- It adds **PyroIgniter** to the menu (Utilities), installed in `/opt/pyroigniter`.
- It adds you to the `dialout` group so the app may open the PyroLink's USB port. **Log out and back in once** after the first install.
- Uninstall from the Software Manager or `sudo apt remove pyroigniter`. Your shows stay in `~/PyroIgniter/`.

**Lubuntu:** Lubuntu 24.04's built-in package installer has a known bug that fails on local .deb files ("Cannot satisfy dependencies"). Two options:
- Use **`PyroIgniter-2.4.3-lubuntu.tar.gz`**. Extract it, double-click **Install PyroIgniter.sh** and choose *Execute in Terminal*, then log out and back in once. It installs for your user into `~/.local/share/pyroigniter`, adds a menu entry (Accessories) and a desktop icon, and asks for your password only to grant USB access. *Uninstall PyroIgniter.sh* removes it. Your shows are kept.
- Or install the .deb from a terminal: `sudo apt install ./pyroigniter_2.4.3_amd64.deb`.

**Other systems:** install Java 17+ and run `java -jar PyroIgniter-all.jar`.

**From source** (JDK 17+): `./gradlew run`, `./gradlew packageDeb` (Linux installer), `./gradlew allPlatformsJar`, `./gradlew test`.
If a DevKit board with a CH340 USB chip doesn't show up on Mint, remove the braille-display driver that grabs it: `sudo apt remove brltty`.

## Updating the app (no reinstall)
From 2.4 on, new versions come as a small **`PyroIgniter-update-<version>.pyroupdate`** file (about 1 MB).
- **Automatic (2.4.2+):** the app checks GitHub (gusgusflying/pyroigniter) at start-up and every 6 h. When a new version is out, the top bar shows **⬆ APP UPDATE**; Settings → App updates → **Download & install**, then restart.
- **By hand:** save it in **Downloads**. On the next start the app shows **⬆ APP UPDATE** in the top bar. Click it, then **Install** and **Restart PyroIgniter now**. You can also use Settings → App updates → **Install update file…**.
- **What changes:** no password and no package manager. Your shows, settings, firmware compiler and saved box passkeys all stay.
- **Where it lives:** `~/.local/share/pyroigniter-tools/app-updates`. The installed app is never modified, so **Go back to installed x.y** always works.
- **Safeguards:**
  - An update that fails to start is skipped automatically and the installed version runs.
  - An update that needs newer libraries than your install says so, and only then do you need a full installer again.
- **Restart:** it refuses to restart while anything is armed or a show is running.
- **Building one** (from source): `./gradlew updatePackage` writes it to `build/update/`.

**2.4 itself has to be installed the normal way once** (it adds the part that loads updates). After that, use update files.

## Main page (2.6)
One window, one header: the logo, the **Shows** and **Fire** tabs, live status (PyroLink, dry run, test, LoRa, safety), the ⚙ settings button, and **ABORT** whenever anything is live. The app opens on **Shows**; if a PyroLink is plugged in it connects in the background (the header shows it). `Ctrl+Shift+F` = Fire tab, `Ctrl+,` = Settings.

![Shows](../docs/screens/desktop-shows.png)

**Shows tab (dressed up):** a banner with your totals and the main actions, and a card per show with cover art drawn from its own effects (one burst per product in its channel colour), a mini timeline, and plan / music status. Open a show for the Timeline, Plan, Site and Player tabs as before.

**Shows → Products and rigging:**
- **Product catalog:** import a supplier's price list or your own spreadsheet as CSV or tab-separated text (Excel: Save As CSV or "Unicode Text"). Columns are matched by name: Description / Name, Part Number / SKU, Manufacturer / Brand, Type / Category, Shots / Tubes, Prefire / Fuse Delay / Lift, Duration, Size. Finale 3D inventory exports work as they are. Times in seconds, or milliseconds (detected). Search by name, maker, part number or size; filter by type; **Add** puts it in your Effects (and at the cursor of the open show). Re-importing a file of the same name replaces its products.
- **Time it:** suppliers rarely publish fuse delay. Time a spare (light to first effect) and enter it: your numbers win over any list's, and stay when the list is re-imported.
- **Fuse types** with typical burn rates (standard / slow / American / quick visco, time fuse, black match, quickmatch). In a show's rig settings, **Fuse type** sets the name and a typical rate; then time 12 in of your own roll.
- **Igniters:** MJG Firewire, MJG J-Tek, Davey Bickford 2001/2004, generic 12 V igniters, Talon clip-ons, with resistance, no-fire, all-fire and recommended current from the makers' / sellers' sheets. Each show's rig picks one and checks the current per channel: battery ÷ (box resistance + leads + matches in series, at their highest resistance). OK at or above the recommended current, Marginal between all-fire and recommended, red below all-fire.

![Products](../docs/screens/desktop-products.png)

**Fire tab (bare bones, raw numbers):** link line (PyroLink release and board, port, Wi-Fi channel, LoRa mode, clock, report age), safety switch and ABORT ALL, then one card per box with every number it reports (path, RSSI and average, LoRa RSSI/SNR, status age, key volts, pack volts / % / type, continuity mask, owner, queue, sync error, show, firmware), the arm switch and channels. The log has millisecond times and four views: **All** (events + every command with its acknowledgement round trip), **Events**, **Raw** (every line to and from the PyroLink, heartbeats and status included), and a per-box filter; **Pause**, **Copy**, **Save**.

![Fire](../docs/screens/desktop-fire.png)

**Settings (⚙):** Firmware updates · App updates · Radio / LoRa · Firing rules · Sounds & voice · Testing / dry run · Player.

## Firing
The **firing bar** sits across the top of every screen. It shows the PyroLink link, how many boxes are linked, SAFETY ON/OFF, and a red **ABORT** whenever anything is live.

**Fire panel** (Firing menu, `Ctrl+Shift+F`, or the bar's button):
- Pick the PyroLink's serial port (ESP32 USB chips are starred) → **Connect**. Boxes appear within a second or two.
- **Dry run** (Settings → Testing / dry run) connects a simulated PyroLink with 2 boxes, so you can rehearse the whole flow, music included, with nothing real attached.
- Each box card shows state, signal, battery, arm key and every channel (filled = continuity).
- Flip a box's **arm switch**, then click a channel. The **firing overlay** opens: a big fire symbol, what will fire (click chips to add channels on any armed box), and a text box. Type **FIRE** and press **Enter**: the fire buzzer sounds for 0.7 s, then the fire commands go out. **Cancel** (or STOP during the buzzer) sends nothing; Esc aborts everything.
- Sounds, like the phone: "Box 1 armed" + siren when a box arms, a siren and "Channels armed" every few seconds while one stays armed, "Box 1, channel 3 armed" when you pick a channel, "Safety on/off", "Box 1 disarmed". Speech uses spd-say or espeak-ng (`sudo apt install espeak-ng` if it's silent).

## Post-fire continuity check
After every real pulse the box watches that channel for about 1.5 s:
- **✓ confirmed:** continuity went away. The bridgewire burned through, so the match fired.
- **⚠ still closed:** continuity is still there after the window.
- **? no check:** the key came out, the firmware is older than 4.2, or no report arrived in time.

Results show on the channel buttons (`3✓`, `3?`), under each box card, in the Player's cue list (plus a "Confirmed n / m" count) and in the log.

**Why "still closed" is only a warning by default:** MJG matches are built to be fired in series, and many keep continuity after a good ignition. Pyro forums are full of fired cues still showing continuity. A dud also usually stays closed. So "closed" can't tell a good shot from a bad one.

**Strict rule** (Fire panel → *Post-fire check*, saved; locked during a show):
- A fired channel that keeps continuity is a **✗ FAIL**.
- During a show, **that box** is aborted (`SHOW ABORT FIRECHK`, the box disarms with reason `fire_check`). The other boxes and the music carry on.
- The run ends as "finished: Box N stopped by the post-fire check".

Try it in a dry run with "fired matches stay closed" (Settings → Testing / dry run).

## Log
- **Continuity is logged while you're live.** While a box is armed or running a show for this app (real firing, not test mode), its continuity is logged every 5 s and whenever it changes: "Box 1 continuity: ✓ 2,3,4 · open 7 · fired 1".
- **Repeats stack.** An unchanged line doesn't add a new entry. It moves to the top with a **×N** count, so each box takes one line.
- Any other line repeated back-to-back stacks the same way.

## Firmware updates
Fire panel → **Firmware**. The app carries box firmware **4.8.1** and PyroLink firmware **1.5.1**.

**New firmware without an app update (2.6.5+):**
- The app checks `firmware-updates/latest.json` on GitHub at start, every 6 h, and on **Check for firmware**. **Download firmware** fetches the box and PyroLink sources (about 60 kB); from then on the app flashes those. No board changes until you update it.
- The download is checked: size, SHA-256, allowed file names (never a `PyroConfig.h`), and the version inside each sketch. If anything is off, the current firmware stays. As with app updates, trust is HTTPS to this GitHub repo; there is no signature.
- It's compiled here with your own network key, box numbers and passkeys, which never leave the computer.
- Firmware can't be switched while anything is armed, a show is running or a board is being flashed.
- It's kept in `~/.local/share/pyroigniter-tools/firmware` and works offline. **Use built-in** goes back. A newer app with newer built-in firmware takes over by itself.
- Firmware that needs a newer app, or other compiler versions, says so first.
- **Publishing one** (from source): `python3 scripts/publish_firmware.py --notes "…"`; its header lists the steps. It goes live when `firmware-updates/` reaches `main`.

**Setup, once:**
1. Click **Install compiler**. It downloads the Arduino command-line compiler, the ESP32 board package 3.3.13, U8g2 and RadioLib: a ~1.2 GB download, ~4 GB on disk.
2. They go in `~/.local/share/pyroigniter-tools`, separate from any Arduino IDE. App updates keep them; the Lubuntu uninstaller asks before deleting them.
3. **Network settings:** the network key and Wi-Fi channel built into every board. Every board must match. If your boards were flashed from the Arduino IDE with a key you changed in `PyroNet.h`, enter that key here. "New random key" means re-flashing every board.

**Progress and logs:**
- **Compiler install:** a progress bar with the step, MB downloaded (sized from the ESP32 package index, ~1.2 GB), unpacking "n of 18 parts", and elapsed time.
- **Firmware flash:** compile (sketch → libraries → core → link, file count), upload (esptool's write progress per region), then the version check.
- **Logs:** every line of the verbose compiler / esptool output is shown live with timestamps, coloured by kind, with **Bigger**, **Copy log** and **Open log file**. The whole log is saved to `~/.local/share/pyroigniter-tools/arduino/last-job.log`.

**Updating:**
1. Plug a box or the PyroLink in by USB. Within a few seconds it's listed with its board (Heltec V3 / DevKit), its firmware and **⬆ old → new** if there's an update.
   - You also get an alert in the message strip, and **⬆ FIRMWARE UPDATE** in the top bar.
   - Boxes heard over the radio with old firmware are listed too, with **Update over radio…** (see below) or the reason it can't yet.
2. Click **Update…**. Check the box number, Bluetooth passkey and channel count (remembered per box). Confirm **arm key out** and **no matches connected**, then **Compile & upload**. It takes 1–3 minutes, with the compiler output shown live. The app then listens to the board again to confirm the new version.

**Safeties:**
- Nothing may be armed or running.
- USB devices aren't even probed while anything is live, because opening a port can reset a board.
- A box whose status shows the key IN is refused.
- The PyroLink the app is connected to is disconnected first.

**Over the radio (2.5+):** boxes on 4.8.1+ update without a cable, through the PyroLink (1.5+) over ESP-NOW. Click **Update over radio…**, check the passkey, confirm key out and no matches, then **Compile & send**. About 1–3 minutes per box, then the app waits for the box to link back with the new version. The box must be SAFE, key out, on ESP-NOW (not LoRa); it checks the whole image (checksum, built for this box, Espressif's image check) before switching, and returns to its old firmware by itself if the new one can't link back within 2 minutes. First time: update the PyroLink by USB, then each box by USB once (DevKit boxes also move to the two-slot flash layout then); after that, radio updates.

Boards older than 4.2 / 1.2 don't say what they are: pick box or PyroLink and the board type in the dialog. If an upload keeps failing at "Connecting…", hold the board's BOOT/PRG button while it connects.

## No-match test mode
Use this to run the **whole sequence with real firing voltage on the outputs but nothing connected**: arm, type-FIRE single channels, and full show countdowns with cues. Check the wiring with a meter or an LED on the terminals. Settings → Testing / dry run → **No-match test mode** switch

Safeties, all of which must pass:
1. **The app checks every linked box first.** Each must be fresh, SAFE, arm key IN, its key-on check finished, and **no channel showing continuity**.
2. **You confirm three times:** "every e-match disconnected", "no leads touching anything", and typing **`NO MATCHES`**.
3. **Each box checks again.** It refuses test mode unless every channel reads open with the key in, because without sense voltage it can't prove nothing is connected. Only the desktop can use test mode; the phone can't arm a box that's in it.
4. **Inverted continuity rule while in test mode.** Arming, single fires and show starts need *every* channel open. Before **every** pulse the box re-scans all channels.
5. **Any continuity at any time ends it.** If any box in the test sees continuity (armed or not), that box disarms and leaves test mode. The app stops the test on every box, turns safety on, and tells you which channels lit up.
6. **It doesn't linger.** Test mode ends when you press **End test**, when the key comes out, on reboot, or after 15 min unused.
7. **You can't miss it.** A purple banner, TEST badges, "START TEST RUN" in the Player, and TEST on each box's OLED. Armed boxes double-chirp once a second instead of the fast armed beep.

Bench testing **with bulbs or resistors** uses normal mode. They show continuity, so test mode would refuse.

## LoRa backup (915 MHz, Heltec V3 boards)
**Only shown when it can work.** The LoRa options appear only when the connected PyroLink has a working LoRa radio (a Heltec V3). With a DevKit PyroLink the panel just says ESP-NOW only.

**Boxes report their own LoRa support.** Each v4.2 box reports whether it has LoRa (Heltec V3 = yes, DevKit = no). The panel lists which boxes the backup covers, and a DevKit box's card says "ESP-NOW only, no backup if it drops". Boxes without LoRa are never moved to LoRa, so they don't hog LoRa airtime.

The phone app talks Bluetooth only and has no LoRa settings, so there's nothing to hide there.

Fire panel → **LoRa backup**: **Off** · **Auto backup** · **LoRa only**. Turning it on first asks you to confirm every board has its 915 MHz antenna attached. A LoRa radio that transmits without one can be damaged.

**Auto backup** (recommended once the antennas are on):
- Every box uses ESP-NOW while it's strong.
- If a box's ESP-NOW goes quiet for ~0.6 s, or its signal stays weak, **that box** moves to LoRa. You get a warning in the message strip and log, the top bar shows "⚠ Box N ON LoRa", and the box card turns amber.
- It moves back after ESP-NOW has been strong for 5 s.
- Everything keeps working on LoRa: arming, single channels, show start, the timing checks, heartbeat and abort. Each command just takes ~0.1–0.2 s instead of a few ms. Show cues are unaffected because they fire from each box's own clock.
- Commands carry one sequence number across both radios, so a command that switches radio mid-delivery never runs twice.

**LoRa only** puts every box on LoRa, useful for range testing. The setting is saved and can't be changed while anything is armed.

In a **dry run**, Settings → Testing / dry run has an "out of ESP-NOW range" box for each box. Tick it to rehearse a failover. The dry run has 2 Heltec boxes; boxes 3+ in tests are DevKits without LoRa.

## Player tab (`Ctrl+4`)
1. **Upload** the show. Each box confirms the count, the length and a checksum of its cue list.
2. Turn **safety off**, then **Arm** the show's boxes.
3. **Start show** → tick "the area is clear" → START.
4. Every box counts down. The music starts at its planned point: *Music starts at show time*, set from the Timeline's music button.
5. From the first note, the PyroLink's master clock **follows the music**:
   - The app reads the audio position and sends it to the PyroLink 20× a second.
   - The PyroLink beacons it to the boxes 20× a second.
   - Each box reports back how far off it was. The **Timing check** panel shows that per box, plus each box's clock against the master.
6. The clock, cue list (with 🔥 and the ms each cue landed off its mark) and log update live.

**Speaker delay:** Bluetooth speakers play ~150–250 ms late. Set the Player's speaker delay so cues land on what you **hear**. Wired speakers: 0.

**No music?** The show runs on the PyroLink's clock alone.

## Safeties (app side, on top of the boxes' own)
- **SAFETY switch:** ON at start-up, after every run, and after any problem. Arming needs it OFF; turning it ON disarms every box this app armed.
- **Arm checks per box:** linked, fresh status, arm key in, continuity, SAFE, and not being controlled by the phone.
- **Type FIRE + Enter** for single channels, then a 0.7 s buzzer before the command: only on an armed box, only on a channel with continuity, re-checked after the buzzer.
- **Show start needs all of these:** every box holds *this* plan (checksum-verified), is armed by this app, has fresh status and continuity on every channel the show uses, and you confirm the area is clear.
- **Key-on channel check** (box): no continuity is measured until the arm key is in; then every channel is checked one by one with a chirp (continuity) or a long error tone (open). Arming waits for it.
- **No-match test mode**: see above; inverted continuity rules, re-checked before every pulse.
- **LoRa backup** (optional): a box whose ESP-NOW drops is kept under control over LoRa instead of being lost, with a warning.
- **One failure stops everything.** A box dropping out, refusing, disarming or losing its link, or the PyroLink going quiet, stops the show on **every** box and turns safety back on. The one exception is the strict post-fire rule, which stops only the box that failed.
- **Post-fire check:** every real pulse is followed by a continuity check (✓ confirmed / ⚠ still closed); strict rule optional.
- **Firmware updates** only while nothing is armed, arm key out, confirmed per board.
- **ABORT:** the button, **Esc** (works even while typing), the Firing menu, or the PyroLink's own PRG/BOOT button.
- **Heartbeat:** the app PINGs the PyroLink every 500 ms. If the app hangs, crashes or the USB is pulled, every box disarms within 3 s.
- **Closing the window** aborts and disarms first. Editing the show doesn't touch a running show. Re-upload before the next run, because the Player knows the boxes no longer hold the edited plan.

## Moving shows between desktop and phone
**Send to phone (through a USB box)**, for the phone + box setup with no PyroLink:
1. Open the show → **Send to phone** (top bar, or File → Send show to phone…).
2. Plug any PyroIgniter box with firmware 4.4+ into the computer by USB → **Send**. It takes about a second.
3. Connect the phone app to that box (any time later, anywhere). The app offers **Import**, and the box empties its mailbox afterwards.

No internet, Wi-Fi network or PyroLink is used, and the box's USB port can't arm or fire anything. Older boxes get an **Update firmware** button in the dialog.

**Or by file:** Unchanged: **File → Export show for the phone…** / **File → Import show…**, the same JSON both ways. Your library lives in `~/PyroIgniter/` (`PYRO_HOME` to move it).

## Planner rules (same as the phone)
- **Fire time** per channel = earliest *(effect time − built-in fuse)*.
- **Chained effects:** `cut = (light − fire) ÷ burn rate + splice allowance`.
- **Board clock:** shifts if the opener must be lit before show time 0.
- **Fuse guard:** ≤ 4 channels per box at once.

**Set the burn rate from a test burn of your own roll.**

## Project layout (new and changed files)
```
desktop/
  build.gradle.kts                + jSerialComm (USB serial), v2.0, package "PyroIgniter"
  rules.pro                       + keep jSerialComm
  src/main/kotlin/com/gus/pyroigniter/
    desktop/Main.kt               Firing menu, Esc = ABORT, Ctrl+4 Player, close = abort + disarm
    desktop/AppState.kt           PLAYER tab, FireState, countdown / speaker-delay / port settings, startLiveShow()
    desktop/MusicTrack.kt         prepare() opens the audio device ahead so the music starts on time
    desktop/fire/FireState.kt     the firing controller: boxes, safety, upload/verify, arm, fire, run, music-locked clock
    desktop/fire/LinkPort.kt      USB serial to the PyroLink (460800 baud lines)
    desktop/fire/ShowSync.kt      song ↔ board-time maths, cue-list checksum (same CRC-32 as the firmware)
    desktop/fire/SimLink.kt       dry-run PyroLink + boxes (real protocol, no hardware)
    desktop/ui/App.kt             firing bar on every screen, fire panel overlay, Player tab
    desktop/ui/FireScreen.kt      firing bar, fire panel, box cards, channel selector, log
    desktop/ui/FireOverlay.kt     the type-FIRE firing overlay
    desktop/Announcer.kt          voice + siren + fire buzzer (same as the phone)
    desktop/ui/PlayerScreen.kt    the Player tab (+ post-fire results per cue)
    desktop/ui/FirmwareScreen.kt  Firmware panel: USB boards, update dialog, network settings, compiler output
    desktop/firmware/Firmware.kt  releases, bundled sketches, PyroConfig.h, USB probe, arduino-cli toolchain
    desktop/firmware/FirmwareFeed.kt  firmware download from GitHub, package checks
    desktop/firmware/FirmwareUpdater.kt  USB watch, update alerts, guarded compile + upload, progress + log file
    desktop/ui/PanelTabs.kt       Connect tab, Settings tab (sections), App updates, Player settings
    desktop/update/AppUpdates.kt  .pyroupdate check / install / revert / restart, Downloads scan
  src/main/kotlin/com/gus/pyroigniter/boot/Boot.kt   entry point: runs the newest compatible update, else the installed app
  src/main/resources/firmware/    the box + PyroLink sketches this app flashes (manifest.properties = versions)
  src/test/kotlin/.../FireFlowTest.kt   full upload → arm → countdown → show → abort run against the simulator
```
Everything else (library, timeline, plan, site layout, show/ package) is unchanged.
