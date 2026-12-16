# Port plan — LineageOS 23.2 on the original HiBreak (MT6765)

Status: **phase 0, scaffold only.** Nothing here has been built or flashed.
Everything below is measured from the 2026-12-08 BROM dump and from
[eckelhesten/BigmeHibreakPro-LineageOS](https://github.com/eckelhesten/BigmeHibreakPro-LineageOS)
(Apache-2.0), which is the working reference.

## 1. Why this exists

The Pro and the original HiBreak are much closer than they look:

| | HiBreak Pro (`B651`) | HiBreak (`MT6765`) |
|---|---|---|
| SoC | MT6877 | MT6765 (8× A53) |
| Kernel | 4.19 (prebuilt from stock boot) | 4.19.191 (prebuilt from stock boot) |
| Vendor build | Android 11 / SDK 30, VNDK 31, FCM 5 | **Android 12 / SDK 31, VNDK 31, FCM 5** |
| `ro.board.first_api_level` | 30 | 30 |
| super | 12 GiB | 12 GiB |
| Panel | 824×1648 | 720×1440 |

The Pro's LineageOS 23.2 therefore runs on a vendor of the same generation as
ours (VNDK 31, target-level 5). The difference is not the vendor — it is that
the Pro is a **device build** with a real device tree, its own AVB chain and the
e-ink work inside SurfaceFlinger, while our 2026-12-07 attempt was a
**GSI-shaped system-only image** from `device/phh/treble` + HBPC patches with a
generic VINTF.

What the Pro tree contributes, and what we cannot reuse:

| Pro piece | Us |
|---|---|
| `PRODUCT_SHIPPING_API_LEVEL := 30`, `PRODUCT_EXTRA_VNDK_VERSIONS := 31` | reuse verbatim |
| framework compatibility matrix declaring vendor HALs optional | **regenerated** from our vendor (their matrix is MTK-extension-heavy; ours is AOSP-HAL-heavy, 19 HALs, see below) |
| prebuilt kernel + byte-identical stock `vendor.img` | reuse, with our own blobs |
| unrecovered, uncompressed Virtual A/B | reuse (same 4.19 SELinux-first-load problem) |
| 43 `frameworks/native` + 38 `frameworks/base` e-ink patches | phase 3; the property names in `system.prop` are already reserved |
| HiBreakParts, overlays, IMS, BTA audio | later phases, device-specific |

## 2. Measured facts

### 2.1 Identity (stock)

```
ro.product.vendor.brand/model/name    Bigme / HiBreak / HiBreak
ro.product.vendor.device              Smartphone
ro.board.platform                     mt6765
ro.board.first_api_level              30
ro.product.first_api_level            31
ro.vendor.build.version.sdk/release   31 / 12
ro.vndk.version                       31
ro.build.ab_update                    true
ro.virtual_ab.enabled                 true
ro.virtual_ab.compression.enabled     true
ro.hardware.hwcomposer                mtk_common
ro.sf.lcd_density                     276
ro.surface_flinger.primary_display_orientation   ORIENTATION_270
ro.hardware.egl                       meow
debug.renderengine.backend            skiagl
debug.sf.hwc.min.duration             23000000   (the ~24 fps ceiling, in ns)
```

Stock system fingerprint (from `vbmeta_system_a`): `Bigme/HiBreak_EEA/Smartphone:14/UP1A.231005.007/1756900001:user/dev-keys`.
Stock vendor fingerprint (from `vbmeta_vendor_a`): `Bigme/HiBreak/Smartphone:12/SP1A.210812.016/1756900001:user/release-keys`.

### 2.2 super layout (`tools/lpdump.py` on `super.bin`)

```
geometry: max=65536 slots=3 block=4096 image=12.00 GiB
group main_a max=12882804736 (0x2ffe00000)
partition        size          extent (offset inside super)
product_a        728326144     0x100000
system_a         3519619072    0x2b800000   -> absolute 0x5d000000
system_ext_a     728182784     0x101400000
vendor_a         379502592     0x12cb00000
system_a-cow     393150464     (leftover virtual-A/B snapshot)
+ product_a-cow, system_ext_a-cow, vendor_a-cow, group cow (max 0)
```

Two notes for later:

- the extents are recorded in **512-byte sectors**, not bytes, in this image's
  metadata (`0x15c000 * 512 == 0x2b800000`). `tools/lpdump.py` detects the unit
  and refuses to guess silently.
- the COW partitions are leftovers of an interrupted/complete virtual-A/B
  snapshot. A full `super` repack removes them; an in-place extent write does
  not.

### 2.3 Boot image contract (`boot_a.bin`)

```
magic ANDROID!, header v2, page 2048
kernel    gzip, 12,015,940 B @ 0x000800, load 0x40080000
ramdisk   gzip, 11,506,519 B @ 0xb76800
dtb       DT table (magic 0xd7b7ab1e), 109,540 B @ 0x1670000
cmdline   bootopt=64S3,32N2,64N2 buildvariant=user
```

`init_boot_a` and `vendor_boot_a` exist in the GPT but are **all zero**, and the
stock OTA payload never writes them. There is no recovery partition.

The ramdisk is load-bearing: it carries `first_stage_ramdisk/fstab.mt6765` and
`lib/modules/modules.load`. Its fstab is what makes a system-only swap work:

```
system      /system      ext4 ro wait,avb=vbmeta_system,logical,first_stage_mount,
                              avb_keys=/avb/q-gsi.avbpubkey:/avb/r-gsi.avbpubkey:/avb/s-gsi.avbpubkey,slotselect
system_ext  /system_ext  same as system
vendor      /vendor      ext4 ro wait,avb,logical,first_stage_mount,slotselect
product     /product     ext4 ro wait,avb,logical,first_stage_mount,slotselect
/dev/block/by-name/md_udc   /metadata  ext4 wait,check,formattable,first_stage_mount
/dev/block/by-name/userdata /data      ext4 ... fileencryption=aes-256-xts:aes-256-cts:v2
```

So `/metadata` is **`md_udc`**, not `metadata`, and userdata is **ext4**, not F2FS.
`BOARD_USES_METADATA_PARTITION` must therefore stay off.

### 2.4 AVB chain (stock)

```
vbmeta_a          alg SHA256_RSA2048, pk 520 B, rollback 0, flags 0
                  descriptors: boot, dtbo, product, system_ext
                  chained:     vbmeta_system, vbmeta_vendor
vbmeta_system_a   -> system
vbmeta_vendor_a   -> vendor
key               sha1(AvbRSAPublicKey) = cdbb77177f731920bbe0a0f94f84d9038ae0617d
```

That is the AOSP testkey hash this bootloader already boots, and it is
RSA-2048 — the only size the stock LK accepts. `vendor.img` carries **no AVB
footer** (the hashtree lives in `vbmeta_vendor`), so the build signs it by
generating a hashtree, not by reusing a footer.

### 2.5 Vendor HALs vs the Pro's matrix

`tools/vintf-diff.py` on the vendor's `/etc/vintf` says our vendor declares 19
HAL names, all AOSP (plus `vendor.mediatek.hardware.lbs`):

```
boot 1.2, cas 1.2, drm 1.4 (clearkey+widevine), gnss 1.1/2.1 + AIDL,
graphics.composer 2.1, health 2.1, keymaster 4.1, media.c2 1.2,
usb 1.3, usb.gadget 1.1, wifi 1.5, wifi.hostapd 1.3, wifi.supplicant 1.4,
aidl: gnss, light, memtrack, power v2, vibrator v2
```

**21 of the Pro's 22 matrix entries do not exist on this device** (all the
`vendor.mediatek.hardware.*` extensions, including `composer_ext`). The matrix in
`device/bigme/hibreak/configs/vintf/` is therefore generated from our vendor, not
copied. `android.hardware.graphics.composer@2.1` being present is the important
one: SF's HIDL fallback has something to bind to.

