#!/usr/bin/env python3
"""Patch stock HiBreak S libimage_process.so (f9f133aa...) with the serpentine FS worker."""
import sys, hashlib, os
STOCK_SHA = "f9f133aaa37ab34f07e8405e3b5a24a9ab2c2bf0fb53df83ab1c79133742c21a"
OUT_SHA = "f546c1868d97cbe42b4cadd131fb2289be77af2c989427fbef851e6ed67d9f95"
src, dst = sys.argv[1], sys.argv[2]
here = os.path.dirname(os.path.abspath(__file__))
code = open(os.path.join(here, "libimage_process.region.bin"), "rb").read()
assert len(code) == 0xaf00 - 0xa9d4
d = bytearray(open(src, "rb").read())
assert hashlib.sha256(d).hexdigest() == STOCK_SHA, "not the stock libimage_process"
d[0xa9d4:0xaf00] = code
assert hashlib.sha256(d).hexdigest() == OUT_SHA, "output hash mismatch"
open(dst, "wb").write(d)
print("wrote", dst, OUT_SHA)
