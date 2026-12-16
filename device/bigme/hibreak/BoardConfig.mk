#
# Bigme HiBreak (original, MT6765 / Helio P35): 5.84" 720x1440 mono e-ink.
#
# Kernel 4.19.191, prebuilt from the stock boot_a.  The stock vendor is Android 12
# (ro.vendor.build.version.sdk=31, VNDK 31) with ro.board.first_api_level=30, so
# the system is built as "launched with an Android 11 vendor" and ships the VNDK 31
# runtime.  That is the same contract eckelhesten's hibreakpro tree uses for the
# Pro's Android 11 vendor; see PORT-PLAN.md for the full comparison.
#
# Every value below was measured from the 2026-12-08 BROM dump unless marked TODO:
#   backup/brom-20261208/gpt.txt, boot_a.bin, dtbo_a.bin, super.bin
#
DEVICE_PATH := device/bigme/hibreak
VENDOR_PATH := vendor/bigme/hibreak

# Architecture: 8x Cortex-A53.  Stock abilist is arm64-v8a, armeabi-v7a, armeabi
# and the stock vendor props say cortex-a53 for both ABIs.
TARGET_ARCH := arm64
TARGET_ARCH_VARIANT := armv8-a
TARGET_CPU_ABI := arm64-v8a
TARGET_CPU_VARIANT := cortex-a53
TARGET_CPU_VARIANT_RUNTIME := cortex-a53

TARGET_2ND_ARCH := arm
TARGET_2ND_ARCH_VARIANT := armv8-a
TARGET_2ND_CPU_ABI := armeabi-v7a
TARGET_2ND_CPU_ABI2 := armeabi
TARGET_2ND_CPU_VARIANT := cortex-a53
TARGET_2ND_CPU_VARIANT_RUNTIME := cortex-a53

# Platform
TARGET_BOARD_PLATFORM := mt6765
TARGET_BOOTLOADER_BOARD_NAME := k65v1_64_bsp
TARGET_NO_BOOTLOADER := true
TARGET_NO_RADIOIMAGE := true

# A/B + dynamic partitions.  The stock GPT also carries vendor_boot_a and
# init_boot_a, but both are entirely zero on this unit and the stock OTA payload
# never writes them: the kernel and the first-stage ramdisk live in boot_a.
AB_OTA_UPDATER := true
AB_OTA_PARTITIONS := \
    boot \
    dtbo \
    product \
    system \
    system_ext \
    vbmeta \
    vbmeta_system \
    vendor

# vbmeta_vendor is deliberately NOT built (vendor is the unsigned stock prebuilt
# and is excluded from the AVB chain; see the AVB section).  Listing it here makes
# the target_files stage assert on a missing vbmeta_vendor.img.

# Kernel: prebuilt (Bigme publishes no kernel source).
# boot_a.bin measured: header v2, page size 2048, kernel gzip at 0x800
# (12,015,940 bytes), ramdisk gzip at 0xb76800 (11,506,519 bytes), dtb table at
# 0x1670000 (109,540 bytes, DT-table magic 0xd7b7ab1e), load address 0x40080000,
# cmdline "bootopt=64S3,32N2,64N2 buildvariant=user".  BOARD_KERNEL_BASE +
# BOARD_KERNEL_OFFSET reproduces 0x40080000 exactly, as on the Pro.
TARGET_FORCE_PREBUILT_KERNEL := true
TARGET_PREBUILT_KERNEL := $(VENDOR_PATH)/prebuilt/kernel
BOARD_BOOT_HEADER_VERSION := 2
# build/make does not derive --header_version or load offsets from BOARD_* for
# the Makefile boot/recovery path; it passes BOARD_MKBOOTIMG_ARGS verbatim, and
# BOARD_RECOVERY_MKBOOTIMG_ARGS defaults to it (build/make/core/Makefile:2756).
# Without --header_version boot.img is header v0 and mkbootimg silently ignores
# --dtb.  Without the measured stock load offsets, mkbootimg defaults ramdisk to
# 0x41078000 and dtb to 0x41f78000, overlapping kernel decompression / LK mblock
# reservations instead of stock's 0x51b00000 and 0x47880000.
BOARD_KERNEL_BASE := 0x40078000
BOARD_KERNEL_OFFSET := 0x00008000
BOARD_RAMDISK_OFFSET := 0x11a88000
BOARD_KERNEL_TAGS_OFFSET := 0x07808000
BOARD_DTB_OFFSET := 0x07808000
BOARD_KERNEL_PAGESIZE := 2048
BOARD_KERNEL_CMDLINE := bootopt=64S3,32N2,64N2
BOARD_MKBOOTIMG_ARGS += --header_version $(BOARD_BOOT_HEADER_VERSION)
BOARD_MKBOOTIMG_ARGS += --kernel_offset $(BOARD_KERNEL_OFFSET)
BOARD_MKBOOTIMG_ARGS += --ramdisk_offset $(BOARD_RAMDISK_OFFSET)
BOARD_MKBOOTIMG_ARGS += --tags_offset $(BOARD_KERNEL_TAGS_OFFSET)
BOARD_MKBOOTIMG_ARGS += --dtb_offset $(BOARD_DTB_OFFSET)
# The stock ramdisk is gzip, not LZ4 (kernel has CONFIG_RD_GZIP).
BOARD_RAMDISK_USE_LZ4 := false