`composer_ext` missing also means the Pro's e-ink HWC extension path does not
exist here; our e-ink commit is the `ioctl(/dev/mtk_disp_mgr, 0x40444FE4)`
path already reverse-engineered in `build/hwc-shim-mt6765/`.

### 2.6 Reference: what a working 23.2 image set looks like

Unpacked from `lineage-23.2-hibreakpro-1.3.0-vanilla.zip` (sha256 verified):

| image | size | note |
|---|---|---|
| `system.img` | 1.06 GB | ext4, AVB footer present (`AVBf` at tail −64) |
| `system_ext.img` | 619 MB | |
| `product.img` | 512 MB | |
| `vendor.img` | 681 MB | |
| `boot.img` | 40 MB | MT6877 kernel — **not** usable on MT6765 |
| `vbmeta*.img` | 64 KiB each | |

Total logical **2.87 GB**. That is a third of the 6.9 GiB this plan budgeted, so
a phase-1 write is ~3–4 GB (~8 min over BROM), not a 12 GiB super. Two more
useful facts:

- their `system.img` keeps the **stock Bigme fingerprint**
  (`Bigme/HiBreak_EEA/Smartphone:14/UP1A.231005.007/1773045151`), i.e. the same
  identity trick `lineage_hibreak.mk` uses;
