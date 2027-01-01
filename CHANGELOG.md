# Changelog

All notable changes to **ShizuShot** are documented in this file.

## v4.1.9
- **Fixed the screenshot editor on phones with a fixed 3-button navigation bar:** since v4.1.7 its tools were hidden under the bar and could not be pressed. In landscape the same happened to its Save button.
- Partial screenshot and area recording: the confirm button no longer hides under the navigation bar in landscape.
- The editor also stays clear of the camera cut-out again.

## v4.1.8
- **Fixed a v4.1.7 problem:** gestures were ignored while something else was touching the screen, for example the thumb of the hand that holds the phone. Anything that stays still is now left out.
- Gesture Test: says when Shizuku is not running instead of blaming the phone, and also works while both gestures are switched off.
- Long scrolling screenshots are sharp in the built-in viewer. The saved files always were.
- Android 9: recording ordinary apps is more than twice as smooth.
- What's New / Version History now shows every change since the first version, in full and without an internet connection.

**Testers are welcome!** Honor, Huawei, vivo, Motorola, Xiaomi and MediaTek phones are the ones we know least about. Please run the Gesture Test and tell us the result at https://github.com/Y8765/ShizuShot/issues.

## v4.1.7
**Xiaomi / POCO / Redmi: there is a solution!**

If captures are black or ShizuShot does not work on HyperOS or MIUI, a user reports that turning off system optimization fixed it:
1. In ShizuShot open **Settings → About → Xiaomi / HyperOS Setup Tip** and tap **Developer Options**. It opens at **Reset to default values**, in the **Autofill** section.
2. Tap that row **4 times quickly**, less than a second apart. A longer pause starts the count again.
3. **Turn on system optimization** (**MIUI optimization** on older versions) appears just below. Turn it **OFF** and confirm.
4. Open Shizuku and ShizuShot again.

This can reset some app permissions, and you can turn it back on at any time. The button in the app now jumps to the right row. It used to look for a switch that is hidden at that point.

**Your captures are safer**
- Gallery: Delete no longer removes selected items that a filter has hidden.
- Editor: asks before discarding your work, and keeps it when the phone is folded or changes theme. The original is replaced only after the edited picture is complete.
- Recording stops and is saved when storage is almost full, instead of losing the file.
- Recordings and screenshots no longer interrupt each other when one starts while the other is finishing.
- Captures from before a reinstall can be deleted, after Android asks you.

**Gestures**
- Far fewer accidental gestures in games and on tablets: the fingers have to land together and move at once. Palms are ignored.
- New Gesture Test in Settings -> About shows live whether your phone lets ShizuShot read touches.
- New installs on Motorola avoid the sideways swipes that the phone uses itself.

**Recording**
- The microphone and sound buttons only light up when there is a real source, and you are told if Android stops the system audio.
- Turning the phone during an area recording shows the whole screen instead of the wrong part.
- Smoother recording of protected apps on Android 9 to 11, and of all apps on 12 and 13 when a protected window is open.

**Viewing and compatibility**
- Long screenshots open at full width with drag and pinch, and no longer crash on high-resolution screens.
- The gallery shows all captures instead of the last 100.
- Android 9: gestures could arrive very late or not at all. They are now read directly, without delay.
- Android 9: asks for the storage permission it needs to save.
- The update download asks for the install permission first, and texts are readable in light mode.

**Testers are welcome!** Honor, Huawei, vivo, Motorola, Xiaomi and MediaTek phones are the ones we know least about. Please run the Gesture Test and tell us the result at https://github.com/Y8765/ShizuShot/issues.

## v4.1.6
A reliability update for gestures, screen recording and scrolling screenshots.

**Gestures**
- Much faster response when ShizuShot has been in the background, and the shutter flash appears as soon as the picture is taken.
- Fixed gestures that worked only sometimes. A swipe was ignored when a finger landed on the same row or column as the previous one.
- Fixed gestures that never worked on phones that expose many touch devices. ShizuShot listened to three of them at most and could miss the real screen.
- Gestures now return by themselves after Shizuku or the phone restarts, without opening ShizuShot. Non-root Shizuku still has to be started after a reboot.
- The touch listener restarts itself if the system stops it, and keeps working when ShizuShot is in the background, frozen or closed.
- Recording gestures no longer depend on the "background pop-up" permission on Xiaomi, vivo, Honor and Huawei.
- A drawn gesture is now saved to the row it was opened from.
- New installs avoid gestures the phone already uses, such as split screen on HyperOS. Existing choices are not changed.

