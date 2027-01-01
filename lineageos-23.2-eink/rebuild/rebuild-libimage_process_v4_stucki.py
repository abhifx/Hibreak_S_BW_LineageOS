#!/usr/bin/env python3
"""Patch libimage_process.coldither_v3.so (f561c439...) with the Stucki worker.

Replaces xrz::EffectTask::colorDither [0xa9d4, 0xaf00) with
hwc-fs16/libimage_process.coldither_v4_stucki.code.bin (1280 bytes),
zero-padded to the 1324-byte slot.

Input  (sha256): f561c4393b8193e6d8eb40b93d221e11bb94c3a7e2e0ffaf86d3b56422660b0a
Output (sha256): f9543203e9c226f534ba69b1644b561a7a77da486866dcb599c7d4428648d6c9
"""
import hashlib
import os
import sys

BASE_SHA = "f561c4393b8193e6d8eb40b93d221e11bb94c3a7e2e0ffaf86d3b56422660b0a"
# Previous verified output (before endpoint-speckle fix): 4e3aaa035312aea7472deaa8b7dc64d71984c43c7d47859cf039c12b427edfd3
OUT_SHA = "f9543203e9c226f534ba69b1644b561a7a77da486866dcb599c7d4428648d6c9"

if len(sys.argv) != 3:
    print(__doc__)
    raise SystemExit(2)
here = os.path.dirname(os.path.abspath(__file__))
code = open(os.path.join(here, "..", "hwc-fs16",
                          "libimage_process.coldither_v4_stucki.code.bin"), "rb").read()
d = bytearray(open(sys.argv[1], "rb").read())
if hashlib.sha256(d).hexdigest() != BASE_SHA:
    raise SystemExit("input is not libimage_process.coldither_v3.so")
start, end = 0xa9d4, 0xaf00
if len(code) > end - start:
    raise SystemExit("worker code does not fit the colorDither slot")
d[start:end] = code + b"\x00" * (end - start - len(code))
got = hashlib.sha256(d).hexdigest()
if OUT_SHA and got != OUT_SHA:
    raise SystemExit(f"output hash mismatch: {got}")
open(sys.argv[2], "wb").write(d)
print("wrote", sys.argv[2], got)
if not OUT_SHA:
    print("NOTE: record this SHA-256 as OUT_SHA after on-device verification")
