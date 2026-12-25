# ADM Glass — Software Architecture (`ARCHITECTURE.md`)

## 1. Module Boundaries
- **`:app`** (`com.abdallahaler.admglass`): Compose UI (`MainActivity.kt`), `DownloadCoordinator`, `Publisher` (MediaStore / SAF / legacy), `BrowserSessionManager`, `BrowserTab`, `BrowserMediaExplorer`, `SeriesDetailSheet`, `SmartBatchImportSheet`, `DownloadInspectorSheet`, `SettingsHub`, `MediaPlayerActivity`, `AppUpdater` (`.adm8` delta-first updater), and `YtDlpEngine`/`NewPipeEngine`/`CobaltEngine`.
- **`:core:database`**: Room database (`Store`, currently **v8** with additive `AutoMigration` `1..8`, exported JSON schemas under `core/database/schemas/com.abdallahaler.admglass.db.Store/`). Owns `Task` queue, CAS state transitions (`revision` / `attempt`), segments, bookmarks, and filename provenance (`originalName`, `organizedName`, `displayName`, `filenameOrigin`).
- **`:core:designsystem`**: Liquid Glass design system (`Glass.kt`, `OpticalGlassSurface`, `LiquidBottomBar`, `GlassIconButton`, `GlassFabButton`, `MotionSystem.kt`, `LiquidShaders.kt`, `AdmIcons.kt`, `DesignFamily.kt`, `SmartGlassBudget.kt`). Separates visual circular button container (`40–44dp`), icon glyph (`20–24dp`), touch target (`>=48dp`), clipped circular press/ripple (`CircleShape`), and focus ring.
- **`:core:engine`**: Pinned Rust `zajil-android` (`libzajil_android.so`, ARM64 UniFFI + JNA), `UrlResolver`, `EngineRouter`, `AutomaticFallbackManager`, `FilenameSanitizer`, and the pure-JVM-testable Smart Batch & Repair package (`core/engine/src/main/java/com/abdallahaler/admglass/engine/batch/`).

## 2. Filename Resolution & Repair Pipeline (`ADM-015-C16`)
`FilenameResolver.resolve(...)` parses query/path strings directly without failing on unencoded spaces, brackets, or Unicode in signed CDN URLs. Strict 6-tier priority:
1. `USER_MANUAL` (user-chosen name always preserved)
2. `URL_QUERY_PARAM` (`filename=`, `file=`, `name=`, `download=`, `response-content-disposition=...`) — works offline and with `Skip Server Check`
3. `CONTENT_DISPOSITION` (RFC 8187 `filename*` + `filename=`)
4. `FINAL_URL_PATH` (final redirected URL path segment)
5. `IMPORT_TEXT_HINT` + `Content-Type` extension (ONLY when extension missing; never replaces a known extension with `.bin`)
6. `FALLBACK_GENERATED` (only when all above sources fail)

Duplicate extensions (`.mkv.mkv`, `.mkv.bin`) collapse cleanly; path traversal is stripped; original query tokens are never altered. `TaskMetadataRepairer` repairs previously imported broken `Download 01.bin` records from stored URLs without losing task ID, progress, bytes, URL, resume state, or series membership, and safely checks active writers / Zajil state files before renaming partials.

## 3. Smart Series Grouping (`QueueSeriesGrouper` + `SeriesDetailSheet`)
`QueueSeriesGrouper` groups queue tasks into `Series -> Seasons -> Episodes` (sorted numerically), deduplicating repeated retries on the same S/E slot so unique episode counts and progress are honest. `DownloadsTab` provides a Grouped vs Individual toggle so grouped episodes are never duplicated inline, and tapping any Series card opens `SeriesDetailSheet` with season/episode breakdowns, real filename, quality/codec/container, real size, progress, honest verified vs filename-inferred subtitle badges, and state-bound per-episode controls.

## 4. Multi-Layer Browser Media Detection Engine (`ADM-015-C16`)
1. **DOM & Structured Metadata Scan** (`BrowserSessionManager.DOM_STRUCTURED_MEDIA_SCAN_JS`): inspects `<video>`, `<audio>`, `<source>`, `<track>` (VTT/SRT), JSON-LD `VideoObject`, `og:video`, Performance resources, and honest MSE `blob:` players.
2. **Live Read-Only Observer Bridge** (`LIVE_MEDIA_OBSERVER_JS` + `AdmMediaBridge`): watches `play` / `loadedmetadata`, SPA `history.pushState`/`replaceState`/`popstate`, and read-only `fetch`/`XHR` `Content-Type` headers (strictly URL + MIME only; NEVER accesses or logs cookies, tokens, or `Authorization` headers).
3. **Network & Download Hooks**: `shouldInterceptRequest` + `DownloadListener` bound strictly to `(tabId, generation)` in `PerTabMediaRegistry`.
4. **Site-Specific Recognition** (`BrowserSiteRecognizer`): recognizes YouTube/YT Music (video vs playlist vs homepage), Vimeo, Dailymotion, SoundCloud, TikTok, Instagram, X, Facebook, Twitch, Bilibili, plus honest DRM-only platform disclosure (`DRM_PROTECTED_PLATFORM`, never bypassing DRM). Reuses existing `NewPipe`/`yt-dlp` via `DownloadCoordinator.analyzeUrl`.
5. **Manifest Probing & Filtering** (`BrowserMediaProbeScheduler` + `StreamManifestParser` + `SmartMediaExplorerSheet`): parses HLS (`.m3u8`) and DASH (`.mpd`) variants, FPS, codecs, audio/subtitle tracks, separate-audio merge flags (`isSeparateAudio`), VOD vs Live, and DRM tags; strictly suppresses `.ts`/`.m4s` segments; supersedes temporary `blob:` MSE entries when a real manifest arrives; defaults `SmartMediaExplorerSheet` to the **Videos** tab and shows actual detected video count on the circular Liquid Glass Browser button.