- their e-ink configuration is entirely SurfaceFlinger properties, and the whole
  architecture is visible in eight lines of `/system/build.prop`:

  ```
  debug.sf.force_client_composition=1
  debug.sf.hwc_explicit_full_damage=1
  debug.sf.hwc_client_target_damage=1
  debug.sf.eink_render=3
  debug.sf.eink_motion=1
  debug.sf.eink_enhance=100
  debug.sf.eink.gamma_x100=200
  debug.sf.eink_kernel_dither=1
  ```

  (plus `debug.sf.dpi_override=300`, `eink_sleep=1`, `eink.fast_full=2`). That is
  the target for phase 3, and it is the same client-composition design our
  HWC shim/helper implements out-of-process.

## 3. Decisions taken in phase 0

1. **Keep the stock boot image.** No kernel/dtb/ramdisk rebuild in stage 1. It
   keeps the stock first-stage fstab (md_udc, q/r/s-gsi avb_keys) and the
   in-ramdisk kernel modules, and it isolates the actual variable: the system.
2. **Prebuilt stock vendor.** `vendor` is byte-identical to `vendor_a`; we are
   not porting MTK's HALs. This also keeps `/odm`, `vendor_dlkm` and
   `odm_dlkm` intact.
3. **System + system_ext + product are built together.** A device build is not
   GSI-shaped: its `system` expects its own `system_ext`/`product`. Mixing the
   new `system` with the stock A14 `system_ext`/`product` (what the TD GSI did)
   is not a valid test of this image.
4. **Uncompressed Virtual A/B**, same reason as the Pro.
5. **AOSP testkey AVB**, rollback 0, locations default — exactly the stock shape.

## 4. Phases and gates

### Phase 0 — done here

- device tree scaffold: `device/bigme/hibreak/`
- vendor scaffold + blob extractor: `vendor/bigme/hibreak/`, `tools/extract-hibreak-blobs.sh`
- generated compatibility matrix
- `tools/lpdump.py`, `tools/vintf-diff.py`

Gate: `bash tools/extract-hibreak-blobs.sh --verify` passes and the key sha1 is
`cdbb77…`.

### Phase 1 — first boot (the real experiment)

Build and gates are scripted now:

```sh
build/lineageos-hibreak/port/build-port.sh --tree /hibreak-port/tree
```

It refuses to start unless the tree's filesystem has `MIN_FREE_GB` (default 200)
free, because a half-synced tree is not resumable across a full disk. On
2026-12-09 this host has **84.5 GB free on C:** (where the WSL VHDX lives) and
17.6 GB on D:, against a measured 117 GB tree + 114 GB `out/` last time.

Target before running: **~200 GB free on C:**. Absolute floor is ~175 GB, by
building only `m systemimage systemextimage productimage` (skips otatools, boot
and the test packages) and running `--min-free 175`.

Space that is recoverable inside the WSL disk without touching the phone or the
BROM dump (54 GB, all rebuildable or dead ends): `/root/a17` 20 GB,
`/root/hibreak-linux` 15 GB, `/root/tdpad` 11 GB, `/root/a16` 3.4 GB,
`/root/gsi-work` 2.1 GB, `/root/faithful` 2.1 GB. Deleting them frees space
*inside* the VHDX; C: only gets it back after a compaction
(`wsl --manage Ubuntu-24.04 --set-sparse true`, or `diskpart` → `select vdisk` →
`compact vdisk`), which returns ~50 GB.

Cloud build is the no-local-disk alternative (Pro's
`scripts/ci/hcloud-build.sh`, Hetzner CPX62, ~2.5 h).

Steps once space exists:

1. `port/build-port.sh` (sync, device/vendor copy, blob extract, build, gates).
2. Gates before touching the phone (`port/check-port-images.sh`, run by the build):
   - `ro.debuggable=1` inside `system.img` — the 2026-12-07 attempt was blind
     because it shipped `0`; Lineage hides this behind
     `PRODUCT_NOT_DEBUGGABLE_IN_USERDEBUG` and needs `patches/vendor/lineage`
   - `ro.vndk.version=31` and `com.android.vndk.v31.apex` present
   - composer 2.1 declared in the framework compatibility matrix
   - logical total fits `BOARD_MAIN_SIZE`
   - all three vbmeta images signed with key sha1 `cdbb77…`, flags 0
3. Flash, unlocked, `vbmeta_a` flags=3:

   ```sh
   # system_a is at super+0x2b800000 = absolute 0x5d000000
   tools/flash-image-chunked.sh ...        # 64 MiB pieces, resumable
   ```

