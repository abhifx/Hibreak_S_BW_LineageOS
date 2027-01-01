# HiBreak S (LineageOS 23.2) — Persistent e-ink boot tuning

This directory persists the complete verified e-ink pipeline on the device build:
three reversible tmpfs bind mounts plus the runtime e-ink properties. No
partition image is written; a normal reboot without the bind mounts returns to
the stock binaries (rollback path). See `../CURRENT-2027-01-01.md` for the full
verified state, measurements and hashes.

## What it persists

**Payloads** (expected in `/data/local/eink_persist/payloads/`; `post-props.sh`
verifies each SHA-256 before mounting and skips the mounts on mismatch):

| file | SHA-256 |
|---|---|
| `surfaceflinger.sf16_cont_only_syncprop.bin` | `817620e4641527c173b8c63206dfbf3568082d7ea5dcf3cc7c1b9d69acf528f2` |
| `hwcomposer.mt6765.fs16_optionA.so` | `28dec5cd697b204f5cf7b2b9b1b30c651f3b731be3f34ba76c026a57068877d7` |
| `libimage_process.coldither_v3.so` | `f561c4393b8193e6d8eb40b93d221e11bb94c3a7e2e0ffaf86d3b56422660b0a` |

The payloads are generated locally from stock device files; they are not
committed here. The overlays are described in `../hwc-fs16/README.md` and
`../CURRENT-2027-01-01.md`.

**Boot flow:**

1. **Early boot (`on post-fs`, before `surfaceflinger` and `zygote` start):**
   `hbdebug.sh.patched` (installed over `/system_ext/bin/hbdebug.sh` via the
   `/system_ext` overlay) sets `debug.sf.eink_motion=1`,
   `debug.sf.eink_motion.mode=183` (Hyper `0x11` during motion, settle back to
   `0xb0` 300 ms after motion stops), `frames=2`, `end_ms=300`,
   `clean_hold_ms=300`, `reading_bars=0`, `debug.hwui.eink_glyphs=0`, then runs
   `early-props.sh` (the same motion props plus `hibreak_motion_fast=1`,
   `hibreak_ime_fast=0`) and launches `post-props.sh` in the `su` domain.
