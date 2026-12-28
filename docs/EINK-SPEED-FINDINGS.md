# E-ink speed: what the HiBreak (MT6765) composer actually does

Measurements taken 2026-12-14 on the LineageOS 23.2 device build
(`lineage_hibreak-bp4a-userdebug`, stock vendor image, stock
`hwcomposer.mt6765.so`, no HWC shim, SELinux enforcing).
Bench: `build/eink-bench` (`AnimActivity`, full-screen sweep + moving block,
`Choreographer`-driven).

## Where the speed went

The compiled SurfaceFlinger already contains the HiBreak Pro's e-ink port:

- `services/surfaceflinger/DisplayHardware/EinkMotion.{h,cpp}` — motion/IME
  driven FAST mode (`debug.sf.eink_motion`, `vendor.xrz.hibreak_motion_fast`,
  `vendor.xrz.hibreak_ime_fast`);
- the e-ink render pass (`debug.sf.eink_render=3`, `debug.sf.eink_enhance=100`,
  `debug.sf.eink.gamma_x100`, `debug.sf.eink.gamma16_x100`);
- client-target damage to the composer (`debug.sf.hwc_client_target_damage=1`)
  and explicit full damage for "whole layer damaged"
  (`debug.sf.hwc_explicit_full_damage=1`, `OutputLayer.cpp`);
- forced client composition (`debug.sf.force_client_composition=1`).

EinkMotion works: with `debug.sf.eink_motion=1` the property
`vendor.xrz.global_refresh_mode` goes `178 -> 183` about 0.4 s after three
composites within 150 ms, and returns to the resting value when idle.

## The panel floor

Full-screen animation, `debug.sf.eink_motion` triggers off so the mode is ours,
6 s per sample (measured **before** the client-target fix below, on the default
`0xB2` boot mode unless stated):

| `vendor.xrz.global_refresh_mode` | composer mode | commits | per update |
|---|---|---|---|
| 178 `0xB2` Fast | `b2` | 9.3/s | 110 ms |
| **179 `0xB3` Extreme** | `b3` | **25.7/s** | **37 ms** |
| 180 `0xB4` Regal | `b1` | 7.0/s | ~140 ms |
| 183 `0xB7` Hyper | `11` | 25.5/s | ~39 ms |
| 16 `0x10` A2 | `10` | 6.8/s | ~145 ms |
| 2147483825 `0x800000B1` HD 256 | `b1` | 7.0/s | ~140 ms |

`vendor.xrz.disable_eink_vsync` (0 or 1), the SF work durations
(`debug.sf.*.duration`), `debug.sf.hwc.min.duration` and gl backpressure did not
change these numbers.

## The real limiter: the client target was uncached for the vendor's CPU copy
The vendor composer copies the 4 MB RGBA client target on the CPU before its
(2-3 ms) gray conversion. AOSP allocates the client target with
`GRALLOC_USAGE_HW_RENDER | GRALLOC_USAGE_HW_TEXTURE` only; on this MTK gralloc
that mapping is uncached (~13 MB/s), so the copy costs ~30 ms per frame.

Adding `GRALLOC_USAGE_SW_READ_OFTEN` in
`CompositionEngine/src/RenderSurface.cpp` (`DEFAULT_USAGE`) makes the mapping
cacheable for CPU reads. Measured with the same tree and settings:

| | app fps | `vendor.xrz.cur_fps` | present interval |
|---|---|---|---|
| without the hint (A/B) | 50 | 21 | ~39 ms |
| **with the hint** | **120-122** | **57-61** | **~15.2 ms** |

SF `--timestats` agrees: `averageFrameDuration` 39.3 ms before, 15.2 ms after
(30 s window: 1834 frames = 61.1/s). No HWC shim, stock `hwcomposer.mt6765.so`,
SELinux enforcing. The patch is kept in
`build/lineageos-hibreak/patches/native/0001-sf-cached-client-target-for-vendor-cpu-read.patch`.

The mode table above was taken with the uncached target. Post-fix mode table
(`vendor.xrz.cur_fps` with the bench animating, motion switching off):

| mode | `cur_fps` |
|---|---|
| A2 `0x10` | 54 |
| Hyper `0xB7` | 27 |
| Fast `0xB2` / Extreme `0xB3` / Regal `0xB4` / HD 256 | 8 |

So the grey modes are the slow waveform family and A2/Hyper are the fast ones;
motion switching between Hyper and the resting grey mode is the right design.

## Grayscale, dither and clearing

- Vendor dither per mode: `dither=3` for Fast/Extreme, `4` for HD 256, `0` for
  Hyper/A2/Regal (1-bit or pure waveform, expected).
