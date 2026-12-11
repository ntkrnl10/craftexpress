<div align="center">

<img src="docs/Logo.png" alt="CraftExpress Logo" width="500" />

<h1>CraftExpress</h1>

**Photography without unnecessary barriers.**

[![Release](https://img.shields.io/github/v/release/ntkrnl10/craftexpress?label=release)](https://github.com/ntkrnl10/craftexpress/releases/latest)
[![Platform](https://img.shields.io/badge/platform-Android%20(arm64--v8a)-3DDC84?logo=android&logoColor=white)](https://github.com/ntkrnl10/craftexpress/releases)
[![License](https://img.shields.io/badge/license-Apache%202.0-blue.svg)](LICENSE)
[![Discord](https://img.shields.io/badge/Discord-Join%20Community-5865F2?logo=discord&logoColor=white)](https://discord.gg/ahzZMZ5BHk)

</div>

CraftExpress is a free, offline-first Android photo editor built with Kotlin, Jetpack Compose, and Material Design 3 - offering a 32-bit floating-point colour pipeline, on-device AI tools, and pro HDR/RAW export without ads, subscriptions, or mandatory cloud accounts.

[Features](#features) · [Everything in the box](#everything-in-the-box) · [RAW & HDR](#raw--hdr) · [Under the hood](#under-the-hood) · [Download](#download) · [Building from Source](#building-from-source) · [Community & License](#community--license)

<div align="center">

<img src="docs/Screenshot.png" alt="CraftExpress App Screenshot" width="750" />

*CraftExpress editor interface on Android - non-destructive tone, colour, and local AI adjustments.*

</div>

---

| | |
|---|---|
| **🎛️ Familiar by design**<br>Photography-first controls, non-destructive sliders, instant before/after comparison and full undo/redo history right where your thumb expects them. | **⚡ Native and fast**<br>A 32-bit floating-point colour pipeline, AGSL GPU preview, RAM-tiered scaling and scratch buffer pooling tuned for real-world `arm64` phones, no ads, no cloud lag, no waiting. |
| **🗂️ Real RAW & HDR**<br>Import and export 16-bit Linear RAW (`.dng`), Ultra HDR gainmaps and 10-bit HDR HEIC alongside standard JPEG, keeping highlight headroom intact. | **🔒 Local-first & private**<br>On-device subject and sky masking, face reshape and blemish retouch run completely offline via MediaPipe & LiteRT. No accounts, no tracking, no uploads. |

---

## Features

### Edit without regret
Every adjustment stays live and non-destructive. Shape exposure, contrast, highlights, shadows, whites and blacks; sculpt tonal response with per-channel RGB Tone Curves; dial in individual hues with an 8-band HSL Mixer and 3-Way Color Grading; or apply built-in and custom presets — all while your original pixels remain untouched.

### Colour & optics that hold up
Internal processing runs in 32-bit linear/working floating point to prevent banding across heavy grades. Pair Detail sharpening and clarity with Optics geometry corrections, depth-aware Optical Lens Blur, Film Grain and Halation, monitored with a live histogram and colour-managed previews.

### Selections & retouching on your device
Isolate subjects or skies in a tap using local segmentation powered by MediaPipe and LiteRT, refine mask edges, and apply localized tonal or colour grades. Non-destructive Face Reshape and Blemish Retouch/Healing run entirely on your phone with zero cloud round-trips.

### Frame, crop & ship anywhere
Crop to standard photography aspect ratios, rotate, flip and straighten horizons. Add EXIF-aware camera frames or custom watermarks, preview estimated output file sizes before saving, and jump straight into CraftExpress from Android Gallery or file managers via `ACTION_EDIT` and `ACTION_SEND`.

---

## Everything in the box

* **🧰 Adjustments & Tools**
  Light (Exposure, Contrast, Highlights, Shadows, Whites, Blacks) · Tone Curve (RGB, Red, Green, Blue) · 8-Band HSL Mixer · 3-Way Color Grading (Shadows, Midtones, Highlights) · Detail (Sharpening, Clarity, Texture) · Optics · Optical Lens Blur · Effects (Film Grain, Halation, Vignette) · Built-in & Custom Presets · AI Subject & Sky Masking · Face Reshape · Blemish Retouch · Crop & Perspective Geometry · EXIF Photo Frames · Custom Watermarks · Before/After Compare · Full Undo/Redo History.
* **🎨 Colour & Precision**
  32-bit floating-point internal colour pipeline, real-time AGSL GPU preview with automatic CPU fallback, live RGB/luminance histogram, and persistent non-destructive editing sessions.
* **🗂️ Formats**
  16-bit Linear RAW (`.dng` read and write), Ultra HDR JPEG (with embedded gainmap), 10-bit HDR `.heic`, standard JPEG / PNG / WebP import, and EXIF metadata preservation.
* **📱 Library & Android Integration**
  Scoped MediaStore photo browser (`Photos`, `Albums`, `Exported`), favorites, draft session recovery, Android Photo Picker support, and external `ACTION_EDIT` / `ACTION_SEND` intent handling.

---

## RAW & HDR

CraftExpress treats high-dynamic-range capture and wide-bit-depth editing as first-class workflows on Android:

* **16-bit Linear RAW (`.dng`):** Writes standard uncompressed 16-bit Linear RGB DNG files (`PhotometricInterpretation = 34892`) with full `0..65535` precision and round-trip re-import support so you can continue grading exported DNGs without 8-bit quantization loss.
* **Ultra HDR & 10-bit HEIC:** Preserves and generates SDR base + gainmap Ultra HDR outputs and 10-bit HDR HEIC files for modern HDR displays.
* **Non-destructive originals:** Exported files are written cleanly to your device storage without overwriting source photographs.

---

## Under the hood

* **Native Kotlin & Compose:** Built with Kotlin, Jetpack Compose, Navigation Compose and Material Design 3, featuring deferred Liquid Glass shaders (`com.kyant.backdrop`).
* **Dual-tier preview & strip export:** Interactive editing dynamically scales preview resolution (`768px`–`1280px`) based on available device RAM and reuses pre-allocated scratch buffers (`PreviewBufferPool`), while final exports process in memory-bounded strips so high-megapixel photos export reliably even on 3 GB RAM devices.
* **Zero-I/O cold start:** Incremental MediaStore metadata caching, lazy ML model initialization and Baseline Profile AOT (`profileinstaller`) keep cold startup around ~730 ms on entry-level `arm64` hardware.
* **Clean-room & tested:** Implemented independently around photography workflows without proprietary code or assets, verified by 249 unit tests and on-device instrumented test suites.

---

## Download

1. Download **`CraftExpress-v1.0.0-arm64.apk`** from **[GitHub Releases](https://github.com/ntkrnl10/craftexpress/releases/latest)**.
2. Open the APK on your Android (`arm64-v8a`) device and allow installation if prompted.

> [!NOTE] 
> CraftExpress `v1.0.0` ships a complete single-photo RAW/HDR colour pipeline and on-device ML toolset. Uncompressed 16-bit Linear `.dng` exports prioritize maximum bit-depth fidelity, which produces large files that take a few seconds to decode on entry-level SoCs. Multi-layer compositing and cloud sync are intentionally excluded to keep the app fast, private and lightweight.

> [!WARNING]
> - Android 12 and below, 32-bit ARM (`armeabi-v7a`), and `x86`/`x86_64` devices are not supported.
> - Full gainmap export requires **Android 14 (`API 34`) or higher** (Android 13 falls back to standard SDR export).
> - Supports 16-bit Linear RGB DNG round-trips only. Camera-sensor Bayer RAW files, lossless DNG compression, and embedded thumbnails are not implemented in `v1.0.0`.

---

## Building from Source

```powershell
git clone https://github.com/ntkrnl10/craftexpress.git
cd craftexpress

# Run unit tests and build the minified release APK
.\gradlew.bat assembleRelease testDebugUnitTest --console=plain --max-workers=2
```

The output APK is generated at `app/build/outputs/apk/release/app-release.apk`.

Contributors and AI coding agents should read [`AGENTS.MD`](AGENTS.MD) before making changes.

---

## Community & License

- **Discord:** [discord.gg/ahzZMZ5BHk](https://discord.gg/ahzZMZ5BHk)
- **License:** Distributed under the **[Apache License 2.0](LICENSE)**.

Third-party open-source libraries (Jetpack Compose, AndroidX, Coil, Backdrop, MediaPipe Tasks Vision, TensorFlow Lite / LiteRT) retain their respective open-source licenses.

Adobe and Adobe Lightroom Mobile are trademarks or registered trademarks of Adobe Inc. in the United States and/or other countries. CraftExpress is an independent, open-source project and is not affiliated with, sponsored by, or endorsed by Adobe Inc.; these names are used only to describe the photography workflows it is inspired by.

**made with love <3**
