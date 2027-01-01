# `surfaceflinger.cont_bn16.bin` — continuous-luma quality + blue-noise motion

Built from `surfaceflinger.sd16_edge16.bin`
(`38cab297d9f07244e517f2a19452f8ade61ebdf967e4bf5b82213460c5aec075`):

| slot | file offset | shader | max string |
|---|---:|---|---:|
| Shader 0 (NORMAL / A2 path) | `0x8eec0..0x907d1` | `shader0.sksl` — continuous luma + 16-level blue-noise, random 64x64 tile phase | 6417 |
| Shader 1 (FAST path) | `0x907d2..0x90e69` | `shader1.sksl` — continuous luma + 16-level blue-noise, random 64x64 tile phase | 1687 |
| Shader 2 (HD/CLEAN/16-level) | `0x90e6a..0x91e87` | `shader2.sksl` — continuous luma, no quantization | 4126 |

Output: `surfaceflinger.cont_bn16.bin`
sha256 `ceab2844baff9915001029a64bd14764dab65fd7c32ba3cfe6a9da212d9260eb`

Build:

```sh
python3 build_cont_bn16.py surfaceflinger.sd16_edge16.bin surfaceflinger.cont_bn16.bin
```

## Why

- Static quality / settle modes (`0xb0`, `0xb1`/`0x84`, `0xb4`, `0x4`) use
  Shader 2. It outputs continuous luma (same tone/white16 endpoint rules:
  `l<=0 -> 0`, `l>=0.985 -> 1`, `gamma16`), so vendor HWC
  `hwcomposer.mt6765.fs16_optionA.so` can run `imageSmoothing` ->
  `xrz::EffectTask::colorDither`, now the full-frame Stucki `/42` worker in
  `libimage_process.coldither_v4_stucki.so`. That removes ordered-dither tile
  patterns and banding.
- Motion / fast modes (`0xb7`/`0x11`, `fast_greys=0`) use Shader 0/1, which
  output 16-level blue-noise directly (no HWC smoothing is invoked in motion,
  keeping the 60 fps-class path).
- HWC `fs16_optionA` writes `dither=5` for the smoothed modes; kernel
  `global_dither=5` (`debug.sf.eink_kernel_dither=0`) leaves the 16-level
  output untouched.

Measured on device with this payload:
- static quality output is exactly the 16 levels `0,17,...,255`; the HWC
  smoothing worker logs `processImage: smoothing spend: 41-44 ms` for static
  frames;
- motion frames (`mode=0x11`) are 16-level and run ~43 commits/s (median
  18.5 ms) on a Settings drag; 30 fps H.264 video commits ~29.7/s; 60 fps
  H.264 video ~44/s;
- solid black -> 0, solid white -> 255.
