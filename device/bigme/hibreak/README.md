# device/bigme/hibreak

LineageOS 23.2 (Android 16) device tree for the **original Bigme HiBreak**
(MT6765 / Helio P35, 720×1440 mono e-ink).

**Status (2026-12-16): final build runs on the phone** (slot `_b`, stock vendor
partition kept byte-identical, test-key AVB chain, SELinux enforcing). See
[`../../README.md`](../../README.md) for the overview,
[`../../docs/FINAL-BUILD-20261216.md`](../../docs/FINAL-BUILD-20261216.md) for
verified hashes and flashing, and [`../../docs/PORT-PLAN.md`](../../docs/PORT-PLAN.md)
for the measured stock layout and bring-up history.

## Using it

From the root of a LineageOS 23.2 tree:

```sh
cp -r <repo>/device/bigme/hibreak  device/bigme/
cp -r <repo>/vendor/bigme/hibreak  vendor/bigme/
<repo>/scripts/extract-hibreak-blobs.sh --out vendor/bigme/hibreak \
    --dump /path/to/brom-dump
# Extract the stock MediaTek IMS service into vendor/bigme/hibreak:
python3 device/bigme/hibreak/tools/ims/extract-ims.py \
    --stock /path/to/stock/system_ext --vendor vendor/bigme/hibreak
source build/envsetup.sh && breakfast lineage_hibreak userdebug
```

The blob extractor needs the BROM dump (`boot_a.bin`, `dtbo_a.bin`,
`super.bin`). It writes the prebuilt kernel, `dtb`, `dtbo`, stock `vendor.img`
and the AVB test key plus a `SHA256SUMS` that `--verify` re-checks.

## What is here

| Path | What |
|---|---|
| `BoardConfig.mk` | MT6765, boot-header-v2, stock partition sizes, A/B, AVB test-key chain, recovery-as-boot |
| `device.mk` | dynamic partitions, uncompressed VAB, shipping API 30, VNDK 31, 720×1440, product packages |
| `lineage_hibreak.mk` | product identity that keeps the TEE-bound `Bigme HiBreak mt6765` tuple |
| `configs/vintf/framework_compatibility_matrix.xml` | generated from the stock vendor's HALs (19 entries, all optional) |
| `configs/props/system.prop` | panel/composition/e-ink/sleep/Bluetooth/IMS properties |
| `apps/HiBreakParts/` | Lineage settings app (e-ink modes, frontlight, sleep screen, buttons, per-app modes) |
| `fonts/` | Noto Sans VF + italic VF (OFL) |
| `overlay/` | RRO overlays (frameworks, SystemUI, SettingsProvider, Telephony, etc.) |
| `sepolicy/` | XRZ e-ink, frontlight, touch, IMS and Bluetooth audio policy |
| `rootdir/etc/` | init scripts, fstab/recovery fstab, keylayouts |
| `tools/ims/extract-ims.py` | folds stock MediaTek IMS jars into the platform-signed IMS service |
| `bta/`, `debug/`, `eink/` | Bluetooth audio module, debug collector, prebuilt gray helper |

## Provenance

Structure and the Android-11-vendor bring-up recipe are adapted from
[eckelhesten/BigmeHibreakPro-LineageOS](https://github.com/eckelhesten/BigmeHibreakPro-LineageOS)
(Apache-2.0), retargeted to MT6765 with values measured from our own BROM dump.
