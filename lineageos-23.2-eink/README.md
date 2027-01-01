# HiBreak S (MT6765) - LineageOS 23.2 e-ink grayscale work

Date: 2026-12-25. Device: Bigme HiBreak S `B531D1W2GFSA006000183`, running the
LineageOS 23.2 device build (`HIBREAK-LOS23.2-20261213.9`, Android 16) on the
stock Android 14 vendor.

## 2027-01-01 - current verified state (image-quality pass)

See **[CURRENT-2027-01-01.md](CURRENT-2027-01-01.md)** for the full verified
state, measurements and file hashes. Summary:

- **Latest pipeline (hybrid: Stucki error diffusion for static, 16-level blue-noise for motion):**
  - SF `surfaceflinger.cont_bn16.bin` (`ceab2844...`, built from `sd16_edge16`):
    Shader 2 (HD/CLEAN/`b0`/`b1`/`b4`/`4`) outputs continuous luma; Shader 0/1
    (motion/A2/FAST) output 16-level blue-noise with random per-64x64-cell phase
    (no edge snap/push/contour/knockout).
  - HWC `hwcomposer.mt6765.fs16_optionA.so` (`28dec5cd...`) enables
    `imageSmoothing` for `{b0,b1,b4,4}` and writes `dither=5`; kernel
    `global_dither=5` leaves the result untouched.
  - `libimage_process.coldither_v4_stucki.so` (`4e3aaa03...`) replaces
    `xrz::EffectTask::colorDither` with a full-frame serpentine Stucki `/42`
    worker (`8 4 / 2 4 8 4 2 / 1 2 4 2 1`, 16 levels `0,17,...,255`, endpoint
    absorption). Live HWC log: `processImage: smoothing spend: 41-44 ms` on
    static frames.
  - `debug.sf.eink.fast_greys=0` keeps Hyper/A2 motion on SF Shader 1 (16-level
    blue-noise, no 40 ms worker).
  - Verified live: static and motion frames have exactly the 16 levels
    `0,17,...,255`; solid black -> 0, solid white -> 255.
- **Performance retained:** 30 fps H.264 video 29.7 commits/s; 60 fps H.264
  video ~44 commits/s; Settings drag ~43 commits/s (median 18.5 ms),
  all 16-level `mode=0x11` in motion with no kernel dither. Static quality
  matching the Stucki simulation (MAE ~0.5 code, remainder from screenshot /
  8-bit rounding).
- **Per-app switching:** `gamma-watch.sh` watches
  `wm_set_resumed_activity` via `logcat -b events`, ignores transient
  overlays/IME, resolves the app's mode with HiBreakParts' priority, and on
  every foreground package change applies the mode and forces one clean GC16
  full-panel repaint (plus the existing static-183 repair). This clears stale
  old-app content and works even if HiBreakParts' policy service is restarted.
  Browser/WebView video stays in Hyper 183 and is not disturbed.
- **`debug.sf.eink_kernel_dither=0` (`global_dither=5`)** is required: with
  `global_dither=0` the kernel's GC16-clean-after-fast path re-dithered the
  settle frame back to 1-bit (`0/240`) even though HWC requested `dither=5`.
- `white16_x1000=985` fixes blown highlights: gray 252 (`#FCFCFC`) and above
  clip to pure white, 251 stays dithered, and photo highlights below 252 keep
  detail. Exact 0 stays pure black, while 1–3/255 shadow tones still dither
  into 0/17 instead of clipping to flat black. Measured on the HD test page:
  all 16 levels present, midtone means within ±0.5 code, no banding/seams.
- `vendor.xrz.global_refresh_mode=2147483825` (HD 256) is set as the resting
  mode after the boot GC16 kick (init defaults to 179 and EinkMotion can leave
  the boot frame at Hyper 183); EinkMotion still uses Hyper during motion.
- `vendor.xrz.hibreak_eink_bleach=235`, `white16=985`, `kernel_dither=0` are
  guarded by `gamma-watch.sh`; persistent `post-props.sh`, `gamma-watch.sh` and
  payloads validated by reboot. Kernel `global_dither=5`, `save_level=0`,
  `print_level=0`, `/data/bmp` cleaned.

## 2026-12-31 - prop-persist: ROM crisp text + clean white UI + 60 fps pipeline

