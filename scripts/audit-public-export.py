#!/usr/bin/env python3
"""Scan git-tracked files for accidental secrets, keystores, personal emails, or private Drive IDs.

Usage:
  python3 scripts/audit-public-export.py             # fails (exit 1) on findings
  python3 scripts/audit-public-export.py --warn-only # prints findings, exits 0 (for CI)
"""
from __future__ import annotations

import re
import subprocess
import sys
from pathlib import Path

PATTERNS = [
    ("keystore_file", re.compile(r"\.(?:keystore|jks|p12|pfx)$", re.I)),
    ("private_key_header", re.compile(r"-----BEGIN (?:RSA |EC |OPENSSH )?PRIVATE KEY-----")),
    ("github_token", re.compile(r"\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{30,}\b")),
    ("google_api_key", re.compile(r"\bAIza[0-9A-Za-z_-]{35}\b")),
    ("hardcoded_signing_password", re.compile(r"(?:storePassword|keyPassword)\s*=\s*['\"][^'\"]+['\"]")),
    ("personal_email", re.compile(r"\babdallahaler059@gmail\.com\b", re.I)),
    ("private_drive_id", re.compile(r"\b(?:1yQULJQEBV-z59JJ7bIzcRo2r0xBwtUDY|159w9qyYxb7kZ9g1yxNqLOmdRdOoKIKtH|1tAY3zklOYT6MKxh4r9JLJGZg76xvMS24|1zLfZEtBKIpbGSJovj6xsxma1N6uWaw5u|1JwTtuFG7nNekNUalkbShw8V2m91x1FZv)\b")),
]

# Skip binary/large static lists & this audit script itself
SKIP_SUFFIXES = {".png", ".jpg", ".jpeg", ".webp", ".jar", ".so", ".apk", ".adm8", ".zip", ".bundle"}
SKIP_PATHS = {"scripts/audit-public-export.py", "app/src/main/assets/shield/light.txt"}


def main() -> int:
    warn_only = "--warn-only" in sys.argv[1:]
    tracked = subprocess.check_output(["git", "ls-files", "-z"]).decode("utf-8", errors="ignore").split("\0")
    findings: list[str] = []

    for rel in tracked:
        if not rel or rel in SKIP_PATHS:
            continue
        p = Path(rel)
        if p.suffix.lower() in {".keystore", ".jks", ".p12", ".pfx"}:
            findings.append(f"[keystore_file] {rel}")
            continue
        if p.suffix.lower() in SKIP_SUFFIXES or not p.is_file():
            continue
        try:
            text = p.read_text(encoding="utf-8", errors="ignore")
        except Exception:
            continue
        for lineno, line in enumerate(text.splitlines(), 1):
            for name, rx in PATTERNS:
                if name == "keystore_file":
                    continue
                if rx.search(line):
                    findings.append(f"[{name}] {rel}:{lineno}")

    if findings:
        print(f"AUDIT_FINDINGS ({len(findings)}):")
        for item in findings[:50]:
            print("  " + item)
        if len(findings) > 50:
            print(f"  ... and {len(findings) - 50} more")
        return 0 if warn_only else 1
    print("AUDIT_CLEAN: 0 findings across tracked files.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
