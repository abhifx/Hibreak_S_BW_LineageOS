# HiBreak S BW — LineageOS 23.2 device build

LineageOS 23.2 (Android 16) device build for the **original Bigme HiBreak**
(MT6765 / Helio P35, 720×1440 mono e-ink). It is a proper device build: prebuilt
stock vendor partition, stock kernel/dtb/dtbo in the boot image, its own product
config, AVB test-key chain, e-ink SurfaceFlinger/HWUI changes, HiBreakParts
settings app, and recovery-as-boot with fastbootd.

**Status: final build 2026-12-16, flashed and booting on the HiBreak.** The phone
runs this image set on slot `_b` (see [docs/FINAL-BUILD-20261216.md](docs/FINAL-BUILD-20261216.md)
for verified hashes, properties and flashing notes).

## Release assets

Raw flashable images are attached to the
[v1.0.0 GitHub Release](https://github.com/abhifx/Hibreak_S_BW_LineageOS/releases/tag/v1.0.0)
(not committed to git; each asset is under 2 GiB):

| Asset | Size (bytes) | What |
|---|---:|---|
| `system.img` | 1,073,127,424 | LineageOS 23.2 system (e-ink SF/HWUI patches baked in) |
| `system_ext.img` | 525,987,840 | LineageOS system_ext + HiBreakParts + gray_helper |
| `product-gapps.img` | 1,623,306,240 | Product partition with minimal GApps + Noto Sans VF fonts |
| `boot-recovery.img` | 33,554,432 | Known-good recovery-as-boot image (Lineage recovery + fastbootd + adbd) |
| `vbmeta-flags3.img` | 2,560 | AVB test-key vbmeta, flags=3 (verification disabled, matches test-key chain) |
| `vbmeta_system.img` | 65,536 | AVB descriptor for system + system_ext + product |
| `SHA256SUMS` | — | SHA-256 of every asset |

The proprietary MediaTek IMS service APK and the stock BROM dump are **not**
redistributed here; extract them locally from your own dump (`scripts/extract-hibreak-blobs.sh`
and `device/bigme/hibreak/tools/ims/extract-ims.py`).

## What works

- **LineageOS 23.2 / Android 16** on the original HiBreak with the stock vendor
  partition kept byte-identical; SELinux enforcing; unlocked test-key AVB chain.
- **E-ink SurfaceFlinger + HWUI**: HiBreak Pro `EinkMotion` port, forced GPU
  client composition + client-target damage, cached client-target allocation for
  the vendor CPU copy (`GRALLOC_USAGE_SW_READ_OFTEN`), 16-level output window in
  the render engine, crisp text.
- **Refresh tuning**: `debug.sf.eink_render=2`, `debug.hwui.eink_glyphs=2`,
  `debug.sf.eink.gamma16_x100=180`, motion profile with 300 ms settle repaint.
  `eink_render=3` was A/B tested and rejected (HD shader crushed white/greys).
- **Sleep/wake**: `debug.sf.eink_sleep.wake_mode=4` (GC16 first frame after
  wake), `debug.sf.eink_sleep.mode=0xb1` (16-grey sleep screen), no swipe/PIN
  keyguard; hardware double-tap wake persists across reboot.
- **HiBreakParts** settings app (e-ink modes, frontlight, sleep screen, buttons,
  per-app modes), **minimal GApps** (Play Store / GMS) in `product`.
- **Recovery-as-boot**: Lineage recovery + fastbootd + adbd in `boot-recovery.img`.
- **Telephony/IMS**: MediaTek IMS / VoLTE, BTA Bluetooth audio module.

## Recovery / reflash

Use the release assets in a directory, with `fastboot` (platform-tools) and the
phone on the bootloader-unlocked slot `_b`.

### Normal reflash (phone boots, fastbootd reachable)

```sh
adb reboot fastboot
fastboot devices                 # is-userspace: yes
IMAGES=/path/to/release scripts/flash-lineageos-b.sh
```

or manually:

```sh
fastboot resize-logical-partition system_b      1073127424
fastboot flash system_b      system.img
fastboot resize-logical-partition system_ext_b 525987840
fastboot flash system_ext_b  system_ext.img
fastboot resize-logical-partition product_b    1623306240
fastboot flash product_b     product-gapps.img
fastboot reboot
```

### If Android/recovery is broken

Enter **LK fastboot** (Power + Vol Up recovery key combo, or `adb reboot bootloader`
if adb still answers; `fastboot getvar is-userspace` must say `no`), then:

```sh
fastboot flash boot_b          boot-recovery.img
fastboot flash vbmeta_b        vbmeta-flags3.img
fastboot flash vbmeta_system_b vbmeta_system.img
fastboot reboot fastboot       # enters fastbootd from the new boot image
# then run the fastbootd commands above
```

If `/data` itself is corrupt, `fastboot erase userdata` and `fastboot erase md_udc`
(the device's metadata partition) from fastbootd; this wipes Android userdata.

### Boot to recovery

`adb reboot recovery` or the hardware recovery key combo. Note: recovery's
`/adb_keys` symlinks to `/product/etc/security/adb_keys`, so adb inside Lineage
recovery may report `unauthorized`; the touch recovery menu and fastbootd work.

### Back to stock

The phone is unlocked over BROM; a full 46-partition restore from your own BROM
dump is proven with `scripts/restore-stock-full.sh <dump>`. The dump is
device-specific and is not included in this repo or the release.

## Repository layout

```
device/bigme/hibreak/      LineageOS device tree (BoardConfig, device.mk, props,
                           HiBreakParts app, overlays, sepolicy, init scripts,
                           Noto Sans VF fonts, IMS extractor)
vendor/bigme/hibreak/      Vendor makefiles and prebuilt-dump instructions (no blobs)
patches/applied/           Project patches: device/overlay/sepolicy/SF/native/framework
patches/hbp/               Upstream HiBreak Pro base/native e-ink patch series
manifests/                 Pinned LineageOS manifest + resolved manifest
scripts/                   Build, sync, extract and recovery/flash helpers
docs/                      Port plan, e-ink speed findings, roadmap, final build notes
```

## Building from source

The build was done against LineageOS 23.2 (Android 16) using the pinned GSI/HBPC
manifest in `manifests/`; `build/lineageos-hibreak/` is the original staging tree
for the device sources. On a Linux build host with the LineageOS tree synced:

1. Copy `device/bigme/hibreak` and `vendor/bigme/hibreak` into the tree.
2. Run `scripts/extract-hibreak-blobs.sh --dump <brom-dump> --out <tree>/vendor/bigme/hibreak`
   (kernel, dtb, dtbo, stock `vendor.img`, AVB test key).
3. Extract the IMS service from your stock `system_ext` with
   `device/bigme/hibreak/tools/ims/extract-ims.py --stock <stock-system_ext> --vendor <tree>/vendor/bigme/hibreak`.
4. Apply the HBP patch series (`scripts/apply-hbp-native.sh`, `scripts/apply-hbp-base.sh`)
   and the project patches under `patches/applied/` (accepted native patches are
   `patches/applied/native/0001-*` and `0002-*`; the declined settle-repaint retry
   patch is deliberately absent).
5. Sync device sources with `TREE=<tree> scripts/sync-device-tree.sh`, then build
   `systemimage systemextimage` with `TREE=<tree> scripts/build-rom-all.sh`.

**Build-graph note:** the final wrapper/out tree used a pre-generated ninja graph
that predated two `device.mk` entries. The two VF fonts were added to
`system.img` via the packaging file list, and the stale `fts_ts_b531.idc` copy
entry was dropped from `device.mk` (the stock vendor idc is used). A clean rebuild
should regenerate the graph (`scripts/regen-graph.sh`, needs >20 GB RAM/swap).

## Known limitations

- Vendor panel/controller artifacts remain: vertical lines in some grey modes,
  full-panel commits, and a `thermal_manager` tombstone at boot.
- The settle-repaint retry patch was tested and **declined** by the owner; it is
  not in the final battery.
- Recovery adb is `unauthorized` when `/product` is not mounted; use touch
  recovery / fastbootd.
- `anti_alias` is a runtime-only knob reset by the driver.

## Credits & license

Our scripts, patches and docs: MIT (see `LICENSE`). The device tree is adapted
from [eckelhesten/BigmeHibreakPro-LineageOS](https://github.com/eckelhesten/BigmeHibreakPro-LineageOS)
(Apache-2.0, see `LICENSES/Apache-2.0.txt`), and `patches/hbp/` comes from that
project. Noto Sans VF fonts are under the SIL Open Font License (`device/bigme/hibreak/fonts/OFL.txt`).
No paid apps, personal backups, or proprietary vendor images are included.