**Screen recording**
- Fixed sound drifting away from the picture. On affected devices the audio track was longer than the video.
- Fixed a shutdown order that could crash the recorder before the video was complete, leaving a file that would not play.
- A recording that is interrupted, or during which ShizuShot is closed, is saved when it is playable. Files that cannot be played are no longer reported as saved.
- If a video encoder fails to start, ShizuShot tries the next one, down to 720p H.264.
- Taking a screenshot during a recording no longer silences system audio on Android 14 and newer.
- Landscape and tablet recordings keep their full resolution. "1080p" now refers to the short side.
- Phones whose encoder has a size limit now record at the highest size it supports.
- ShizuShot now detects phones that record a black picture and switches to another drawing method.

**Screenshots**
- Scrolling Screenshot now stops by itself at the end of the page, also when something on it keeps moving. The misleading page counter is gone.
- Scrolling Screenshot: floating buttons no longer repeat down the image, pages join more accurately, and the last short scroll is included.
- The editor opens in the new View mode: drag and pinch to look around, and nothing is drawn or hidden until you pick a tool.
- Protected capture is tried again after a temporary failure instead of staying black.
- A notice now explains why protected apps are black when Xiaomi System optimization is on, or on Android 12 and 13 without root.
- The floating preview card and Quick Bar no longer appear inside the next screenshot.

**Stability**
- Deleting a capture now also removes its notification, wherever it is deleted from inside ShizuShot.
- Fixed a crash after a restart before the phone was unlocked, and a possible crash when the microphone is refused in the background.
- Every update now loads the new background service, and leftover touch listeners are cleaned up.
- The Diagnostics Report now shows whether touches are detected and what happened to the last gesture.

**Testers are welcome!**
This version was tested on Android 11 and 17 emulators. Some fixes depend on the phone and still need to be confirmed on real devices:
- Honor / Huawei: multi-finger gestures.
- Xiaomi / POCO / Redmi: protected apps after System optimization is turned off.
- MediaTek phones: screen recordings that used to be black.
- Any phone: H.265 (HEVC), microphone together with system audio, and long recordings.

Please tell us what works and what does not at https://github.com/Y8765/ShizuShot/issues, with the Diagnostics Report from Settings -> About.

**Known limits**
- Xiaomi / POCO HyperOS 2 and 3: protected apps stay black until System optimization is turned off.
- Android 12 and 13: protected apps can only be captured when Shizuku runs with root.
- DRM video (Netflix and similar) and call audio are not supported.
- If gestures still fail on your phone, please send a Diagnostics Report from Settings -> About.

## v4.1.5
- Fixed 1080p / HEVC screen recordings getting cut short at the end during encoder flush (`drainVideoEncoder` now resets its EOS idle counter whenever a frame drains and waits up to 1.5s after the last frame).
- Fixed HEVC falling down to tiny blurry resolutions (e.g. `304x720`) on devices whose HEVC encoder has low height caps: ShizuShot now detects severe HEVC downscaling (<70%) and automatically falls back to crisp full-resolution AVC (`H.264`).
- Rebased AAC audio PTS cleanly to `0.000s` once the `MediaMuxer` starts so audio and video timelines start locked together.

## v4.1.4
- Added automatic universal video encoder fallback (`HEVC HW` -> `AVC HW` -> Google CTS software AVC `c2.android.avc.encoder` / `OMX.google.h264.encoder`) with proper codec cleanup so screen recording works reliably on every Android 9 to 17+ device even if a hardware encoder rejects configuration.
- Added explicit `MediaScannerConnection.scanFile` indexing and empty-file verification when finishing screen recordings so saved MP4s appear immediately in all OEM galleries.

## v4.1.3
- Shortened the `Open` action label across all 20 languages so all 5 Gallery media viewer buttons stay crisp on a single line with zero clipping.
- Added a **Xiaomi / HyperOS Setup Tip** entry directly in **Settings -> About** with a direct **Developer Options** shortcut (including scroll hint to `miui_optimization`).

