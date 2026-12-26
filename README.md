<div align="center">

<img src="docs/assets/gdm-emblem.png" alt="GDM — Glass Download Manager Emblem" width="160" />

# GDM — Glass Download Manager

**مدير التنزيلات الزجاجي مفتوح المصدر لنظام Android**

*Universal multi-engine Android download manager featuring genuine **Liquid Glass** optics, Rust & dynamic Work-Stealing acceleration, smart media discovery, and verified byte-identical `.adm8` delta updates.*

[![Android CI](https://github.com/ahmedabughaneem2201-afk/GDM/actions/workflows/android-ci.yml/badge.svg)](https://github.com/ahmedabughaneem2201-afk/GDM/actions/workflows/android-ci.yml)
[![Release](https://img.shields.io/github/v/release/ahmedabughaneem2201-afk/GDM?include_prereleases&label=release&color=0ea5e9)](https://github.com/ahmedabughaneem2201-afk/GDM/releases)
[![License: AGPL-3.0](https://img.shields.io/badge/License-AGPL%20v3-6366f1.svg)](LICENSE)
[![Android API 26+](https://img.shields.io/badge/Android-8.0%2B%20(API%2026%2B)-22c55e.svg)](build.gradle)
[![ABI: arm64-v8a](https://img.shields.io/badge/ABI-arm64--v8a-38bdf8.svg)](app/build.gradle)

[Features](#-key-features--المزايا-الرئيسية) · [Installation](#-installation--التثبيت) · [Build & Test](#-build--test--البناء-والاختبار) · [Architecture](#-architecture--البنية-البرمجية) · [Changelog](CHANGELOG.md) · [Security](SECURITY.md)

</div>

---

## Key Features | المزايا الرئيسية

| Pillar | Capabilities |
|---|---|
| **Multi-Engine Acceleration** | **Zajil Rust** ARM64 segmented HTTP engine (`io.github.motalim_ai.zajil`), **OkHttp** engine with **dynamic Work-Stealing segmentation** (`SegmentWorkStealer`, tail-splitting slow ranges), **`TransferMode.ULTRA`** (up to 16 connections / 6 parallel slots), **NewPipeExtractor v0.27.1**, **yt-dlp** (with in-app **Stable / Nightly** channel updater) + **FFmpeg**, and optional self-hosted **Cobalt**. |
| **Genuine Liquid Glass UI** | Built with **Kyant Backdrop 2.0.1**, sculpted pure `VectorDrawable` launcher icon, window-focus-aware Canvas intro animation (with Replay button), animated **`LiquidWaveProgressBar`**, reduced-motion accessibility fallback, and full **Arabic RTL / BiDi** typography safety. |
| **Smart Media Browser** | Isolated multi-tab WebView with layered **MP4 / MKV / WebM / HLS / DASH / VTT / SRT** detection (ignores thumbnails & TS/M4S fragments), **Floating Liquid Glass Media Pill**, **low-space best-fitting quality suggestion**, **WebView-safe Pull-to-Refresh**, 1-tap `Paste & Go`, `Page Dark Mode`, ad/popup shield, and docked Liquid Glass toolbar. |
| **Smart Manager & Recovery** | Verified HTTP `Range` / `206` resume, strict ETag/size/signature checks before relinking expired URLs, **bilingual Failure Diagnostics + 1-tap fix** (`FailureDiagnosticsEngine`), **custom Download Rules** (host/extension routing, speed caps, priority boost), multi-source Filename Resolution pipeline (URL `filename` → `Content-Disposition` → redirect → MIME), duplicate extension cleanup (`.mkv.mkv`), Arabic/Hindi digits & series/season grouping, `JobScheduler` overnight/charging queue wake-up, and `BOOT_COMPLETED` safe resume. |
| **Privacy, Integrity & Analytics** | **Private Notifications mode** (`VISIBILITY_PRIVATE`, redacts filenames, URLs & thumbnails), built-in **`SHA-256` / `MD5` Checksum Verifier**, full encrypted backup & restore (`.admbackup`), and a **Traffic & Storage Analytics Center** (daily / 7d / 30d buckets, Wi-Fi vs Mobile breakdown, peak speed, success rate, largest & duplicate files). |
| **Verified Delta Updates (`.adm8`)** | Host-agnostic HTTPS updater supporting **GitHub / GitLab / Codeberg Releases** and Google Drive with byte-identical **`adm8-zip-copy-insert-zlib-v1`** delta patching (`v0.31.0-alpha → v0.32.0-alpha` = **4.17 MiB / 94.1% savings**) and fail-closed signing certificate verification. |

---

## Installation | التثبيت

1. Download the latest ARM64 APK from [**GitHub Releases**](https://github.com/ahmedabughaneem2201-afk/GDM/releases/tag/v0.37.0-alpha):
   - **`ADM-Glass-0.37.0-alpha-C38.apk`** (`73,920,513` bytes)
   - **`ADM-Glass-C37-to-C38.adm8`** (4,470,858 bytes)
   - **`ADM-Glass-C33-to-C38.adm8`** (15,148,767 bytes)
   - [C38 playback guide and limitations · دليل المعاينة](docs/C38.md)
2. Verify checksums against `SHA256SUMS.txt` on the release page:
   ```bash
   sha256sum -c SHA256SUMS.txt
   ```
3. Verify the APK signing certificate before installing:
   ```bash
   apksigner verify --print-certs ADM-Glass-0.37.0-alpha-C38.apk
   ```
   Expected **Signer #1 certificate SHA-256** (kept consistent for seamless in-place upgrades with zero data loss):
   ```text
   195f453e465d87aebfd2978f622a88638041c4bcd1d0d0cd44758c30a2679ff0
   ```

> **Package ID & Upgrade Continuity:** GDM is the open-source evolution of ADM Glass. To preserve seamless in-place upgrades and existing user downloads without requiring uninstalls, the Android `applicationId` remains **`com.abdallahaler.admglass`** and the Room database schema (`v8`) uses strictly non-destructive migrations.

---

## Build & Test | البناء والاختبار

### Requirements
- **JDK 21** (compilation target Java 17)
- **Android SDK** (`compileSdk = 37`, `targetSdk = 36`, `minSdk = 26`, NDK `29.0.14206865`)
- **Rust toolchain** with `aarch64-linux-android` target + `cargo-ndk` (for building the native **Zajil** engine)
- **Python 3.12+** (schema, upgrade, and public export audit scripts)

### Commands
```bash
# Run full JVM unit test suite (builds Zajil Rust native lib automatically)
./gradlew --no-daemon testDebugUnitTest

# If Zajil artifacts are already cached locally:
./gradlew --no-daemon -Padm.skipZajil=true testDebugUnitTest

# Verify Room schema integrity and non-destructive v7 -> v8 upgrade path
python3 scripts/check-schema.py
python3 scripts/check-c15-upgrade.py

# Strict secret & privacy audit across all tracked files
python3 scripts/audit-public-export.py

# Build distribution Release APK (requires external keystore; fails closed if missing)
./gradlew --no-daemon -PadmDistribution=true :app:assembleRelease
```

> **Signing Safety:** Distribution builds require an external keystore via `ADM_GLASS_SIGNING_PROPS` (or `~/.adm-glass-signing/signing.properties`). Never commit keystores, passwords, API tokens, or signing configs into Git.

---

## Why GDM? | لماذا GDM؟

| Feature | GDM (Glass Download Manager) | Typical Closed-Source Android DM |
|---|---|---|
| **License & Transparency** | **AGPL-3.0**, fully auditable source + CI | Proprietary, closed binary |
| **Ads & Trackers** | **Zero** ads, zero analytics SDKs | Ad-supported / tracking SDKs |
| **Acceleration Engine** | **Zajil Rust (ARM64)** + **Work-Stealing `OkHttp`** + `ULTRA` (16 conn) | Single proprietary engine |
| **Update Bandwidth** | **`.adm8` byte-identical deltas (~94.1% smaller)** | Full APK re-download every update |
| **Security & Integrity** | Fail-closed signing, built-in `SHA-256`/`MD5`, Private Notifications, `.admbackup` | Often missing checksum or lock-screen privacy |
| **RTL / Arabic Support** | First-class BiDi filename isolation & bilingual diagnostics | Partial or inverted progress/file text |

---

## Benchmarks & Verification | الأداء والتحقق

See [**docs/BENCHMARKS.md**](docs/BENCHMARKS.md) for full reproducible numbers and methodology:

- **`.adm8` Delta Update (`v0.31.0-alpha → v0.32.0-alpha`):** **`4.17 MiB`** vs `70.44 MiB` full (**`94.1%` smaller**, `69.49 MB` saved, byte-identical verified via release-compiled Kotlin `DeltaPatcher`).
- **Release Footprint:** `73.86 MB` (`assembleRelease`, ART profile, `debuggable=false`) — `6.62 MB` smaller than debug builds.
- **Automated Suite:** **`213 / 213`** JVM unit tests (`:app` 143, `:core:engine` 46, `:core:designsystem` 20, `:core:database` 4), **`6 / 6`** Room schema checks, non-destructive `v7 → v8` upgrade verified, **`AUDIT_CLEAN: 0 findings`**.
- **Transparency:** Physical Android 13 ARM64 real-network & frame-timing benchmarks are explicitly marked `Pending physical device run` in [docs/BENCHMARKS.md](docs/BENCHMARKS.md).

---

## Architecture | البنية البرمجية

```mermaid
flowchart LR
    UI["Liquid Glass UI (Compose + Kyant Backdrop)"] --> COORD["DownloadCoordinator (Rules, Diagnostics, Analytics)"]
    BROWSER["Built-in Browser (Media Detector + Glass Pill)"] --> COORD
    COORD --> ROUTER["EngineRouter"]
    ROUTER --> ZAJIL["Zajil Rust Engine (ARM64 FFI)"]
    ROUTER --> OKHTTP["OkHttp Work-Stealing Engine (ULTRA 16x)"]
    ROUTER --> MEDIA["NewPipe + yt-dlp + FFmpeg"]
    COORD --> DB["Room v8 (Non-Destructive SQLite)"]
    UPDATER["AppUpdater + ADM8 DeltaPatcher"] --> UI
```

```text
GDM/
├── app/                     # Jetpack Compose UI, Browser, Smart Manager, Updater, Analytics
│   └── src/main/java/
│       ├── browser/         # Multi-tab WebView, layered media detection, shield, preview
│       ├── downloads/       # Coordinator, Rules, Failure Diagnostics, Analytics, yt-dlp/NewPipe
│       ├── settings/        # SettingsHub, AppearanceStore, encrypted backup/restore
│       └── update/          # AppUpdater & byte-identical ADM8 DeltaPatcher
├── core/
│   ├── database/            # Room v8 schema, entities, DAOs & non-destructive migrations
│   ├── designsystem/        # Liquid Glass components, typography, motion tokens, vector icons
│   └── engine/              # Zajil Rust FFI boundary & OkHttp Work-Stealing engine
├── docs/                    # Benchmarks, emblem asset & technical references
└── scripts/                 # Schema, upgrade, delta builder, signing verifier & export audit
```

See [AGENTS.md](AGENTS.md), [ARCHITECTURE.md](ARCHITECTURE.md), [BUILD_GUIDE.md](BUILD_GUIDE.md), [DELTA_UPDATE_FORMAT.md](DELTA_UPDATE_FORMAT.md), and [DESIGN_SYSTEM.md](DESIGN_SYSTEM.md) for deep dives.

---

## Roadmap | خارطة الطريق

- [x] **v0.32.0-alpha (Ultra Phase 1):** Work-Stealing segmentation, `ULTRA` transfer mode, bilingual Failure Diagnostics, low-space quality suggestions, custom Download Rules, `LiquidWaveProgressBar`, Floating Browser Media Pill, Private Notifications, Traffic & Storage Analytics, tiny `Release → Release` `.adm8` deltas.
- [ ] **v0.33.0-alpha (Planned):** Liquid Glass Gen-2 dynamic background refraction & pure-black AMOLED mode, advanced video player gestures (brightness/volume/zoom/PiP/external subtitles), biometric-locked private vault & app lock.
- [ ] **Community QA:** Expanding real-device test coverage, accessibility polish, and additional language localizations.

---

## Contributing & Security

- Contributions, bug reports, and feature requests are welcome! Read [CONTRIBUTING.md](CONTRIBUTING.md) and [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md).
- To report security vulnerabilities privately, please follow [SECURITY.md](SECURITY.md).

## License & Credits

GDM is licensed under the **GNU Affero General Public License v3.0 (AGPL-3.0)** — see [LICENSE](LICENSE).

Built with open-source excellence including [Zajil Download Manager](https://github.com/motalim-ai/zajil-download-manager) (GPL-3.0), [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor), [yt-dlp](https://github.com/yt-dlp/yt-dlp), [youtubedl-android](https://github.com/yausername/youtubedl-android), [FFmpeg](https://ffmpeg.org/), [OkHttp](https://square.github.io/okhttp/), and [Kyant Backdrop](https://github.com/Kyant0/AndroidLiquidGlass). Full attribution: [THIRD_PARTY_LICENSES.md](THIRD_PARTY_LICENSES.md) and [SBOM_LICENSES.md](SBOM_LICENSES.md).
