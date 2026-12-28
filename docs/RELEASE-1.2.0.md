# Release v1.2.0 — 2026-12-28

Slot `_b` LineageOS 23.2 (Android 16) device build for the Bigme HiBreak S BW
(MT6765 / Helio P35, 720×1440 mono e-ink), with minimal GApps in `/product`.

## Release assets

| Asset | Size (bytes) | SHA-256 |
|---|---:|---|
| `system.img` | 1,077,108,736 | `01705556a32583be02370b273482d3b105093ad8889ba9c5a2a97bbb2bee874f` |
| `system_ext.img` | 525,922,304 | `ca296922adbba47b93f1e40217646e1d8c6cb6b48dc7d2240997b3360bd86907` |
| `product-gapps.img` | 1,623,306,240 | `92c1638ccc4b3a1d0a6395ce797f4aee7d1f948626cc80d9d7850fd91b485f7d` |
| `boot-recovery.img` | 33,554,432 | `5054da246b4a5fa6152c4e2dcefab3e872dbd4b8e474f55fd9251f227d1f80b6` |
| `vbmeta-flags3.img` | 2,560 | `0bedd30fa9a48ec28a189e1de1b6439e7ee1f8f45bebfed6c68afac2c07c9b30` |
| `vbmeta_system.img` | 65,536 | `7f1265a69e9441a7d699dd8aba7e38b3450843d41ec887b3e850a61119ea903e` |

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

### Text rendering
- **Text-only anti-aliasing**: `debug.hwui.eink_glyphs=4` uses HWUI grid-fitted
  anti-aliased glyphs (`4b1602f`).
- The full text-enhancement attempt was reverted (`3210088`): the SurfaceFlinger
  e-ink render pass stays off (`debug.sf.eink_render=2`) and the panel
  `anti_alias` debugfs knob stays at its default, so images and other rendering
  are unchanged.

## Verified build identity and properties

- `ro.build.version.incremental` / `ro.system.build.version.incremental`:
  `HIBREAK-LOS23.2-20261227.1`
- `debug.sf.eink_render=2`
- `debug.hwui.eink_glyphs=4`
- `debug.sf.eink_enhance=100`
- `debug.sf.eink_motion.reading_bars=0`
- Panel `anti_alias` debugfs: `1 0` (default)
- `/system_ext/priv-app/HiBreakParts/HiBreakParts.apk` SHA-256:
  `2d9f21131d43c8bfe49caa22c672bebd09d0dd4a71c97977899775c1957605a3`
- `/system/lib64/libhwui.so` SHA-256:
  `dd7b05625b039dc55e2b1e244781895f52e70571fc824d97f5e62291f025f6c9`
- `/system/bin/surfaceflinger` SHA-256:
  `242365a5980a56921f038515be46736abcfab2ce6b83431e3e2c6447ffe3e33c`

## Verification performed

- `e2fsck -fn` clean on `system.img` and `system_ext.img`.
- Flashed `system_b` and `system_ext_b` via fastbootd, rebooted, and confirmed
  `sys.boot_completed=1` with SurfaceFlinger and system_server stable.
- Verified per-app speed overrides, Reading mode, Use default, volume slider
  sync, clean-frequency property update, Add images opening the SAF picker,
  outside-tap dismissal, and text-only AA without the e-ink render pass.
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
fastboot resize-logical-partition system_b      1077108736
fastboot flash system_b      system.img
fastboot resize-logical-partition system_ext_b 525922304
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
