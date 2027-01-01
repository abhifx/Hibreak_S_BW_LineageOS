param(
    [string]$Serial = $env:ANDROID_SERIAL,
    [switch]$Reboot
)

$ErrorActionPreference = "Stop"
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$adbArgs = if ($Serial) { @("-s", $Serial) } else { @() }

function Invoke-Adb {
    param([Parameter(ValueFromRemainingArguments = $true)][string[]]$Args)
    & adb @adbArgs @Args
    if ($LASTEXITCODE -ne 0) {
        throw "adb $($Args -join ' ') failed with exit code $LASTEXITCODE"
    }
}

& adb @adbArgs root | Out-Null
Invoke-Adb wait-for-device
$uid = (& adb @adbArgs shell id -u).Trim()
if ($uid -ne "0") { throw "adb root required (got uid=$uid)" }

Invoke-Adb shell "mkdir -p /data/local/eink_persist && chmod 700 /data/local/eink_persist"
foreach ($f in @("early-props.sh", "post-props.sh", "gamma-watch.sh", "hbdebug.sh.orig", "hbdebug.sh.patched")) {
    $localPath = Join-Path $here $f
    Invoke-Adb push $localPath "/data/local/eink_persist/$f" | Out-Null
    Invoke-Adb shell "tr -d '\r' < /data/local/eink_persist/$f > /data/local/eink_persist/$f.tmp && mv /data/local/eink_persist/$f.tmp /data/local/eink_persist/$f"
}
Invoke-Adb shell "chmod 755 /data/local/eink_persist/early-props.sh /data/local/eink_persist/post-props.sh /data/local/eink_persist/gamma-watch.sh /data/local/eink_persist/hbdebug.sh.patched && chmod 644 /data/local/eink_persist/hbdebug.sh.orig"

& adb @adbArgs remount | Out-Null
Invoke-Adb shell "cp /data/local/eink_persist/hbdebug.sh.patched /system_ext/bin/hbdebug.sh && chmod 755 /system_ext/bin/hbdebug.sh && chcon u:object_r:hbdebug_exec:s0 /system_ext/bin/hbdebug.sh"

# CRITICAL: keep overlayfs ONLY for /system_ext so /system/build.prop remains readable at boot.
Invoke-Adb shell 'for p in system vendor product; do if [ -d /mnt/scratch/overlay/$p ]; then rm -rf /mnt/scratch/overlay/$p.disabled; mv /mnt/scratch/overlay/$p /mnt/scratch/overlay/$p.disabled; fi; done'

Write-Host "Overlay state:"
Invoke-Adb shell "ls -la /mnt/scratch/overlay"

if ($Reboot) {
    Invoke-Adb reboot
} else {
    Write-Host "Installed. Reboot to activate (or pass -Reboot)."
}