## v4.1.2
- Fixed clipped action button labels (such as Copy) in the built-in Gallery media viewer and floating preview pills across all 20 languages using single-line auto-sizing text and tighter padding.
- Added full **Undo + Redo** support (including Undo after accidental Clear) with bolder vector arrows (`ic_undo` / `ic_redo`) and active/disabled visual states in the Screenshot Editor.
- Fixed Back button behavior in Gallery multi-select mode so pressing Back cancels selection instead of exiting the app.

## v4.1.1
- Fixed recording FPS drop on MediaTek Helio G99 (`mt6789`) by limiting the software-canvas fallback strictly to older Mali-G52 / PowerVR Helio chips (`mt6765`..`mt6785`) and lowering the per-frame yield floor from `26ms` to `12ms` for smoother 24 to 30 FPS recordings (#5).
- Fixed audio running ahead of video (~1.3s/min) in longer recordings by pacing `AudioPipeStreamer` against an absolute monotonic clock and doubling the read drain buffer so `AudioRecord` never drops samples (#6).
- Fixed Scrolling Screenshot stopping early on 2-column lists (such as expense trackers) by sampling a denser full-width grid (`5%..95%`), counting changed pixels, and retrying once before stopping (#7).
- Thanks to **@Airstrike200** for the detailed bug reports and diagnostics!

## v4.1.0
- Added built-in offline **Edit & Redact** screenshot editor (Draw, Redact, Blur, Undo, Clear, Save) accessible from the floating preview card, built-in Gallery, and Partial Crop.
- Added 1-tap **Copy to clipboard** button in the floating preview card, recording saved banner, and built-in Gallery.
- Added persistent zero-lag background gesture wake-up (`ShizuShotApp`, `BootAndKeepAliveReceiver`, `KeepAliveJobService`, and `GestureTriggerActivity` hardened with `READ_FRAME_BUFFER` permission + per-install `daemonToken`) so gestures keep working even after swiping ShizuShot from Recents or rebooting.
- Improved **Partial Crop** with a fade-out drag hint, drag-anywhere rectangle drawing, and direct Edit button.
- Full 20-language localization for all new features.
- Special thanks to **@Shroud15** for contributing these features!

## v4.0.4
- Fixed black video with audio-only MP4 recordings at 1080p / 16Mbps with microphone and internal audio (e.g. Realme C55 / MediaTek Helio): prevented `MediaMuxer` from starting with audio-only before the video track arrives, clamped recording dimensions and bitrate to the device encoder's `VideoCapabilities`, and added automatic software-canvas fallback on MediaTek Helio (`mt67*`) GPUs.
- Added verified Xiaomi / POCO HyperOS 2 & 3 `FLAG_SECURE` setup guidance (disabling **Turn on System optimization** in Developer Options) in the Setup screen (shown only on Xiaomi/POCO/Redmi), automatic HyperOS block detection, `README.md`, and `miui_opt` status in the offline Diagnostics Report.

## v4.0.3
- Added an experimental fix for Xiaomi / POCO HyperOS 2 & 3 (Android 16) `FLAG_SECURE` capture by setting both `setCaptureSecureLayers` and `setSecureContentPolicy` on the capture builder (single capture, zero impact on other devices).
- Expanded the offline Diagnostics Report with a `Capture Engine` section (active strategy, result, probe trace, available `ScreenCapture` / `IWindowManager` APIs, and HyperOS security toggle status). If HyperOS still captures a black screen, please share your Diagnostics Report via **Settings -> About -> Report a Bug**.
- Fixed Xiaomi HyperOS 3 horizontal 3-finger swipe (`split_ltr` / `split_rtl`) system gesture conflict detection.
- Marked Scrolling Screenshot clearly as `(Experimental)` across all 20 languages.

## v4.0.2
- Added **What's New / Version History** full screen viewer in Settings -> About and cumulative multi version changelogs in the in app updater.
- Added automatic `UserService` fallback (`daemon(false)`) and a non intrusive Xiaomi / POCO HyperOS troubleshooting dialog (only shown on Xiaomi/POCO/Redmi when bind fails, with direct link to Developer Options and Diagnostics Report instructions).
- Added Shizuku API version to the offline Diagnostics Report.

## v4.0.1
- Added **Scrolling Screenshot (Experimental)** with `FLAG_SECURE` bypass across Home screen, Floating Preview card (Scroll button), Home Widget, Quick Settings Tile, Floating Quick Bar, and Dual Gestures.
- Unified GitHub Star button in Settings -> About with the GitHub logo.
- Full 20 language localization.

## v4.0.0
- Dual independent gestures enabled by default (`3-Finger Swipe Right` for Screenshot, `3-Finger Swipe Left` for Screen Recording) with separate Home screen controls, duplicate prevention, and OEM system gesture conflict detection.
- Full screen Orion style in app updater with scrollable changelog and pinned action buttons.
- Rotation aware gestures for landscape mode and tablets, plus foldable dual panel support.
- Fixed `Show Screen Touches` so touch indicators appear clearly inside recorded MP4 videos on Android 14 to 17+.
- Fixed stuck white capture flash overlay and automatic notification dismissal when deleting from the floating preview card.
- MobSF security hardening (`allowBackup="false"`, `exported="false"` on internal quick capture activities, zero custom `taskAffinity`, HTTPS GitHub URL verification) and Gradle 8.13 wrapper SHA-256 verification.

## v3.6.14
- Dual gestures: two independent gestures, for example one for screenshots and one for screen recording, with duplicate prevention and detection of conflicts with the phone's own gestures.
- Rotation aware gestures: swipes and drawn gestures work correctly in landscape mode and on tablets.
- Fixed Show Screen Touches so touch indicators appear clearly inside recorded videos on Android 14 to 17+.
- Security hardening: disabled ADB backup, restricted internal quick capture activities, and stricter URL verification in the in-app updater.

## v3.6.13
- Added dual panel foldable touch support (Galaxy Z Fold, OnePlus Open, Honor Magic V, Pixel Fold) and Honor / Huawei touch driver support (`ts_kit`, `thp`).
- Cleaner Gallery header layout.
- Added DRM / Widevine L1 disclaimer to README.

## v3.6.12
- Fixed Shizuku `UserService` version reload bug on updates (fixed Samsung S25 Ultra gesture detection).
- Added 100% offline **Diagnostics Report** in Settings -> About and Y8765 release certificate verification in the in app updater.
- The gesture listener reconnects by itself if the background Shizuku service disconnects.
- Better notification translations in all 20 languages.

## v3.6.11
- Fixed the Choose Gesture dialog: Draw Gesture, Cancel and Save stay pinned at the bottom and never scroll or wrap, on any screen size and in any language.

## v3.6.10
- Redesigned the Choose Gesture dialog: the live gesture animation stays at the top and all options fit without scrolling.

## v3.6.9
- Restored the quick save folder presets (Screenshots, ShizuShot, DCIM/ShizuShot) next to the file explorer for a custom folder.

## v3.6.8
- The in-app update dialog shows clear release notes in a larger scrollable view instead of raw GitHub links.

## v3.6.7
- Save Folder opens Android's own file explorer to pick any folder, instead of typing a folder name.

## v3.6.6
- Completed native translations in all 20 languages, including the preview card buttons, notifications and folder picker.
- Floating windows and notifications always follow the language chosen in the app, on all Android versions.

## v3.6.5
- Fixed texts that stayed in Hebrew in the floating preview card, notifications, Quick Settings tiles and folder picker (#1).
- Better multi-finger gesture detection on Samsung Galaxy S25 Ultra and S-Pen devices (#2).

## v3.6.4
- The in-app updater checks for new versions once a day.
- Prepared the app for F-Droid: store texts and pictures, reproducible builds, and the stable Android SDK 36.

## v3.6.3
- First public release: screenshots and screen recording that also work in protected (`FLAG_SECURE`) apps, without root, through Shizuku.
- Full and partial screenshots in PNG or JPG, with 5 shapes: rectangle, circle, ellipse, rounded and freehand.
- Full and partial screen recording with system audio, optional microphone, pause and resume, and touch indicators.
- Custom gestures with 1 to 4 fingers, including drawn shapes, a floating quick bar, Quick Settings tiles and a home screen widget.
- Built-in gallery, custom save folder and 20 languages. Works offline, with zero tracking.
