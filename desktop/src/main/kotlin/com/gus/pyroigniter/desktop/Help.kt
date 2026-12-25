package com.gus.pyroigniter.desktop

import com.gus.pyroigniter.desktop.ui.openInBrowser
import java.io.File

/** Opens the help page in the browser. */
fun showHelp(state: AppState) {
    val file = File.createTempFile("pyroigniter-help", ".html")
    file.writeText(HELP_HTML)
    openInBrowser(state, file)
}

private val HELP_HTML = """<!DOCTYPE html><html><head><meta charset="utf-8"><title>PyroIgniter help</title>
<style>body{font:14px/1.5 system-ui,Segoe UI,Arial;max-width:820px;margin:28px auto;padding:0 16px;color:#222}
h1{margin-bottom:4px}h2{margin-top:28px;border-bottom:1px solid #ddd;padding-bottom:4px}code,kbd{background:#eee;padding:1px 4px;border-radius:3px}
table{border-collapse:collapse}td,th{border:1px solid #ddd;padding:3px 8px;text-align:left}</style></head><body>
<h1>PyroIgniter desktop</h1>
<p>Plans shows and fires them through a PyroLink (an ESP32 on USB) that talks to the boxes over ESP-NOW, with LoRa as a backup on Heltec V3 boards.</p>

<h2>Layout</h2>
<ul><li><b>Shows</b>: show library, show editor, products and rigging.</li>
<li><b>Fire</b>: PyroLink connection, safety, boxes, log.</li>
<li><b>⚙</b>: settings. <b>?</b>: this page.</li>
<li>The header shows the PyroLink link, dry run, test mode, LoRa and safety state. <b>ABORT</b> appears whenever anything is armed or running.</li></ul>

<h2>Shows</h2>
<ul><li>Shows save automatically to the library folder (Shows → Folder).</li>
<li>Show cards: length, cues, effects, boxes, last edit, plan status. Buttons: export (for the phone), duplicate, delete.</li>
<li>Editor tabs: <b>Timeline</b> (<kbd>Ctrl+1</kbd>), <b>Plan</b> (<kbd>Ctrl+2</kbd>), <b>Site</b> (<kbd>Ctrl+3</kbd>), <b>Player</b> (<kbd>Ctrl+4</kbd>).</li></ul>
<h3>Timeline</h3>
<table><tr><td><kbd>Space</kbd></td><td>play / stop</td></tr><tr><td><kbd>P</kbd> or <kbd>Enter</kbd></td><td>place the picked product at the cursor</td></tr>
<tr><td><kbd>Del</kbd></td><td>delete selection</td></tr><tr><td><kbd>←</kbd> <kbd>→</kbd></td><td>nudge 0.1 s (<kbd>Shift</kbd> 1 s)</td></tr>
<tr><td><kbd>Ctrl+D</kbd></td><td>duplicate</td></tr><tr><td><kbd>Ctrl+C</kbd> / <kbd>Ctrl+V</kbd></td><td>copy / paste at cursor</td></tr>
<tr><td><kbd>Ctrl+Z</kbd> / <kbd>Ctrl+Y</kbd></td><td>undo / redo</td></tr><tr><td><kbd>Ctrl+scroll</kbd></td><td>zoom</td></tr>
<tr><td>right-click</td><td>more actions</td></tr></table>
<ul><li>Effects list: your products, shared by every show. Drag onto the timeline or double-click to add at the cursor. Editing a product updates every placement.</li>
<li>Music: pick a track; "starts at" is the show time the music begins (negative = the show starts partway into the song).</li>
<li>Channels are assigned automatically in firing order. Show settings → <i>Pick channels manually</i> keeps them where you put them.</li></ul>
<h3>Planner rules</h3>
<ul><li><b>Effect time</b>: when the effect should start (show clock).</li>
<li><b>Built-in delay</b>: the product's own time from lighting to effect, lift included. Time a spare.</li>
<li>Fire time of a channel = earliest (effect time − built-in delay) of its effects.</li>
<li>Later effects on the same channel are chained with delay fuse: length = (light time − fire time) ÷ burn rate + splice allowance.</li>
<li>If a cue must fire before show time 0, every box's clock is shifted so its T=0 is the first cue.</li>
<li>Fuse guard: a box pulses at most 4 channels at once (500 ms each); extra cues wait for a free slot and are flagged.</li></ul>
<h3>Rig settings (per show)</h3>
<ul><li>Boxes, channels per box, fuse type (sets a typical burn rate: time your own roll and enter it), splice allowance, spare %, matches per cue.</li>
<li>Igniters: type, battery volts, box series resistance, lead resistance. Current per channel = V ÷ (box R + leads + matches in series × the match's highest resistance). Green: at or above the recommended current. Amber: above all-fire, below recommended. Red: below all-fire.</li></ul>
<h3>Plan and Site</h3>
<ul><li>Plan: cue sheet per box, fuse cuts, totals (cues, e-matches, fuse to bring), errors and warnings. File → Printable cue sheet / CSV.</li>
<li>Site: place boxes, effects and the operator on a map; shows the keep-clear distance (audience along the bottom edge) and lead length per effect (+25 % slack).</li></ul>
<h3>Products and rigging</h3>
<ul><li><b>Import list (CSV)</b>: CSV or tab-separated text. Columns are matched by name: Description/Name, Part Number/SKU, Manufacturer/Brand, Type/Category, Shots/Tubes, Prefire/Fuse Delay/Lift, Duration, Size. Finale 3D inventory files import as they are. Times over 60 in a column are read as milliseconds. Re-importing a file of the same name replaces its products.</li>
<li><b>Time it</b>: enter the delay (light to first effect) and duration you measured. Your timings are marked ✓, sort first, and survive re-imports.</li>
<li><b>Add</b>: puts the product in your Effects, and at the cursor of the open show.</li>
<li>Fuse types and igniters are reference data with typical values from makers' listings and spec sheets.</li></ul>

<h2>Fire</h2>
<ul><li>The app connects to a PyroLink on USB at start-up. Otherwise pick its port and Connect.</li>
<li><b>Safety</b> must be off to arm. Turning it on disarms every box this app armed; link problems turn it on.</li>
<li>A box arms only with: link live, fresh status, not owned by the phone, arm key in, key-on check finished, at least one channel with continuity.</li>
<li>Single channels: arm the box, click a channel (green = continuity). The fire overlay lists the channels; type <code>FIRE</code> and Enter. The buzzer sounds for 0.7 s, then the boxes fire. Esc or Cancel stops it.</li>
<li><b>ABORT ALL</b>, <kbd>Esc</kbd>, or the PyroLink's PRG/BOOT button stop and disarm every box.</li>
<li>Box card fields: radio path, RSSI (average), LoRa RSSI/SNR, status age, key and pack volts, continuity mask, owner, queue, clock sync error, show, firmware.</li>
<li>Log views: <b>All</b> (events, commands with acknowledgement round-trip), <b>Events</b>, <b>Raw</b> (every line to and from the PyroLink), per-box filter. Pause, Copy, Save.</li></ul>
<h3>Box safeguards (firmware)</h3>
<ul><li>Disarms after 60 s armed with no activity, 3 s without a heartbeat, on link loss, arm key out, DISARM or ABORT.</li>
<li>The armed controller (phone or desktop) is the only one obeyed until the box is safe again.</li>
<li>Post-fire check: after a pulse the box watches that channel for about 1.5 s. Continuity lost = confirmed. Settings → Firing rules → Strict makes a closed channel a failure and aborts that box during a show.</li></ul>

<h2>Running a show (Player)</h2>
<ol><li>Open the show, Player tab. Upload: each box gets and verifies its cues.</li>
<li>Safety off, arm the boxes, Start show, confirm.</li>
<li>Every box counts down (5–600 s, Settings → Player). Music starts at its planned point.</li>
<li>The PyroLink sends the music clock 20 times a second; each box reports its clock error (timing check).</li></ol>
<ul><li>Speaker delay: how late the speaker plays (0 wired, about 150–250 ms Bluetooth).</li>
<li>If the app closes, hangs or the USB cable comes out, the PyroLink tells every box within 3 s and they disarm.</li></ul>

<h2>LoRa backup (915 MHz, Heltec V3 only)</h2>
<ul><li>Settings → Radio / LoRa: <b>Off</b> (ESP-NOW only), <b>Auto backup</b> (a box moves to LoRa when its ESP-NOW is lost or weak and back when it recovers), <b>LoRa only</b>.</li>
<li>Commands over LoRa take about 0.1–0.2 s. Boxes without LoRa (DevKit) stay on ESP-NOW.</li>
<li>Every board needs its 915 MHz antenna before LoRa is turned on. It can't be changed while anything is armed.</li></ul>

<h2>Testing</h2>
<ul><li><b>Dry run</b> (Settings → Testing): a simulated PyroLink with 2 boxes. Arming, firing, shows, LoRa failover and the post-fire check behave as real; nothing real is touched. Pretend hardware options: matches connected, fired matches stay closed, out of ESP-NOW range.</li>
<li><b>No-match test</b>: runs arming, firing and shows with the outputs energized and nothing connected. Every box must read all channels open with the key in, and re-checks before every pulse.</li></ul>

<h2>Sending a show to the phone</h2>
<ul><li>File → Send show to phone: plug a box (firmware 4.4+) in by USB and click Send. The box holds one show; the phone offers to import it the next time it connects to that box. No network is used.</li>
<li>Or File → Export show and share the .json file.</li></ul>

<h2>Firmware updates</h2>
<ul><li>Settings → Firmware updates. One-time: Install compiler (about 1.2 GB download).</li>
<li><b>New firmware</b>: checked at start and every 6 hours from GitHub. Download firmware gets it without an app update; nothing is flashed until you update a board. Use built-in goes back to the version inside the app.</li>
<li><b>USB</b>: plug the board in, Update…, check box number, passkey and channels, confirm key out and no matches, Compile &amp; upload (1–3 minutes).</li>
<li><b>Over the radio</b> (box 4.8.1+, PyroLink 1.5+, ESP-NOW): Update over radio… The box must be SAFE with the key out. It checks the image (SHA-256, built for this box and board, ESP32 image check) before switching, and returns to its old firmware if the new one doesn't link back within 2 minutes.</li>
<li><b>Network settings</b>: network key and Wi-Fi channel, the same on every board. A new key means re-flashing every board.</li>
<li>Box: hold PRG/BOOT 5 s while SAFE to forget paired phones.</li></ul>

<h2>Other settings</h2>
<ul><li>App updates: checked at start and every 6 hours from GitHub; install keeps your shows and settings; you can go back to the installed version.</li>
<li>Sounds &amp; voice: "Box N armed" when a box arms, siren every few seconds while armed, buzzer when fire is confirmed.</li></ul>
</body></html>"""
