# Google Play: store listing and Play Console answers

Copy-paste material for Play Console. Everything in *italics* is a note for you, not text to paste.

## Main store listing

**App name** (max 30): `PyroIgniter`

**Short description** (max 80):
`Plan fireworks shows and fire them safely from your phone with PyroIgniter boxes`

**Full description** (max 4000):

```
PyroIgniter is the control app for PyroIgniter firing boxes: plan a fireworks display on your phone, then run it over Bluetooth with layers of safety between you and every cue.

REQUIRES PYROIGNITER HARDWARE. This app controls ESP32-based PyroIgniter firing boxes (open-source designs at github.com/gusgusflying/pyroigniter). It does nothing on its own.

PLAN
• Build a show on a timeline from your own effect library (cakes, shells, fountains, comets, mines…)
• Built-in delays and fuse lengths are worked out for you, with a cue sheet and an e-match / fuse shopping list
• Automatic channel assignment across several boxes
• Site layout to place every box and effect

FIRE
• Upload the show to each box. Each box checks the cue list it received, then runs the timing itself, so a Bluetooth hiccup can't shift a cue
• Single channels, countdown firing, and full shows on several boxes at once
• Live continuity check on every channel: you see what's connected before you arm

ADVANCED MODE
• Play the show's music from the phone. Every box stays in time with what you hear, with a live timing check for each box

SAFETY FIRST
• A physical arm key on every box: nothing can fire with it out
• App safety switch, hold-to-start, arm timeouts and a constant heartbeat. Losing a box, pulling a key or leaving the app stops everything
• Encrypted, passkey-paired Bluetooth
• Voice and siren warnings while boxes are armed
• Dry-run mode with pretend boxes, for practice with nothing connected

PRIVACY
No account, no ads, no tracking, and no internet access at all. Your shows stay on your phone.

Fireworks are dangerous. Follow your local laws, permits and safety distances. Use only consumer or professional fireworks you're legally allowed to fire, and always test with lamps or test loads before connecting e-matches.
```

**App icon:** `play-icon-512.png` (512×512) · **Feature graphic:** `feature-graphic-1024x500.png`
**Screenshots:** *2–8 phone screenshots (take them on your phone: Fire tab with a box, Shows tab, Plan/timeline, Play tab in advanced mode). A dry run works well for clean screenshots.*

**Category:** Tools · **Tags:** *pick the closest: Remote control / Event planning*
**Contact email:** *your email (shown publicly on the store page)*
**Privacy policy URL:** `https://github.com/gusgusflying/pyroigniter/blob/main/docs/privacy-policy.md`

## App content (Policy → App content)

| Section | Answer |
|---|---|
| Privacy policy | the URL above |
| Ads | **No**, the app has no ads |
| App access | **All functionality is available without special access** *(no login). In the notes, explain: "Requires PyroIgniter firing hardware. Use ⋮ → Dry run mode to try every screen with simulated boxes."* |
| Content rating (IARC) | Category **Utility / Productivity / Communication / other**. Answer **No** to violence, sexuality, language, controlled substances, gambling, user interaction / sharing, location sharing and digital purchases. |
| Target audience | **18 and over only**. *Not designed for children: it controls firing equipment.* |
| News app | No |
| COVID-19 apps | No |
| Data safety | **No data collected, no data shared** (see below) |
| Government app | No |
| Financial features | None |
| Health | None |
| Advertising ID | Doesn't use it |

### Data safety form
- *Does your app collect or share any of the required user data types?* **No.**
- *Is all user data encrypted in transit?* *(not applicable: nothing leaves the phone)*
- *Do you provide a way for users to request that their data be deleted?* *(nothing is collected; uninstalling deletes everything)*

The Play build has **no internet permission**. Bluetooth is used only to talk to the user's own boxes. Show exports are user-initiated through Android's share sheet, which Google doesn't count as collection.

### Permissions you may be asked about
- **Nearby devices (BLUETOOTH_SCAN / CONNECT):** to connect to the user's PyroIgniter firing boxes. Declared `neverForLocation`.
- **Location (Android 11 and older only, `maxSdkVersion 30`):** required by Android for Bluetooth scanning on those versions. Never read.

## Closed test (required for new personal accounts)
- At least **12 testers**, opted in **continuously for 14 days**. They must join with the opt-in link and install from Play, not from the APK.
- *Tester instructions to send them:* "Join the test with this link, install PyroIgniter from Play and keep it installed for at least 14 days. You don't need any hardware: ⋮ → Dry run mode lets you try everything with pretend boxes. Feedback welcome!"
- Production access questions afterwards: describe how testers used dry run mode and real boxes, what you fixed from their feedback, and that the app is ready.
