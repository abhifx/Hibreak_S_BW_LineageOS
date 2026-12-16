#
# LineageOS product for the Bigme HiBreak (original, MT6765).
#
# Bring-up notes:
#  - LineageOS sets PRODUCT_NOT_DEBUGGABLE_IN_USERDEBUG in config/common.mk, which
#    makes adbd refuse every service.  The hibreakpro tree adds an opt-out in
#    patches/vendor/lineage (LINEAGE_DEBUGGABLE_USERDEBUG := true).  That patch is
#    NOT applied here yet, so before flashing a userdebug image check
#    ro.debuggable in it (PORT-PLAN.md, gate 3) — the 2026-12-07 attempt was blind
#    because the image shipped ro.debuggable=0.
#
$(call inherit-product, $(SRC_TARGET_DIR)/product/full_base_telephony.mk)
$(call inherit-product, device/bigme/hibreak/device.mk)
$(call inherit-product, vendor/lineage/config/common_full_phone.mk)

PRODUCT_NAME := lineage_hibreak
PRODUCT_DEVICE := hibreak
PRODUCT_BRAND := Bigme

# Keep ro.debuggable=1 on userdebug builds.  Lineage's config/common.mk sets
# PRODUCT_NOT_DEBUGGABLE_IN_USERDEBUG unless this is true *before* it is
# inherited (patches/vendor__lineage/0001).  Without it adbd refuses every
# service, which is what made the 2026-12-07 attempt undebuggable.
LINEAGE_DEBUGGABLE_USERDEBUG := true

# Must keep the stock "<manufacturer> <model> <platform>" identity: the vendor
# TEE (keymaster 4.1, Microtrust) reports "not verified" for anything else, and
# then /data cannot be encrypted.  Stock vendor props: brand=Bigme, model=HiBreak,
# name=HiBreak, device=Smartphone, board.platform=mt6765.
PRODUCT_MODEL := HiBreak
PRODUCT_MANUFACTURER := Bigme

PRODUCT_GMS_CLIENTID_BASE := android-bigme

# Keep the stock identity for apps and services that key on it.  Stock system
# fingerprint (from vbmeta_system_a's build properties):
#   Bigme/HiBreak_EEA/Smartphone:14/UP1A.231005.007/1756900001:user/dev-keys
# Stock vendor fingerprint (from vbmeta_vendor_a):
#   Bigme/HiBreak/Smartphone:12/SP1A.210812.016/1756900001:user/release-keys
PRODUCT_BUILD_PROP_OVERRIDES += \
    BuildDesc="HiBreak_EEA-user 14 UP1A.231005.007 1756900001 release-keys" \
    DeviceProduct=HiBreak_EEA \
    DeviceName=Smartphone

BUILD_FINGERPRINT := Bigme/HiBreak_EEA/Smartphone:14/UP1A.231005.007/1756900001:user/release-keys
