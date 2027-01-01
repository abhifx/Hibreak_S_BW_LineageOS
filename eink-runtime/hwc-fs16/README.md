# HiBreak S vendor-HWC error-diffusion smoothing (HiBreak Pro `imageSmoothing`, serpentine FS)

> **Update 2027-01-01 (latest, direct 16-level):** SF
> `surfaceflinger.sd16_direct.bin` (`c9c47162.`) quantizes all three e-ink
> shaders directly to 16 levels (`0,17,...,255`, no noise/edge processing); HWC
> `hwcomposer.mt6765.direct16.so` (`dccd632f.`) bypasses
> `imageSmoothing`/Floyd-Steinberg (smoothing flag forced 0) and passes
> `dither=5`; kernel `global_dither=5` leaves the exact levels untouched.
> `libimage_process.coldither_v3.so` (`f561c439.`) remains mounted but is not
> invoked. Static and motion frames are exact 16 levels with no dither/smoothing
> (midtones snap to nearest level, e.g. 128->136). The previous FS16 payloads
> (`sf16_cont_only_syncprop` + `fs16_optionA`) are archived in
> `/data/local/eink_persist/payloads_old/`; notes below describe that earlier
> FS16 design.
> Edge-snap front ends were rejected for photo smearing; earlier toe001 wClip
> notes below are superseded. `coldither_v3` replaces the
> 8-strip/jitter worker with a full-frame tiled serpentine Floyd–Steinberg
> worker (first strip task processes the whole `stride/4 = 1440`-row frame,
> single-channel luma `(38R+75G+15B)>>7`, round-to-nearest, pure black/white
> endpoint lock, no threshold jitter). Runtime props: `white16_x1000=985`
> (clips `#FCFCFC`+ to pure white, preserves highlights below 252),
> `vendor.xrz.hibreak_eink_bleach=235`, **`debug.sf.eink_kernel_dither=0`
> (`global_dither=5`)**, and HD 256 resting mode `vendor.xrz.global_refresh_mode=2147483825`.
> Measured HWC smoothing 36-45 ms/frame; active Hyper motion is 4-bit
> 16-grey via the kernel fast path (`fast_greys=1`).
> See `../CURRENT-2027-01-01.md` for the full verified pipeline,
> measurements, hashes and the `global_dither=5` finding. The notes below
> describe the earlier 2026-12-25 `fs16` snapshot; in particular,
> `global_dither=0` causes the kernel's GC16-clean-after-fast path to
> re-dither the settle frame to 1-bit even when HWC logs `dither=5`.

Date: 2026-12-25. Target: HiBreak S `B531D1W2GFSA006000183`, LineageOS 23.2
device build `HIBREAK-LOS23.2-20261213.9`.

This enables the vendor composer's own HiBreak-Pro Floyd–Steinberg 16-level
image smoothing path in **Regal**, **HD 256**, **Fast**, **Extreme** and the
GC16 clean refresh, with a SurfaceFlinger shader patch so SF outputs continuous
neutral luma, and
a patched `libimage_process.so` whose Floyd–Steinberg worker scans columns in
serpentine order on the landscape composer buffer. It requires no ROM build and
no partition write: the stock `/vendor/lib64/hw/hwcomposer.mt6765.so`,
`/vendor/lib64/libimage_process.so` and `/system/bin/surfaceflinger` are
replaced by tmpfs bind mounts until reboot.

## What the stock S composer does

`hwcomposer.mt6765.so` sha256
`51827cc37c89dc4aef99b0da39f5200e13fa92014c1b7d04c6b41ff4c26200c6`.

- `xrz::EffectHandler::imageSmoothing` in `/vendor/lib64/libimage_process.so`
  is a Floyd–Steinberg error diffusion to 16 levels per colour channel
  (weights 7/3/5/1, 8 vertical strips, temporal pixel reuse when prevSrc and
  prevDst are supplied).
- On a mono panel (`CommitInfo+0x54 == 0`, HiBreak S) it runs in
  `OverlayEngine::processImage` on the intermediate RGBA buffer at
  `this+0x630`, followed by `convertToGray` (luma `(38R+75G+15B)>>7`). Neutral
  gray input therefore comes out as exact multiples of 17, which the kernel's
  16-level waveform maps losslessly to its 16 levels.
