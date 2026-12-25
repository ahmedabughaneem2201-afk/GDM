#!/usr/bin/env python3
"""
Fail-closed APK signing certificate compatibility verifier (Rule 10).
Must pass before publishing any update APK, building .adm8 deltas, or modifying update-manifest.json.
"""
import argparse
import os
import re
import shutil
import subprocess
import sys


def find_apksigner() -> str:
    env_sdk = os.environ.get("ANDROID_HOME") or "/opt/android-sdk"
    candidates = [
        f"{env_sdk}/build-tools/37.0.0/apksigner",
        shutil.which("apksigner") or "",
    ]
    for c in candidates:
        if c and os.path.isfile(c):
            return c
    raise SystemExit("ERROR: apksigner not found on host")


def extract_cert_sha256(apk_path: str) -> str:
    apksigner = find_apksigner()
    proc = subprocess.run(
        [apksigner, "verify", "--print-certs", apk_path],
        capture_output=True,
        text=True,
    )
    if proc.returncode != 0:
        raise SystemExit(f"ERROR: apksigner verify FAILED for {apk_path}:\n{proc.stderr}\n{proc.stdout}")
    matches = re.findall(r"certificate SHA-256 digest:\s*([0-9a-fA-F]{64})", proc.stdout)
    if len(matches) != 1:
        raise SystemExit(f"ERROR: Could not extract SHA-256 signing certificate from {apk_path}")
    return matches[-1].lower()


def main() -> int:
    parser = argparse.ArgumentParser(description="Verify APK signing certificate matches expected target release.")
    parser.add_argument("target_apk", help="Path to the newly built APK")
    parser.add_argument("--expected-cert", help="Expected 64-hex SHA-256 signing certificate digest")
    parser.add_argument("--base-apk", help="Optional previously installed base APK to compare certificates against")
    args = parser.parse_args()

    if not args.expected_cert and not args.base_apk:
        print("ERROR: Must specify --expected-cert and/or --base-apk", file=sys.stderr)
        return 2

    target_cert = extract_cert_sha256(args.target_apk)
    print(f"TARGET_APK:  {args.target_apk}")
    print(f"TARGET_CERT: {target_cert}")

    if args.expected_cert:
        exp = args.expected_cert.strip().lower().replace(":", "")
        if target_cert != exp:
            print(f"FAIL-CLOSED MISMATCH: target cert {target_cert} != expected {exp}", file=sys.stderr)
            print("REFUSING publication / update-manifest modification to protect installed user data!", file=sys.stderr)
            return 1

    if args.base_apk:
        base_cert = extract_cert_sha256(args.base_apk)
        print(f"BASE_APK:    {args.base_apk}")
        print(f"BASE_CERT:   {base_cert}")
        if target_cert != base_cert:
            print(f"FAIL-CLOSED MISMATCH: target cert {target_cert} != base APK cert {base_cert}", file=sys.stderr)
            print("In-place Android upgrade and .adm8 delta patching are INCOMPATIBLE!", file=sys.stderr)
            return 1

    print("SIGNING_COMPATIBILITY: VERIFIED_MATCH")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
