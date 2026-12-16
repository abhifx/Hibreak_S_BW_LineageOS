# HiBreak ROM roadmap (ideas and pending work)

## Deployment state (2026-12-15)

- Flashed `system` and `system_ext` on slot b from the synced device tree.
  Double-tap to wake now survives a reboot (`fts_gesture_mode` On at boot,
  written by init under `sysfs_hibreak_touch`).
- **Known build-graph gap:** the pre-generated ninja graph predates several
  modules/files, so some changes silently never build:
  - the NotoSans VF font modules in `device.mk` have no rules in the graph (the
    graph has zero references to them): `/system/fonts/NotoSans-VF.ttf` is
    currently a symlink to `/product/fonts/`, made at runtime, or the boot loops
    in `FontManagerService` (null Typeface -> NPE -> watchdog);
  - new sepolicy `.te` files are not compiled (rules go into `xrz.te`);
  - new SF sources are not compiled (see the `EinkPanelSignals` fold).
  Fixing it properly needs a Soong re-analysis, which OOMs the 20 GB WSL VM.
- `anti_alias` is a runtime-only knob (the driver resets it during boot).

## Pending in the current build

- Deploy the 5 clean `frameworks/base` e-ink patches (applied in the build tree,
  patches in `hbp-patches/base/`).
- Touch sepolicy for persistent double-tap wake (`sepolicy/private/touch.te`,
  `genfs_contexts`) - prepared, needs the ROM build.
- Verify the settle-repaint retry and `end_ms=300` on a fresh boot.

## Sleep / lock screen (in progress, 2026-12-15)

Done in HiBreakParts (`SleepPhotoManager`, `sleep_screen.xml`):
- carousel interval (every sleep / 15 min / 30 min / 1 h / 2 h / 4 h) instead of
  always changing on every sleep;
- quiet hours (start/end), which pause the carousel.

Still to add from the references:

From [EinkStandby](https://github.com/joemk88/EinkStandby) (Bigme standby
replacement, no root):

- "Transparent" mode: keep the last frame with an adjustable tint.
- Refresh while asleep in the vendor's "wake-up only" mode (front light off,
  touch disabled, no PIN screen).
- Notifications on the standby screen.
- Widgets on the sleep screen through a layout editor.

From [Readblio](https://github.com/hissinger/readblio) (e-ink launcher):

- Show the cover of the book currently being read on the sleep/lock screen and
  home, by watching the reading apps (notification listener / accessibility).
- Reading log: per-book time, streaks, daily goal.

## E-ink UI patch series

- `0011` (finger-on-screen signal) is already in the tree (`setEinkTouch` in
  `DisplayPolicy.java`).
- Most of the remaining series is also substantially applied (`0033`: 15 hunks,
  `0030`: 8, `0036`: 8, `0038`: 6, `0041`: 6). The remaining hunks are
  SystemUI polish that would each need a manual rebase for little gain.


## Other open items

- thermal_manager tombstone at boot (vendor binary; kernel thermal still works).
- Partial updates: the vendor always commits the full panel (see
  `EINK-SPEED-FINDINGS.md`).
- Panel vertical lines in grey modes: vendor/panel artifact.
