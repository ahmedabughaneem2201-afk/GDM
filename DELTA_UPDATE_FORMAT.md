# ADM Glass Delta Update Format (`.adm8` v1)

Inspired by MPV67 L8's single-file local delta reconstruction workflow, ADM Glass uses its own product-scoped `.adm8` v1 binary delta format so users can pick **one small patch file** directly from Google Drive or device storage via Android SAF (`ACTION_OPEN_DOCUMENT`), reconstruct a byte-identical signed APK locally from `ApplicationInfo.sourceDir`, verify SHA-256 + signing certificate fail-closed, and install via official Android `PackageInstaller`.

## Binary Layout
1. **Magic (4 bytes):** ASCII `ADM8` (`0x41 0x44 0x4D 0x38`)
2. **Format Version (2 bytes, big-endian uint16):** `1`
3. **Manifest Length (4 bytes, big-endian uint32):** `2..65536` bytes
4. **Manifest (UTF-8 JSON):**
   - `schemaVersion`: `1`
   - `packageName`: `"com.abdallahaler.admglass"`
   - `channel`: `"alpha"` | `"beta"` | `"stable"`
   - `buildId`, `baseVersionCode`, `baseVersionName`, `baseApkSha256`, `baseApkSize`
   - `targetVersionCode`, `targetVersionName`, `targetApkSha256`, `targetApkSize`
   - `abi` (`"arm64-v8a"`), `minSdk` (`26`), `signingCertSha256`, `algorithm` (`"adm8-copy-insert-zlib-v1"`), `releaseNotes` (`ar`/`en`)
5. **Payload (GZIP stream of opcodes):**
   - `0x01` (`COPY`): `uint64 baseOffset` + `uint32 length` — copies `length` bytes from installed `baseApk` at `baseOffset`.
   - `0x02` (`INSERT`): `uint32 length` + `length` raw bytes — writes literal bytes into `targetApk`.
   - `0x00` (`EOF`): terminates stream.

## Fail-Closed Security Checks (`DeltaPatcher.kt`)
- Rejects invalid magic, oversize manifest (`>64 KB`), wrong `packageName`, downgrade (`targetVersionCode <= currentVersionCode`).
- Verifies `SHA-256(ApplicationInfo.sourceDir) == baseApkSha256` before patching (rejects wrong base even if versionCode matches).
- Verifies free storage space (`targetApkSize + 16 MB`).
- Verifies exact reconstructed size and `SHA-256(targetApk) == targetApkSha256`.
- Verifies APK structure (`FileIntegrityValidator`), `PackageManager.getPackageArchiveInfo` packageName, and signing certificate SHA-256 match against the installed app (never accepts `null` as pass).

## Building & Verifying a Delta Patch
```bash
python3 scripts/build-delta-update.py \
  --base ../ADM-007-C08/ADM-Glass-0.7.0-alpha-C08-development.apk \
  --target ../ADM-008-C09/ADM-Glass-0.8.0-alpha-C09-development.apk \
  --out ../ADM-008-C09/ADM-Glass-from-C08-to-C09-arm64.adm8 \
  --base-ver-code 8 --base-ver-name 0.7.0-alpha \
  --target-ver-code 9 --target-ver-name 0.8.0-alpha \
  --build-id ADM-008-C09 \
  --cert-sha256 195f453e465d87aebfd2978f622a88638041c4bcd1d0d0cd44758c30a2679ff0
```
