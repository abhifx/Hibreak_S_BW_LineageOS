# HiBreak S speaker crackle fix (MTK HAL PlaybackACF)

At maximum media volume the HiBreak S speaker crossed/distorted ("crackled") on
loud, bass-heavy content. The cause was low-frequency energy overdriving the
speaker/amplifier: the stock `PlaybackACF` entry for `Default/Music/Speaker`
(param_id 2) had no high-pass filter, while the codec `Lineout_PGA` was at +8 dB
and the DRC limiter was disabled.

## Fix

`PlaybackACF_AudioParam.xml` is the stock
`/vendor/etc/audio_param/PlaybackACF_AudioParam.xml` with one change in
`ParamUnit param_id="2"` (`Scene=Default, Volume type=Music, Profile=Speaker`):

```
bes_loudness_L_hpf_fc    = 0xC8   (200 Hz)
bes_loudness_L_hpf_order = 0x2    (2nd-order IIR)
```

Both were `0x0` (off) in the stock file. The MTK audio HAL reads overrides from
`/data/vendor/audiohal/audio_param/`, which survives normal reboots and is
hot-reloaded by `AudioParamParser-vnd` when the file changes.

SHA-256 of `PlaybackACF_AudioParam.xml`:
`c221188a91d87fe60cd7d2bc2dfbe00cea2a1c236c606334dfdd4e3820adbeff`

## Install / persistence

The boot script `../eink-runtime/prop-persist/post-props.sh` installs a copy
from `/data/local/eink_persist/audio/PlaybackACF_AudioParam.xml` on every boot
(only copying if the destination differs), with:

```sh
mkdir -p /data/vendor/audiohal/audio_param
cp PlaybackACF_AudioParam.xml /data/vendor/audiohal/audio_param/PlaybackACF_AudioParam.xml
chown audioserver:audio /data/vendor/audiohal/audio_param/PlaybackACF_AudioParam.xml
chmod 600 /data/vendor/audiohal/audio_param/PlaybackACF_AudioParam.xml
chcon u:object_r:mtk_audiohal_data_file:s0 /data/vendor/audiohal/audio_param/PlaybackACF_AudioParam.xml
```

A fresh playback session is needed after reloading so the new ACF is picked up
(`am force-stop com.metrolist.music` then restart the player). AudioFX is left
enabled with its normal preset; the equalizer was not the cause.

## Uninstall

```sh
rm -f /data/vendor/audiohal/audio_param/PlaybackACF_AudioParam.xml
```

Then restart playback (or reboot) to return to the stock speaker tuning.
