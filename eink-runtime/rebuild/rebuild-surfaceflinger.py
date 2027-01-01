#!/usr/bin/env python3
"""Patch stock LineageOS 23.2 surfaceflinger (070a5bc9...) HD e-ink shader."""
import sys, hashlib, os
STOCK_SHA = "070a5bc92a40ddb016b40fa80ff90893dc3c3592ebe2c5a16e15a96a6b99a289"
OUT_SHA = "6141cfefad587e9484c9d39dbcf92aee44e69c9cb3a722585d4de3acd9483996"
src, dst = sys.argv[1], sys.argv[2]
here = os.path.dirname(os.path.abspath(__file__))
shader = open(os.path.join(here, "surfaceflinger.hd_shader.bin"), "rb").read()
assert len(shader) == 2343
d = bytearray(open(src, "rb").read())
assert hashlib.sha256(d).hexdigest() == STOCK_SHA, "not the stock surfaceflinger"
assert d[490186:490186+2343].startswith(b"\n    uniform shader img;")
d[490186:490186+2343] = shader
assert hashlib.sha256(d).hexdigest() == OUT_SHA, "output hash mismatch"
open(dst, "wb").write(d)
print("wrote", dst, OUT_SHA)
