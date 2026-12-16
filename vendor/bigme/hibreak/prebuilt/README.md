# vendor/bigme/hibreak/prebuilt

Nothing in this directory is committed. It is filled by
`tools/extract-hibreak-blobs.sh` from the 2026-12-08 BROM dump:

| File | Source | Size |
|---|---|---|
| `kernel` | `boot_a.bin`, gzip kernel at 0x800 | 12,015,940 B |
| `dtb.img` | `boot_a.bin`, DT table at 0x1670000 (magic `0xd7b7ab1e`) | 109,540 B |
| `dtbo.img` | `dtbo_a.bin` (whole partition) | 8,388,608 B |
| `vendor.img` | `super.bin`, logical partition `vendor_a` | 379,502,592 B |

`vendor.img` is the stock ext4 vendor partition with its AVB hashtree footer
intact, so `BOARD_PREBUILT_VENDORIMAGE` signs it by reuse rather than rebuilding
it. Keep it byte-identical: it is the one component we are not porting.

The stock `boot_a.bin` ramdisk is **not** copied. Stage 1 keeps the whole stock
boot image on the device, and the ramdisk carries the first-stage fstab
(`/first_stage_ramdisk/fstab.mt6765`, with `avb_keys=/avb/q-gsi.avbpubkey:
/avb/r-gsi.avbpubkey:/avb/s-gsi.avbpubkey`) and the kernel modules
(`lib/modules/modules.load`). Rebuilding it is a separate, later decision.

Sizes are the stock ones; `sha256sum -c` against `SHA256SUMS` written by the
extractor proves the copies are exact.
