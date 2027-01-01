#!/usr/bin/env python3
"""Build surfaceflinger.cd16.bin from surfaceflinger.cont_bn16.bin (ceab2844...).

Replaces all three SkSL shader slots with 2x2 clustered-dot 16-level ordered
dithering (no isolated 1px speckles, no banding, single-pass GPU at 60 fps).
Use with hwcomposer.mt6765.direct16.so (imageSmoothing bypassed),
kernel_dither=0 (global_dither=5) and debug.hwui.eink_glyphs=4.
"""
import hashlib
import pathlib
import sys

BASE_SHA = "ceab2844baff9915001029a64bd14764dab65fd7c32ba3cfe6a9da212d9260eb"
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
            raise SystemExit(f"{name}: {len(new)} bytes > {slen}-byte slot")
        data[start:start + slen] = new + b" " * (slen - len(new))
        if nul >= 0 and data[start + slen] != 0:
            raise SystemExit("NUL terminator lost")
        print(f"{name}: {len(new)} bytes in {slen}-byte slot")
    out.write_bytes(data)
    print(f"wrote {out} sha256={hashlib.sha256(data).hexdigest()}")
    return 0

if __name__ == "__main__":
    raise SystemExit(main())
