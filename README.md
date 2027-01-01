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
* **Full, partial, and scrolling screenshots:** Save lossless PNG or JPG in 5 shapes (rectangle, circle, ellipse, rounded, or freehand), drag anywhere to select, or capture long pages with **Scrolling Screenshot (Experimental)**.
* **Built-in Edit & Redact + 1-tap Copy:** Draw, redact, or blur sensitive details completely offline before sharing, and copy screenshots or recordings to the clipboard in one tap.
* **Screen recording with real audio:** Full screen or custom area (`Free`, `1:1`, `9:16`, `16:9`) with system audio, optional mic, pause/resume, and touch indicators.
* **Dual persistent gestures:** Configure two independent multi-finger gestures (plus draw your own custom shape with 1 to 4 fingers) that keep working in the background and after reboot.
* **Built-in gallery and 20 languages:** View, filter, multi-select, copy, edit, share, or delete captures inside the app, choose any save folder, and switch between 20 fully translated languages. See the full [Changelog](CHANGELOG.md).

## Setup
1. Install and start **Shizuku** (or **Shizuku+**).
2. Download the latest APK from [Releases (`v4.1.8`)](https://github.com/Y8765/ShizuShot/releases/latest) and install it (recommended: install via [Obtainium](https://github.com/ImranR98/Obtainium) or a Shizuku installer for automatic updates and no Android restricted settings block).
3. Open **ShizuShot** and grant the requested permissions. If Android 13+ blocks "Display over other apps" on direct APK installs, follow the animated unlock guide inside the app or open **App info → ⋮ → Allow restricted settings** once.

### Xiaomi / POCO / Redmi (HyperOS & MIUI): black screenshots or app not working
**There is a solution.** HyperOS adds its own check inside `WindowManagerService` (`notAllowCaptureDisplay`) that blocks non-root `FLAG_SECURE` capture while **system optimization** (called **MIUI optimization** on older versions) is on. A user reports that turning it off fixed the app.

**Turn off system optimization:**
1. Open **Settings → Additional settings → Developer options**. If it is missing, open **Settings → About phone** and tap the **OS version** 7 times first.
2. Scroll down to the **Autofill** section and find **Reset to default values**. In ShizuShot 4.1.7 and later, **Settings → About → Xiaomi / HyperOS Setup Tip → Developer Options** takes you straight to it.
3. Tap **Reset to default values 4 times quickly**, less than a second apart. If nothing appears, wait a moment and try again, because a pause starts the count over.
4. **Turn on system optimization** now appears just below. Turn it **OFF** and confirm.
5. Open Shizuku and ShizuShot again.

This can reset some app permissions, and you can turn it back on at any time.

**Also recommended, especially if Shizuku does not connect:**
- Use the latest **Shizuku from GitHub (or Shizuku+)** instead of the outdated Play Store version.
- In **Developer options**, enable **USB debugging (Security settings)** and **Disable child process restrictions**.
- In **App info** for both **Shizuku** and **ShizuShot**, enable **Autostart** and set **Battery** to **No restrictions**.

## Security & Verification
* **VirusTotal (`v4.1.8`):** [0 / 67 detections (Clean)](https://www.virustotal.com/gui/file/5b24bbcc60c7e6a222ebb16ca45603e85d77379f4b6794c162ee7d5910e297bb)
* Every release includes a `.sha256` checksum file built transparently via GitHub Actions.

## Disclaimer & Limitations
* **Device testing note:** ShizuShot is directly tested only on a **OnePlus 15R (Android 17)** and **Android emulators**, and has not been physically tested on other devices.
* **Testers are welcome:** some fixes can only be confirmed on real phones, especially Honor, Xiaomi / POCO and MediaTek devices. Please [open an issue](https://github.com/Y8765/ShizuShot/issues) with what works, what does not, and the Diagnostics Report from **Settings → About**.
* **DRM and streaming apps:** ShizuShot bypasses Android's software `FLAG_SECURE` restriction, not hardware DRM. Streaming services and apps protected by hardware Widevine L1 DRM (such as Netflix, Disney+, Prime Video, and similar platforms) render video in a secure hardware layer, so captured video frames will likely appear black and are not supported.
* **User responsibility:** ShizuShot is provided "as is", without warranty of any kind. Using this tool is entirely at your own responsibility. The author assumes no responsibility or liability for how you use this app, including any data loss, account restrictions, copyright issues, or violations of third party app terms or local laws. Please respect other people's privacy and only capture content you have the right to save.

## License
This project is open source and licensed under the **MIT License**. See [LICENSE](LICENSE) for full details.
