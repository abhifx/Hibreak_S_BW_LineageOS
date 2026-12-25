# HiBreak S grayscale patch — persistent boot deployment

Runtime snapshot: `../hwc-fs16/`. Build/copy the three patched binaries into this
directory first with `../rebuild/make-binaries.sh STOCK_DIR .`.

The patch itself is three tmpfs bind mounts (HWC, libimage_process, SF) plus
runtime properties and the gamma watcher. This directory makes it return
automatically after every reboot on the LineageOS 23.2 userdebug device build,
without flashing or rebuilding any partition image.

## How persistence works

On this userdebug build `adb remount` uses an **overlayfs** whose upperdir lives
on the persistent 12 GB `scratch` partition (`/mnt/scratch/overlay`, mounted at
boot). The built-in root `hbdebug` service (`/system_ext/bin/hbdebug.sh`, label
`hbdebug_exec`, domain `hbdebug` permissive) runs at `on post-fs`.

1. `install.sh` pushes the payloads/scripts to `/data/local/hwc_fs16/`.
2. It installs `hbdebug.sh.patched` over `/system_ext/bin/hbdebug.sh` in the
   overlayfs upperdir (persists across reboot). Important: only the
   `/system_ext` overlay is kept. Empty overlays for `/system`, `/vendor` and
   `/product` (created by `adb remount`) are moved to `*.disabled`, because an
   overlay on `/system` makes init's `overlay_remounter` domain fail to read
   `/system/build.prop` (unlabeled), dropping device props such as
   `debug.sf.force_client_composition=1` and freezing HWC on the boot logo.
3. At boot the patched `hbdebug.sh` waits for `/data` to be available, runs
   `boot-apply.sh` synchronously (creates tmpfs dirs, copies the three patched
   files, sets their SELinux labels, bind-mounts them before the composer and
   SurfaceFlinger start), and launches `boot-post.sh` in the `su` domain.
4. After `sys.boot_completed=1`, `boot-post.sh` sets the runtime props that
   `init.hibreak.eink.rc` otherwise overwrites (`image_smoothing_suppoort=1`,
   `eink_render=3`, `enhance=100`, `fs_gamma_x100=100`, `gamma16_x100=100`,
   `kernel_dither=1`, output window `0/1000`), writes panel `anti_alias 1 1`,
   starts `gamma-watch.sh`, preserves the saved speed mode (Fast 178 /
   Extreme 179 / Regal 180 / Hyper 183 / A2 16 / HD sleep 177 / CLEAN 176 /
   HD 256 2147483825, defaulting to Regal 180), then forces one full GC16
   clean frame (`force_global_refresh_mode=4` + SF repaint transaction 1004).
5. `hbdebug.sh` keeps the service alive with an idle loop so the watcher stays
   in its cgroup for the whole uptime.

The advanced speed setting `hibreak_eink_speed_mode` is stored in the normal
Settings database by `install.sh` (default `regal`) and survives reboots. The
HWC gate accepts `b1..b4` plus `mode 4`, so Regal, HD 256, Fast and Extreme all
use the serpentine FS16 pass and pass kernel dither type 5 ("no dither");
Hyper/A2 remain outside the gate.

## Install / uninstall

```sh
ANDROID_SERIAL=B531D1W2GFSA006000183 ./install.sh
# then reboot (or ./install.sh --reboot)
```

Verify after reboot:

```sh
adb shell 'mount | grep -E "surfaceflinger|hwcomposer.mt6765|libimage_process"'
adb shell 'sha256sum /system/bin/surfaceflinger /vendor/lib64/hw/hwcomposer.mt6765.so /vendor/lib64/libimage_process.so'
adb shell 'getprop debug.sf.eink_render; getprop debug.sf.eink.gamma16_x100; getprop vendor.xrz.hwc.image_smoothing_suppoort'
```

Expected hashes:

- `surfaceflinger.fs16.bin` — `6141cfefad587e9484c9d39dbcf92aee44e69c9cb3a722585d4de3acd9483996`
- `hwcomposer.mt6765.fs16.so` — `70a584f339a726b291c20024331b9efbf01473ba8ee4b04156bcf1dbab1174ef`
- `libimage_process.coldither.so` — `f546c1868d97cbe42b4cadd131fb2289be77af2c989427fbef851e6ed67d9f95`
- patched `hbdebug.sh` — `7dd2e63b2dd2a78feeb09a104deeedde61a0124e334f1c9f395f5014cba1601d`

Logs: `/data/local/hwc_fs16/boot-apply.log` and `boot-post.log`.

Uninstall (restores the original `hbdebug.sh` via overlayfs, removes the store
and runtime mounts; reboot returns to stock):

```sh
ANDROID_SERIAL=B531D1W2GFSA006000183 ./uninstall.sh
adb reboot
```

If the device ever needs a direct rollback without adb, booting with the stock
system (or flashing the stock `boot`/`vendor` etc.) works because the overlay
only lives on the scratch partition (`/mnt/scratch`).
