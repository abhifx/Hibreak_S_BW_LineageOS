# `surfaceflinger.sd16_bn16.bin` — 16-level blue-noise, no edge smearing

Built from `surfaceflinger.sd16_edge16.bin`
(`38cab297d9f07244e517f2a19452f8ade61ebdf967e4bf5b82213460c5aec075`, kept in
`/data/local/eink_persist/payloads/` for rollback) by replacing the three
embedded e-ink SkSL shader strings with the files beside this README:

| slot | file offset | shader | max string |
|---|---:|---|---:|
| Shader 0 (NORMAL / A2 path) | `0x8eec0..0x907d1` | `shader0.sksl` | 6417 |
| Shader 1 (FAST path) | `0x907d2..0x90e69` | `shader1.sksl` | 1687 |
| Shader 2 (HD/CLEAN/16-level) | `0x90e6a..0x91e87` | `shader2.sksl` | 4126 |

Output:
`surfaceflinger.sd16_bn16.bin`
sha256 `e45320705d7feeff008c13d4c6a88d2427c9ba8621825662a5880ae4445cff51`

Build (from `surfaceflinger.sd16_edge16.bin`):

```sh
python3 build_sd16_bn16.py surfaceflinger.sd16_edge16.bin surfaceflinger.sd16_bn16.bin
```

What changed relative to `edge16`:

- **No edge processing.** The full-edge 12/13-tap neighbour search, edge snap
  to the local min/max, thin-stroke push to 0/1, contour line and knockout
  are gone. Those snapped every gradient pixel toward its local extremes
  (Shader 2 used a spread threshold of only `0.04`, i.e. 10/255) and caused
  the visible smearing/painting effect: measured against the source on the
  PebbleDesk home screen, `edge16` had mean absolute error 4.45 code (bias
  -1.00); `bn16` has 1.05 code (bias ~0).
- **Kept the 16-level blue-noise threshold quantizer** from `sd16_edge16`:
  `th = (noise.eval(xy).r * 255 + 0.5) / 256`,
  `q = clamp(floor(t * 15 + th), 0, 15)`, `v = q / 15` (panel levels
  `0,17,34,...,255`). This gives smooth tonal mixing instead of the flat
  16-level bands of the earlier noise-free `sd16_direct`.
- **Endpoints:** `l <= 0` returns pure black 0, `l >= wc` (white16 = 0.985,
  i.e. source `#FCFCFC` and above) returns pure white 255. Exact black/white
  stay solid; 1–3/255 shadows still dither into 0/17.
- Shader 0/1 keep the tone controls (`white`, `bleach`, `crush`, `gamma`) and
  all original uniform names referenced (zero-multiplied where unused) so the
  SkSL uniform interface is unchanged. Shader 2 keeps `gamma16`, `invSpan`,
  `white16` clipping and all original uniforms referenced.

HWC `hwcomposer.mt6765.direct16.so` (`dccd632f...`) zeroes the smoothing flag,
so `imageSmoothing`/`colorDither` is not called; the SF 16-level output goes
to the kernel with `dither=5` and `global_dither=5` (no kernel dither).
