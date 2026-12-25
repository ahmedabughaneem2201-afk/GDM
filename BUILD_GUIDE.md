# ADM Glass · Build Guide & Environment (`BUILD_GUIDE.md`)

## Required Toolchain (see `ENVIRONMENT.md`)
- **JDK:** OpenJDK 17 (`JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64`)
- **Gradle:** Wrapper `9.8.2` (`./gradlew`)
- **Android SDK:** Platform `37.0`, Build-Tools `37.0.0`, NDK `29.0.14206865`
- **Rust:** `1.99.1` with targets `aarch64-linux-android` & `x86_64-unknown-linux-gnu`
- **cargo-ndk:** `4.1.2`
- **Python 3:** for `scripts/check-schema.py`

## Build & Verify Commands
```bash
# 1. Run Zajil Rust host tests (71 core + 37 android)
scripts/zajil.sh test

# 2. Build Zajil ARM64 native lib & UniFFI Kotlin bindings (done automatically by Gradle unless -Padm.skipZajil=true)
ANDROID_NDK_HOME=/opt/android-sdk/ndk/29.0.14206865 scripts/zajil.sh arm64

# 3. Run all ADM Glass unit tests & assemble ARM64 debug APK
./gradlew --no-daemon testDebugUnitTest assembleDebug --continue

# 4. Validate exported Room v3 DDL & compare-and-swap SQL on SQLite
python3 scripts/check-schema.py
```

## Notes
- `app/build.gradle` sets `jniLibs { useLegacyPackaging = true }` so `youtubedl-android`'s Python, QuickJS, and FFmpeg executables run from `nativeLibraryDir`.
- Never commit signing keys, `local.properties`, or `build/` directories.
