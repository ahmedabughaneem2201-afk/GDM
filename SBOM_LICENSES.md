# ADM-027-C28 / ADM-028-C29 SBOM & License Summary

Zero new third-party dependencies or native binaries were added in `ADM-027-C28` or `ADM-028-C29`.
- `ADM-028-C29` adds `AdmMotionTokens.kt` (native Compose/Kotlin only — zero React/Lottie/WebGL dependencies), `AdmNoticeQueue` + `filterTasksLocal` (pure Kotlin), and `SafeZipExtractor.kt` (`java.util.zip.ZipInputStream` standard library).

## Deliberate Omissions (APK Size & License Discipline)
- **Cronet:** Omitted. Adds ~8–15 MiB native binaries per ABI while `OkHttp 4.12.0` + `Zajil Rust` already cover HTTP/2, connection pooling, strict TLS, and multi-connection Range downloads cleanly.
- **aria2:** Omitted. Adds native binary bloat and GPLv2 distribution obligations while `Zajil Rust` + `OkHttpDirectEngine` already provide resumable multi-connection downloads and checkpoint-pinned recovery.
- **FFmpeg (bundled extra build):** Omitted for remuxing in C28; `MediaRemuxer` uses Android's built-in `MediaExtractor` + `MediaMuxer` for safe lossless MP4 stream-copy with zero binary bloat.

## Core Bundled Components
| Component | Version / Source | License | Role |
|---|---|---|---|
| `com.squareup.okhttp3:okhttp` | `4.12.0` | Apache-2.0 | `OkHttpDirectEngine` direct HTTP/2 & Range transport, `BrowserMediaProbe` |
| `androidx.media3:*` | `1.5.1` | Apache-2.0 | In-app media playback |
| `Zajil Rust` (`libzajil_android.so`) | Cached ARM64 build from C27 | Project internal | Default high-throughput Rust Range engine |
| `youtubedl-android` (`yt-dlp` / python / ffmpeg bundle) | `0.18.1` | GPL-3.0 / LGPL-2.1 (existing C27 bundle) | Authorized extractor engine |
| `NewPipeExtractor` | Existing C27 bundle | GPL-3.0 | Authorized metadata/stream extractor |
| `androidx.room:*` | Existing C27 bundle (Schema `v8`) | Apache-2.0 | Persistent downloads database |
| `androidx.compose.*` / `androidx.material3` | Existing C27 bundle | Apache-2.0 | Liquid Glass UI & navigation |
| `Android MediaExtractor` / `MediaMuxer` | Android Platform API | Android OS (Apache-2.0) | C28 lossless MP4 stream-copy `MediaRemuxer` |
| `Android PrintManager` / `WebView.saveWebArchive` | Android Platform API | Android OS (Apache-2.0) | C28 Browser Print/PDF & offline `.mht` export |
