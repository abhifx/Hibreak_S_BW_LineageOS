# Release v1.2.0 — 2026-12-28

Slot `_b` LineageOS 23.2 (Android 16) device build for the Bigme HiBreak S BW
(MT6765 / Helio P35, 720×1440 mono e-ink), with minimal GApps in `/product`.

## Release assets

| Asset | Size (bytes) | SHA-256 |
|---|---:|---|
| `system.img` | 1,077,112,832 | `332d456a09dff47381ca4253730612b93b3998048c1d74e31668e3b6f369b8ac` |
| `system_ext.img` | 525,983,744 | `b83ec8dc85519c2f6fe6624ddd2145b0d33e07e770bf280ef6b9c22ffbe1a515` |
| `product-gapps.img` | 1,623,306,240 | `92c1638ccc4b3a1d0a6395ce797f4aee7d1f948626cc80d9d7850fd91b485f7d` |
| `boot-recovery.img` | 33,554,432 | `5054da246b4a5fa6152c4e2dcefab3e872dbd4b8e474f55fd9251f227d1f80b6` |
| `vbmeta-flags3.img` | 2,560 | `0bedd30fa9a48ec28a189e1de1b6439e7ee1f8f45bebfed6c68afac2c07c9b30` |
| `vbmeta_system.img` | 65,536 | `30ae181759fe362d66f4ab68501def33a343ce7ae963b8df891a0b588dc54967` |

`SHA256SUMS` contains the same hashes in `sha256sum` format.

## What changed since v1.0.0

### Boot / system
- **SurfaceFlinger boot crash fixed**: guard `Scheduler::dispatchHotplugError()`
  until `initScheduler()` has run (`dbc9588`).
- **Root adb fixed on userdebug**: restore the permissive `su` rule required by
  `service.adb.root=1` (`2eac4e0`).

### Side key and ghost clearing
- **Volume rocker no longer triggers the extra side key**: ignore scan code 647
  from `gpio_keys`; `mtk-pmic-keys` still drives the configured side-button
  actions (`7145ae2`).
- **Reliable ghost clearing**: long press and the floating **Clear Ghosting**
  button now run a clean full-screen GC16 sequence (HD 256 + clean dither, force
  GC16, repaint twice, restore the active mode) (`dff9373`).

### Front light
- Cold and Warm now **ramp smoothly from 0** to the requested level whenever the
  light is enabled, the screen wakes, or a slider changes, instead of snapping
  on at high brightness (`f11084f`). Sleep/disable still turns both channels off
  immediately.

### Note 3-style E-ink Center
- Per-app refresh-mode grid with **Use default**; selecting a mode only changes
  the foreground app and never overwrites the global mode (`afee35a`).
- Speed-mode priority fixed: per-app speed mode → per-app profile → global speed
  mode → Auto profile. Live `hibreak_eink_speed_mode` is `auto`, so the existing
  per-app overrides take effect.
- Added `reading` (`0xB0`) as a per-app speed mode; `app.mihon=reading` works.
- Fixed mode labels (Default profile is Extreme/0xB3, not Fast/0xB2).
- Disabled EinkMotion's `readingBars` override (`debug.sf.eink_motion.reading_bars=0`),
  which was silently swapping HD 256 (0xB1) and Reading (0xB0) to the 1-bit
  barsMode (0xB3 = Extreme) whenever a status bar was visible; every per-app
  refresh mode now remains in effect on the launcher and normal apps.
- Added **Media Volume** slider (`STREAM_MUSIC`), synced with volume changes.
- Added **Sleep screen** quick controls: `Sleep screen: ON/OFF`, `Add images`,
  `Preview sleep`, and image-count/on-off status line.
- Full-screen transparent outside-tap catcher dismisses the panel without
  passing the tap to the app underneath.
- Exposed **Full refresh every N** (`vendor.xrz.clean_frequency`).

### Quick Settings tiles and front light
- Quick Settings tiles are now explicitly labelled **Floating E-ink Center** and
  **Clear Ghosting** (the former opens the floating E-ink Center panel; the
  latter runs the clean full-screen GC16 refresh).
- The Quick Settings **brightness slider now controls the front light**: dragging
  it sets both LM3630A channels (matching the slider position, live while
  dragging); HiBreakParts' `FrontLightController` also follows
  `Settings.System.SCREEN_BRIGHTNESS` changes made from Settings or elsewhere.
