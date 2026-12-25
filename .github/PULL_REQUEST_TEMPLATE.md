## Summary
Explain what this PR changes and why.

## Type of Change
- [ ] Bug fix
- [ ] New feature
- [ ] UI / Liquid Glass / RTL polish
- [ ] Engine / performance improvement
- [ ] Documentation / CI

## Verification Checklist
- [ ] `./gradlew --no-daemon -Padm.skipZajil=true testDebugUnitTest` passes
- [ ] `python3 scripts/check-schema.py` passes (if database touched)
- [ ] `python3 scripts/check-c15-upgrade.py` passes (if database touched)
- [ ] `python3 scripts/audit-public-export.py` reports `AUDIT_CLEAN: 0 findings`
- [ ] No secrets, keystores, or personal data included
- [ ] Tested on real Android device (if applicable; otherwise note `NOT RUN`)
