# PyroIgniter: Android app v3.13

A Kotlin + Jetpack Compose controller for one or more PyroIgniter firing boxes (firmware v3). It has four tabs:

| Tab | What it does |
|---|---|
| 🔥 **Boxes** | Connect as many boxes as you like (ESP32 or Arduino + HM-10, detected automatically). Each box gets a card with status, ARM/DISARM and its channel grid. **Manual fire**: hold a channel 1.5 s. **Countdown fire**: tap channels on any boxes, pick a countdown, and hold START. |
| 🎆 **Shows** | Shows list plus an editor. Its timeline can be zoomed (tap a bar to edit it; long-press and drag to move it). The effect sheet has type chips, a box/channel grid, time nudges (±0.1/±1 s, "with previous", "after it ends") and fuse/duration steppers. Also: one-tap re-add of items you've used before, Save + another, −1s/+1s buttons on each row, Undo, auto-assign, export/import. |
| 📋 **Plan** | Works out when each channel must fire, delay-fuse cut lengths, total fuse and e-matches to bring, a cue sheet in rigging order, and warnings. |
| ▶ **Play** | Per-box readiness → upload & verify (each box gets its own cues) → arm all show boxes → set the countdown → hold 3 s to start. Live progress, timeline playhead, cue drift. |

While anything is counting down or running, a banner with the clock and **ABORT ALL** is pinned above every tab.

You can build and plan shows with no board connected.

## v3.13
- **Dry run:** the ⋮ menu switch turns it off with one tap (turning it on still asks how many pretend boxes), and the log starts fresh each time it goes on or off.
- **Box screens:** the channel picked for single-channel firing, or the countdown-fire selection, shows on that box's screen (box firmware 4.6+).

## Two builds: GitHub and Google Play (v3.12)
The same code makes two apps:
- **github**: the sideloaded APK. It updates itself from this repo (needs internet + "install unknown apps").
  Build: `./gradlew -PupdateRepo=gusgusflying/pyroigniter assembleGithubRelease` → `app/build/outputs/apk/github/release/`.
- **play**: for Google Play, built as an App Bundle (`.aab`). There's no self-updater, because Play does the updating and its rules forbid apps updating themselves. It also has **no internet permission at all**.
  Build: `./gradlew bundlePlayRelease` → `app/build/outputs/bundle/playRelease/`.

Both target Android 16 (API 36), which Play requires from 31 August 2026. Store listing text, Play Console answers, icon, feature graphic and the privacy policy are in the repo's `docs/play-store/` and `docs/privacy-policy.md`.

**Signing on Play:** upload the `.aab` signed with your existing key; Play uses it as the *upload key*. By default Google then signs the app with its own key, so the Play app and the GitHub APK can't update each other. Switching between them means uninstalling once: export your shows first.

## Advanced mode (v3.11, box firmware 4.5+)
⋮ menu → **Advanced mode (music + timing sync)**. Runs shows the way the desktop does through a PyroLink, over Bluetooth:
- **Music:** Play tab → *Advanced · music* → **Choose music…**, then set when it starts on the show timeline. Set **Speaker delay** to 0 for the phone speaker or a cable, about 150–250 ms for a Bluetooth speaker. The music starts by itself at the right moment of the countdown/show.
- **Show clock locked to the music:** while the song plays, the show clock follows the player's own audio clock, so cues land on what you hear, even if playback starts late.
- **Timing sync:** about 4 times a second the phone checks every box's clock over Bluetooth, using only quick round trips. Then:
  - during the countdown, the box snaps to the phone's clock;
  - once cues fire, it slews gently, so cues never jump.
- **Timing check:** the Play tab shows, for each box, its clock offset (± ms), its Bluetooth round trip and how many corrections it took. Green is under 15 ms, amber under 40 ms, red is worse. Before the show it's a link check.
- **Limits compared to the PyroLink:**
  - Bluetooth timing is roughly ±10 ms (the PyroLink is about 1 ms).
  - Range is Bluetooth range.
  - Boxes on older firmware run on their own clock (shown as such).
- **What stays the same:** if timing checks stop, every box keeps running on its own crystal. Losing a box, pulling a key or leaving the app stops the show, as always.
- Advanced mode also asks Android for the fastest Bluetooth connection interval while it's on.
- Works in dry run too: the pretend boxes have deliberately bad clocks so you can watch them get corrected.