# The boot image must carry the stock DT table now that it is rebuilt: the
# kernel is the prebuilt stock one and has no appended DTB.  dtb.img is the DT
# table taken from boot_a.bin (magic 0xd7b7ab1e, 109,540 B) by
# tools/extract-hibreak-blobs.sh.
#
# build/make only understands BOARD_PREBUILT_DTBIMAGE_DIR:
#   cat $(BOARD_PREBUILT_DTBIMAGE_DIR)/*.dtb > $(PRODUCT_OUT)/dtb.img
# and that file is what mkbootimg gets as --dtb.  There is no single-file
# BOARD_PREBUILT_DTBIMAGE variable (checked against build/make/core/Makefile;
# only BOARD_PREBUILT_DTBIMAGE_DIR exists), so the extractor also drops the DT
# table into prebuilt/dtb/ as one .dtb file, and cat of one file reproduces the
# stock bytes exactly.
BOARD_INCLUDE_DTB_IN_BOOTIMG := true
BOARD_PREBUILT_DTBIMAGE_DIR := $(VENDOR_PATH)/prebuilt/dtb

# Partitions (sizes and offsets from the stock GPT: backup/brom-20261208/gpt.txt)
BOARD_BOOTIMAGE_PARTITION_SIZE := 33554432
BOARD_DTBOIMG_PARTITION_SIZE := 8388608

# Prebuilt stock dtbo: there is no dtbo source for this SoC, and the target_files
# step asserts on a missing dtbo.img.  The extractor puts the stock partition here.
BOARD_PREBUILT_DTBOIMAGE := $(VENDOR_PATH)/prebuilt/dtbo.img

BOARD_SUPER_PARTITION_SIZE := 12884901888
BOARD_SUPER_PARTITION_GROUPS := main
# group main_a maximum_size in the stock lp metadata: 12882804736 (12 GiB - 2 MiB)
BOARD_MAIN_SIZE := 12882804736
BOARD_MAIN_PARTITION_LIST := system system_ext product vendor

BOARD_SYSTEMIMAGE_FILE_SYSTEM_TYPE := ext4
BOARD_SYSTEM_EXTIMAGE_FILE_SYSTEM_TYPE := ext4
BOARD_PRODUCTIMAGE_FILE_SYSTEM_TYPE := ext4
BOARD_VENDORIMAGE_FILE_SYSTEM_TYPE := ext4
BOARD_USERDATAIMAGE_FILE_SYSTEM_TYPE := ext4
TARGET_COPY_OUT_SYSTEM_EXT := system_ext
TARGET_COPY_OUT_PRODUCT := product
TARGET_COPY_OUT_VENDOR := vendor
TARGET_USERIMAGES_USE_EXT4 := true

# /metadata (md_udc in fstab): first-stage init moves /metadata into
# /system/metadata during SwitchRoot(), so system.img must include /metadata.
BOARD_USES_METADATA_PARTITION := true

# Stock vendor, byte-identical to vendor_a in super.
BOARD_PREBUILT_VENDORIMAGE := $(VENDOR_PATH)/prebuilt/vendor.img

# There is no separate recovery partition (TARGET_NO_RECOVERY), but the boot
# image carries the recovery ramdisk, exactly as the stock one does: the dumped
# boot_a.bin contains system/bin/recovery, system/bin/fastbootd and
# init.recovery.mt6765.rc next to the normal init.
#
# This is what gives a debug channel when the system does not boot: LineageOS
# recovery runs adbd. Without it every failure is blind (no adb, no logcat, no
# dmesg) and expdb over BROM is the only source. See
# eckelhesten/BigmeHibreakPro-LineageOS: BOARD_USES_RECOVERY_AS_BOOT + fastbootd
# in boot.img is how that port is flashed and debugged.
TARGET_NO_RECOVERY := true
BOARD_USES_RECOVERY_AS_BOOT := true
TARGET_RECOVERY_FSTAB := $(DEVICE_PATH)/rootdir/etc/fstab.mt6765
TARGET_RECOVERY_PIXEL_FORMAT := RGBX_8888
TARGET_RECOVERY_DEFAULT_ROTATION := ROTATION_LEFT

