# Contributing to GDM (Glass Download Manager)

Thank you for contributing to **GDM**! All pull requests, bug reports, translations, and documentation improvements are welcome.

Repository: <https://github.com/ahmedabughaneem2201-afk/GDM>

## Local Verification Checklist

Before opening a pull request, please verify:

```bash
# 1. Run JVM unit tests (with native Zajil build or cached artifacts)
./gradlew --no-daemon -Padm.skipZajil=true testDebugUnitTest

# 2. Verify Room schema & non-destructive upgrade path (v7 -> v8)
python3 scripts/check-schema.py
python3 scripts/check-c15-upgrade.py

# 3. Verify no secrets, keystores, or private data are tracked
python3 scripts/audit-public-export.py
```

## Guidelines
- Keep **Room database migrations strictly non-destructive**. Never wipe user downloads or history.
- Do **not** change `applicationId` (`com.abdallahaler.admglass`) or commit signing keystores/passwords.
- Preserve **Arabic RTL / BiDi** layout safety and reduced-motion accessibility (`AdmMotionMode.REDUCED`).
- Keep changes focused and include unit tests for engine, parser, or business logic changes.
- Follow our [Code of Conduct](CODE_OF_CONDUCT.md).
