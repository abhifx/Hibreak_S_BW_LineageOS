# Final build — 2026-12-16

Slot `_b` LineageOS 23.2 device build for the original Bigme HiBreak (MT6765,
720×1440 mono e-ink), with minimal GApps in `/product`.

## Verified images (release assets)

```
0ba6003f407369167ee34e4567c918c5441ee44fe94f34e115dfdfc1555d76e4  system.img
7e7ca01c343c87d56a64b4c8de9f2a5374e34b920bc78ff6a42fd4376fd79989  system_ext.img
92c1638ccc4b3a1d0a6395ce797f4aee7d1f948626cc80d9d7850fd91b485f7d  product-gapps.img
5054da246b4a5fa6152c4e2dcefab3e872dbd4b8e474f55fd9251f227d1f80b6  boot-recovery.img
0bedd30fa9a48ec28a189e1de1b6439e7ee1f8f45bebfed6c68afac2c07c9b30  vbmeta-flags3.img
e7bbd68dfb9565bcd1e30dbb7d054a249715488d7b3a635dd15a268ac4d7fb9c  vbmeta_system.img
```

- `system.img` (1,073,127,424 B) is the rebuilt LineageOS system with the final
  `build.prop` (`debug.sf.eink_render=2`, `debug.sf.eink_sleep.wake_mode=4`,
  `debug.sf.eink_sleep.mode=0xb1`, `debug.sf.eink.gamma16_x100=180`,
  `debug.hwui.eink_glyphs=2`) and the two Noto Sans VF fonts in `/system/fonts`.
- `system_ext.img` (525,987,840 B) is the rebuilt system_ext with the `render=2`
  init script and the final HiBreakParts APK (26,993,543 B).
- `product-gapps.img` (1,623,306,240 B) is the minimal-GApps product image
  (Play Store + GMS) with the real Noto Sans VF files; `/product` resized to
  1,623,306,240 B.
- `boot-recovery.img` (33,554,432 B) is the known-good slot-`b` boot image
  pulled from the phone: kernel + dtb + Lineage recovery + fastbootd + adbd and
  the first-stage fstab. `vbmeta-flags3.img` is the 2,560-byte flags=3 test-key
  vbmeta on the phone; `vbmeta_system.img` is the system/system_ext/product
  descriptor.
- `system/bin/surfaceflinger` in the image is
  `070a5bc92a40ddb016b40fa80ff90893dc3c3592ebe2c5a16e15a96a6b99a289`, built
  **without** the declined settle-repaint retry hunk. The earlier binary with
  that hunk (`c19affed…`) was replaced in the final image.

## Verification performed

- Offline: `e2fsck -fn system.img` clean (3306 files, 0.4% non-contiguous);
  `debugfs` confirmed the final props, both fonts (`NotoSans-VF.ttf` =
  `bfb7bb69…`, `NotoSans-Italic-VF.ttf` = `58e6e0eb…`) and the rebuilt
  `surfaceflinger` hash inside the image.
- On device: flashed `system_b` (resized to 1,073,127,424 B) and `system_ext_b`
  via fastbootd, rebooted, `sys.boot_completed=1`; live props `eink_render=2`,
  `wake_mode=4`, `sleep.mode=0xb1`, `gamma16_x100=180`, `eink_glyphs=2`; fonts
  present; GMS and Play Store packages present; `surfaceflinger` hash matches.
- Recovery test: `adb reboot recovery` entered Lineage recovery; recovery adbd
  reports `unauthorized` because its `/adb_keys` symlinks to
  `/product/etc/security/adb_keys`, which is not mounted there. The touch
  recovery menu works.

## Flashing / recovery

See the main [README](../README.md#recovery--reflash) and
`scripts/flash-lineageos-b.sh`. In short: from working LineageOS,
`adb reboot fastboot`, then resize/flash `system_b`, `system_ext_b`, `product_b`.
If boot/recovery is broken, flash `boot-recovery.img`, `vbmeta-flags3.img` and
`vbmeta_system.img` in LK fastboot (`is-userspace: no`), then `fastboot reboot fastboot`
and flash the logical partitions. Full stock restore is from your own BROM dump
via `scripts/restore-stock-full.sh`.

## Notes for future builds

- The pre-generated ninja graph lacked rules for the two VF font modules, so they
  were added to the system packaging file list (`fonts/NotoSans-VF.ttf`,
  `fonts/NotoSans-Italic-VF.ttf`); the stale `fts_ts_b531.idc` copy entry was
  removed from `device.mk` (file does not exist).
- A clean `m bacon` run needs a Soong re-analysis; the 20 GB WSL VM OOMs, hence
  `scripts/regen-graph.sh` with >20 GB swap.
- `patches/applied/native/0003-einkmotion-retry-settle-repaint.patch` was tested
  and declined by the owner; it is intentionally not included in this repo.