The rebuilt ROM (system files dated 2026-12-28) added crisp-text defaults in
`system/build.prop` + `init.hibreak.eink.rc`: `debug.hwui.eink_glyphs=4`
(autohinted, grid-fitted AA glyphs), `gamma16_x100=100`, `white16_x1000=995`,
`edge_trim_x1000=200`, `edge_nodither=1`, `bleach=255`, `kernel_dither=1`.
The older `prop-persist` scripts were still overriding these with
`eink_glyphs=0`, `gamma16_x100=130`, `white16_x1000=960`, `edge_trim_x1000=0`,
`bleach=235` and `auto_clean=0`, disabling the new glyph and edge handling.

`prop-persist` now keeps the ROM sharpeners (`eink_glyphs=4`, linear
`gamma16_x100=100`, `edge_trim_x1000=200`, `edge_nodither=1`) but restores the
old white handling and disables the per-mode kernel dither. The ROM's
`white16_x1000=995` only clips `#FEFEFE` (254) to white; Android UI surfaces
such as Quick Settings tiles and app-drawer cards are `#FCFCFC` (252), which
land at `t=0.993` and the 16-level shader dithers ~10% level-14 (`226`) dots
into the white. `white16_x1000=960` + `bleach=235` makes those surfaces solid
white. Separately, `kernel_dither=1` leaves `global_dither=0` (per-mode), which
selects the kernel's Atkinson 1-bit dither (`def=3`) for Hyper/fast commits and
speckles SF's 16-level output; `kernel_dither=0` writes `global_dither=5`
(no kernel dither). `vendor.xrz.auto_clean_enabled=0` is also deliberate:
with `auto_clean=1` every fast-mode commit is marked `auto_clean(1,1,0)` and a
4 s Settings drag dropped from ~200 commits (median 20.1 ms) to ~180
(median 21.9 ms); EinkMotion still settles with a GC16 (`0xb0`) repaint after
motion.

Verified on stock binaries after reboot: `eink_glyphs=4`, `gamma16=100`,
`white16=960`, `edge_trim=200`, `edge_nodither=1`, `bleach=235`,
`kernel_dither=0` (`global_dither=dither=0x5`), `auto_clean=0` (`clean_a2=0`).
The 4 s Settings drag commits 195-203 frames, steady 47-51 commits/s, median
dt 20.1-20.2 ms, motion mode `0x11`, settle `0xb0` after 0.44-0.45 s (vs the
pre-change baseline of 196-200 frames, 48-51/s, median 20.2-20.6 ms), and the
Settings screenshot still matches the `glyphs=4` profile (31306 dark pixels vs
31002 manual `glyphs=4` / 30247 `glyphs=0`). Kernel log now shows
`dither=0(def=5)` for motion and settle commits (no Atkinson re-dither).

This directory preserves the best-looking full-ramp implementation found so far
and makes it **persistent across reboots** without rebuilding or flashing any
partition image.

## What is in this directory

```text
hwc-fs16/       snapshot of the working runtime patch (scripts, shader/worker
                notes, source, expected hashes)
persist/        boot-persistence scripts + overlayfs/hbdebug hook installer
rebuild/        rebuilds the three patched device binaries from stock files
EXPECTED-BINARY-HASHES.txt
```

The three patched binaries are **not committed** here (one is a modified Bigme
proprietary vendor library); `rebuild/make-binaries.sh` regenerates them from
stock files with the exact hashes below.

## Display pipeline

1. **SurfaceFlinger** (`surfaceflinger.fs16.bin`, sha256 `6141cfef…`) — the HD
   e-ink shader outputs continuous neutral luma with linear/identity tone
   (`debug.sf.eink.fs_gamma_x100=100`) and a fixed 1.5% luma toe/shoulder
   (`l<0.015 → 0`, `l>0.985 → 1`). The 16-level test bars stay exact
   `0,17,34,…,255` (no crushing); the ramp ends get solid black/white.
2. **vendor HWC** (`hwcomposer.mt6765.fs16.so`, sha256 `70a584f3…`) — enables
   `imageSmoothing` for HD 256 `0xB1`, Fast `0xB2`, Extreme `0xB3`,
   Regal `0xB4` and GC16 refresh `mode 4`, writes kernel dither type 5
   ("no dither") so the kernel does not re-dither the FS16 output, and NOPs
   the mono-panel `prevDst` self-lock crash. Fast/Extreme previously bypassed
   the gate; even after extending the gate, `dither=0` was interpreted as
   the per-mode default `3` (1-bit Atkinson), so passing type 5 is required
   for true 16-level output in every smoothed mode.
