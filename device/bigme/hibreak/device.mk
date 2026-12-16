#
# Bigme HiBreak (original, MT6765): product configuration.
#
# Stage 1 scope is deliberately small: a plain LineageOS 23.2 system that boots
# on the stock vendor and drives the stock composer.  E-ink overlays, the
# HiBreakParts app, the SF e-ink patch series, IMS and audio plugins are all
# later phases (see PORT-PLAN.md).
#
DEVICE_PATH := device/bigme/hibreak

# 64-bit with 32-bit app support (stock abilist: arm64-v8a, armeabi-v7a, armeabi)
$(call inherit-product, $(SRC_TARGET_DIR)/product/core_64_bit.mk)

# Dynamic partitions (super)
PRODUCT_USE_DYNAMIC_PARTITIONS := true

# Virtual A/B without compression.  Same constraint as on the Pro: the stock
# vendor declares ro.virtual_ab.compression.enabled=true, but compressed VAB
# hands snapuserd over to its SELinux domain while init is still permissive, and
# this 4.19 kernel enforces from the first policy load — the first boot after an
# update then dies in first-stage init.
$(call inherit-product, $(SRC_TARGET_DIR)/product/virtual_ab_ota/launch.mk)

# Launched with an Android 11 vendor (FCM level 5, ro.board.first_api_level=30)
PRODUCT_SHIPPING_API_LEVEL := 30

# The stock vendor was built against VNDK 31: keep the matching VNDK APEX on
# system, or the vendor HALs have nothing to link against.
PRODUCT_EXTRA_VNDK_VERSIONS := 31

# Display: 720x1440 mono e-ink, portrait-native.  The vendor sets
# ro.sf.lcd_density=276 and ro.surface_flinger.primary_display_orientation=
# ORIENTATION_270, so neither is repeated here.
TARGET_SCREEN_WIDTH := 720
TARGET_SCREEN_HEIGHT := 1440

# RenderEngine: stock /vendor/build.prop sets debug.renderengine.backend=skiagl.
# Android 16 runs RenderEngine threaded and only logs that non-threaded "skiagl"
# is unsupported, while the engine still behaves as non-threaded and then never
# keeps the GPU textures of layer buffers.  skiaglthreaded is the same GL backend
# with that texture cache on.  Product props load after /vendor/build.prop.
PRODUCT_PRODUCT_PROPERTIES += \
    debug.renderengine.backend=skiaglthreaded

# Bring-up: /product/etc/build.prop loads AFTER /system_ext/etc/build.prop
# (which Lineage sets ro.adb.secure=1) and /vendor/build.prop (which stock sets
# persist.sys.usb.config=none). Keep ADB unlocked & enabled for Stage 1 bring-up;
# REVERT before shipping any release build.
ifneq (,$(filter eng userdebug,$(TARGET_BUILD_VARIANT)))
PRODUCT_PRODUCT_PROPERTIES += \
    ro.adb.secure=0 \
    persist.sys.usb.config=adb \
    service.adb.root=1
endif

# A/B update engine
PRODUCT_PACKAGES += \
    update_engine \
    update_engine_sideload \
    update_verifier \
    checkpoint_gc \
    otapreopt_script

# Bluetooth audio on the system side (bta/Android.bp): the vendor's A2DP module only works with
# MediaTek's Bluetooth stack.
PRODUCT_PACKAGES += android.hardware.audio.service.hibreak-bta

# Out-of-process GPU gray8 helper for hwcomposer.mtk_common.so (eink/Android.bp)
PRODUCT_PACKAGES += gray_helper

# E-ink system font: Noto Sans 450 (variable).  fonts.xml (frameworks/base
# e-ink patch) and the LineageOS font customization both name these files, so
# they must be in /system/fonts or the `sans-serif` family builds a null
# Typeface and system_server dies in FontManagerService (bootloop).
PRODUCT_PACKAGES += \
    NotoSans-VF.ttf \
    NotoSans-Italic-VF.ttf \
    NotoSans-VF.ttf.product \
    NotoSans-Italic-VF.ttf.product