- Kernel `global_dither`: `0x0` = per-mode dither on, `0x5` = off
  (`debug.sf.eink_kernel_dither` 1/0). With the kernel dither off, photos looked
  washed out; on, the range is right but the image is grainier.
- The SF pass reads `vendor.xrz.hibreak_eink_crush` / `_bleach` (Output.cpp):
  `crush=92` maps every grey below ~92 to black and `bleach=194` maps everything
  above ~194 to white. HiBreakParts shipped those values, so the 16-level chart
  only showed the middle bands. Neutral values (`crush=0`, `bleach=255`) show all
  16 bands.
- `debug.sf.eink.gamma16_x100`: `240` (gamma 2.4) crushed the low half; `100`
  (linear) shows all bands on the chart but flattens photo midtones; `180` is the
  current compromise for images.
- HD 256 (`dither=4`) is visibly the cleanest mode; its cost is the 8/s grey
  waveform and a multi-second clean after motion.
- Post-scroll clearing: the kernel queues fast frames during motion; after it
  stops they drain in ~1 s (28 commits measured), then the resting-mode repaint
  scans slowly. `debug.sf.eink_motion.end_ms=300` (was 700) cut the backlog to
  ~4 commits so the quality repaint finishes inside the first second.

## The vendor's grey window, and the pass's output window

The vendor composer maps only part of its input onto the panel's levels. With
the SF pass off, the 16-band chart showed bands 0-51 merged into black and
204-255 merged into white in HD 256 (`dither=4`), and the same shape in Fast.
`global_contrast` / `global_color_enhance` did not change it.

The pass used to emit its 16 levels across the whole 0..1 range
(`v = (q*16+0.5)/255`), so the vendor clipped several of them. `RenderEngine`
now takes an output window (`debug.sf.eink.out_lo_x1000` / `out_hi_x1000`,
default 0/1000 = unchanged; `DisplaySettings::einkOutLo/Hi`, applied in the
16-level shader only). With `100`/`900`:

- HD 256: all 16 bands visible, extremes near black/white;
- Fast (`0xB2`): bands visible, but the lowest levels stay compressed - the
  fast (A2/DU) waveform has no true low grey levels, so band 17 merges with 0
  no matter how the pass maps it.

Practical split: HD 256 (or CLEAN) for images and reading, the fast modes for
UI and motion.

## Final display setting (2026-12-16; superseded 2026-12-28 — see below)

The 16-level pass (`eink_render=3`) quantizes to 16 levels inside SurfaceFlinger and
the vendor quantizes again; the band tests showed that as crushed low bands no matter
how the tone curve was set. The enhancement pass (`eink_render=2`) outputs continuous
grey and leaves the single 16-level dither to the vendor. With the tone endpoints at
their full range (`vendor.xrz.hibreak_contrast_black=0`, `_white=255`) the user judged
all 16 bands visible with good contrast, and photo rendering better than a Kindle.
That is the shipped configuration (system.prop and HiBreakParts).

## Things that were tried and did not help (2026-12-14, later)

- **Vendor device composition** (`debug.sf.force_client_composition=0`): the
  vendor logs `[POLICY] skip: No dirty region find for commit` and presents
  nothing at all - the screen freezes with 0 frames. Forced client composition
  is required on this vendor.
- **Panel anti-alias** (`/sys/kernel/debug/eink_debug/anti_alias`): writing
  `1 1` works at runtime and survives commits, but an init `on boot` write does
  not stick (the driver resets it during boot), so it is a runtime-only knob.
- **Masking `thermal_manager`**: it SIGSEGVs once per boot, but its rc cannot
  be masked through the /vendor overlay - init parses vendor rc files in first
  stage, before the data-backed overlay is mounted. The kernel's thermal zones
  still drive throttling.
- **CPU cost of the pass**: fast_full 2 -> 0, radius 3.5 -> 2.0 and even
  enhance=0 all leave SurfaceFlinger at ~99 % of a core and the composer at
  ~77 %. The shader is not the CPU cost; the composition/driver path is.

## Stock SF properties still add throughput

Stock's `system/build.prop` sets four SurfaceFlinger properties that the AOSP
defaults do not:

```
debug.sf.latch_unsignaled=true
debug.sf.auto_latch_unsignaled=false
debug.sf.enable_gl_backpressure=0
debug.sf.predict_hwc_composition_strategy=0
```

Setting them (and `vendor.xrz.disable_eink_vsync=0`, the stock value, instead of
our earlier `1`) and restarting SurfaceFlinger, keeping the cached client
target:

| | SF average frame duration | vendor `cur_fps` | app fps |
|---|---|---|---|
| cached target only | 15.2 ms | 57-61 | 120-122 |
| + stock SF props | **11.4 ms** | **78** | ~158 |

