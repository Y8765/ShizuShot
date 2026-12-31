# Changelog

All notable changes to **ShizuShot** are documented in this file.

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

## v3.6.13
- Added dual panel foldable touch support (Galaxy Z Fold, OnePlus Open, Honor Magic V, Pixel Fold) and Honor / Huawei touch driver support (`ts_kit`, `thp`).
- Added DRM / Widevine L1 disclaimer to README.

## v3.6.12
- Fixed Shizuku `UserService` version reload bug on updates (fixed Samsung S25 Ultra gesture detection).
- Added 100% offline **Diagnostics Report** in Settings -> About and Y8765 release certificate verification in the in app updater.