# AVB.  The stock LK only accepts RSA-2048 keys, and this unit already boots
# images signed with the AOSP testkey (cdbb77.., gsi/avbtestkey_rsa2048.pem), so
# the whole chain uses that key for now.  Stock vbmeta_a/vbmeta_system_a/
# vbmeta_vendor_a are all algorithm 1 (SHA256_RSA2048), 520-byte public key,
# rollback index 0, flags 0.
BOARD_AVB_ENABLE := true
BOARD_AVB_ALGORITHM := SHA256_RSA2048
BOARD_AVB_KEY_PATH := $(VENDOR_PATH)/keys/avb_testkey_rsa2048.pem
BOARD_AVB_ROLLBACK_INDEX := 0
BOARD_AVB_ROLLBACK_INDEX_LOCATION := 0
BOARD_AVB_VBMETA_SYSTEM := system system_ext product
BOARD_AVB_VBMETA_SYSTEM_KEY_PATH := $(VENDOR_PATH)/keys/avb_testkey_rsa2048.pem
BOARD_AVB_VBMETA_SYSTEM_ALGORITHM := SHA256_RSA2048
BOARD_AVB_VBMETA_SYSTEM_ROLLBACK_INDEX := 0
BOARD_AVB_VBMETA_SYSTEM_ROLLBACK_INDEX_LOCATION := 1

# vendor is deliberately NOT in the AVB chain.  BOARD_PREBUILT_VENDORIMAGE is the
# stock ext4 partition with no hashtree footer (stock keeps vendor's hashtree in a
# prebuilt vbmeta_vendor instead), so `avbtool --include_descriptors_from_image
# vendor.img` has nothing to read and fails the build.
# We flash with the root vbmeta at flags=3 (verification disabled), which is how
# the TD GSI already boots on this device, so vendor is not verified at boot.
# If verified boot is ever wanted, pre-sign the prebuilt once:
#   avbtool add_hashtree_footer --image vendor.img --partition_name vendor \
#       --partition_size 379502592 --key avb_testkey_rsa2048.pem
# and re-enable the three lines below.
#BOARD_AVB_VBMETA_VENDOR := vendor
#BOARD_AVB_VBMETA_VENDOR_KEY_PATH := $(VENDOR_PATH)/keys/avb_testkey_rsa2048.pem
#BOARD_AVB_VBMETA_VENDOR_ALGORITHM := SHA256_RSA2048
#BOARD_AVB_VBMETA_VENDOR_ROLLBACK_INDEX := 0
#BOARD_AVB_VBMETA_VENDOR_ROLLBACK_INDEX_LOCATION := 2

# Vendor is FCM level 5 (Android 11): /vendor/etc/vintf/manifest.xml says
# target-level="5", so the framework must ship a level-5 compatibility matrix.
BOARD_SHIPPING_API_LEVEL := 30
DEVICE_FRAMEWORK_COMPATIBILITY_MATRIX_FILE += $(DEVICE_PATH)/configs/vintf/framework_compatibility_matrix.xml

# Lineage's soong kernel-header generators (vendor/lineage/build/soong/Android.bp)
# reference $(TARGET_KERNEL_PLATFORM_TARGET) inside a cmd.  Leave it EMPTY: a
# non-empty value makes build/tasks/kernel.mk demand an external kernel source
# tree ("NO KERNEL").  With LINEAGE_BUILD set, BoardConfigSoong.mk still exports
# the variable (empty), which is what soong needs to resolve the cmd.
#
# KERNEL_BUILD_OUT_PREFIX is forced non-empty in
# vendor/lineage/config/BoardConfigKernel.mk for the same reason.

# Properties
TARGET_SYSTEM_PROP += $(DEVICE_PATH)/configs/props/system.prop

# SELinux: recovery block-device file_contexts (normal Android boot uses
# prebuilt stock vendor.img's vendor_file_contexts; without this,
# recovery/root/vendor_file_contexts lacks /dev/block/by-name/* labels and
# enforcing SELinux blocks fastbootd/recovery from seeing partitions).
BOARD_VENDOR_SEPOLICY_DIRS += $(DEVICE_PATH)/sepolicy/vendor

# Debug builds only: bring-up log collector policy (writes dmesg/logcat to
# /metadata/hbdebug starting on post-fs; never included on user builds).
ifneq (,$(filter eng userdebug,$(TARGET_BUILD_VARIANT)))
SYSTEM_EXT_PRIVATE_SEPOLICY_DIRS += $(DEVICE_PATH)/sepolicy/debug
endif

# xrz e-ink types, frontlight, and SF EinkMotion property access
SYSTEM_EXT_PRIVATE_SEPOLICY_DIRS += $(DEVICE_PATH)/sepolicy/private

# Inherit proprietary-side board config
-include $(VENDOR_PATH)/BoardConfigVendor.mk