3. **libimage_process** (`libimage_process.coldither.so`, sha256 `f546c186…`) —
   `xrz::EffectTask::colorDither` replaced with our freestanding AArch64 worker:
   column-major serpentine Floyd–Steinberg (7/3/5/1) on the 1440×720 landscape
   composer buffer, ±1 code hash threshold jitter windowed off 0/255, and a
   source-byte endpoint lock (`0→0`, `255→255`) so solid black/white survive
   adjacent error. Same 16-level LUT `0,17,…,255`.
4. Runtime props: `image_smoothing_suppoort=1`, `eink_render=3`,
   `eink_enhance=100`, `fs_gamma_x100=100`, `gamma16_x100=100`,
   `kernel_dither=1`, `out_lo/hi=0/1000`. Kernel commits: Regal/HD 256
   `0xb4`/`0xb1`, Fast `0xb2`, Extreme `0xb3`, all with HWC `dither=5`
   (kernel type 5 = no kernel dither) and active `processImage: smoothing
   spend` (~35–51 ms); GC16 clean `mode=0x4, dither=5`. Panel
   `anti_alias=1 1`; mode-aware `gamma-watch.sh` keeps fast modes at
   gamma 100.

Actual HWC ramp dump at this state: 24 solid `0` columns at the left, 21 solid
`255` columns at the right, smooth averages, exact 16 levels.

## Rebuild the binaries from stock

Requires `adb root`, or stock files copied from the device/repo build:

```sh
# On a booted stock (or reverted) device:
adb root
mkdir -p stock
adb pull /vendor/lib64/hw/hwcomposer.mt6765.so stock/
adb pull /vendor/lib64/libimage_process.so stock/
adb pull /system/bin/surfaceflinger stock/

./rebuild/make-binaries.sh ./stock ./hwc-fs16-persist
# or copy outputs where needed:
cp /path/to/outputs/hwcomposer.mt6765.fs16.so  hwc-fs16/
cp /path/to/outputs/surfaceflinger.fs16.bin    hwc-fs16/
cp /path/to/outputs/libimage_process.coldither.so hwc-fs16/
```

Expected hashes:

```text
70a584f339a726b291c20024331b9efbf01473ba8ee4b04156bcf1dbab1174ef  hwcomposer.mt6765.fs16.so
6141cfefad587e9484c9d39dbcf92aee44e69c9cb3a722585d4de3acd9483996  surfaceflinger.fs16.bin
f546c1868d97cbe42b4cadd131fb2289be77af2c989427fbef851e6ed67d9f95  libimage_process.coldither.so
```

## Temporary runtime apply

From `hwc-fs16/` (binaries copied in as above):

```sh
ANDROID_SERIAL=B531D1W2GFSA006000183 ./apply.sh
# undo runtime mounts immediately:
ANDROID_SERIAL=B531D1W2GFSA006000183 ./revert.sh
```

## Persistent boot apply

From `persist/` (binaries copied in):

```sh
ANDROID_SERIAL=B531D1W2GFSA006000183 ./install.sh        # or --reboot
```

`install.sh` uses the userdebug overlayfs (scratch partition) to patch the
root `hbdebug` service at `/system_ext/bin/hbdebug.sh` (keeping only the
`/system_ext` overlay; empty `/system` overlays break loading `/system/build.prop`
and cause HWC to freeze on the boot logo); at boot it mounts the
three tmpfs bind mounts before SurfaceFlinger/HWC start, and a background
watcher in the `su` domain applies the runtime props and starts the gamma
watcher after `sys.boot_completed`, preserves the saved speed mode (default
Regal), and forces one GC16 clean frame. The speed setting
(`hibreak_eink_speed_mode`) is persisted in the Settings database and survives
reboots. `uninstall.sh` + reboot restores stock.

Verified after reboot: the three tmpfs mounts are active before SF/HWC start,
`/proc/<surfaceflinger>/exe` is the patched SF, hashes match this snapshot,
gamma 100 / render 3 / smoothing 1, watcher alive, panel anti_alias 1 1, and
the boot GC16 clean commit ends in `mode=0x4, dither=5`.

See `hwc-fs16/README.md`, `hwc-fs16/SNAPSHOT.md` and `persist/README.md` for
details and rollback instructions.

## Honest limit

The panel has 16 native grey levels (0,17,…,255). Any smooth ramp between them
must be spatially dithered, so midtone grain is unavoidable; the work above
removes lifted blacks, crushed bars, directional bands and level-boundary
dots that were objective pipeline bugs. Onyx Boox Note 3 has similar 16-level
e-ink dithering; an LCD cannot be matched pixel-for-pixel.
