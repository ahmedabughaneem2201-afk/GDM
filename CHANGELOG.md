# v0.37.0-alpha · C38

## العربية

أصبح خيار «فتح بواسطة» متاحًا بجانب «مشاهدة» في بطاقة الفيديو. عند تنزيل فيديو مباشر بمحرك OkHttp ينتظر التطبيق الأجزاء الناقصة بدل تمرير فراغات للمشغّل. فعّل وضع المشاهدة مع المحرك التلقائي للتنزيلات الجديدة.

- من C37 الرسمي استخدم ملف C37-to-C38. من إصدار GitHub السابق استخدم C33-to-C38.
- إذا اختلفت بصمة الإصدار المثبّت، استخدم APK الكامل المطابق للتوقيع فوق التطبيق الحالي. لا تحذف التطبيق.
- قد يحتاج بعض الفيديو إلى الفهرس أو دمج الصوت. قد تتوقف المعاينة عند ضعف الشبكة أو عدم توافق المشغّل. لم تُختبر المعاينة على هاتف فعلي بعد.

## English

ARM64 · Android 8.0+ · versionCode 38. Choose **Open with** on a video card to open a supported partial file in an external player. Verified direct-download ranges can wait up to 12 seconds per read. Paused previews need a saved range map. Not every stream, codec or player supports early playback.

Use the exact C33 or C37 patch only for a matching base APK. Otherwise use the signed full APK. Check SHA256SUMS.txt. Both deltas reconstructed the release byte for byte on the host. 234 JVM and 6 SQLite checks passed. Physical Android testing remains pending.

# Changelog

All notable public releases of **GDM (Glass Download Manager)** are documented here.

## [v0.32.0-alpha] — 2026-12-25 (`versionCode = 33`, Release)
### Added
- **Dynamic Work-Stealing Segmentation:** Pure-JVM `SegmentWorkStealer` tail-splitting slow byte ranges (`MIN_STEAL_CHUNK_BYTES = 512 KiB`, up to 24 segments) in `OkHttpDirectEngine` with race-safe `Content-Range` checks.
- **`ULTRA` Transfer Mode:** High-throughput profile supporting up to 16 parallel connections and 6 concurrent slots on fast/unmetered Wi-Fi.
- **Bilingual Failure Diagnostics:** `FailureDiagnosticsEngine` mapping HTTP `401/403/404/410/416/429`, `SOURCE_CHANGED`, `ENOSPC`, Wi-Fi restrictions, HTML responses, and timeouts to Arabic/English explanations with 1-tap fix actions.
- **Low-Space Quality Advisor:** `suggestBestFittingFormat(...)` 1-tap chip suggesting the highest fitting quality when available storage is tight.
- **Custom Download Rules:** `DownloadRuleEngine` & `DownloadRulesStore` (host/extension routing, per-rule speed caps, priority boost, preset templates, and Settings UI).
- **Liquid Wave Progress Bar:** Animated `LiquidWaveProgressBar` with specular rim, glowing leading orb, and reduced-motion accessibility fallback.
- **Floating Browser Media Pill:** Dismissible glass pill above the browser toolbar when video streams are detected (`videoCount > 0`).
- **Private Notifications Mode:** `VISIBILITY_PRIVATE` toggle redacting filenames, URLs, and thumbnails in system notifications.
- **Traffic & Storage Analytics Center:** Daily/7d/30d byte buckets, Wi-Fi vs Mobile breakdown, peak speed, success/fail ratio, largest files, and duplicate file groups.
- **First Tiny `Release → Release` `.adm8` Delta:** `v0.31.0-alpha → v0.32.0-alpha` (`4.17 MiB` vs `70.44 MiB` full — **94.1% savings**), byte-identical verified with Kotlin `DeltaPatcher`.

### Verified
- `213/213` JVM unit tests passing across `:app` (143), `:core:engine` (46), `:core:designsystem` (20), `:core:database` (4).
- Room schema check `6/6` and non-destructive `v7 → v8` upgrade check passing.

## [v0.31.0-alpha] — 2026-12-25 (`versionCode = 32`, Release)
### Added
- Sculpted pure `VectorDrawable` Liquid Glass launcher icon + window-focus-aware Canvas intro with Replay button.
- `QueueWakeService` (`JobScheduler`) overnight/charging scheduler and `BootResumeReceiver` (`BOOT_COMPLETED` / `MY_PACKAGE_REPLACED`).
- `yt-dlp` Stable/Nightly in-app updater channel, built-in `SHA-256` / `MD5` checksum verifier, and host-agnostic HTTPS `downloadUrl` updater support (GitHub / GitLab / Codeberg Releases).
- First `assembleRelease` build (`debuggable=false`, ART baseline profile, `6.66 MiB` smaller than debug builds).

### Fixed
- Persisted `speedCapKib` from DataStore, WebView-safe `PullToRefreshWebHost`, and race-free multi-delete `SwipeToDismissBox` undo handling.

## [v0.30.0-alpha] — 2026-12-25 (`versionCode = 31`)
### Added
- Pure mathematical vector icon pipeline, choreographed 4-stage Canvas intro, live speed sparkline & segment progress map, 1-tap quick download while analyzing, swipe-to-dismiss with Undo, `ON_RESUME` smart clipboard watcher, auto-category subfolders, `Paste & Go`, and `Page Dark Mode`.

## [v0.29.0-alpha] — 2026-12-24 (`versionCode = 30`)
### Added
- Real stream size resolution across NewPipe / yt-dlp / Cobalt (`MediaSizeResolver`), 5-minute LRU `UrlAnalysisCache`, real-only quality pickers, flat Downloads default, docked bottom Liquid Glass browser toolbar, and RTL-safe rich notifications.

## [v0.28.0-alpha] — 2026-12-24 (`versionCode = 29`)
### Added
- Motion token system (`AdmMotionTokens`, `AdmMotionMode`), bounded notice queue (`AdmNoticeQueue`), Arabic/numeral local search with debounce, `VerifiedProgressBar`, tabular-numeral speed readouts, and `SafeZipExtractor`.
