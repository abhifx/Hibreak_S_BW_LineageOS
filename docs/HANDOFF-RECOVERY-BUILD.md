# HANDOFF — build a LineageOS boot image that has adb (recovery-as-boot)

Written for an AI agent running on the **Windows** side of this machine, with
WSL (`Ubuntu-24.04`) and the LineageOS source tree. You do not need the phone
for steps 1–6; step 7 is the flash.

## 0. Goal, in one sentence

Produce `boot.img` for `lineage_hibreak` that contains **LineageOS recovery**
(which runs `adbd`), so that the phone gives an `adb shell` even when the
Android system does not boot.

Why this and nothing else: the current build shipped with the **stock** boot
image. Bigme's recovery in that image brings up no USB (verified twice: the
device disappears after the preloader), so a failed boot leaves no logcat, no
dmesg, no shell. The reference port
(`github.com/eckelhesten/BigmeHibreakPro-LineageOS`) gets its debug channel from
exactly this: `BOARD_USES_RECOVERY_AS_BOOT := true`.

## 1. Where things are

| what | path |
|---|---|
| repo (Windows side) | `D:\AI_Development\Hibreak_Android16` |
| same repo inside WSL | `/mnt/d/AI_Development/Hibreak_Android16` |
| **device sources (edited, see §2)** | `<repo>/build/lineageos-hibreak` |
| LineageOS tree in WSL | `/hibreak-los23` |
| build output | `/hibreak-los23-out` (or `out/` in the tree) |
| artifacts collected for flashing | `C:\hibreak-port\artifacts` |
| BROM dump (stock images, for rollback) | `D:\hibreak-brom-20261208` |

Build target seen in the last successful build log:
`lineage_hibreak-bp4a-userdebug` (`TARGET_PRODUCT=lineage_hibreak`).

## 2. What has already been changed in the device sources

These edits are **already made** in `<repo>/build/lineageos-hibreak` — do not
redo them, just make sure they are present in the build tree (§3).

### `device/bigme/hibreak/BoardConfig.mk`

```make
# boot image carries the recovery ramdisk (was: not built at all)
TARGET_NO_RECOVERY := true
BOARD_USES_RECOVERY_AS_BOOT := true
TARGET_RECOVERY_FSTAB := $(DEVICE_PATH)/rootdir/etc/fstab.mt6765
TARGET_RECOVERY_PIXEL_FORMAT := RGBX_8888
TARGET_RECOVERY_DEFAULT_ROTATION := ROTATION_LEFT

# the boot image is rebuilt now, so the stock DT table must go into it
BOARD_INCLUDE_DTB_IN_BOOTIMG := true
BOARD_PREBUILT_DTBIMAGE_DIR := $(VENDOR_PATH)/prebuilt/dtb

# product was missing from the chain
BOARD_AVB_VBMETA_SYSTEM := system system_ext product
```

### New files

- `device/bigme/hibreak/rootdir/etc/fstab.mt6765` — the stock first-stage
  fstab, extracted from `boot_a.bin` (`first_stage_ramdisk/fstab.mt6765`).
- `device/bigme/hibreak/rootdir/etc/recovery.fstab` — the stock
  `system/etc/recovery.fstab`.

Both are byte copies of what the stock image ships. They are needed because
recovery needs a fstab, and this device's `/metadata` is the **`md_udc`**
partition (not `metadata`), which the stock files already encode.

### `device/bigme/hibreak/configs/props/system.prop`

```properties
# bring-up only: adbd with no UI and no authorisation prompt
ro.adb.secure=0
persist.sys.usb.config=adb
service.adb.root=1
```

## 3. Sync the device sources into the WSL tree

Nothing does this automatically. Check what is there:

```bash
wsl -d Ubuntu-24.04 -e bash -lc "ls -ld /hibreak-los23/device/bigme/hibreak"
```

- If it is a **symlink** to `/mnt/d/...`, nothing to do.
- If it is a **real directory**, copy over it:

```bash
wsl -d Ubuntu-24.04 -e bash -lc '
  rsync -a --delete \
    /mnt/d/AI_Development/Hibreak_Android16/build/lineageos-hibreak/device/bigme/hibreak/ \
    /hibreak-los23/device/bigme/hibreak/'
```

Then verify the three markers are really in the tree:

```bash
wsl -d Ubuntu-24.04 -e bash -lc '
  cd /hibreak-los23/device/bigme/hibreak &&
  grep -n "BOARD_USES_RECOVERY_AS_BOOT\|BOARD_INCLUDE_DTB_IN_BOOTIMG\|system_ext product" BoardConfig.mk &&
  ls rootdir/etc/ &&
  tail -4 configs/props/system.prop'
```

Expected: all three greps hit, `fstab.mt6765` and `recovery.fstab` listed,
`ro.adb.secure=0` last.

## 4. Pre-flight checks (cheap, do not skip)

```bash
wsl -d Ubuntu-24.04 -e bash -lc '
  ls -la /hibreak-los23/vendor/bigme/hibreak/prebuilt/ &&
  ls -la /hibreak-los23/vendor/bigme/hibreak/keys/'
```

`prebuilt/` must contain `kernel` (12,015,940 B), `dtb.img` (109,540 B, first
bytes `1e ab b7 d7`), `dtb/mt6765.dtb` (same bytes, needed by
`BOARD_PREBUILT_DTBIMAGE_DIR`), `dtbo.img`, `vendor.img` (379,502,592 B). If any
is missing, regenerate from the dump first:

```bash
wsl -d Ubuntu-24.04 -e bash -lc '
  cd /hibreak-los23 &&
  /mnt/d/AI_Development/Hibreak_Android16/tools/extract-hibreak-blobs.sh \
      --dump /mnt/d/hibreak-brom-20261208 --out vendor/bigme/hibreak'
```

## 5. Build

```bash
wsl -d Ubuntu-24.04 -e bash -lc '
  cd /hibreak-los23 &&
  source build/envsetup.sh &&
  lunch lineage_hibreak-bp4a-userdebug &&
  m bacon 2>&1 | tail -40'
```

Expect ~1 h from a warm `out/`, longer cold. Success ends with
`#### build completed successfully ####`.

## 6. Verify the boot image before flashing anything

This is the gate that decides whether the phone boots at all. All four checks
must pass:

```bash
wsl -d Ubuntu-24.04 -e bash -lc '
  T=/hibreak-los23; P=$T/out/target/product/hibreak
  UB=$T/out/host/linux-x86/bin/unpack_bootimg
  [ -x "$UB" ] || UB=$(command -v unpack_bootimg)
  echo "unpack_bootimg: $UB"
  ls -l "$P/boot.img"
  rm -rf /tmp/bootcheck && mkdir -p /tmp/bootcheck
  "$UB" --boot_img "$P/boot.img" --out /tmp/bootcheck >/dev/null
  echo "--- dtb (needs 109540 bytes, magic 1eabb7d7):"
  ls -l /tmp/bootcheck/dtb; head -c 4 /tmp/bootcheck/dtb | xxd
  echo "--- recovery payload:"
  (cd /tmp/bootcheck && for f in ramdisk*; do
     case "$f" in *.gz) cat "$f" | gunzip | cpio -it 2>/dev/null ;; esac
   done | grep -E "system/bin/recovery$|system/bin/fastbootd$|init.recovery.mt6765.rc|first_stage_ramdisk/fstab.mt6765")'
```

Note: `unpack_bootimg` is built into the tree at
`out/host/linux-x86/bin/unpack_bootimg` by `m bacon`; it is not a system
package. If it is missing, `m unpack_bootimg` builds just that tool.

Pass criteria:

1. `boot.img` exists and is **≤ 33,554,432 bytes** (partition limit).
2. `dtb` is 109,540 bytes with magic `1e ab b7 d7` — if this is missing the
   kernel will not boot; stop and fix, do not flash.
3. The ramdisk contains `system/bin/recovery`, `system/bin/fastbootd`,
   `init.recovery.mt6765.rc` and `first_stage_ramdisk/fstab.mt6765`.
4. `avbtool info_image --image boot.img` shows a **Hash descriptor for `boot`**
   signed with `cdbb77177f731920bbe0a0f94f84d9038ae0617d`.

If (2) or (3) fail, the usual cause is that the rsync in §3 did not happen, or
`prebuilt/dtb/` is empty — `build/make` only knows `BOARD_PREBUILT_DTBIMAGE_DIR`
and cats `*.dtb` from it into `$(PRODUCT_OUT)/dtb.img`; there is no single-file
`BOARD_PREBUILT_DTBIMAGE` variable. With an empty directory you get a boot image
with no device tree, which shows the logo and then a black screen.

Then also collect the other images that go with this build:

```bash
wsl -d Ubuntu-24.04 -e bash -lc '
  P=/hibreak-los23/out/target/product/hibreak
  D=/mnt/c/hibreak-port/artifacts
  mkdir -p $D && cp -f "$P"/{boot.img,vbmeta.img,vbmeta_system.img,super.img} $D/
  cd $D && sha256sum boot.img vbmeta.img vbmeta_system.img super.img > SHA256SUMS.PRO
  ls -l $D'
```

## 7. Flash (from this Linux host, not WSL — the USB device belongs to it)

Phone must be in **LK fastboot** (`fastboot devices` shows it, and
`fastboot getvar is-userspace` returns `no`).

```sh
cd /mnt/windows/hibreak-port/artifacts
fastboot flash boot_a  boot.img
fastboot flash vbmeta_a vbmeta.img
fastboot flash vbmeta_system_a vbmeta_system.img
fastboot reboot recovery
```

Then:

```sh
adb devices          # expect: <serial>   recovery
adb shell            # should be a root shell
```

If `adb devices` shows `unauthorized`, the recovery did not get
`ro.adb.secure=0`; rebuild with
`PRODUCT_PROPERTY_OVERRIDES += ro.adb.secure=0` in `device.mk`.

### Getting the system log once adb works

```sh
adb shell dmesg                     > /tmp/dmesg.txt
adb shell cat /proc/last_kmsg       > /tmp/last_kmsg.txt    # after a panic
adb shell ls /sys/fs/pstore/        # console-ramoops after a kernel panic
```

`/sys/fs/pstore/console-ramoops` is the one that matters: it holds the **kernel
panic from the previous failed boot** and is the fastest way to find out why the
system does not come up.

## 8. Rollback (never leave the phone without a known-good boot)

Everything is in `D:\hibreak-brom-20261208`:

```sh
fastboot flash boot_a          /mnt/backup/hibreak-brom-20261208/boot_a.bin
fastboot flash vbmeta_a        /mnt/backup/hibreak-brom-20261208/vbmeta_a.bin
fastboot flash vbmeta_system_a /mnt/backup/hibreak-brom-20261208/vbmeta_system_a.bin
```

Stock super (8.8 GB sparse, ~10 min) if the system is also wanted back:
`/mnt/backup/hibreak-brom-20261208/super.sparse.img`.

## 9. Facts learned the hard way — do not rediscover these

- **This LK has no `reboot-edl`.** Its OEM commands are `lks`, `key`,
  `off-mode-charge`, `p2u`, `usb2jtag`, `ultraflash(_en)`, `get_socid`,
  `scp_status`, `scp_log_thru_ap_uart`, `printk-ratelimit`. There is also
  **no `oem sync-firmware`** (the Pro's LK has it; ours does not), so logical
  partitions must be flashed explicitly.
- **`fastboot oem dump_pllk_log` wedges LK's fastboot channel** (device stays
  enumerated, every command times out). Clear it with a USB reset or replug.
- **fastbootd works on this device with the stock boot image** —
  `fastboot reboot fastboot`, then `is-userspace: yes`. It can flash logical
  partitions. But this build's fastbootd does **not** implement `fetch`, so
  `expdb` cannot be read that way.
- **BROM/expdb is currently unreachable**: the preloader accepts USB but answers
  `Handshake failed, retrying...` (mtkclient). Earlier the same command read
  expdb/`vbmeta_b`/`para`/super fine, so the port goes bad after repeated soft
  resets; a real power cycle usually restores it, and a `fastboot reboot` from
  fastboot can be caught by an already-polling `mtkclient`.
- **Slot selection is read from the super metadata.** Writing a `_b`-only super
  made LK report `current-slot: b`; writing the canonical (v10.2,
  `virtual_ab_device`, `_a` populated) super flipped it back to `a`. The
  canonical image is `artifacts/super.img`; `artifacts/super_b.img` is the
  wrong one and must not be flashed.
- The stock ramdisk's fstab mounts `/system` with
  `avb=vbmeta_system,logical,first_stage_mount,avb_keys=/avb/q-gsi.avbpubkey:…`,
  so **`vbmeta_system` must be the one built from the same images** (signed with
  `cdbb77…`), not the stock partition.
- `/metadata` is the **`md_udc`** partition. `fastboot -w` cannot find it; use
  `fastboot erase userdata` and `fastboot erase md_udc`.
- Keep the bootloader unlocked. Locking a custom build ends in a boot loop that
  only mtkclient can recover (upstream README says the same).
