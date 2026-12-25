# AGENTS.md — Contributor & Coding Agent Guide for GDM

Instructions for human contributors and AI coding agents (Codex, Claude Code, Antigravity, etc.) working on **GDM (Glass Download Manager)**.

## Core Invariants (Never Break)
1. **Package Continuity:** Keep Android `applicationId` = `com.abdallahaler.admglass` for seamless in-place upgrades over existing installations.
2. **Non-Destructive Database:** Room schema is `v8`. Every schema change requires a tested non-destructive migration; never use `fallbackToDestructiveMigration()`.
3. **Fail-Closed Release Signing:** Distribution builds (`-PadmDistribution=true` or `assembleRelease`) MUST fail if the external signing keystore is missing. Never commit keystores, passwords, API keys, or tokens.
4. **Zero Secret Logging:** Never log `Cookie`, `Authorization`, signed CDN tokens, or private user URLs in Logcat or crash reports.
5. **RTL, BiDi & Accessibility:** Preserve Arabic RTL layout safety, BiDi filename isolation, and `AdmMotionMode.REDUCED` fallbacks for all animated components.
6. **Honest Reporting:** Never claim unrun device, emulator, or network benchmarks passed.

## Module Map
- `:app` — Jetpack Compose UI, Liquid Glass screens, multi-tab WebView browser (`browser/`), smart download coordinator / rules / diagnostics / analytics (`downloads/`), settings & encrypted backup (`settings/`), updater & `.adm8` patcher (`update/`).
- `:core:engine` — Native **Zajil** Rust FFI boundary (`scripts/zajil.sh`), `OkHttpDirectEngine` (with `SegmentWorkStealer`), URL resolver, batch import, filename resolution, and series grouping.
- `:core:database` — Room `v8` entities, DAOs, exported schemas (`schemas/`), and migrations.
- `:core:designsystem` — Liquid Glass primitives, color roles, typography, motion tokens, and pure vector icons.

## Required Verification Commands
```bash
# Run full JVM unit tests (omit -Padm.skipZajil=true to also build Zajil natively)
./gradlew --no-daemon -Padm.skipZajil=true testDebugUnitTest

# Verify Room schema & non-destructive v7 -> v8 upgrade path
python3 scripts/check-schema.py
python3 scripts/check-c15-upgrade.py

# Strict secret & privacy audit (must report 0 findings)
python3 scripts/audit-public-export.py
```

## Conventions
- Keep changes minimal, cohesive, and covered by unit tests (engine/parser/logic changes must include JVM tests).
- Never modify upstream Zajil checkout directly; update the pinned revision only via `scripts/zajil.sh`.
- Keep public docs free of personal emails, internal paths, and private cloud file IDs.