They are now part of the device tree (`configs/props/system.prop` and
`init.hibreak.eink.rc`).

## Two vendor quirks that cost speed

1. **`force_global_refresh_mode` is ignored; `global_refresh_mode` is the control.**
   Setting `vendor.xrz.force_global_refresh_mode` to any value (178, 179, 180, 183,
   16, HD 256) leaves the composer at the same rate and mode (`b2`, ~110 ms, 9.3/s),
   with or without a HWC restart. Setting `vendor.xrz.global_refresh_mode` changes the
   commit mode on the next commit (`179` -> `b3`, `180` -> `b4`, `16` -> `0x10`), which
   is what EinkMotion and HiBreakParts both write, so both work at runtime.
   Consequence: the boot value decides the resting mode, and it used to be `178`
   (9.3/s). It is now `179` (25.7/s).
2. **Small damage is skipped.** With `debug.sf.hwc_client_target_damage=1` the
   composer sees `dirty ratio: 0.033` for a small change, but it logs
   `[POLICY] skip: No dirty region find for commit` and commits nothing for
   paths where SurfaceFlinger reports whole-layer damage (HWUI views report the
   whole layer dirty). A `SurfaceView` posting a 64x64 dirty rect does reach
   the composer with 3.3 % dirty, but the app then starves on the skipped
   commits.

## Consequences for HiBreakParts

`Eink.java` uses the same mode values as stock (`Fast 0xB2`, `Extreme 0xB3`,
`Hyper 0xB7`, `Regal 0xB4`, `A2 0x10`, `HD 256 0x800000B1`). In the pre-fix
measurements only `0xB3` and `0xB7` were fast; `0xB2` — which the app calls
"Fast" — was the slowest of the four. Mode changes take effect on the next
commit because the app (like EinkMotion) writes
`vendor.xrz.global_refresh_mode`, the property the composer actually reads;
`force_global_refresh_mode` is ignored by this composer.

## The home screen's "1-bit" icons were a launcher icon theme (2026-12-16)

The home screen looked like it was stuck at 1 bit while the app drawer showed
greyscale icons: the dock icons were white circles with black line art (the
camera was an outline, the phone a black handset) while the drawer drew the normal
coloured icons. It was not the panel, the render pass or the waveform:

- `screencap` of the home screen already held greys (207 distinct values,
  antialiased edges) - the client target was not quantized.
- `dumpsys` showed every commit in the same mode for both surfaces (at the time
  `b2`, after the setting was re-applied `b1`/dither 4); nothing distinguished
  home from the drawer at the composer.
- The launcher's own preferences had
  `icon_theme_id = mono-icons:with-theme` in
  `/data/user/0/com.android.launcher3/shared_prefs/com.android.launcher3.prefs.xml`
  (AOSP 15+ `ThemePreference`: factory `mono-icons`, theme `with-theme`), i.e. the
  "themed/monochrome icons" icon theme was on. The drawer has its own toggle,
  `pref_allapps_themed_icons = false`, so only the home screen used the monochrome
  layer of each adaptive icon (which is line art by design).
- Setting `icon_theme_id` to empty and restarting the launcher (force-stop, then
  home) made the home icons identical to the drawer's, with the secure
  `theme_customization_overlay_packages` theme style (MONOCHROMATIC) left as it
  was. The change is per-device state, not a ROM property, so there is nothing to
  build.

Consequence for the 1-bit reports: check the launcher's `icon_theme_id` before
suspecting the panel. A themed-icon home screen cannot be made to show 16 greys
by changing any composer mode - the icons themselves are monochrome.

## Sleep screen: the minute ticks were committed in FAST (2026-12-16)

Measured on the running build with the display-off-between-ticks code
(`EinkDozeScreenOff`): with `debug.sf.eink_sleep.mode` unset the sleep screen's
minute tick goes out as `mode=b2,dither=3` (FAST), so the Polaroid photo is
1-bit-dithered, not 16 greys. Setting `debug.sf.eink_sleep.mode=0xb1` at runtime
made the next tick `mode=b1,dither=0` (HD, the 16-level waveform), which drives
only the pixels whose level changes; one commit per minute tick, one ~140 ms
scan. `configs/props/system.prop` now sets it next to the wake mode.

Declaring sleep, measured 2026-12-16 (dozing, `debug.sf.eink_sleep.mode=0xb1`):

```
10:48:11.939  mode=4, update_area=(0,0,1439,719), dither=0   # going-to-sleep one-shot
10:49:00.363  mode=b1,update_area=(0,0,1439,719), dither=0   # minute tick
10:50:00.366  mode=b1,update_area=(0,0,1439,719), dither=0   # minute tick
```

