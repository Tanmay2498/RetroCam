# RetroCam

A minimalist Android retro digicam and non-destructive photo editor inspired by the Nothing OS aesthetic.

## Features

### Vintage Digicam Styles
8 built-in camera profiles tuned for early-2000s digital color, grain, vignette, glow, and highlight roll-off:
- **Canon:** IXUS 70, IXUS 700, Canon G2
- **Sony:** Sony T9, Sony W55, Sony P200
- **Fujifilm:** Fuji F31fd
- **Olympus:** Olympus C-750
- Includes dedicated soft and harsh flash profiles on supported camera styles.

### Non-Destructive Photo Editor
- **Circular Bubble UI:** Active filters appear as circular badges with a floating pop-up card for intensity (`0–100%`), `ON/OFF` toggles, and quick removal.
- **Unlimited Effect Stacking:** Combine as many effects as you want across four categories:
  - **Light:** Flash Boost, Soft Glow, Light Leak (with 8-direction placement), Red-Eye
  - **Colour:** Warm Fade, Cool Blue, Faded Print, B&W, Sepia
  - **Damage:** Film Grain, JPEG Crunch, Low Res, Colour Fringing, Motion Blur
  - **Extras:** Date Stamp, Vignette, Old Border
- **Quick Compare & History:** Press and hold the photo to view the original, with full Undo, Redo, and Reset support.
- **Full-Resolution Exports:** Saves edited photos as new copies in `Pictures/RetroCam` without overwriting your originals.

### Built-In & Custom Presets
Ships with 5 ready-to-use presets (fully editable after applying):
- **Night 2006** — Sony T9 + Flash Boost + Cool Blue + Film Grain + Date Stamp
- **Warm Disposable** — IXUS 70 + Warm Fade + Light Leak + Film Grain + Vignette
- **Faded Polaroid** — Fuji F31fd + Faded Print + Soft Glow + Old Border
- **Lo-Fi Digicam** — Olympus C-750 + Low Res + JPEG Crunch + Colour Fringing + Date Stamp
- **Noir Street** — Canon G2 + B&W + Film Grain + Vignette

Save, reuse, and delete your own custom mixes locally on your device.

## Tech Stack
- **Language:** Kotlin
- **UI:** Material 3, pure-black Nothing OS-inspired monochrome layout with `#D71921` accents
- **Storage:** Local preset persistence via `SharedPreferences` + JSON
- **Build:** Android Studio & Gradle

## Download (Android)
1. Open the **Releases** section on the right sidebar of this repository.
2. Download the latest `RetroCam_v1.1.apk` onto your Android device.
3. Open the APK and allow **Install unknown apps** if prompted.

## Building from Source
1. Clone this repository and open it in **Android Studio**.
2. Let Gradle sync the project dependencies.
3. Connect an Android device (or launch an emulator) and click **Run**.
