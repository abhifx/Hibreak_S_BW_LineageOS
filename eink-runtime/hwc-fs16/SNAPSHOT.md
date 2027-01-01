# Snapshot: 2026-12-25 — best-looking full-ramp implementation (Regal/HD + Fast/Extreme gate)

This is the exact state the user called "best looking till date" / "full ramp
look nice, only problem mid tones have noise" (HiBreak S B531D1W2GFSA006000183,
LineageOS 23.2 device build, Regal 180).

## How to restore this snapshot

From this directory (on the host, with the HiBreak S connected):

```sh
ANDROID_SERIAL=B531D1W2GFSA006000183 ./apply.sh
```

`apply.sh` installs all three tmpfs bind mounts (HWC, libimage_process,
SurfaceFlinger), sets the props/speed mode, enables panel anti_alias, starts
the gamma watcher and restarts `vendor.hwcomposer-2-1` (SurfaceFlinger restarts
with it). Wait ~15 s, unlock, select/open the page, and if needed trigger one
GC16 refresh via `settings put system hibreak_eink_refresh <changing value>`
and confirm `dmesg | grep "update image"` ends in `mode=0x4`.

To undo the runtime mounts: `./revert.sh` or reboot (tmpfs mounts are not
persistent).

## Exact hashes in this snapshot

- `hwcomposer.mt6765.fs16.so` (gate accepts `0xb1..0xb4` + `0x4`):
  `70a584f339a726b291c20024331b9efbf01473ba8ee4b04156bcf1dbab1174ef`
- `surfaceflinger.fs16.bin`:
  `6141cfefad587e9484c9d39dbcf92aee44e69c9cb3a722585d4de3acd9483996`
- `libimage_process.coldither.so`:
  `f546c1868d97cbe42b4cadd131fb2289be77af2c989427fbef851e6ed67d9f95`
- `libimage_process.coldither.code.bin` (964-byte FS+jitter worker):
  `4e6bed364b5b85da14ecbdbbd7714eb2e54e77eeb206374c593ca1ebeeab16ec`

## Active display configuration at snapshot time

- Default speed mode: `regal` (`vendor.xrz.global_refresh_mode=180`); the same
  pipeline now also applies in Fast (`178`/`0xB2`) and Extreme (`179`/`0xB3`),
  with HWC kernel-dither type `5` (`dither=5(def=5)`, no kernel dither) and
  smoothing active.
- `vendor.xrz.hwc.image_smoothing_suppoort=1`
- `debug.sf.eink_render=3`
- `debug.sf.eink_enhance=100`
- `debug.sf.eink.fs_gamma_x100=100` (linear/identity tone; no bar crushing)
- `debug.sf.eink.gamma16_x100=100`
- `debug.sf.eink_kernel_dither=1` (`global_dither=0x0`)
- `debug.sf.eink.out_lo_x1000=0`, `debug.sf.eink.out_hi_x1000=1000`
- `/sys/kernel/debug/eink_debug/anti_alias = 1 1`
- SF shader: linear identity tone with fixed 1.5% luma toe/shoulder
  (`l<0.015 -> 0`, `l>0.985 -> 1`) giving solid black/white ends while keeping
  the 16-level bars exact (`0,17,...,255`).
- libimage_process worker: column-major serpentine Floyd–Steinberg (7/3/5/1)
  on the 1440×720 landscape composer buffer, ±1 code hash threshold jitter
  windowed away from 0/255, and source-byte endpoint lock (`0 -> 0`,
  `255 -> 255`). Whitepoint/blackpoint untouched by error spill.
- Last verified HWC ramp dump at this configuration had 24 solid `0` columns
  at the left and 21 solid `255` columns at the right, and the 16-level bars
  mapped exactly.
- Verified mode logs after the fix: Regal/HD `0xb1`, Fast `0xb2`, Extreme
  `0xb3`, GC16 `mode=4` all commit HWC `dither=5`, kernel
  `dither=5(def=5)`, pixel thread `dither_type=0x5` / `unkown dither type,
  no dither`, with `processImage: smoothing spend`; Hyper `0x11` and A2 `0x10`
  stay outside the gate (kernel Atkinson `dither=3`, no smoothing).

Original stock paths are restored by reboot or `revert.sh`; the originals are
also kept in the repo (`build/eink/hwcomposer.mt6765.so`, `/tmp/opencode/sf-device.bin`,
`/tmp/opencode/libimage_process.so`).