So instead of the earlier note, it is **one commit per minute tick** (not two),
full-screen rect, in HD. A `screencap` taken exactly at the tick (size 231 kB vs
7 kB for the black off-frame) holds 256 distinct grey values with antialiased
clock text, so the client image is full greyscale and it is HD that decides what
the panel shows: 16 levels. The photo keeps its washes because the GC16
going-to-sleep pass paints every level and the later `b1` ticks only drive the
clock's changed pixels.

## "Feels sluggish": the saved speed mode is FAST (0xB2), measured 2026-12-16

After the GApps product flash, `vendor.xrz.global_refresh_mode` read `178` at
boot even though `init.hibreak.eink.rc` sets `179`. Cause: `Settings.System`
held `hibreak_eink_speed_mode=fast`, and HiBreakParts' `EinkPolicy` applies
the saved speed mode after boot (`fast` -> raw `178` = `0xB2`, the slow grey
waveform: 110 ms/update, 9.3 commits/s). A manual speed mode also bypasses the
per-app profiles. Measured live before/after:

- `hibreak_eink_speed_mode=fast` -> resting commits `mode=b2,dither=3`, 110 ms.
  Sustained motion still went to `mode=11` (Hyper `0xB7`) after ~0.4 s, so
  scrolls looked fine while taps / single redraws lagged ~110 ms each.
- `hibreak_eink_speed_mode=extreme` -> resting commits `mode=b3,dither=3`
  (~37 ms/update, 25.7 commits/s), motion still `mode=11`, restores `179`.
  EinkBench: 439 `mode=11` + 3 `mode=b3` commits in the run; after motion the
  property settled back to `179`. Nothing else is saturated: ~99 % idle CPU
  (794/800 %), 1.55 GB MemAvailable, all 8 cores online, 31-34 C.

So "Extreme" (0xB3, 37 ms, keeps the 16-level dither) is the everyday-UI
choice; "Fast" in the app's list is the 0xB2 grey waveform and is ~3x slower.
If Auto is wanted instead, set the global profile to Default (0) and the
launcher's per-app profile to Default: the current `hibreak_eink_profile=1`
(Reading) and `com.android.launcher3=1` mean Auto uses CLEAN `0xB0` (~0.5 s
per update).

Also, the Dec 14 `system.img` predates the Dec 16 `system.prop` additions:
`debug.sf.eink_sleep.mode=0xb1` and `debug.sf.eink_sleep.wake_mode=4` were not
in the running build and were re-applied with `setprop` at runtime; they need a
`system.img` rebuild (or the init rc) to survive a reboot.

## The HWC shim was the fps cap: pure passthrough is the fix (2026-12-23)

The `hwcomposer.mtk_common.so` shim (see PORT-PLAN) was costing more than it
saved. Its `setClientTarget` hook copies the 4 MB client target with `memcpy`
(~27 ms average), waits only 40 ms for the `gray_helper` xproc fence, then
falls back to the vendor CPU converter, which logs `convertToGray` at ~43 ms.
That serializes the composer to ~24 fps no matter what SF or the panel mode is
doing.

The shim reads all `vendor.debug.hwc.shim.*` knobs once in `shim_open()` ->
`read_knobs()`, so live `setprop` has no effect until the composer HAL is
restarted. `vendor.debug.hwc.shim.disable=1` makes it log `disabled: pure
passthrough` and return the unmodified `hwcomposer.mt6765.so` device.

Measured on the v1.0.0 build (composer restart, then bench):

| | app fps (EinkBench) | `convertToGray` | commit interval (`mode=11`) |
|---|---|---|---|
| shim active (default) | ~24 | 43 ms | slow, shim-limited |
| **shim disabled** | **118-132** | **2-3 ms** | **~15 ms (~65-75/s)** |

Settings `gfxinfo` p50 stays ~57-65 ms either way: that is SurfaceFlinger
buffer queueing, not the composer, so don't use it to judge this fix.

`configs/props/system.prop` now sets `vendor.debug.hwc.shim.disable=1`, so the
shim loads in passthrough on every boot (verified after reboot: prop=1,
EinkBench 112-122 fps). Keep the shim binary and bind mount in place for now;
this is a one-line revert if the shim's other modes are ever needed.

### Recovery: ~60 s reboot loop after experimenting on the device

After an `adb remount` overlayfs edit the device fell into a kernel-panic
reboot loop (reset every ~60 s, `sys.boot.reason=kernel_panic`, pstore
empty). Clearing the overlay mounts was not enough. A clean flash of the
release images plus `fastboot -w` (wipe `/data` and `/metadata`) recovered it;
the loop did not come back on the next several reboots. If it happens again,
get to fastbootd quickly (`adb reboot fastboot` in the boot window) and wipe
data rather than chasing kernel logs.
