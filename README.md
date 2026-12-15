<div align="center">
  <h1>Notification Vault</h1>
  <p>A private, encrypted, open-source Android notification logger and history manager with a Liquid-Glass UI, zero internet permission, and local FTS4 search.</p>
  <img src=".github/assets/icon.png" width="128" height="128" />
  <br><br>

  [![Latest Version](https://img.shields.io/badge/Version-v3.1.1-9575CD?style=flat&logo=github&logoColor=white)](https://github.com/snap24/notification-vault/releases)
  ![Java](https://img.shields.io/badge/Java-21-ED8B00?style=flat&logo=openjdk&logoColor=white)
  ![Android](https://img.shields.io/badge/API-26%2B-3DDC84?style=flat&logo=android&logoColor=white)
  [![License](https://img.shields.io/badge/License-GPLv3-blue?style=flat&logo=gnu&logoColor=white)](LICENSE)
  <img alt="GitHub Downloads (all assets, all releases)" src="https://img.shields.io/github/downloads/snap24/notification-vault/total">

</div>

---
<h3>Notification Vault securely logs and manages your notification and toast history completely locally on your device.</h3>

## Core Features

- **SQLCipher 256-Bit & FTS4 Compaction:** Encrypts every database page with 256-bit SQLCipher backed by Android Keystore, paired with fast FTS4 full-text search that keeps large 80k+ log histories compact on disk.
- **Complete Offline Privacy:** Operates 100% offline with zero `INTERNET` permission, zero telemetry, and zero ads; external repository or support links only open your browser when tapped.
- **Liquid-Glass UI & Predictive Back:** Frosted translucent glass surfaces across cards, dialogs, and bottom sheets with **Android 12+ RenderEffect blur**, Day & AMOLED Dark modes, 5 accent color themes, and full **Android Predictive Back** support.
- **Multi-Profile Switching & Redaction Mode:** Seamlessly filter or combine **Personal, Work, Clone, and Private** profile logs via a swipeable floating switcher/redaction orb, with one-tap **View / Hide** redaction controls on logs, bundles, and toast history.
- **Capture & Rules Controls:** Dedicated Capture and Rules sub-pages with per-app capture toggles, keyword allow/block filters, metadata filter chips, optional consecutive notification bundling, and configurable per-app duplicate counter stacking (`x2, x3`).
- **Encrypted Media Vault & Gallery:** Captures notification images (`EXTRA_PICTURE`, `pictureIcon`, and URI attachments) encrypted at rest, with an in-app per-app photo grid, swipeable zoomable viewer, and batch export or wipe tools.
- **Multi-Date Frosted Calendar & Auto-Delete:** Select single dates, multiple separate dates, or contiguous date ranges to filter or clear logs and toasts, plus global and per-app rolling auto-delete rules while preserving starred notifications.
- **Interactive Analytics & Vault Health:** Inspect trends across `Today`, `7d`, `30d`, `All`, or custom calendar ranges with hourly vs daily/monthly charts, day-of-week breakdowns, repeat-noise savings, Personal/Work split, and storage metrics.
- **Encrypted `.vault` & Automated Cloud Backups:** High-speed password-encrypted `.vault` backups (and optional JSON export), plus scheduled WorkManager backups to any SAF folder with a choice of timestamped snapshots or updating a single `notivault_backup.vault` file.
- **Toast History, Widgets & Quick Controls:** Optional Accessibility-backed toast logger (`NotiVault Toast Recorder`), Quick Settings tile, persistent Quick Access shortcut, and home screen widgets (`Vault Dashboard`, `Notification Feed`, `Quick Capture`).
- **15-Language Localization:** Fully translated across English and 14 localized language packs (`ar`, `de`, `es`, `fr`, `id`, `in`, `it`, `ja`, `ko`, `pl`, `pt-BR`, `ru`, `tr`, `zh-CN`).

## Security Architecture

- **Key Management:** Master keys are generated inside hardware-backed `AndroidKeyStore` (TEE/StrongBox) to unwrap the random 256-bit SQLCipher passphrase without ever storing plaintext keys.
- **Self-Healing Keystore & Backup Protection:** Excludes Keystore-bound preferences and encrypted DB files from Android Auto Backup (`backup_rules.xml` / `data_extraction_rules.xml`) to prevent stale-key crashes on fresh installs, and safely handles key recovery on biometric changes (`KeyPermanentlyInvalidatedException`) without silent data loss.
- **Media Security:** Captured images stay encrypted on disk, decode strictly in memory for previewing, and are never written as plaintext unless manually exported.

<details>
<summary><h3><b>Interface Gallery</b></h3></summary>
<br>
<div align="center">
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/1.jpg" width="200" hspace="10" vspace="10" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/2.jpg" width="200" hspace="10" vspace="10" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/3.jpg" width="200" hspace="10" vspace="10" />
  <br><br>
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/4.jpg" width="200" hspace="10" vspace="10" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/5.jpg" width="200" hspace="10" vspace="10" />
  <img src="fastlane/metadata/android/en-US/images/phoneScreenshots/6.png" width="200" hspace="10" vspace="10" />
</div>
</details>

## Build Requirements

1. Clone: `git clone https://github.com/snap24/notification-vault.git`
2. Environment: Android Studio Koala+, JDK 21.
3. SDK: `minSdk 26` (Android 8.0), `compileSdk` & `targetSdk 35` (Android 15).
4. Execution: Run `./gradlew assembleRelease` (built with `dependenciesInfo` disabled and R8 shrinking enabled for clean, reproducible APKs).

## Credits

Thanks to [@nvllz](https://github.com/nvllz) for background capture CPU & memory optimizations, per-app capture rule fixes, and Logs/Apps data-loading improvements merged in [#34](https://github.com/snap24/notification-vault/pull/34), [#35](https://github.com/snap24/notification-vault/pull/35), and [#36](https://github.com/snap24/notification-vault/pull/36).

## Available On

<a href="https://f-droid.org/packages/com.zygisk_enc.notivault"><img src=".github/assets/badge_fdroid.png" height="60" alt="Get it on F-Droid" /></a>
<a href="https://github.com/snap24/notification-vault/releases"><img src=".github/assets/badge_github.png" height="60" alt="Get it on GitHub" /></a>

## Support

Notification Vault stays free, open source, offline, and ad-free. If you find it useful, consider supporting future updates:

[![Buy Me a Coffee](https://img.shields.io/badge/Buy%20Me%20a%20Coffee-FFDD00?style=for-the-badge&logo=buy-me-a-coffee&logoColor=black)](https://buymeacoffee.com/snap24)

## License

<a href="LICENSE"><img src=".github/assets/gplv3.svg" height="90" alt="GPLv3"></a>

This project is licensed under the GNU General Public License v3.0. See [LICENSE](LICENSE) for details.

---
<div align="center">
  Maintained by Chinmai H B
</div>