# Device parts (front light, e-ink profiles, sleep screen corners, side key) + core RRO overlays
PRODUCT_PACKAGES += \
    HiBreakParts \
    FrameworksResHiBreak \
    SettingsProviderHiBreak \
    LineageSdkHiBreak \
    SystemUIHiBreak

# Mobile data on by default, as on stock (requires vendor/lineage patch 0002).
PRODUCT_PRODUCT_PROPERTIES += ro.com.android.mobiledata=true

# VoLTE: MediaTek's IMS service from the stock firmware.
ifeq ($(wildcard vendor/bigme/hibreak/proprietary/system_ext/priv-app/ImsService/Android.bp),)
$(error MediaTek IMS service missing from vendor/bigme/hibreak: run device/bigme/hibreak/tools/ims/extract-ims.py)
endif
PRODUCT_PACKAGES += \
    MtkImsService \
    TelephonyHiBreak \
    CarrierConfigHiBreak
PRODUCT_COPY_FILES += \
    $(DEVICE_PATH)/configs/permissions/privapp-permissions-com.mediatek.ims.xml:$(TARGET_COPY_OUT_SYSTEM_EXT)/etc/permissions/privapp-permissions-com.mediatek.ims.xml \
    $(DEVICE_PATH)/configs/sysconfig/com.mediatek.ims.config.xml:$(TARGET_COPY_OUT_SYSTEM_EXT)/etc/sysconfig/com.mediatek.ims.config.xml \
    $(DEVICE_PATH)/rootdir/etc/init.hibreak.ims.rc:$(TARGET_COPY_OUT_SYSTEM_EXT)/etc/init/init.hibreak.ims.rc

# Recovery lives in the boot ramdisk (recovery-as-boot); include fastbootd and
# recovery HALs so `adb reboot fastboot` and recovery flashing work.
PRODUCT_PACKAGES += \
    recovery \
    fastbootd \
    android.hardware.fastboot@1.1-impl-mock \
    android.hardware.boot@1.2-impl.recovery

PRODUCT_COPY_FILES += \
    $(DEVICE_PATH)/rootdir/etc/init.recovery.mt6765.rc:$(TARGET_COPY_OUT_RECOVERY)/root/init.recovery.mt6765.rc \
    $(DEVICE_PATH)/rootdir/etc/init.hibreak.eink.rc:$(TARGET_COPY_OUT_SYSTEM_EXT)/etc/init/init.hibreak.eink.rc \
    $(DEVICE_PATH)/rootdir/etc/keylayout/mtk-pmic-keys.kl:$(TARGET_COPY_OUT_SYSTEM)/usr/keylayout/mtk-pmic-keys.kl \
    $(DEVICE_PATH)/rootdir/etc/keylayout/gpio_keys.kl:$(TARGET_COPY_OUT_SYSTEM)/usr/keylayout/gpio_keys.kl \
    $(DEVICE_PATH)/rootdir/etc/keylayout/cdfinger_inputdev.kl:$(TARGET_COPY_OUT_SYSTEM)/usr/keylayout/cdfinger_inputdev.kl

AB_OTA_POSTINSTALL_CONFIG += \
    RUN_POSTINSTALL_system=true \
    POSTINSTALL_PATH_system=system/bin/otapreopt_script \
    FILESYSTEM_TYPE_system=ext4 \
    POSTINSTALL_OPTIONAL_system=true

# Bring-up log collector on debug builds (writes dmesg/logcat to /metadata/hbdebug)
ifneq (,$(filter eng userdebug,$(TARGET_BUILD_VARIANT)))
PRODUCT_PACKAGES += hbdebug.sh
endif

# Soong namespaces
PRODUCT_SOONG_NAMESPACES += \
    $(DEVICE_PATH)

# Proprietary files (prebuilt vendor image, key, and later system-side blobs)
$(call inherit-product, vendor/bigme/hibreak/hibreak-vendor.mk)
