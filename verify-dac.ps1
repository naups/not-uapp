# verify-dac.ps1 - Live USB DAC, Samsung Everyday Speaker/BT DSP & AudioFlinger Verification
[CmdletBinding(DefaultParameterSetName = 'Audit')]
param (
    [string]$AdbDevice = "",
    [Parameter(ParameterSetName = 'FixDsp')][switch]$FixDsp,
    [Parameter(ParameterSetName = 'RestoreEveryday')][Alias("RestoreSpeaker")][switch]$RestoreEveryday,
    [Parameter(ParameterSetName = 'Rollback')][switch]$Rollback
)

$ErrorActionPreference = "Stop"

$SA_URI = "content://com.sec.android.app.soundalive.compatibility.SAContentProvider"
$ADAPT_URI = "content://com.sec.hearingadjust.compatibility.AdaptSoundProvider"

function Invoke-Adb {
    param(
        [Parameter(Mandatory = $true)][string[]]$CommandArgs,
        [switch]$AllowFailure
    )
    $prevEap = $ErrorActionPreference
    try {
        $ErrorActionPreference = "Continue"
        $out = & adb @CommandArgs 2>&1
        $rc = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prevEap
    }
    if (-not $AllowFailure -and $rc -ne 0) {
        $text = ($out | Out-String).Trim()
        throw "adb $($CommandArgs -join ' ') failed (exit $rc): $text"
    }
    return $out
}

function Invoke-AdbShell {
    param(
        [Parameter(Mandatory = $true)][string]$Command,
        [switch]$AllowFailure
    )
    return Invoke-Adb -CommandArgs @("-s", $AdbDevice, "shell", $Command) -AllowFailure:$AllowFailure
}

function Prewarm-Providers {
    Invoke-AdbShell "content query --uri $SA_URI --projection EQUALIZER_PRESET_INDEX >/dev/null 2>&1; content query --uri $ADAPT_URI --projection ADAPT_SOUND_SWITCH >/dev/null 2>&1" -AllowFailure | Out-Null
    Start-Sleep -Milliseconds 500
}

function Query-AllProviders {
    $cmd = "pm list packages -e com.sec.android.app.soundalive; for k in DOLBY_ATMOS_LEVEL EQUALIZER_PRESET_INDEX VOLUME_NORMALIZATION_EFFECT K2HD_EFFECT SOUND_ALIVE_EFFECT CONCERT_HALL_EFFECT VOICE_BOOST_EFFECT SPATIAL_AUDIO; do echo SA:`${k}=`$(content query --uri $SA_URI --projection `$k); done; echo ADAPT:`$(content query --uri $ADAPT_URI --projection ADAPT_SOUND_SWITCH); echo HP:`$(settings get system hearing_parameters); echo MC:`$(settings get system hearing_musiccheck)"
    return (Invoke-AdbShell $cmd) -join "`n"
}

function Extract-KeyResult {
    param([string]$Blob, [string]$Prefix)
    if ($Blob -match "(?m)^$([regex]::Escape($Prefix))[^\r\n]*Result=([^\r\n]*)") {
        return $Matches[1].Trim()
    }
    return "<unavailable>"
}

function Extract-LineValue {
    param([string]$Blob, [string]$Prefix)
    if ($Blob -match "(?m)^$([regex]::Escape($Prefix))([^\r\n]*)") {
        return $Matches[1].Trim()
    }
    return "<unavailable>"
}

function Extract-BalancedBlocks {
    param(
        [string]$Text,
        [string]$StartPattern,
        [char]$OpenChar,
        [char]$CloseChar
    )
    $blocks = @()
    foreach ($m in [regex]::Matches($Text, $StartPattern)) {
        $openIdx = $Text.IndexOf($OpenChar, $m.Index)
        if ($openIdx -lt 0) { continue }
        $depth = 0
        $endIdx = -1
        for ($i = $openIdx; $i -lt $Text.Length; $i++) {
            $ch = $Text[$i]
            if ($ch -eq $OpenChar) {
                $depth++
            } elseif ($ch -eq $CloseChar) {
                $depth--
                if ($depth -eq 0) {
                    $endIdx = $i
                    break
                }
            }
        }
        if ($endIdx -gt $openIdx) {
            $blocks += $Text.Substring($m.Index, ($endIdx - $m.Index) + 1)
        }
    }
    return $blocks
}