2. **Post-boot (`sys.boot_completed=1`):** `post-props.sh`:
   - verifies the three payload hashes and bind-mounts them over
     `/system/bin/surfaceflinger`, `/vendor/lib64/hw/hwcomposer.mt6765.so` and
     `/vendor/lib64/libimage_process.so` from a `suid` tmpfs (so SF can keep its
     SELinux domain transition);
   - sets the winning props:
     `debug.sf.eink_render=3`, `debug.sf.eink_enhance=100`,
     `debug.sf.eink.fs_gamma_x100=100`, `debug.sf.eink.gamma16_x100=100`,
     `debug.sf.eink.gamma_x100=100`, `debug.sf.eink.white16_x1000=985`,
     `debug.sf.eink.fast_greys=1`, `debug.sf.eink.fast_full=1`, `vendor.xrz.hibreak_eink_bleach=235`,
     `debug.sf.eink.contour=0`, `debug.hwui.eink_glyphs=0`,
     `vendor.xrz.hwc.image_smoothing_suppoort=1`,
     `debug.sf.eink_sleep.mode=177`, `debug.sf.eink_sleep.clean=4`,
     `debug.sf.eink_sleep.wake_mode=4`,
     `debug.sf.eink_kernel_dither=0` (`global_dither=5`),
     `vendor.xrz.auto_clean_enabled=1`, and `vendor.xrz.global_refresh_mode=2147483825`
     (HD 256 resting mode, re-applied after the boot GC16 kick);
   - restarts `vendor.hwcomposer-2-1`, waits for SurfaceFlinger, then re-asserts
     `white16_x1000=985`, `fast_greys=1`, `kernel_dither=0` and
     `hibreak_eink_bleach=235` (SurfaceFlinger's startup resets bleach to 255);
   - installs the speaker high-pass override
     `/data/vendor/audiohal/audio_param/PlaybackACF_AudioParam.xml` from
     `/data/local/eink_persist/audio/PlaybackACF_AudioParam.xml` (see
     `../audio-runtime/README.md`);
   - writes `anti_alias=1 1`, forces `global_dither=5` / `clean_a2=1`, disables
     the FocalTech double-tap gesture, starts `gamma-watch.sh`, and triggers one
     forced GC16 clean frame (`force_global_refresh_mode=4` + SF transaction
     1004) to clear boot ghosting;
   - keeps `vendor.xrz.hibreak_ime_fast=0` (stale SF IME-visible state otherwise
     holds EinkMotion in Hyper 183 on static text fields; fixed in source too);
   - sets `persist.vendor.debug.hwc.log=I` (verbose smoothing logs are only for
     auditing and add overhead).
3. **`gamma-watch.sh`** (0.5 s loop) keeps `gamma16_x100` mode-aware and guards
   `hibreak_eink_bleach=235`, `white16_x1000=985`, `kernel_dither=0`,
   `hibreak_ime_fast=0` against resets. Once the settings provider answers it
   sets `hibreak_home_refresh=0` (the current HiBreakParts APK's home
   `fullRefresh()` can capture the transient Hyper 183 fast mode as `prevMode`
   and restore it as the resting mode; fixed in source). It also detects a
   static poisoned Hyper 183 (no touch, no kernel `update image` for >1.2 s),
   resolves the current app's logical mode (same priority as `EinkPolicy`) and
   forces a golden GC16 repaint; repairs are logged in
   `/data/local/eink_persist/gamma-watch.log`.
4. `hbdebug.sh.patched` keeps the service alive so the watcher stays in its
   cgroup for the whole uptime.

Why these values:

- **Pipeline split:** active motion (Hyper `0xb7`/`0x11`) uses SF Shader 2
  continuous luma with `debug.sf.eink.fast_greys=1` into the kernel's 16-level
  waveform (4-bit fast motion; HWC smoothing remains disabled for motion).
  Settle/clean/quality modes (`0xb0`, `0xb1`/`0x84`, `0xb4`, `0x4`) use SF
  Shader 2 (continuous luma, white16 shoulder clip, black toe) + HWC
  `coldither_v3` full-frame tiled serpentine Floyd-Steinberg to 16 levels (no
  strip seams, no threshold jitter, pure-black/white endpoint lock) + kernel
  `global_dither=5` (no kernel dither). Raw A2 (`0x10`) stays on the 1-bit
  Shader 1 path.
- **`white16_x1000=985`:** measured on the HD highlight ramp: gray 252
  (`#FCFCFC`) and above clip to pure white, 251 stays FS16-dithered
  (79% 255 / 21% 238), and photo highlights below 252 keep detail. 905/910
  clipped everything above ~231/232 and is rejected.
- **`kernel_dither=0` (`global_dither=5`):** required. With `global_dither=0`
  the kernel's GC16-clean-after-fast path re-dithers the settle frame to 1-bit
  (`0/240`) even though HWC requests `dither=5`.
- **`auto_clean_enabled=1`:** stock automatic fast-mode ghosting cleanup
  (`clean_a2=1`); EinkMotion still settles `b0` after motion.

## Install / Revert

`install.sh` / `install.ps1` push `early-props.sh`, `post-props.sh`,
`gamma-watch.sh`, `hbdebug.sh.orig` and `hbdebug.sh.patched` and install the
`/system_ext` overlay. They do **not** push the payload binaries; copy the three
payloads above into `/data/local/eink_persist/payloads/` first (the SHA check
skips the bind mounts if they are missing or stale, leaving only props).

Windows PowerShell:

```powershell
.\install.ps1 -Serial B531D1W2GFSA006000183 -Reboot
# Revert to stock: .\uninstall.ps1 -Serial B531D1W2GFSA006000183 -Reboot
```

Linux/macOS:

```sh
ANDROID_SERIAL=B531D1W2GFSA006000183 ./install.sh --reboot
# Revert to stock: ANDROID_SERIAL=B531D1W2GFSA006000183 ./uninstall.sh --reboot
```

## OverlayFS safety note

`adb remount` creates overlayfs upperdirs under `/mnt/scratch/overlay/{system,system_ext,vendor,product}`.
Both installers keep **only** `/mnt/scratch/overlay/system_ext` active and move
`system`, `vendor`, and `product` to `*.disabled`, because an overlay on `/system`
causes `overlay_remounter` to miss `/system/build.prop` props on boot.

Logs on device: `/data/local/eink_persist/early.log` and `/data/local/eink_persist/post.log`.
