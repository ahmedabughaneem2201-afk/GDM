#!/usr/bin/env python3
"""
ADM Glass Delta Update Builder & Byte-Identical Verifier (.adm8 v1 — ZIP-Entry Aware).
Produces compact binary delta patches (~5-12 MB instead of ~77 MB full APK, 85-93% savings)
by matching exact ZIP entry payloads (native libs, resources, assets) at their exact byte offsets
in the signed base APK, plus 4KB block indexing for remaining regions.
100% compatible with DeltaPatcher.kt (.adm8 v1 COPY/INSERT/EOF stream).
"""
import argparse
import subprocess
import sys
import gzip
import hashlib
import io
import json
import struct
import zipfile
from pathlib import Path

MAGIC = b"ADM8"
CHUNK_SIZE = 4096
OP_EOF = 0
OP_COPY = 1
OP_INSERT = 2


def sha256_bytes(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def zip_entry_payload_spans(apk_bytes: bytes):
    """Returns dict[filename -> (data_offset, compress_size, crc)] for all ZIP entries."""
    spans = {}
    with zipfile.ZipFile(io.BytesIO(apk_bytes), "r") as zf:
        for info in zf.infolist():
            lh_off = info.header_offset
            # Local file header: 30 bytes + fname_len + extra_len
            if lh_off + 30 > len(apk_bytes):
                continue
            sig, _, _, _, _, _, _, _, _, fname_len, extra_len = struct.unpack_from("<IHHHHHIIIHH", apk_bytes, lh_off)
            if sig != 0x04034B50:
                continue
            data_off = lh_off + 30 + fname_len + extra_len
            data_end = data_off + info.compress_size
            if data_end <= len(apk_bytes):
                spans[info.filename] = (data_off, info.compress_size, info.CRC)
    return spans


def build_delta_ops(base: bytes, target: bytes) -> bytes:
    base_len = len(base)
    t_len = len(target)

    # 1. Exact ZIP entry payload matching (handles arbitrary byte shifts in lib/*.so & res/*!)
    base_spans = {}
    target_matches = []  # sorted list of (target_start, target_end, base_start)
    try:
        base_spans = zip_entry_payload_spans(base)
        target_spans = zip_entry_payload_spans(target)
        # Also map (compress_size, crc) -> base_off for renamed/moved identical payloads
        by_crc = {(sz, crc): off for off, sz, crc in base_spans.values() if sz >= 256}
        for name, (t_off, t_sz, t_crc) in target_spans.items():
            if t_sz < 256:
                continue
            b_info = base_spans.get(name)
            b_off = None
            if b_info and b_info[1] == t_sz and b_info[2] == t_crc:
                b_off = b_info[0]
            elif (t_sz, t_crc) in by_crc:
                b_off = by_crc[(t_sz, t_crc)]
            if b_off is not None and base[b_off : b_off + t_sz] == target[t_off : t_off + t_sz]:
                target_matches.append((t_off, t_off + t_sz, b_off))
        target_matches.sort(key=lambda x: x[0])
    except Exception:
        target_matches = []

    # 2. Index 4KB chunks of base APK as secondary matcher for non-ZIP/changed regions
    index = {}
    for off in range(0, base_len - CHUNK_SIZE + 1, CHUNK_SIZE):
        h = hashlib.blake2b(base[off : off + CHUNK_SIZE], digest_size=8).digest()
        if h not in index:
            index[h] = off

    ops = io.BytesIO()
    lit_buf = bytearray()

    def flush_lit():
        if lit_buf:
            ops.write(struct.pack(">BI", OP_INSERT, len(lit_buf)))
            ops.write(lit_buf)
            lit_buf.clear()

    def emit_region(start: int, end: int):
        pos = start
        while pos < end:
            if pos + CHUNK_SIZE <= end:
                h = hashlib.blake2b(target[pos : pos + CHUNK_SIZE], digest_size=8).digest()
                base_off = index.get(h)
                if base_off is not None and base[base_off : base_off + CHUNK_SIZE] == target[pos : pos + CHUNK_SIZE]:
                    match_len = CHUNK_SIZE
                    while (
                        pos + match_len + CHUNK_SIZE <= end
                        and base_off + match_len + CHUNK_SIZE <= base_len
                        and base[base_off + match_len : base_off + match_len + CHUNK_SIZE]
                        == target[pos + match_len : pos + match_len + CHUNK_SIZE]
                    ):
                        match_len += CHUNK_SIZE
                    while (
                        pos + match_len < end
                        and base_off + match_len < base_len
                        and base[base_off + match_len] == target[pos + match_len]
                    ):
                        match_len += 1
                    flush_lit()
                    ops.write(struct.pack(">BQI", OP_COPY, base_off, match_len))
                    pos += match_len
                    continue
            step = min(64, end - pos)
            lit_buf.extend(target[pos : pos + step])
            pos += step
            if len(lit_buf) >= 256 * 1024:
                flush_lit()

    cursor = 0
    for t_start, t_end, b_start in target_matches:
        if t_start < cursor:
            continue
        if t_start > cursor:
            emit_region(cursor, t_start)
        flush_lit()
        ops.write(struct.pack(">BQI", OP_COPY, b_start, t_end - t_start))
        cursor = t_end
    if cursor < t_len:
        emit_region(cursor, t_len)

    flush_lit()
    ops.write(struct.pack(">B", OP_EOF))
    return gzip.compress(ops.getvalue(), compresslevel=6)


def reconstruct(base: bytes, patch_path: Path) -> bytes:
    raw = patch_path.read_bytes()
    assert raw[:4] == MAGIC, "Invalid ADM8 magic"
    ver, mlen = struct.unpack(">HI", raw[4:10])
    assert ver == 1, f"Unsupported version {ver}"
    payload = gzip.decompress(raw[10 + mlen :])
    stream = io.BytesIO(payload)
    out = bytearray()
    while True:
        op = struct.unpack(">B", stream.read(1))[0]
        if op == OP_EOF:
            break
        elif op == OP_COPY:
            off, length = struct.unpack(">QI", stream.read(12))
            out.extend(base[off : off + length])
        elif op == OP_INSERT:
            length = struct.unpack(">I", stream.read(4))[0]
            out.extend(stream.read(length))
        else:
            raise ValueError(f"Unknown opcode {op}")
    return bytes(out)


def main():
    p = argparse.ArgumentParser()
    p.add_argument("--base", required=True)
    p.add_argument("--target", required=True)
    p.add_argument("--out", required=True)
    p.add_argument("--base-ver-code", type=int, required=True)
    p.add_argument("--base-ver-name", required=True)
    p.add_argument("--target-ver-code", type=int, required=True)
    p.add_argument("--target-ver-name", required=True)
    p.add_argument("--build-id", required=True)
    p.add_argument("--cert-sha256", required=True)
    p.add_argument("--notes-ar", default="")
    p.add_argument("--notes-en", default="")
    args = p.parse_args()

    original = "195f453e465d87aebfd2978f622a88638041c4bcd1d0d0cd44758c30a2679ff0"
    if args.cert_sha256.lower() != original or args.target_ver_code <= args.base_ver_code:
        p.error("C15 signing certificate and increasing version code required")
    subprocess.run([sys.executable, str(Path(__file__).with_name("verify-release-signing.py")),
                    args.target, "--base-apk", args.base, "--expected-cert", original], check=True)
    base_bytes = Path(args.base).read_bytes()
    target_bytes = Path(args.target).read_bytes()
    base_sha = sha256_bytes(base_bytes)
    target_sha = sha256_bytes(target_bytes)

    payload = build_delta_ops(base_bytes, target_bytes)
    manifest = {
        "schemaVersion": 1,
        "packageName": "com.abdallahaler.admglass",
        "channel": "alpha",
        "buildId": args.build_id,
        "baseVersionCode": args.base_ver_code,
        "baseVersionName": args.base_ver_name,
        "baseApkSha256": base_sha,
        "baseApkSize": len(base_bytes),
        "targetVersionCode": args.target_ver_code,
        "targetVersionName": args.target_ver_name,
        "targetApkSha256": target_sha,
        "targetApkSize": len(target_bytes),
        "abi": "arm64-v8a",
        "minSdk": 26,
        "signingCertSha256": args.cert_sha256.lower(),
        "algorithm": "adm8-zip-copy-insert-zlib-v1",
        "releaseNotes": {"ar": args.notes_ar, "en": args.notes_en},
    }
    manifest_bytes = json.dumps(manifest, ensure_ascii=False, separators=(",", ":")).encode("utf-8")
    out_path = Path(args.out)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    with out_path.open("wb") as f:
        f.write(MAGIC)
        f.write(struct.pack(">HI", 1, len(manifest_bytes)))
        f.write(manifest_bytes)
        f.write(payload)

    # Mandatory byte-for-byte self-verification
    rebuilt = reconstruct(base_bytes, out_path)
    assert len(rebuilt) == len(target_bytes), "Reconstructed size mismatch!"
    assert sha256_bytes(rebuilt) == target_sha, "Reconstructed SHA-256 mismatch!"
    patch_size = out_path.stat().st_size
    saved = len(target_bytes) - patch_size
    pct = (saved * 100.0 / len(target_bytes)) if target_bytes else 0.0
    print(f"DELTA_OK: {out_path.name} ({patch_size:,} bytes vs {len(target_bytes):,} full, saved {saved:,} bytes / {pct:.1f}%)")
    print(f"PATCH_SHA256={sha256_bytes(out_path.read_bytes())}")
    print(f"BASE_SHA256={base_sha}")
    print(f"TARGET_SHA256={target_sha}")


if __name__ == "__main__":
    main()
