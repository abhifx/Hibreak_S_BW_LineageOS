param(
    [string]$Serial = $env:ANDROID_SERIAL,
    [switch]$Reboot
)

$ErrorActionPreference = "Stop"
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

& adb @adbArgs remount | Out-Null
Invoke-Adb shell 'if [ -f /data/local/eink_persist/hbdebug.sh.orig ]; then cp /data/local/eink_persist/hbdebug.sh.orig /system_ext/bin/hbdebug.sh && chmod 755 /system_ext/bin/hbdebug.sh && chcon u:object_r:hbdebug_exec:s0 /system_ext/bin/hbdebug.sh; fi'
Invoke-Adb shell 'for p in system vendor product; do if [ -d /mnt/scratch/overlay/$p ]; then rm -rf /mnt/scratch/overlay/$p.disabled; mv /mnt/scratch/overlay/$p /mnt/scratch/overlay/$p.disabled; fi; done'
Invoke-Adb shell "rm -rf /data/local/eink_persist"

if ($Reboot) {
    Invoke-Adb reboot
} else {
    Write-Host "Reverted to stock hbdebug.sh and removed /data/local/eink_persist. Reboot to restore stock boot props."
}