- Added separate **Cold** and **Warm** front-light sliders below the brightness
  slider in Quick Settings, synced with the floating E-ink Center and HiBreak
  settings. The save/restore/ramp path is unchanged.
- The Cold & Warm tile remains available for its dialog and readout.

### Sleep screen photo
- **Custom sleep photos now appear**: HiBreakParts **Show custom photo**
  (`hibreak_sleep_photo=1`) imported and stored images, but SystemUI's
  `EinkSleepScreen` never loaded them, so both automatic sleep and the
  power-button sleep screen kept showing only the clock.
- `EinkSleepScreen` now loads the active image from
  `content://org.lineageos.hibreak.parts.sleepphoto/current` off the main
  thread when `hibreak_sleep_photo` or `hibreak_sleep_photo_ver` changes and
  draws the Polaroid layout (photo frame + clock, date, weather, battery, next
  event and notification icons). Until it loads, the clock is shown.
- HiBreakParts writes `persist.vendor.xrz.hibreak_sleep_style=polaroid` while a
  photo is active (and `clock` otherwise), so EinkMotion uses the HD 16-grey
  one-shot going to sleep and a clean GC16 wake after a photo.
- Verified on both automatic screen timeout and power-button sleep; the carousel
  advances images on each sleep as configured.

### Text rendering and grayscale
- **Text-only anti-aliasing**: `debug.hwui.eink_glyphs=4` uses HWUI grid-fitted
  anti-aliased glyphs (`4b1602f`).
- The full text-enhancement attempt was reverted (`3210088`): contour, knock
  and edge enhancement stay disabled and the panel `anti_alias` debugfs knob
  stays at its default.
- **Grayscale / gradient crush fixed**: with the SF render pass off
  (`debug.sf.eink_render=2`), the vendor/kernel 1-bit path applied an S-curve
  (`out ≈ 1.315·in − 45.4`) that crushed inputs ≤~43 to black and inputs
  ≥~222 to white in A2/Hyper/Extreme/Fast, while 16-level modes used an offset
  `(luma − 0.04) / 0.92` tone window.
  - The shaders now use linear luma over the full 0..1 range (removed the
    hardcoded 0.04/0.92 window; `invSpan = 1 / white16`), and `Output.cpp`
    selects the per-pixel 1-bit dither shader for all 1-bit modes including
    `0xB2` / GC16 fallbacks.
  - **Absolute white and crisp glyph edges**: `white16_x1000=995` (0.995)
    makes `#FEFEFE` paper white absolute white in every shader mode (kernel
    level 240 at source 253/254) without bending linear gradients below 254;
    the 1-bit fast shader snaps high-contrast anti-aliased edge pixels to their
    nearer local extreme (4-neighbour, leaving smooth gradients untouched), and
    the 16-level path uses edge-aware no-dither/trim (`edge_nodither=1`,
    `edge_trim_x1000=200`). Text glyph anti-aliasing stays enabled
    (`debug.hwui.eink_glyphs=4`).
  - Shipped config: `debug.sf.eink_render=3`, `gamma_x100=100`,
    `gamma16_x100=100`, `white16_x1000=995`, `fast_greys=0`,
    `contour`/`knock` off, `edge_nodither=1`, `edge_trim_x1000=200`,
    HiBreakParts bleach/crush neutral (`255`/`0`).
  - Verified per-mode kernel output (`save_level=2`, `index_cur`): all four
    1-bit modes (A2, Hyper, Extreme, Fast) and HD 256/Regal/Reading now track the
    0..255 bars and 0..255 / 0..64 / 192..255 / 64..192 gradients linearly
    (max error ≤1.3 levels for 1-bit dither, ≤0.2 levels for 16-level modes).
    The whitefix vs grayfix capture comparison shows linear-fit slope changing
    only ~0.938→0.940 (1-bit fast) / 0.941→0.946 (16-level), mean absolute
    output difference <1 level below source 253, and `#FEFEFE` reaching the
    maximum level.

## Verified build identity and properties