- The Pro gate in `CommitPolicy::setCommitInfoForJob` (S HWC `0xee4a8`)
  requires `vendor.xrz.hwc.image_smoothing_suppoort == 1`, `dither == 4`,
  `mode == 0xB1`, not scrolling. On S, HD 256 (`0x800000B1`) has mode 0xB1 +
  dither 4, but Regal (`180` = 0xB4) has mode 0xB4 + dither 0, so the stock
  gate never enables smoothing in Regal.

## Why the stock S mono path crashes when enabled

On a mono panel, after a smoothed frame the composer stores the smoothing
intermediate `this+0x630` as the previous output `this+0x640`
(`str x22,[x24,#0x640]` at `0xa0cb0`). On the next smoothed frame the preamble
locks `this+0x640` (`0xa01e0`..`0xa01f8`) as `prevDst`, and then the mono path
tries to lock the same GraphicBuffer again as the destination (`0xa0bf8`).
The second `GraphicBuffer::lock` fails, leaves the destination pointer null,
and `xrz::EffectTask::colorDither` segfaults at `+960` (`str w5,[x22,x8]`,
x22 = 0) on the next frame.

## Why per-channel FS still banded on the mono panel

`xrz::EffectHandler::imageSmoothing` is the HiBreak Pro (colour Kaleido panel)
pass: it Floyd–Steinberg quantises R, G and B **independently** to 16 levels
(0, 17, …, 255). On the colour panel each channel is a separate CFA subpixel.
On the mono HiBreak S the composer then runs `convertToGray`
(`Y = (38R + 75G + 15B) >> 7`) and the kernel floors Y to its 16 physical
levels (`level = floor(Y / 16)`).

At `debug.sf.eink_render=2` the SF enhancement pass is disabled for 16-level
modes, so HWC receives the raw coloured client target. Per-channel FS
followed by luma and the kernel floor is not equivalent to FS on luma:
for coloured content (photos, skin, UI icons) the three channels' errors are
correlated and the `floor(Y/16)` step adds an undiffused colour-dependent
error. Simulated on a warm colour gradient, block-average tone errors were up
to +7.8/−5.6 (out of 255) versus ≤0.5 for FS on luma; on a captured device
bench page the max 8×8-block error was 5.31 before the SF fix and 1.16 after.

### SurfaceFlinger HD shader patch (`surfaceflinger.fs16.bin`)

Original SF: sha256
`070a5bc92a40ddb016b40fa80ff90893dc3c3592ebe2c5a16e15a96a6b99a289`.
Patched SF: sha256
`6141cfefad587e9484c9d39dbcf92aee44e69c9cb3a722585d4de3acd9483996`.

The HD e-ink shader string (`kEinkRenderHdSkSL`, around file offset `0x78291`)
is replaced in place (same length, shorter code padded with spaces). It now
outputs **continuous neutral luma** (no 16-level quantisation inside SF); the
composer's patched `imageSmoothing` is the only quantiser:

```
half x = l * 2.0 - 1.0;
half t = 0.5 + 0.5 * x * (gamma16 - (gamma16 - 1.0) * abs(x));
t = l < 0.015 ? 0.0 : (l > 0.985 ? 1.0 : t);
... (q/lv/th kept referenced by zero terms so the SkSL interface is unchanged)
half v = t + 0.0 * q + 0.0 * outLo + 0.0 * outHi + 0.0 * white16;
return half4(v, v, v, 1.0);
```

- Tone default is now **identity/linear** (`debug.sf.eink.fs_gamma_x100=100`
  in grey modes, and fast modes stay 100). The smooth odd cubic is still
  available if a >100 gamma is set (`gamma16=1.3` darkens shadows/brightens
  highlights, slope finite everywhere), but the default no longer compresses
  the dark bars: the 16-level test strip maps to exact continuous values
  0,17,34,…,255, so the composer leaves all 16 bars as pure levels with no
  crushing/dither.
