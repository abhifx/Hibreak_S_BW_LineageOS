#!/usr/bin/env python3
"""Patch stock HiBreak S hwcomposer.mt6765.so (sha256 51827cc3...) into fs16."""
import sys, hashlib
STOCK_SHA = "51827cc37c89dc4aef99b0da39f5200e13fa92014c1b7d04c6b41ff4c26200c6"
OUT_SHA = "70a584f339a726b291c20024331b9efbf01473ba8ee4b04156bcf1dbab1174ef"
src, dst = sys.argv[1], sys.argv[2]
d = bytearray(open(src, "rb").read())
assert hashlib.sha256(d).hexdigest() == STOCK_SHA, "not the stock composer"
patches = [
    (0xa0cb0, bytes.fromhex("162303f9"), bytes.fromhex("1f2003d5")),  # NOP prevDst store
    (0xee5d8, bytes.fromhex("883e40b91f11007121010054880a40b91fc50271"),
              bytes.fromhex("880a40b909c502513f0d00710489447a1f2003d5")),  # gate b1..b4 + 4
    (0xee5f8, bytes.fromhex("280080529f3e00b9882a0239"),
              bytes.fromhex("a8008052883e00b9882a0239")),  # dither type 5 (no kernel dither), flag nonzero
]
for off, old, new in patches:
    assert d[off:off+len(old)] == old, f"unexpected bytes at {off:#x}"
    d[off:off+len(new)] = new
assert hashlib.sha256(d).hexdigest() == OUT_SHA, "output hash mismatch"
open(dst, "wb").write(d)
print("wrote", dst, OUT_SHA)
