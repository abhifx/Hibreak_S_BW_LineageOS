# HiBreak S (MT6765) — LineageOS 23.2 e-ink grayscale work

Date: 2026-12-25. Device: Bigme HiBreak S `B531D1W2GFSA006000183`, running the
LineageOS 23.2 device build (`HIBREAK-LOS23.2-20261213.9`, Android 16) on the
stock Android 14 vendor.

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
