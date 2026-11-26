# CloudStream 4.9.1 — Playback Speed Mini-Screen Mod

A lightweight Android APK modification for **CloudStream v4.9.1** (`com.lagradost.cloudstream3`) that adds a quick, non-interrupting **top-right speed button** and a **vertical scrollable mini speed control screen** directly inside the video player.

## Features

- **Top-Right Speed Pill Button**
  - Appears in the top-right corner of the player screen (`@id/piphide`) together with the player HUD controls (`isShowing && !isLocked`) and automatically hides in lock mode or PiP mode.
  - Displays the live speed (e.g., `1.0x`, `1.25x`, `2.5x`) and toggles the mini speed control screen without pausing playback.
- **Vertical Scrollable Mini Speed Screen (`0.25x` – `4.00x`)**
  - **76 steps** from `0.25x` to `4.00x` in `0.05x` increments, ordered `0.25x` (top) to `4.00x` (bottom):
    - **Scroll / swipe up** → speeds up (`1.00x → 1.05x → … → 4.00x`).
    - **Scroll / swipe down** → slows down (`1.00x → 0.95x → … → 0.25x`).
  - Live playback speed updates while scrolling, snaps to the nearest `0.05x` step when released, and persists through CloudStream's `DataStoreHelper`.
  - Tap any speed row to jump directly to it, or tap the header speed readout to quick-reset to `1.00x`.
  - Includes a dedicated **`✕` Close** button (plus Android Back button support), and keeps the mini screen open while watching even after player HUD controls auto-hide.
  - Touch events inside the mini screen are isolated so scrolling never triggers brightness, volume, or seek gestures.

## Repository Structure

- `java_src/src/com/lagradost/cloudstream3/ui/player/SpeedMiniPanelHelper.java` — UI controller for the top-right speed pill and scrollable mini speed panel (compiled to `classes10.dex`).
- `java_src/stubs/` — Minimal compile-time Java stubs matching CloudStream's player/binding classes (not included in the final DEX).
- `patches/FullScreenPlayer.smali.patch` — Minimal smali hooks in `FullScreenPlayer` (`classes7.dex`) for lifecycle attach/detach, HUD visibility sync, speed sync, Back press, and episode drawer close behavior.
- `build_cloudstream_speed_mod.py` — Build script that compiles `classes10.dex` (`javac` + `d8`), assembles `classes7.dex` (`smali.jar`), repackages the APK preserving `resources.arsc` / `META-INF/services/*`, aligns `STORED` entries, and signs/verifies (`uber-apk-signer` + `apksigner`).

## Building

1. Unpack CloudStream `4.9.1.apk` with `apktool d 4.9.1.apk -o apktool_out` and place the original APK at `orig_4.9.1.apk`.
2. Apply `patches/FullScreenPlayer.smali.patch` inside `apktool_out/`:
   ```bash
   patch -d apktool_out -p1 < patches/FullScreenPlayer.smali.patch
   ```
3. Configure paths in `build_cloudstream_speed_mod.py` for your Android SDK (`android.jar`, `d8`, `apksigner`), `smali.jar`, and `uber-apk-signer.jar`, then run:
   ```bash
   python3 build_cloudstream_speed_mod.py
   ```

## Installation Note

Pre-built APKs (if attached to Releases) are signed with a debug key. If the official CloudStream APK is already installed on your device, back up your settings/extensions and uninstall it before installing the modded APK.
