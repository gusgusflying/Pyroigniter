# Contributing

Bug reports, fixes and hardware notes are welcome.

## Issues

- **Bugs:** use the bug template, with the versions of every part involved, your boards, and the desktop log
  (Fire tab → log → Save) or the phone log.
- **Security problems:** don't open a public issue; see [SECURITY.md](SECURITY.md).

## Pull requests

1. Fork the repo and branch from `main`.
2. Keep each PR to one change.
3. Build and test:
   - firmware: compile for both boards (see the README's Building section);
   - desktop: `cd desktop && ./gradlew test`;
   - Android: `cd android && ./gradlew testGithubReleaseUnitTest`.
4. Bench test anything that touches arming or firing with bulbs or 2 Ω loads, and say so in the PR.
5. Don't change `latest.json`, `apk/`, `desktop-updates/` or `firmware-updates/`. They are the live update feeds the apps read and
   are updated only with a release.

Changes to the safety limits (arm key, timeouts, pulse length, channel limits) need a clear reason, and
the matching change in both apps.

## Never commit

Signing keystores (`*.jks`, `keystore.properties`), `local.properties`, or a `PyroConfig.h` with a real key.
They're in `.gitignore`. Check with `git status` before committing.

## License

By contributing you agree that your contribution is licensed under the [GPL-3.0](LICENSE).
