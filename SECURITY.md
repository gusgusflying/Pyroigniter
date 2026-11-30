# Security

PyroIgniter fires pyrotechnics, so security bugs here can hurt people. Please report them privately.

## Reporting

- Use GitHub's **Report a vulnerability** button (Security tab → Advisories), or
- open an issue that only asks for a private contact. Leave the details out of the issue.

Include the part and version (box firmware, PyroLink, desktop or Android), and the steps to reproduce.
You'll get a reply within 7 days.

In scope:
- anything that could fire, arm or keep a box armed without the operator meaning it to;
- bypassing the arm key, the network key, the HMAC or the Bluetooth passkey;
- update packages or firmware images that install without a valid signature or SHA-256.

## Supported versions

Only the latest release of each part gets fixes. See [CHANGELOG.md](CHANGELOG.md).

## Default keys

The default network key and Bluetooth passkey (`482913`) in this repo and in the prebuilt firmware are public.
That is known and is not a vulnerability. Set your own key before using real e-matches
(desktop app: Settings → Firmware updates → Network settings).

## Not a substitute for safe practice

The firmware enforces a physical arm key, a 3 s boot hold-off, a 60 s arm timeout, a 3 s heartbeat,
500 ms firing pulses and a limit of 4 channels at once. None of it replaces local laws, permits, safe
distances, or bench testing with bulbs or 2 Ω loads before real e-matches.