- The endpoint clip is now a fixed 1.5 % luma toe/shoulder:
  `l < 0.015 -> 0`, `l > 0.985 -> 1`, identity in between. It no longer
  scales/compresses the interior (unlike the old `(t-0.02)/0.96`) and gives
  solid black/white ends (about 10-11 columns at each side of the 720 px ramp)
  while keeping the 16-level bars exact. Earlier 2 % tone-domain clip crushed
  dark bars (`17 -> 7.7`, `34 -> 21.5`, …); that was removed.
- `outLo`/`outHi`/`white16` are multiplied by zero in the final value so the
  uniforms stay live but the old device `init.rc` window (0.1..0.9) no longer
  lifts blacks or compresses whites; `apply.sh` also resets those props to
  0/1000.
- With `debug.sf.eink_render=3` and `debug.sf.eink_enhance=100`, the e-ink pass
  runs for all displays/modes; the client target is neutral (R=G=B) and
  continuous 8-bit (252 distinct values on the captured ramp), ready for the
  composer's Floyd–Steinberg pass.

### Why ordered blue-noise and kernel Atkinson were rejected

- **Ordered blue noise in SF** (the original stock approach, also tried with a
  64×64 mask and tile phase randomisation): at every 17-level boundary the
  threshold output is solid on one level and flips minority dots from dark to
  light across that boundary, producing a visible thin dark/light line at each
  level change; 1-pixel threshold grain also looks like salt-and-pepper noise
  on e-ink.
- **Kernel Atkinson Y4** (HD 256 `dither=4(def=4)`) on the continuous frame
  preserves tone in the flat bars but its landscape scan produces broad
  vertical bands on a portrait horizontal ramp (simulated column error RMS
  1.68 codes vs 0.95 for the patched FS below).
- **Stock row-major FS** on the landscape buffer scans perpendicular to the
  portrait horizontal gradient, producing coherent vertical pillars/bands.

### Patched `libimage_process.so` (`libimage_process.coldither.so`)

Original lib sha256
`f9f133aaa37ab34f07e8405e3b5a24a9ab2c2bf0fb53df83ab1c79133742c21a`.
Patched lib sha256
`f546c1868d97cbe42b4cadd131fb2289be77af2c989427fbef851e6ed67d9f95`.

Only `xrz::EffectTask::colorDither` at file offset `0xa9d4`..`0xaf00`
(0x52c bytes) is replaced with a freestanding AArch64 implementation
(`libimage_process.coldither.c`, compiled with
`clang --target=aarch64-linux-android -O1 -ffreestanding -nostdlib
-fno-builtin -fno-stack-protector -fno-asynchronous-unwind-tables
-fno-exceptions -c`; raw `.text` is exactly 1324 bytes, filling the old function slot).
The source and raw code are kept beside the binary as
`libimage_process.coldither.c` and `libimage_process.coldither.code.bin`.

- The composer passes the mono intermediate as a **1440×720 landscape** buffer;
  a portrait horizontal gradient varies down its rows. The original row-major
  worker scans across columns (constant gradient), so its error diffusion
  becomes coherent stripes. Our worker scans **columns of the landscape buffer**
  (portrait rows, the gradient direction): inner loop is `y` with serpentine
  direction alternating per column, outer loop advances to the next column.
- Kernel: **serpentine Floyd–Steinberg** (7/3/5/1, errors ×16 shifted >>4)
  with a small deterministic hash threshold jitter (±1 code, windowed to zero
  at 0/255) to decorrelate scanlines and break residual column bands on a 1-D
  gradient. Source bytes equal to 0 or 255 are locked to level 0 / 255
  regardless of incoming error, so the SF endpoint-clipped solid regions stay
  truly solid black/white under neighbouring diffusion (fixes lifted blacks).
  Exact 16-level LUT `Q[i] = ((i*240+2160)>>12)*17` (0,17,…,255), per channel
  bytes 0..2, alpha preserved. Frames start fresh (prevSrc/prevDst ignored,
  matching the HWC NOP that disables temporal reuse).
  (Tried Stucki /42 and wider kernels too: on the panel they leaked error into
  the dark end and made the level transitions more visibly banded/noisy, so
  they were reverted.)
