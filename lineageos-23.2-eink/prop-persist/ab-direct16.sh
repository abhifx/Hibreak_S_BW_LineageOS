#!/system/bin/sh
# Live, reversible A/B of the two midtone quantizers (no partition write).
#
#   on  -> SF nearest-level 16-level (sd16_direct, c9c47162) + HWC direct16
#          (dccd632f, imageSmoothing bypassed): no spatial dither, no dot speckle,
#          no 41 ms HWC worker. Kindle-like text, at the cost of banding on
#          smooth photographic gradients.
#   off -> restore persisted cont_bn16 + fs16_optionA + Stucki v4 hybrid.
#
# Reboot always restores the persisted "off" state via post-props.sh.
STORE=/data/local/eink_persist
PAY="$STORE/payloads"
MNT="$STORE/mnt"

SF_DIR="$STORE/payloads_old/surfaceflinger.sd16_direct.bin"
HWC_DIR="$PAY/hwcomposer.mt6765.direct16.so"
SF_CD="$PAY/surfaceflinger.cd16.bin"
SF_DM="$PAY/surfaceflinger.hybrid_direct_motion.bin"
SF_HYB="$PAY/surfaceflinger.cont_bn16.bin"
HWC_HYB="$PAY/hwcomposer.mt6765.fs16_optionA.so"

sha_ok() { [ -f "$1" ] && [ "$(sha256sum "$1" | awk '{print $1}')" = "$2" ]; }

case "${1:-}" in
  on)
    TAG="ab_direct"
    SF_SRC="$SF_DIR"; HWC_SRC="$HWC_DIR"
    SF_SHA="c9c47162e26829d33e4c21d504b8568cf480c4865ec22098637aa5022a7057f7"
    HWC_SHA="dccd632f680b788dd0ed784afea27f573ee20f21510352205a48017165ec003c"
    LABEL="direct16 (no spatial dither)"
    ;;
  cd16)
    TAG="ab_cd16"
    SF_SRC="$SF_CD"; HWC_SRC="$HWC_DIR"
    SF_SHA="340d822cef8fb2f4d9a4834e2ecc8f009c3f1f9ce352e924744b327761ca1bcd"
    HWC_SHA="dccd632f680b788dd0ed784afea27f573ee20f21510352205a48017165ec003c"
    LABEL="clustered-dot 16-level (no isolated speckles, no banding)"
    ;;
  dm)
    TAG="ab_dm"
    SF_SRC="$SF_DM"; HWC_SRC="$HWC_HYB"
    SF_SHA="dd0d48bb919594a45a357cbf6464c5775590e8adb0c4de7c96c451a658f2b8fd"
    HWC_SHA="28dec5cd697b204f5cf7b2b9b1b30c651f3b731be3f34ba76c026a57068877d7"
    LABEL="static=Stucki FS16, motion=direct16 nearest (no speckle, 60fps)"
    ;;
  off)
    TAG="ab_hybrid"
    SF_SRC="$SF_HYB"; HWC_SRC="$HWC_HYB"
    SF_SHA="ceab2844baff9915001029a64bd14764dab65fd7c32ba3cfe6a9da212d9260eb"
    HWC_SHA="28dec5cd697b204f5cf7b2b9b1b30c651f3b731be3f34ba76c026a57068877d7"
    LABEL="hybrid Stucki + blue-noise"
    ;;
  *)
    echo "usage: $0 on|cd16|off" >&2
    exit 2
    ;;
esac

if ! sha_ok "$SF_SRC" "$SF_SHA" || ! sha_ok "$HWC_SRC" "$HWC_SHA"; then
    echo "ERROR: payload missing or SHA mismatch" >&2
    exit 1
fi

# Copy to fresh, unique filenames: the running SF / loaded HWC library are ETXTBSY.
SF_TMP="$MNT/surfaceflinger.$TAG.$$"
HWC_TMP="$MNT/hwcomposer.mt6765.so.$TAG.$$"
cp "$SF_SRC" "$SF_TMP"
chmod 755 "$SF_TMP"
chcon u:object_r:surfaceflinger_exec:s0 "$SF_TMP"
cp "$HWC_SRC" "$HWC_TMP"
chmod 644 "$HWC_TMP"
chcon u:object_r:same_process_hal_file:s0 "$HWC_TMP"

for t in /system/bin/surfaceflinger /vendor/lib64/hw/hwcomposer.mt6765.so; do
    while umount "$t" 2>/dev/null; do :; done
done
mount -o bind "$SF_TMP" /system/bin/surfaceflinger
mount -o bind "$HWC_TMP" /vendor/lib64/hw/hwcomposer.mt6765.so

if ! sha_ok /system/bin/surfaceflinger "$SF_SHA" || ! sha_ok /vendor/lib64/hw/hwcomposer.mt6765.so "$HWC_SHA"; then
    echo "ERROR: mount SHA verification failed" >&2
    exit 1
fi

# Keep the full 16-level tone/guard prop set identical between A and B.
setprop debug.sf.eink_render 3
setprop debug.sf.eink_enhance 100
setprop debug.sf.eink.white16_x1000 985
setprop debug.sf.eink.fast_greys 0
setprop debug.sf.eink.fast_full 1
setprop debug.sf.eink_kernel_dither 0
setprop debug.hwui.eink_glyphs 4
setprop vendor.xrz.hwc.image_smoothing_suppoort 1
setprop vendor.xrz.hibreak_eink_bleach 235
setprop vendor.xrz.hibreak_ime_fast 0
setprop vendor.xrz.global_refresh_mode 2147483825
echo 5 > /sys/kernel/debug/eink_debug/global_dither 2>/dev/null || true
echo "1 1" > /sys/kernel/debug/eink_debug/anti_alias 2>/dev/null || true

setprop ctl.restart vendor.hwcomposer-2-1
w=0
while [ -z "$(pidof surfaceflinger)" ] && [ "$w" -lt 20 ]; do sleep 1; w=$((w + 1)); done
sleep 3
setprop debug.sf.eink_kernel_dither 0
setprop debug.hwui.eink_glyphs 4
setprop vendor.xrz.global_refresh_mode 2147483825
setprop vendor.xrz.force_global_refresh_mode 4
service call SurfaceFlinger 1004 >/dev/null 2>&1
sleep 0.5
setprop vendor.xrz.force_global_refresh_mode -1
sleep 1
setprop vendor.xrz.global_refresh_mode 2147483825

echo "=== A/B: $LABEL ==="
echo "sf_sha=$(sha256sum /system/bin/surfaceflinger | awk '{print $1}')"
echo "hwc_sha=$(sha256sum /vendor/lib64/hw/hwcomposer.mt6765.so | awk '{print $1}')"
echo "glyphs=$(getprop debug.hwui.eink_glyphs) gd=$(cat /sys/kernel/debug/eink_debug/global_dither) mode=$(getprop vendor.xrz.global_refresh_mode)"
