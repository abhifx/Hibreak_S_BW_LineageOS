# `surfaceflinger.sd16_bn16r.bin` — 16-level blue-noise with random tile phase

Built from `surfaceflinger.sd16_edge16.bin`
(`38cab297d9f07244e517f2a19452f8ade61ebdf967e4bf5b82213460c5aec075`) by
replacing all three embedded e-ink SkSL shader strings:

| slot | file offset | shader | max string |
|---|---:|---|---:|
| Shader 0 (NORMAL / A2 path) | `0x8eec0..0x907d1` | `shader0.sksl` | 6417 |
| Shader 1 (FAST path) | `0x907d2..0x90e69` | `shader1.sksl` | 1687 |
| Shader 2 (HD/CLEAN/16-level) | `0x90e6a..0x91e87` | `shader2.sksl` | 4126 |

Output: `surfaceflinger.sd16_bn16r.bin`
sha256 `d3bae0b71f253e778447fb86786a47170cbb2fa3831a0ab0ddb5b93f6293b620`

Build:

```sh
python3 build_sd16_bn16r.py surfaceflinger.sd16_edge16.bin surfaceflinger.sd16_bn16r.bin
```

## What changed from `sd16_bn16`

`sd16_bn16` kept the vendor 64x64 blue-noise threshold map tiled at a fixed
phase. On flat grey (source 128) the tile's row sums repeated every 64 rows:
measured row-mean oscillation **126.15..129.65** (std 0.78), visible as faint
banding and a regular crosshatch on near-white/photo areas.

`sd16_bn16r` keeps the same 16-level blue-noise quantizer
(`th=(noise.r*255+0.5)/256`, `q=clamp(floor(t*15+th),0,15)`, `v=q/15`) and
adds a deterministic per-64x64-cell phase shift before sampling the noise map:

```glsl
float2 c = floor(xy / 64.0);
float h = fract(sin(dot(c, float2(12.9898, 78.233))) * 43758.5453);
float2 off = floor(float2(h, fract(h * 137.0)) * 64.0);
half th = (noise.eval(xy + off).r * 255.0 + 0.5) / 256.0;
```

Every tile is still a valid toroidal blue-noise threshold field, but adjacent
tiles no longer share a phase. Measured on the live probe page flat-128 region
(portrait rows 800..1000): row-mean std dropped from **0.78** to **0.24**, and
the 64-row periodic sequence disappeared. All 16 panel levels
`0,17,34,51,68,85,102,119,136,153,170,187,204,221,238,255` remain present;
endpoints stay `0` (source black) and `255` (source `#FCFCFC` and above);
no edge snap/stroke push/contour/knockout is performed.

HWC `hwcomposer.mt6765.direct16.so` (`dccd632f...`) remains unchanged: it
bypasses `imageSmoothing` and passes `dither=5`, and `global_dither=5` leaves
the SF 16-level output untouched.