- The 8 worker strips still partition landscape widths (portrait horizontal
  bands); each strip runs its own serpentine column-major diffusion. Host
  simulation: column-error RMS 0.76 code at ±2 jitter, 0.89 plain; ±1 keeps
  most of the band reduction with half the jitter noise.
- Performance on the device: HWC logs `processImage: smoothing spend: 35–51 ms`
  for the 1440×720 frame (stock row-major FS was 11–14 ms). That fits the 8 fps
  Regal/HD grey waveform budget; Fast/Extreme also enter this gate after the
  2026-12-25 extension and use the same FS16 image with kernel dither type 5
  (no kernel dither).

### Mode-aware tone (`gamma-watch.sh`)

A plain `gamma16 = 180` power curve applied to every mode also darkened the
fast modes, which must stay at their original linear-luma look. `gamma-watch.sh`
runs as a root shell loop (started by `apply.sh`, pid in
`/data/local/tmp/hwc_fs16_gamma_watch.pid`) and keeps:

- fast modes (`178` Fast, `179` Extreme, `183` Hyper, `16` A2): `gamma16_x100 = 100`
  (identity — identical to the original non-dithered fast-mode luma);
- 16-level smoothed modes (`180` Regal, `177` HD/sleep, `176` CLEAN,
  `2147483825` HD 256): `gamma16_x100 = debug.sf.eink.fs_gamma_x100`
  (default **`100` = identity/linear**; `120` = mild contrast, `150` = strong).

Tune contrast live while in Regal/HD 256:
```sh
adb shell setprop debug.sf.eink.fs_gamma_x100 140
```
The watcher applies it on its next 10 ms poll; SF reads it on the next frame.

## Patch (`hwcomposer.mt6765.fs16.so`, sha256 `70a584f339a726b291c20024331b9efbf01473ba8ee4b04156bcf1dbab1174ef`)

All changes are in `/vendor/lib64/hw/hwcomposer.mt6765.so` (file offsets =
vaddrs; `.text` is mapped 1:1):

1. `0xa0cb0`: `str x22,[x24,#0x640]` → `nop`.
   The mono path no longer records the single intermediate as `prevDst`, so
   `[0x640]` stays null, the preamble skips locking prevSrc/prevDst, and each
   smoothed frame runs a fresh Floyd–Steinberg pass. (Temporal reuse is
   disabled; for unchanged content the FS result is deterministic and
   identical frame to frame. This is the one behavioural trade-off.)
