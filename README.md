<p align="center">
  <img src="fastlane/metadata/android/en-US/images/icon.png" width="120" alt="ShizuShot Logo" />
</p>

<h1 align="center">ShizuShot</h1>

Bypass `FLAG_SECURE` to take screenshots and record your screen in any app that blocks capture, including WhatsApp, Telegram, Incognito browsers, and many more. Even for regular apps, ShizuShot is built to be a fast, clean everyday screenshot and screen recording tool, powered by [Shizuku](https://shizuku.rikka.app/) (works with both Shizuku and Shizuku+) with no root required.

## Screenshots

| Home | Custom Gestures | Settings |
| :---: | :---: | :---: |
| <img src="docs/screenshots/01_home.png" width="240" alt="Home" /> | <img src="docs/screenshots/02_gesture_picker.png" width="240" alt="Custom Gestures" /> | <img src="docs/screenshots/03_settings.png" width="240" alt="Settings" /> |

## Android Compatibility

| Android Version | Bypass `FLAG_SECURE` | Details |
| :--- | :---: | :--- |
| **Android 14, 15, 16, 17+** | **Works (No Root)** | Uses `IWindowManager` capture through `system_server`, which is allowed to capture protected layers without root. |
| **Android 9, 10, 11** | **Works (No Root)** | Uses a secure virtual display through Shizuku, which Android 9 to 11 permits without root. |
| **Android 12, 13** | **Requires Root Shizuku** | Regular apps still capture normally without root, while `FLAG_SECURE` bypass needs Shizuku in root mode because Google blocked shell (UID 2000) secure displays in Android 12 and 13 before adding `IWindowManager` capture in Android 14. |

## Features
* **Great everyday capture and recording tool:** Clean, fast interface with one app icon, Quick Settings tiles, home widget, and a freely draggable, rotatable floating quick bar.
* **Private and offline by design:** Works completely offline with no internet needed, zero tracking, zero ads, and zero data collection (internet is only used optionally to check GitHub Releases for updates).
* **Full and partial screenshots:** Save lossless PNG or JPG in 5 shapes (rectangle, circle, ellipse, rounded, or freehand).
* **Screen recording with real audio:** Full screen or custom area (`Free`, `1:1`, `9:16`, `16:9`) with system audio, optional mic, pause/resume, and touch indicators.
* **Custom gestures:** Multi-finger swipes, long press, or draw your own shape with 1 to 4 fingers.
* **Built-in gallery and 20 languages:** View, filter, multi-select, share, or delete captures inside the app, choose any save folder, and switch between 20 fully translated languages.

## Setup
1. Install and start **Shizuku** (or **Shizuku+**).
2. Download the latest APK from [Releases (`v4.1.1`)](https://github.com/Y8765/ShizuShot/releases/latest) and install it (recommended: install via [Obtainium](https://github.com/ImranR98/Obtainium) or a Shizuku installer for automatic updates and no Android restricted settings block).
3. Open **ShizuShot** and grant the requested permissions. If Android 13+ blocks "Display over other apps" on direct APK installs, follow the animated unlock guide inside the app or open **App info → ⋮ → Allow restricted settings** once.

## Security & Verification
* **VirusTotal (`v4.1.1`):** [0 / 67 detections (Clean)](https://www.virustotal.com/gui/file/5014e4c57dc4cb9a819fbf867fd796b08b2e099a90b5a98937a56bea27a76998)
* Every release includes a `.sha256` checksum file built transparently via GitHub Actions.

## Disclaimer & Limitations
* **Xiaomi / POCO HyperOS 2 & 3 (FLAG_SECURE Black Screen Workaround):** HyperOS blocks non-root `captureDisplay` on `FLAG_SECURE` windows unless System/MIUI Optimization is disabled (`persist.sys.miui_optimization=false`). To fix black screenshots on HyperOS 2 or 3: open **Developer Options**, scroll to the bottom, tap **Reset to default values** 4 to 5 times until **Turn on System optimization** appears, and toggle it **OFF** (note: this may reset some app permissions once, and can be re-enabled anytime). Also enable **USB debugging (Security settings)** and use the latest GitHub Shizuku or Shizuku+.
* **DRM and streaming apps:** ShizuShot bypasses Android's software `FLAG_SECURE` restriction, not hardware DRM. Streaming services and apps protected by hardware Widevine L1 DRM (such as Netflix, Disney+, Prime Video, and similar platforms) render video in a secure hardware layer, so captured video frames will likely appear black and are not supported.
* **User responsibility:** ShizuShot is provided "as is", without warranty of any kind. Using this tool is entirely at your own responsibility. The author assumes no responsibility or liability for how you use this app, including any data loss, account restrictions, copyright issues, or violations of third party app terms or local laws. Please respect other people's privacy and only capture content you have the right to save.

## License
This project is open source and licensed under the **MIT License**. See [LICENSE](LICENSE) for full details.
