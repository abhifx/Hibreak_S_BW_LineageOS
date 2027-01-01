#!/usr/bin/env python3
"""Build surfaceflinger.cont_bn16.bin from surfaceflinger.sd16_edge16.bin.

Shader 0 and 1: continuous luma + 16-level blue-noise with random per-64x64
cell phase (the sd16_bn16r motion shaders).
Shader 2: continuous luma, no quantization (HWC Stucki worker does the
16-level error diffusion for static quality modes).

Each new string is right-padded with spaces to the original string length;
the original NUL terminator stays.

Input  (sha256): 38cab297d9f07244e517f2a19452f8ade61ebdf967e4bf5b82213460c5aec075
Output (sha256): ceab2844baff9915001029a64bd14764dab65fd7c32ba3cfe6a9da212d9260eb

Usage: build_cont_bn16.py <surfaceflinger.sd16_edge16.bin> <output.bin>
"""
import hashlib
import pathlib
import sys

BASE_SHA = "38cab297d9f07244e517f2a19452f8ade61ebdf967e4bf5b82213460c5aec075"
OUT_SHA = "ceab2844baff9915001029a64bd14764dab65fd7c32ba3cfe6a9da212d9260eb"

SLOTS = [
    (0x8EEC0, 0x907D2, "shader0.sksl"),
    (0x907D2, 0x90E6A, "shader1.sksl"),
    (0x90E6A, 0x91E88, "shader2.sksl"),
]


def main() -> int:
    if len(sys.argv) != 3:
        print(__doc__)
        return 2
    src = pathlib.Path(sys.argv[1])
    out = pathlib.Path(sys.argv[2])
    here = pathlib.Path(__file__).resolve().parent

    data = bytearray(src.read_bytes())
    got = hashlib.sha256(data).hexdigest()
    if got != BASE_SHA:
        raise SystemExit(f"unexpected input sha256 {got}, expected {BASE_SHA}")

    for start, end, name in SLOTS:
        old = bytes(data[start:end])
        nul = old.find(b"\x00")
        slen = nul if nul >= 0 else len(old)
        new = (here / name).read_bytes()
        if len(new) > slen:
            raise SystemExit(f"{name}: {len(new)} bytes > slot string length {slen}")
        data[start:start + slen] = new + b" " * (slen - len(new))
        if nul >= 0 and data[start + slen] != 0:
            raise SystemExit("NUL terminator lost")
        print(f"{name}: {len(new)} bytes in {slen}-byte slot")

    out.write_bytes(data)
    got = hashlib.sha256(data).hexdigest()
    print(f"wrote {out} ({len(data)} bytes) sha256={got}")
    if got != OUT_SHA:
        print(f"WARNING: output sha256 differs from recorded {OUT_SHA}")
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