2. `0xee5d8`..`0xee5ec` in `CommitPolicy::setCommitInfoForJob`: replace the
   `dither==4 && mode==0xb1` test with `mode ∈ {0xb1, 0xb2, 0xb3, 0xb4, 0x4}`
   (HD 256, Fast, Extreme, Regal and GC16 clean):
   ```asm
   ldr  w8, [x20, #0x8]      ; CommitInfo.mode
   sub  w9, w8, #0xb1
   cmp  w9, #3               ; b1..b4?
   ccmp w8, #4, #4, hi       ; if outside b1..b4, accept only mode 4
   nop                       ; flags stay Z=1 for accepted modes
   b.ne 0xee604              ; not a smoothed mode
   ```
   The existing `image_smoothing_suppoort == 1 && !scrolling` checks are
   unchanged. The previous gate only matched `{b1, b4, 4}`, so Fast (`b2`) and
   Extreme (`b3`) never entered `imageSmoothing` and the kernel used its
   Atkinson 1-bit default `dither=3`, which crushed the grey ramp. Extending
   the gate alone was not enough: HWC's original action writes `dither=0`, and
   the kernel's `get_default_dither_type()` treats requested `0` as "use the
   per-mode default" — for Fast (`map=0x2`) and Extreme (`map=0x11`) that
   default is still `3` (1-bit Atkinson Y1), so the kernel re-dithered and
   crushed the FS16 frame (`dither=0(def=3)`).
   The action at `0xee5f8` is therefore changed to write dither type `5`
   (the kernel's documented "no dither") and a nonzero smoothing flag:
   ```asm
   mov  w8, #5
   str  w8, [x20, #0x3c]     ; CommitInfo.dither = 5 (no kernel dither)
   strb w8, [x20, #0x8a]     ; smoothing flag (nonzero)
   ```
   The consumer only tests the flag with `cbz`, so `5` is equivalent to `1`
   there. Kernel logs now show `dither=5(def=5)` and the pixel thread logs
   `do_effect_process ... dither=5` followed by `unkown dither type, no
   dither`; our HWC FS16 output (multiples of 17, i.e. levels 0..15) reaches
   the panel untouched instead of being re-quantised to 1-bit Atkinson.
   `mode=4` is the one-shot GC16 force refresh used by HiBreakParts "Refresh
   now" / "Clear Ghosting" / the e-ink refresh tile; the same FS16 pass runs
   on it with `dither=5`, and the kernel still does the full-screen clean
   waveform and displays the final 16-level dithered image.

## Result on the device

With `vendor.xrz.hwc.image_smoothing_suppoort=1`, `debug.sf.eink_render=3`,
`debug.sf.eink_enhance=100`, `debug.sf.eink_kernel_dither=1` (stock, kernel
`global_dither=0`):

- Regal/HD 256 (mapped to `b1` GU16): `normal commit: mode=b1, dither=5`;
  kernel `mode=0xb1(map=0x84), dither=5(def=5)`, pixel thread no dither.
- Fast (178): `normal commit: mode=b2, dither=5`; kernel
  `mode=0xb2(map=0x2), dither=5(def=5)`, pixel thread no dither. Before the
  fix this was HWC `dither=0` / kernel `dither=0(def=3)` -> 1-bit Atkinson.
- Extreme (179): `normal commit: mode=b3, dither=5`; kernel
  `mode=0xb3(map=0x11), dither=5(def=5)`, pixel thread no dither. Before the
  fix this was HWC `dither=0` / kernel `dither=0(def=3)` -> 1-bit Atkinson.
- Manual refresh / Clear Ghosting: commit `mode=4, dither=5`, update area
  full screen, **with** `processImage: smoothing spend: 35–51 ms`; kernel
  `mode=0x4(map=0x4), dither=5(def=5), area(0,0)~(1439,719)`. The refresh
  frame therefore carries the FS16 final rendering and still runs GC16.
- HWC logs `processImage: smoothing spend: 35–51 ms` (enable with
  `persist.vendor.debug.hwc.log=V`; default threshold `I` hides D lines).
- No crash over repeated frames or repeated refreshes; Hyper/A2 (`0x11`/`0x10`)
  remain outside the gate (no `smoothing spend`, HWC `dither=0`, kernel
  default `dither=3` 1-bit Atkinson as before). The gate only matches
  `0xb1..0xb4` and `0x4`; `global_dither` stays 0.

## Apply / revert

```sh
ANDROID_SERIAL=B531D1W2GFSA006000183 ./apply.sh
# reboot restores stock, or:
ANDROID_SERIAL=B531D1W2GFSA006000183 ./revert.sh
```

`apply.sh` installs three tmpfs bind mounts (composer, `libimage_process.so`, SurfaceFlinger), verifies all three hashes, pushes
and starts `gamma-watch.sh`, sets `vendor.xrz.hwc.image_smoothing_suppoort=1`,
`debug.sf.eink_render=3`, `debug.sf.eink_enhance=100`,
`debug.sf.eink.fs_gamma_x100=100` and `debug.sf.eink_kernel_dither=1`, and
restarts `vendor.hwcomposer-2-1` (SurfaceFlinger restarts with it; the
framework comes back after a few seconds). After it comes back, select
**Regal**, **HD 256**, **Fast** or **Extreme** in HiBreakParts. `revert.sh`
(or a reboot) stops the watcher, restores all stock binaries and sets
`debug.sf.eink_render=2`.

Live contrast control (no restart; only affects smoothed grey modes):
```sh
adb shell setprop debug.sf.eink.fs_gamma_x100 140   # 130 default; 100 = linear, 150 = punchy
```
