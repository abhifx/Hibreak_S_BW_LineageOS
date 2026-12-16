#
# Bigme HiBreak (original, MT6765): proprietary files.
#
# The vendor partition itself is prebuilt (see prebuilt/README.md and
# tools/extract-hibreak-blobs.sh); it is not assembled from individual blobs.
#
# TODO (phase 2+): system/system_ext blobs the stock vendor expects to find on
# the system side — the MediaTek IMS service, the BTA audio module, and the
# vendor EEGL/gralloc shims.  Each one becomes a module here, as the hibreakpro
# tree does with vendor/bigme/hibreakpro/proprietary.
#