4. Judge by **adb**, not the panel (`system-td-arm64-vanilla.img` itself leaves
   the panel on the Bigme logo until the vendor props are set).

Rollback: `tools/restore-stock-full.sh /mnt/c/hibreak-brom-20261208`
(46 partitions, one BROM session; proven twice).

### Phase 1 bring-up findings (2026-12-10, first real build attempt)

Each of these cost a build cycle; all are now fixed in the scripts or the tree.

1. **The tree is ~260 GB, not 117 GB.** `.repo/project-objects` alone reached
   164 GB because `repo sync` fetches all tags. The sync hit the VHD's 260 GB
   ceiling with 14 projects still un-checked-out. Dump was moved to `D:` and the
   object store dropped; the working tree (96 GB) survived intact.
2. **Missing / stale projects.** 8 prebuilts (`clang` 19 GB, `rust`, `sdk`,
   `misc`, `tools`, `runtime`, `remoteexecution-client`, `deviceinfra`) were
   never checked out, 6 more projects had no file content, and
   `external/swiftshader` was at an old revision (llvm-10 vs the LLVM 16 its
   `Android.bp` needs). All re-fetched as shallow clones of `android-16.0.0_r4`
   (`port/fetch-missing-prebuilts.sh`).
3. **`lunch` cannot be used in this tree.** `build/release/release_config_map.mk`
   is *genuinely empty upstream* (Lineage ships `.textproto`), so
   `release_config.mk` errors while enumerating releases and every combo is
   "invalid". Set `TARGET_PRODUCT` / `TARGET_RELEASE=bp4a` /
   `TARGET_BUILD_VARIANT` directly.
4. **`LINEAGE_BUILD` is load-bearing.** `build/make/core/config.mk` includes
   `vendor/lineage/config/BoardConfigLineage.mk` only when it is non-empty, and
   only Lineage's `lunch` wrapper (`check_product`) sets it. Skipping `lunch`
   silently skipped *all* of Lineage's board config, which surfaced as soong
   errors about `$(KERNEL_BUILD_OUT_PREFIX)` being an unknown variable. Export
   `LINEAGE_BUILD=hibreak`.
5. **`git am` needs the object store.** After dropping `project-objects`, patches
   must be applied with `patch -p1` (idempotent: "previously applied" is
   success), not `git am`.
6. **AVB rollback index *locations* must be ints.** `soong_filesystem_creator`
   fails with `Rollback index location must be an int, got ""` unless
   `BOARD_AVB_*_ROLLBACK_INDEX_LOCATION` is set; stock uses 0, so we use 0/1/2.
7. **`OUT_DIR` must stay relative** (`out`): an absolute `OUT_DIR` trips soong's
   "path outside directory" check and leaves `KERNEL_BUILD_OUT_PREFIX` empty.

Local tree edits are in `port/patch-lineage-tree.py` (idempotent, `--check`able).

### Phase 2 — make it a phone



IMS (VoLTE), BTA audio, overlays, HiBreakParts-style settings, frontlight
(`LM3630A` at `/sys/devices/platform/11009000.i2c2/i2c-2/2-0036/lm3630a_*`),
touch mapping, sleep/wake.

### Phase 3 — make it an e-ink phone

Port the `frameworks/native` e-ink series. `debug.sf.force_client_composition=1`
+ explicit client-target damage + the render pass is the same architecture as
our out-of-process HWC shim/helper, but inside SF — and it would let us retire
the shim, the helper, the abstract socket and the bind mount.

## 5. Known unknowns / risks

- **Nothing has been built yet.** Sizes above are estimates; if `system` +
  `system_ext` + `product` exceed ~6.9 GiB the group still has room, but a full
  12 GiB super write over BROM is ~25 min at the measured 8 MB/s.
- **`PRODUCT_EXTRA_VNDK_VERSIONS := 31` on the 23.2 branch** is proven on the Pro
  but not yet on our tree.
- **The stock vendor declares `ro.virtual_ab.compression.enabled=true`**; our
  update package must say no compression or the first boot after an OTA dies in
  first-stage init (Pro finding, same kernel generation).
- **The COW partitions in the stock super** mean an in-place extent write leaves
  a stale snapshot around. Prefer a full `lpmake` super.
- **TEE identity**: keep `PRODUCT_MODEL := HiBreak` (Microtrust license is bound
  to `manufacturer model platform`), or keymaster fails and `/data` cannot be
  encrypted.
- **`/mnt/windows` no longer exists** on this host (WSL tmpfs/mount changed):
  the dump is at `/mnt/c/hibreak-brom-20261208`. The helper scripts take the dump
  path as an argument; only their defaults mention `/mnt/windows`.