## Shows from the desktop app (v3.10, box firmware 4.4+)
The desktop app can leave a show in a box over USB (**Send to phone**). When the phone connects to that box, a dialog says **New show from the desktop**:
- **Import** copies it over Bluetooth (a few seconds), checks it arrived intact and adds it to Shows. If you already have a show with that name, you choose **Replace** or **Keep both**.
- **Not now** leaves it in the box for next time. **Discard** empties the box.

It works with any single box, no PyroLink or internet needed. The box only hands it over while SAFE, and the dialog never shows while anything is armed.

## Install
Sideload `PyroIgniter-v3.9.apk`, or open this folder in Android Studio and press Run (`./gradlew assembleDebug`). Needs Android 8.0+ with BLE. Flash **firmware v3.0** (ESP32) or **v3.0-avr** (Arduino). v2 boxes still connect and fire, but countdown fire and settable countdowns need v3.

## App updates (v3.8+)
Every time the app is opened it asks GitHub for the newest release of **gusgusflying/pyroigniter** (change it under ⋮ → App updates).
- **When a newer version exists:** you get **Update available** with the release notes, then **Download & install** (with a progress bar), then Android's install screen. The first time, Android asks you to allow "Install unknown apps" for PyroIgniter.
- **What it won't do:** it never prompts while a box is armed or a countdown/show is running. **Later** hides the prompt until the next time you open the app. No internet means no check, silently.
- **Checks before installing:** the download must be this app, newer than the installed one, and signed with the same key.

**Publishing a new version:**
1. Raise `versionCode` / `versionName` in `app/build.gradle.kts`.
2. Run `./gradlew -PupdateRepo=gusgusflying/pyroigniter assembleGithubRelease`.
3. Publish it, either way works:
   - **Repo file (what the app checks first):** in the repo, put the APK in `apk/` and update `latest.json` (`{"version":"3.9","apk":"apk/PyroIgniter-v3.9.apk","size":…,"notes":"…"}`).
   - **GitHub Release:** create a release tagged `v3.9` and attach the APK. This is used when there's no `latest.json`.