Write-Host "==========================================================" -ForegroundColor Cyan
Write-Host " Samsung M15 5G Audio Pipeline Audit (DAC + Everyday DSP) " -ForegroundColor Cyan
Write-Host "==========================================================" -ForegroundColor Cyan

try {
    # 1. ADB Connectivity
    Write-Host "`n[1] Checking ADB Connection..." -ForegroundColor Yellow
    if ([string]::IsNullOrWhiteSpace($AdbDevice)) {
        $devLine = (Invoke-Adb -CommandArgs @("devices") -AllowFailure) | Where-Object { $_ -match "^\S+\s+device$" } | Select-Object -First 1
        if ($devLine) { $AdbDevice = ($devLine.Trim() -split "\s+")[0] }
    }
    $state = if ($AdbDevice) { (Invoke-Adb -CommandArgs @("-s", $AdbDevice, "get-state") -AllowFailure | Out-String).Trim() } else { "none" }
    if ($state -ne "device" -and $AdbDevice -match ":") {
        Write-Host "Reconnecting to $AdbDevice..." -ForegroundColor Gray
        Invoke-Adb -CommandArgs @("connect", $AdbDevice) -AllowFailure | Out-Null
        $state = (Invoke-Adb -CommandArgs @("-s", $AdbDevice, "get-state") -AllowFailure | Out-String).Trim()
    }
    if ($state -ne "device") {
        Write-Host ">> FAIL: ADB device $AdbDevice unavailable ($state)" -ForegroundColor Red
        exit 1
    }
    Write-Host ">> Connected ($AdbDevice)" -ForegroundColor Green

    # 2. Optional DSP Actions via Samsung ContentProviders
    if ($RestoreEveryday) {
        Write-Host "`n[*] Restoring Samsung Everyday DSP (Speaker EQ 1 + BT EQ 1 + Adapt Sound ON, USB path 6 clean)..." -ForegroundColor Yellow
        Prewarm-Providers
        Invoke-AdbShell "pm enable com.sec.android.app.soundalive" | Out-Null
        Invoke-AdbShell "settings put system sound_effects_enabled 1" | Out-Null
        foreach ($item in @(
            @{ Ns = "global"; Key = "dolby_atmos_state" },
            @{ Ns = "secure"; Key = "adapt_sound_enabled" },
            @{ Ns = "system"; Key = "nb_quality_mode" }
        )) {
            $val = (Invoke-AdbShell "settings get $($item.Ns) $($item.Key)" | Out-String).Trim()
            if ($val -eq "0") {
                Invoke-AdbShell "settings delete $($item.Ns) $($item.Key)" | Out-Null
            }
        }
        Invoke-AdbShell "content insert --uri $SA_URI --bind AUDIO_PATH:i:0 --bind EQUALIZER_PRESET_INDEX:i:1 --bind VOLUME_NORMALIZATION_EFFECT:i:1" | Out-Null
        Invoke-AdbShell "content insert --uri $SA_URI --bind AUDIO_PATH:i:2 --bind EQUALIZER_PRESET_INDEX:i:1 --bind VOLUME_NORMALIZATION_EFFECT:i:1" | Out-Null
        Invoke-AdbShell "content insert --uri $SA_URI --bind AUDIO_PATH:i:6 --bind EQUALIZER_PRESET_INDEX:i:0 --bind VOLUME_NORMALIZATION_EFFECT:i:0 --bind K2HD_EFFECT:i:0 --bind SOUND_ALIVE_EFFECT:i:0 --bind CONCERT_HALL_EFFECT:i:0 --bind SPATIAL_AUDIO:i:0" | Out-Null
        Invoke-AdbShell "content insert --uri $ADAPT_URI --bind ADAPT_SOUND_SWITCH:b:true" | Out-Null
        Start-Sleep -Seconds 1
    }

    if ($FixDsp) {
        Write-Host "`n[*] Applying clean Samsung USB DAC DSP bypass (path 6 + Adapt Sound OFF)..." -ForegroundColor Yellow
        Prewarm-Providers
        Invoke-AdbShell "pm enable com.sec.android.app.soundalive" | Out-Null
        Invoke-AdbShell "content insert --uri $ADAPT_URI --bind ADAPT_SOUND_SWITCH:b:false" | Out-Null
        Invoke-AdbShell "content insert --uri $SA_URI --bind AUDIO_PATH:i:6 --bind DOLBY_ATMOS_LEVEL:i:5 --bind EQUALIZER_PRESET_INDEX:i:0 --bind VOLUME_NORMALIZATION_EFFECT:i:0 --bind K2HD_EFFECT:i:0 --bind SOUND_ALIVE_EFFECT:i:0 --bind CONCERT_HALL_EFFECT:i:0 --bind SPATIAL_AUDIO:i:0" | Out-Null
        Start-Sleep -Seconds 1
    }

    if ($Rollback) {
        Write-Host "`n[*] Rolling back to Dec 6 pre-restore Speaker/BT baseline..." -ForegroundColor Yellow
        Prewarm-Providers
        Invoke-AdbShell "content insert --uri $ADAPT_URI --bind ADAPT_SOUND_SWITCH:b:false" | Out-Null
        Invoke-AdbShell "content insert --uri $SA_URI --bind AUDIO_PATH:i:0 --bind EQUALIZER_PRESET_INDEX:i:0 --bind VOLUME_NORMALIZATION_EFFECT:i:1" | Out-Null
        Invoke-AdbShell "content insert --uri $SA_URI --bind AUDIO_PATH:i:2 --bind EQUALIZER_PRESET_INDEX:i:0 --bind VOLUME_NORMALIZATION_EFFECT:i:1" | Out-Null
        Invoke-AdbShell "settings put global dolby_atmos_state 0" | Out-Null
        Invoke-AdbShell "settings put secure adapt_sound_enabled 0" | Out-Null
        Invoke-AdbShell "settings put system nb_quality_mode 0" | Out-Null
        Start-Sleep -Seconds 1
    }

    # 3. USB DAC Hardware & Interface Order (dumpsys usb / audio_policy)
    Write-Host "`n[2] Checking USB DAC Status..." -ForegroundColor Yellow
    $usbDump = (Invoke-AdbShell "dumpsys usb") -join "`n"
    $policyDump = (Invoke-AdbShell "dumpsys media.audio_policy") -join "`n"

    $matchedBlock = ""
    $devBlocks = @()
    $devBlocks += Extract-BalancedBlocks -Text $usbDump -StartPattern 'UsbDevice\[' -OpenChar '[' -CloseChar ']'
    $devBlocks += Extract-BalancedBlocks -Text $usbDump -StartPattern '(?m)^\s*devices\s*=?\s*\{' -OpenChar '{' -CloseChar '}'
    foreach ($val in $devBlocks) {
        if (
            $val -match "Realtek USB2\.0 Audio" -or
            $val -match "mClass=1\b[^\]\r\n]*mSubclass=2\b" -or
            $val -match "(?s)\binterfaces\s*=?\s*\{[^{}]*\bclass=1\b[^{}]*\bsubclass=2\b" -or
            $val -match "interface_class=1[\s\S]{0,80}?interface_subclass=2"
        ) {
            $matchedBlock = $val
            break
        }
    }
    $policyHasUsb = ($policyDump -match 'AUDIO_DEVICE_OUT_USB_(?:HEADSET|DEVICE),\s*@:card=\d+;device=\d+')
    $usbConnected = (-not [string]::IsNullOrEmpty($matchedBlock)) -or $policyHasUsb

    if ($usbConnected) {
        $usbVid = if ($matchedBlock -and $matchedBlock -match "vendor_id=(\d+)") { $Matches[1] } elseif ($matchedBlock -and $matchedBlock -match "mVendorId=(\d+)") { $Matches[1] } else { "?" }
        $usbPid = if ($matchedBlock -and $matchedBlock -match "product_id=(\d+)") { $Matches[1] } elseif ($matchedBlock -and $matchedBlock -match "mProductId=(\d+)") { $Matches[1] } else { "?" }
        $vidHex = if ($usbVid -match '^\d+$') { "0x$(([int]$usbVid).ToString('X4'))" } else { "?" }
        $pidHex = if ($usbPid -match '^\d+$') { "0x$(([int]$usbPid).ToString('X4'))" } else { "?" }
        Write-Host ">> Mode: USB DAC Connected (VID=$usbVid / $vidHex, PID=$usbPid / $pidHex)" -ForegroundColor Green

        if ($policyDump -match 'AUDIO_DEVICE_OUT_USB_(?:HEADSET|DEVICE),\s*@:card=(\d+);device=(\d+)') {
            Write-Host "   ALSA route: card=$($Matches[1]), device=$($Matches[2])" -ForegroundColor Gray
        }
    } else {
        Write-Host ">> Mode: Everyday Speaker / Bluetooth (USB DAC detached)" -ForegroundColor Cyan
    }

    # 4. Authoritative Samsung DSP Provider State
    Write-Host "`n[3] Verifying Authoritative Samsung DSP Providers..." -ForegroundColor Yellow
    $provBlob = Query-AllProviders
    $saPkgOk = ($provBlob -match "package:com\.sec\.android\.app\.soundalive")
    Write-Host "  - SoundAlive package:        $(if ($saPkgOk) { 'enabled' } else { 'DISABLED (UI broken)' })" -ForegroundColor $(if ($saPkgOk) { "Green" } else { "Red" })

    $dolbyLevel = Extract-KeyResult $provBlob "SA:DOLBY_ATMOS_LEVEL="
    $eqPreset = Extract-KeyResult $provBlob "SA:EQUALIZER_PRESET_INDEX="
    $volNorm = Extract-KeyResult $provBlob "SA:VOLUME_NORMALIZATION_EFFECT="
    $k2hd = Extract-KeyResult $provBlob "SA:K2HD_EFFECT="
    $surround = Extract-KeyResult $provBlob "SA:SOUND_ALIVE_EFFECT="
    $concert = Extract-KeyResult $provBlob "SA:CONCERT_HALL_EFFECT="
    $spatial = Extract-KeyResult $provBlob "SA:SPATIAL_AUDIO="
    $adaptSw = Extract-KeyResult $provBlob "ADAPT:"
    $hp = Extract-LineValue $provBlob "HP:"
    $mc = Extract-LineValue $provBlob "MC:"

    if ($Rollback) {
        $rbDolby = (Invoke-AdbShell "settings get global dolby_atmos_state" | Out-String).Trim()
        $rbAdapt = (Invoke-AdbShell "settings get secure adapt_sound_enabled" | Out-String).Trim()
        $rbNb = (Invoke-AdbShell "settings get system nb_quality_mode" | Out-String).Trim()
        Write-Host "  - EQUALIZER_PRESET_INDEX:    $eqPreset (Expected: 0)" -ForegroundColor $(if ($eqPreset -eq "0") { "Green" } else { "Red" })
        Write-Host "  - ADAPT_SOUND_SWITCH:        $adaptSw (Expected: false)" -ForegroundColor $(if ($adaptSw -eq "false") { "Green" } else { "Red" })
        Write-Host "  - dolby_atmos_state:         $rbDolby (Expected: 0)" -ForegroundColor $(if ($rbDolby -eq "0") { "Green" } else { "Red" })
        Write-Host "  - adapt_sound_enabled:       $rbAdapt (Expected: 0)" -ForegroundColor $(if ($rbAdapt -eq "0") { "Green" } else { "Red" })
        Write-Host "  - nb_quality_mode:           $rbNb (Expected: 0)" -ForegroundColor $(if ($rbNb -eq "0") { "Green" } else { "Red" })
    } elseif ($usbConnected) {
        Write-Host "  - DOLBY_ATMOS_LEVEL:         $dolbyLevel (Expected: 5 = Off)" -ForegroundColor $(if ($dolbyLevel -eq "5") { "Green" } else { "Red" })
        Write-Host "  - EQUALIZER_PRESET_INDEX:    $eqPreset (Expected: 0 = Flat)" -ForegroundColor $(if ($eqPreset -eq "0") { "Green" } else { "Red" })
        Write-Host "  - VOLUME_NORMALIZATION:      $volNorm (Expected: 0)" -ForegroundColor $(if ($volNorm -eq "0") { "Green" } else { "Red" })
        Write-Host "  - K2HD_EFFECT (UHQ):         $k2hd (Expected: 0)" -ForegroundColor $(if ($k2hd -eq "0") { "Green" } else { "Red" })
        Write-Host "  - SOUND_ALIVE_EFFECT:        $surround (Expected: 0)" -ForegroundColor $(if ($surround -eq "0") { "Green" } else { "Red" })
        Write-Host "  - CONCERT_HALL_EFFECT:       $concert (Expected: 0)" -ForegroundColor $(if ($concert -eq "0") { "Green" } else { "Red" })
        Write-Host "  - SPATIAL_AUDIO:             $spatial (Expected: 0)" -ForegroundColor $(if ($spatial -eq "0") { "Green" } else { "Red" })
        Write-Host "  - ADAPT_SOUND_SWITCH:        $adaptSw (Expected: false)" -ForegroundColor $(if ($adaptSw -eq "false") { "Green" } else { "Red" })
    } else {
        Write-Host "  - EQUALIZER_PRESET_INDEX:    $eqPreset (Expected: 1 = Bass Boost)" -ForegroundColor $(if ($eqPreset -eq "1") { "Green" } else { "Red" })
        Write-Host "  - VOLUME_NORMALIZATION:      $volNorm (Expected: 1 = Enabled)" -ForegroundColor $(if ($volNorm -eq "1") { "Green" } else { "Red" })
        Write-Host "  - ADAPT_SOUND_SWITCH:        $adaptSw (Expected: true)" -ForegroundColor $(if ($adaptSw -eq "true") { "Green" } else { "Red" })
        Write-Host "  - hearing_parameters:        $hp (Expected: contains 20)" -ForegroundColor $(if ($hp -match '\b20\b') { "Green" } else { "Red" })
        Write-Host "  - hearing_musiccheck:        $mc (Expected: 1)" -ForegroundColor $(if ($mc -eq "1") { "Green" } else { "Red" })
    }

    # 5. Live AudioFlinger Inspection
    Write-Host "`n[4] Inspecting Live AudioFlinger State..." -ForegroundColor Yellow
    $af = (Invoke-AdbShell "dumpsys media.audio_flinger") -join "`n"
    $dsEn = if ($af -match "mDsEnable=(\d+)") { $Matches[1] } else { "?" }
    $dsProf = if ($af -match "mDsProfile=(\d+)") { $Matches[1] } else { "?" }
    Write-Host "  - Global Dolby Engine:       mDsEnable=$dsEn, mDsProfile=$dsProf" -ForegroundColor Cyan

    $usbOutPattern = '(?ms)(Output thread 0x[0-9a-f]+, name (AudioOut_\S+), tid \d+, type \d+ \([^)]+\):.*?)(?=^Output thread |\Z)'
    $threads = [regex]::Matches($af, $usbOutPattern)
    $procMap = @{}
    foreach ($pl in (Invoke-AdbShell "ps -A -o PID,NAME")) {
        if ($pl -match '^\s*(\d+)\s+(\S+)') { $procMap[$Matches[1]] = $Matches[2] }
    }

    foreach ($t in $threads) {
        $block = $t.Groups[1].Value
        $tname = $t.Groups[2].Value
        $showThread = if ($usbConnected) {
            ($block -match "AUDIO_DEVICE_OUT_USB_HEADSET|AUDIO_DEVICE_OUT_USB_DEVICE" -or $block -match "Standby: no" -or $block -match "192000 Hz")
        } else {
            ($block -match "AUDIO_DEVICE_OUT_SPEAKER\b" -or $block -match "Standby: no")
        }
        if ($showThread) {
            $standby = if ($block -match "Standby: (\S+)") { $Matches[1] } else { "?" }
            $srate = if ($block -match "Sample rate: (\d+ Hz)") { $Matches[1] } else { "?" }
            $halFmt = if ($block -match "HAL format: ([^\r\n]+)") { $Matches[1].Trim() } else { "?" }
            $dev = if ($block -match "Output devices: ([^\r\n]+)") { $Matches[1].Trim() } else { "?" }

            Write-Host "`n  [Thread $tname] Standby=$standby | Rate=$srate | Format=$halFmt" -ForegroundColor Cyan
            Write-Host "    Device:  $dev" -ForegroundColor Gray

            if ($block -match "D-Action\| EN: (\d+), Profile: (-?\d+)") {
                Write-Host "    Dolby_FX:       EN=$($Matches[1]), Profile=$($Matches[2])" -ForegroundColor Gray
            }
            if ($block -match "SA-Action\| Preset: (-?\d+), BAND: \d+, EQ:\s*([0-9 \-]+)") {
                Write-Host "    SoundAlivePlus: Preset=$($Matches[1]), EQ=[$($Matches[2].Trim())]" -ForegroundColor Gray
            }
            if ($block -match "SA-Action\| Adapt: (\d+), Gain:\s*([0-9 \-]+)") {
                Write-Host "    AdaptSound:     Adapt=$($Matches[1]), Gain=[$($Matches[2].Trim())]" -ForegroundColor Gray
            }

            $trackMatches = [regex]::Matches($block, '(?m)^\s*(?:yes|no|F|A|B)?\s*(\d+)\s+(yes|no)\s+(\d+)/\s*(\d+)\s+(\d+)\s+\d+\s+\S+\s+0x[0-9a-f]+\s+[0-9a-f]+\s+[0-9a-f]+\s+(\d+)\s+.*?\s+(true|false)\s+(true|false)\s+([0-9.]+)\s+([0-9.]+)')
            foreach ($tm in $trackMatches) {
                if ($tm.Groups[2].Value -eq "yes") {
                    $tid = $tm.Groups[1].Value; $procId = $tm.Groups[3].Value; $uid = $tm.Groups[4].Value
                    $trate = $tm.Groups[6].Value; $bp = $tm.Groups[7].Value
                    $lvol = $tm.Groups[9].Value; $rvol = $tm.Groups[10].Value
                    $pkg = if ($procMap.ContainsKey($procId)) { $procMap[$procId] } else { "pid/$procId" }
                    Write-Host "    ACTIVE TRACK $tid ($pkg, pid=$procId, uid=$uid): ${trate}Hz | BitPerfect=$bp | L Vol=$lvol | R Vol=$rvol" -ForegroundColor Green
                }
            }
        }
    }

    $allClean = if ($Rollback) {
        ($eqPreset -eq "0" -and $adaptSw -eq "false" -and $rbDolby -eq "0" -and $rbAdapt -eq "0" -and $rbNb -eq "0")
    } elseif ($usbConnected) {
        ($saPkgOk -and $dolbyLevel -eq "5" -and $eqPreset -eq "0" -and $volNorm -eq "0" -and $k2hd -eq "0" -and $surround -eq "0" -and $concert -eq "0" -and $spatial -eq "0" -and $adaptSw -eq "false" -and $dsEn -eq "0")
    } else {
        ($saPkgOk -and $eqPreset -eq "1" -and $volNorm -eq "1" -and $adaptSw -eq "true" -and ($hp -match '\b20\b') -and $mc -eq "1")
    }

    Write-Host "`n==========================================================" -ForegroundColor Cyan
    if ($allClean) {
        if ($Rollback) {
            Write-Host " RESULT: PASS - Rollback baseline verified." -ForegroundColor Green
        } elseif ($usbConnected) {
            Write-Host " RESULT: PASS - USB DAC DSP bypass active & Adapt Sound OFF." -ForegroundColor Green
        } else {
            Write-Host " RESULT: PASS - Everyday Speaker DSP (Bass Boost + Adapt Sound preset 1) active." -ForegroundColor Green
        }
        Write-Host "==========================================================" -ForegroundColor Cyan
        exit 0
    } else {
        if ($Rollback) {
            Write-Host " RESULT: FAIL - Rollback baseline did not apply cleanly." -ForegroundColor Red
        } elseif ($usbConnected) {
            Write-Host " RESULT: FAIL - USB DAC active but Samsung DSP not clean. Run: .\verify-dac.ps1 -FixDsp" -ForegroundColor Red
        } else {
            Write-Host " RESULT: FAIL - Everyday Speaker DSP not restored. Run: .\verify-dac.ps1 -RestoreEveryday" -ForegroundColor Red
        }
        Write-Host "==========================================================" -ForegroundColor Cyan
        exit 1
    }
} catch {
    Write-Host "`n>> ERROR: $($_.Exception.Message)" -ForegroundColor Red
    exit 1
}