- `ro.build.version.incremental`: `HIBREAK-LOS23.2-20261213.9`
- `ro.system.build.version.incremental`: `HIBREAK-LOS23.2-20261227.1`
- `debug.sf.eink_render=3`
- `debug.hwui.eink_glyphs=4`
- `debug.sf.eink_enhance=100`
- `debug.sf.eink_gamma_x100=100`, `debug.sf.eink_gamma16_x100=100`,
  `debug.sf.eink.white16_x1000=995`, `debug.sf.eink.fast_greys=0`
- `debug.sf.eink.contour=0`, `debug.sf.eink.knock=0`,
  `debug.sf.eink.edge_nodither=1`, `debug.sf.eink.edge_trim_x1000=200`
- `debug.sf.eink_motion.reading_bars=0`
- Panel `anti_alias` debugfs: `1 0` (default)
- `/system_ext/priv-app/HiBreakParts/HiBreakParts.apk` SHA-256:
  `36dbc221728f743ce7c3e5155ef3c6e8ae507adc1b5374f6d68c070462629b6d`
- `/system_ext/priv-app/SystemUI/SystemUI.apk` SHA-256:
  `dfb8678bed5df1a4d58f5424e5d03b308be9bc48b0710dc91f82a6d83489ddc9`
- `/system/lib64/libhwui.so` SHA-256:
  `dd7b05625b039dc55e2b1e244781895f52e70571fc824d97f5e62291f025f6c9`
- `/system/bin/surfaceflinger` SHA-256:
  `1dbfeea3b3f195c28c755dc39b0069b8831f7ccea3c4a31929a5e9b0849fccfe`

## Verification performed

- `e2fsck -fn` clean on `system.img` and `system_ext.img`.
- Flashed `system_b` and `system_ext_b` via fastbootd, rebooted, and confirmed
  `sys.boot_completed=1` with SurfaceFlinger and system_server stable.
- Verified per-app speed overrides, Reading mode, Use default, volume slider
  sync, clean-frequency property update, Add images opening the SAF picker,
  outside-tap dismissal, text-only AA, and custom sleep photos on both automatic
  sleep and power-button sleep (with the photo carousel and Polaroid footer).
- Verified grayscale/gradient rendering across all 7 speed modes on a 16-bar +
  0..255 / shadows / highlights / mid-tone test chart: no black-end or white-end
  crush, linear mid-tone response in every mode.
- Verified the Quick Settings brightness slider drives both front-light
  channels, the separate Cold/Warm sliders move each channel independently, and
  both stay in sync over reboot; verified the Floating E-ink Center tile opens
  the panel and the Clear Ghosting tile runs the clean GC16 refresh.
- Verified post-whitefix output on the Settings UI and the per-mode chart in all
  7 modes; verified speed with EinkBench (`Hyper` 60.0 commits/s, 17 ms median
  commit interval, 60 app fps; `Extreme` 25.9/s; `Fast` 8.6/s; `A2` 7.6/s;
  `Regal` 7.6/s; HD 256/Reading continuous animation intentionally enters the
  EinkMotion page-turn fast path).
- `vbmeta_system.img` was regenerated from the exact current `system.img`,
  `system_ext.img` and `product-gapps.img` footers using the test key;
  `boot-recovery.img` and `vbmeta-flags3.img` remain the v1.0.0 recovery chain
  (same `cdbb77…` test key). `product-gapps.img` is byte-identical to v1.0.0.

## Flashing

See the main [README](../README.md#recovery--reflash) and
`scripts/flash-lineageos-b.sh`. From working LineageOS:

```sh
adb reboot fastboot
IMAGES=/path/to/v1.2.0 scripts/flash-lineageos-b.sh
```

Manual fastbootd commands:

```sh
fastboot resize-logical-partition system_b      1077112832
fastboot flash system_b      system.img
fastboot resize-logical-partition system_ext_b 525983744
fastboot flash system_ext_b  system_ext.img
fastboot resize-logical-partition product_b    1623306240
fastboot flash product_b     product-gapps.img
fastboot reboot
```

If boot/recovery is broken, flash `boot-recovery.img`, `vbmeta-flags3.img` and
`vbmeta_system.img` in LK fastboot (`is-userspace: no`), then
`fastboot reboot fastboot` and flash the logical partitions.

## Notes

- No proprietary MediaTek/Bigme APKs, personal backups, or BROM dumps are
  included in the release.
- The proprietary IMS service and stock vendor image are extracted locally from
  your own dump/build tree as described in the main README.