**Signing key:**
- `keystore/` holds the permanent key every build is signed with. It's what lets updates install over the old app.
- Back it up, and never upload it to GitHub (it's in `.gitignore`).
- If it's lost, updates can't install over the old app any more: you'd have to uninstall, after exporting your shows.

## Show editor: Effects and Timeline pages
- **Effects** is your vault, shared by all shows. Set up each product once: name, type, its own fuse time (light → effect) and how long it lasts. Editing an item updates **every placement of it in every show**. Older shows' items were added to the vault automatically.
- **Timeline** fills the screen: one compact bar (back · show name, which you tap to rename · Effects/Timeline · undo · ⋮), a slim toolbar (length · **Snap** switch · zoom), the timeline, and your effects as a row of chips along the bottom. Names sit inside the bar when they fit and just after it when they don't.
- **Snap** (remembered): when you drag a bar or drop an effect, its start jumps to the **front or back of the nearest effect** within about a finger-width. Drop on a new row under an effect to go off with it, or right at its end to follow it. An amber dashed line shows the snap. With Snap off, things land on the nearest 0.1 s.
  - **Drag** a card (long-press, then drag) onto the timeline. An amber line shows where it will land.
  - **Tap** a card to add it at the blue cursor. Tap empty timeline space to move the cursor; after each add it jumps to the end of what you just placed.
  - **Tap a bar** to edit that placement: its time, nudges, "with previous" or "after it ends", remove, "+ Another after", and its channel in manual mode.
  - **Long-press a bar and slide** to move it.

## Site layout (Plan tab)
**Plan → Design layout** opens a top-down 2D map of your site (default 40 × 30 m, 1 m grid; **Size** changes it):
- The **audience** is along the bottom edge. The red **keep-clear zone** is your minimum distance from the audience, which you set from your products' labels and local rules. Anything placed inside it is ringed in red and listed as a warning on Plan.
- Things not yet on the map (you, each box, every placement) sit in a tray at the bottom: tap one, then tap the map. **Auto-place** lays out everything unplaced (effects in firing order on a line outside the keep-clear zone, boxes behind them, you off to the side).
- **Drag** anything to move it (0.5 m grid). **Tap** it to see its distance to the audience, its lead-wire length from its box (+25 % slack), or for you, the nearest effect. "Take off map" removes it.
- Lead wires are drawn box → effect. The cue sheet lists each lead length, and the header shows the total wire to bring.

## Automatic channels
New shows assign every effect's **box and channel automatically**, and redo it on every change, so the effect editor has no channel picker:
- Each effect gets its own channel, numbered in firing order (Box 1 ch 1 fires first).
- When several effects light within 0.5 s, the extras go to the next box, so no box ever pulses more than 4 channels at once and the fuse guard never delays a cue.
- With more effects than channels, effects next to each other in time share a channel, split at the biggest gaps in the timeline, and the planner calculates the delay fuse.

The Plan tab's cue sheet shows where to wire everything. **Editor ⋮ → Pick channels manually** switches the show to manual. Use it once you've rigged so the channels stay put, or to place items by hand. In manual mode, ⋮ → *Auto-assign once* re-runs the assignment without leaving manual. Shows made before v3.3 open in manual mode so their wiring doesn't change.

## Firing modes (Boxes tab)
- **Single channel** (default): tap a channel on a box, then hold the big red **FIRE** button for 1.5 s.
- **All channels:** the 8-tile grid. Hold any tile 1.5 s to fire it.
- **Countdown fire:** tap channels on any boxes, set the countdown, and hold START.

## Voice & sounds
Toggle them from the ⋮ menu. Everything plays on the phone's **alarm** volume, so turn that up.
- "Safety off" / "Safety on" when you flip the safety switch.
- "Box 2 armed" (plus "Channel 3 armed" if a single channel is picked) when a box arms, and "Channel 3 armed" when you pick a channel on an armed box. "Box 2 disarmed" when it disarms.
- While any box is armed (and no countdown is running): a siren whoop and "Channels armed" about every 4.5 s.
- While you hold any fire button (channel, FIRE, countdown START, show START): a loud buzzer until you let go.

## Dry run mode
**⋮ menu → Dry run mode.** This swaps every real box for 1–4 simulated boxes that live inside the app. They speak the firmware v3 protocol (arm token, uploads, countdown, fuse guard, cue events, 60 s arm timeout) and always report key IN with every channel connected, so every checklist passes. You can run the whole flow: build a show, upload, arm, count down and "fire".

- Turning it on disarms and disconnects any real boxes, and scanning and connecting are refused until you turn it off. Simulated boxes have `SIM:` addresses, and the app routes their commands to the simulator, never to Bluetooth.
- A purple **DRY RUN** strip stays under the header the whole time.
- It can't be switched on or off during a countdown or show.

## Multiple boxes
- Name each box with its number at the end (`PyroIgniter-1`, `PyroIgniter-2` …). The app uses that as the box number, and you can change it from the box card's ••• menu.
- In a show, every effect has a **box** and a **channel** (Rig ⚙ → number of boxes). The planner groups cues per box and uploads each box only its own cues.
- **Start** sends each box its countdown one after another, subtracting the time already spent, so they all reach T=0 within a few tens of ms.
- If **any** box disconnects, refuses, disarms or aborts during a countdown or show, the app aborts **every** box. Each box also aborts on its own if it loses the phone.

## Fuse guard
Each box fires no more than 4 channels at a time (about 14 A on its 10 A fuse for 0.5 s at most). Extra channels fire as soon as a slot frees up, ≤ 0.5 s later. The planner runs the same rule. Delayed cues show an amber line on the timeline and a "fuse guard" warning on Plan, with the advice to spread those cues ≥ 0.5 s apart or move some to another box.

## How the planner thinks
For each effect you enter:
- **Effect starts at**: when you want it to go off (show clock; `83.5` or `1:23.5`).
- **Built-in fuse time**: the item's own safety fuse, from lighting to effect. Time a spare of the same product; consumer items vary a lot.
- **Duration**, used for the timeline.
- **Channel**.

Then for every channel:
- **Fire time** = the earliest *(effect time − built-in fuse)* among its effects.
- Effects needing to light later on the same channel are **chained with delay fuse**:
  `cut length = (light time − fire time) ÷ burn rate + splice allowance`
- If the opener must be lit before show time 0, the board clock is shifted so T=0 is the first cue. The plan tells you the offset.

**Totals:**
- **E-matches** = cues × matches per cue (use 2 for redundancy) + spares.
- **Fuse to bring** = total cut length + spare %, rounded up.

**Warnings** cover:
- channels beyond the board
- effects with 0 s fuse time entered
- chains over 36 in (long fuse drifts)
- more than 4 channels firing at the same instant (battery load)

**Set the burn rate from a test burn** (Rig settings). The default 2.5 s/in (≈30 s/ft) is only a typical visco figure. Rates vary by brand, batch, humidity and temperature, and every timing in the plan depends on this number.

**Auto-assign channels:** with effects ≤ channels, each gets its own channel in time order. With more effects than channels, it cuts the sequence at the biggest time gaps and chains neighbours onto shared channels.

## Running a show
1. **Shows**: build the show and check it on the timeline.
2. **Plan**: buy and cut fuse and matches from the prep list; rig using the cue sheet (CH → items, cut lengths).
3. Hook up matches **with the arm key out**. Go to your firing position.
4. **Play**:
   - Tap **Upload**. The board verifies the cue count and duration.
   - Insert the key. Every show channel must show continuity, and missing channels are named.
   - Safety OFF → **ARM** → **hold START SHOW 3 s**.
5. The boxes count down (5 s to 10 min, you choose) with beeps, then each fires its cues on its own clock. The app shows T+, fired/total, the next cue, and the drift of each cue in the log.
6. **ABORT ALL** (one tap), DISARM, leaving the app, pulling any key or losing any box all stop the show on every box. Cues already fired can't be undone, and nothing further fires.

While a show runs, only the Boxes and Play tabs are reachable, and ABORT ALL stays on screen.

## App-side safety (on top of the board's interlocks)
- Safety switch starts ON and turns back ON after every show, abort, disconnect or backgrounding.
- ARM, channel buttons and START are disabled until their checklists are all ✓.
- Hold-to-fire (1.5 s per channel) and hold-to-start (3 s), cancelled by releasing or by the board disarming mid-hold.
- A stale status link (no update for 2 s) blocks arm, fire and start.
- The app sends a heartbeat PING every second. The board stops everything if it misses 3 s.
- The board must hold *this exact* plan (cue-by-cue signature) before START is offered. Editing the show requires re-uploading.

## Project layout
```
app/src/main/java/com/gus/pyroigniter/
  BleManager.kt           scanner + one BoxLink per box (bond, MTU, serialised writes, heartbeat)
  Simulator.kt            dry-run boxes (firmware v3 protocol, in-app only)
  Announcer.kt            text-to-speech + generated siren and buzzer tones
  IgniterViewModel.kt     status parsing, safety logic, shows CRUD, upload/verify, playback
  MainActivity.kt         permissions, vibration, share sheet, disarm on background, store hooks on open
  (src/github) StoreHooks.kt, update/AppUpdater.kt, ui/UpdateUi.kt   self-updates from GitHub (GitHub build only)
  (src/play)   StoreHooks.kt                                         no-op: Play does the updating
  show/Show.kt            Show / Effect / RigSettings + JSON
  show/ChannelAssigner.kt automatic box/channel assignment
  show/Vault.kt           effects vault (items shared by every show)
  show/Snap.kt            timeline snapping
  show/Layout.kt          site map model, distances, lead lengths, auto-place
  ui/LayoutDesigner.kt    2D site map designer + Plan-tab preview
  show/Planner.kt         cue times, fuse lengths, match counts, warnings, upload script
  show/ShowRepository.kt  one JSON file per show in app storage
  ui/IgniterApp.kt        header + bottom tabs
  ui/FireTab.kt           connect, status, arm, channel grid
  ui/ShowsTab.kt          show list, editor, effect + rig dialogs, auto-assign
  ui/PlanTab.kt           summary, checks, prep list, cue sheet
  ui/PlayTab.kt           pre-show checklist, upload, start, live show
  ui/Timeline.kt          read-only timeline (live playhead) + draggable editor timeline
  ui/Theme.kt             colour scheme, type scale, shapes, vector icons
  ui/Widgets.kt           logo, chips, countdown picker, live banner
  ui/Common.kt            colours, HoldButton, fields, time parsing
app/src/test/.../PlannerTest.kt   planner unit tests
```
