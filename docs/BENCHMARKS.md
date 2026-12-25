# GDM Benchmarks & Verification Matrix

All figures in this document are **100% reproducible, measured directly from build outputs and automated test runs** in this repository. Unrun physical-device tests are explicitly marked as pending.

---

## 1. `.adm8` Binary Delta Update Efficiency (`Release → Release`)

GDM ships a custom ZIP-aware copy/insert/zlib delta engine (`adm8-zip-copy-insert-zlib-v1`) verified fail-closed before install.

| Transition | Base APK Size | Target APK Size | `.adm8` Delta Size | Bandwidth Saved | Verification Method |
|---|---:|---:|---:|---:|---|
| `v0.31.0-alpha` (C32) → `v0.32.0-alpha` (C33) | `73,817,417` B (`70.40 MiB`) | `73,861,741` B (`70.44 MiB`) | **`4,367,510` B (`4.17 MiB`)** | **`69,494,231` B (`94.1%`)** | Release-compiled Kotlin `DeltaPatcher` → `OUT_SIZE=73861741`, exact SHA-256 `MATCH=true` |

Reproduce locally:
```bash
python3 scripts/build-delta-update.py \
  --base <base-release.apk> \
  --target <target-release.apk> \
  --out delta.adm8 \
  --base-ver-code 32 --base-ver-name 0.31.0-alpha \
  --target-ver-code 33 --target-ver-name 0.32.0-alpha \
  --build-id ADM-032-C33 \
  --cert-sha256 195f453e465d87aebfd2978f622a88638041c4bcd1d0d0cd44758c30a2679ff0
```

---

## 2. APK Footprint (`Release` vs `Debug`)

| Build Type | `debuggable` | ART Profile | APK Size (ARM64) | Delta vs Debug |
|---|---:|---:|---:|---:|
| `assembleDebug` (`v0.30.0-alpha`) | `true` | No | `80,479,005` B (`76.75 MiB`) | baseline |
| `assembleRelease` (`v0.31.0-alpha`) | `false` | Yes | `73,817,417` B (`70.40 MiB`) | `-6,661,588` B (`-8.3%`) |
| `assembleRelease` (`v0.32.0-alpha`) | `false` | Yes | **`73,861,741` B (`70.44 MiB`)** | `-6,617,264` B (`-8.2%`) |

*(Includes embedded native ARM64 `libzajil_android.so` Rust engine, Python/yt-dlp runtime, and FFmpeg.)*

---

## 3. Work-Stealing Engine Loopback Test

Verified by `core/engine/src/test/java/com/abdallahaler/admglass/engine/SegmentWorkStealerTest.kt`:
- **Scenario:** Local `HttpServer` serving a `4 MiB` random payload across concurrent byte ranges with the **first range deliberately throttled**, forcing tail-splitting work stealing (`MIN_STEAL_CHUNK_BYTES = 512 KiB`, max 24 segments) under `@Volatile endExclusive` synchronization.
- **Result:** Exact `4,194,304`-byte output with byte-identical **SHA-256** verification and matching leading 128-byte header.

---

## 4. Automated Verification Matrix (`v0.32.0-alpha`)

| Check | Command | Result |
|---|---|---|
| `:app` JVM unit tests | `./gradlew --no-daemon -Padm.skipZajil=true :app:testDebugUnitTest` | **`143 / 143`** passed (`0` failed, `0` skipped) |
| `:core:engine` JVM unit tests | `./gradlew --no-daemon -Padm.skipZajil=true :core:engine:testDebugUnitTest` | **`46 / 46`** passed (`0` failed, `0` skipped) |
| `:core:designsystem` JVM unit tests | `./gradlew --no-daemon -Padm.skipZajil=true :core:designsystem:testDebugUnitTest` | **`20 / 20`** passed (`0` failed, `0` skipped) |
| `:core:database` JVM unit tests | `./gradlew --no-daemon -Padm.skipZajil=true :core:database:testDebugUnitTest` | **`4 / 4`** passed (`0` failed, `0` skipped) |
| **Total JVM Suite** | `./gradlew --no-daemon -Padm.skipZajil=true testDebugUnitTest` | **`213 / 213`** passed |
| Room schema integrity | `python3 scripts/check-schema.py` | **`6 / 6`** passed |
| Non-destructive upgrade (`v7 → v8`) | `python3 scripts/check-c15-upgrade.py` | **OK** (preserves paused `8 GiB` task, segment state, attempt counter, Arabic bookmark) |
| Secret & privacy export audit | `python3 scripts/audit-public-export.py` | **`AUDIT_CLEAN: 0 findings`** |

---

## 5. Physical Device Benchmarks (Status)

| Benchmark | Target Device | Status |
|---|---|---|
| Real-network `ULTRA` (16 conn) vs `BALANCED` throughput | Android 13 ARM64 | `Pending physical device run` |
| `LiquidWaveProgressBar` & backdrop 60/120 fps frame timing | Android 13 ARM64 | `Pending physical device run` |
| `WebView` Floating Media Pill across HLS/DASH/MP4 pages | Android 13 ARM64 | `Pending physical device run` |
| `JobScheduler` overnight/charging & `BOOT_COMPLETED` resume | Android 13 ARM64 | `Pending physical device run` |
| Live in-app `.adm8` delta update (`v0.31.0-alpha → v0.32.0-alpha`) | Android 13 ARM64 | `Pending physical device run` |

Community benchmark submissions on real Android hardware are welcome via GitHub Issues!
