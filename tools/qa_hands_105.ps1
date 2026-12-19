# Run on a configured test emulator with a debug build. Pass two local MediaPipe
# test photos as -Photos to enable the optical tests. No camera capture is saved.
param(
    [Parameter(Mandatory=$true)][string]$Serial,
    [string]$Photos,
    [ValidateSet(15,30)][int]$Rate=30,
    [switch]$CPU,
    [ValidateRange(0,2)][int]$Response=0,
    [string]$Adb="adb"
)
$ErrorActionPreference="Stop"
function Invoke-Device {
    & $Adb -s $Serial @args
    if ($LASTEXITCODE -ne 0) { throw "adb failed" }
}
function Invoke-TestGesture {
    Invoke-Device shell am broadcast -a com.staros.vr.DEV -p com.staros.vr @args | Out-Null
}
Invoke-Device shell am start -W -n com.staros.vr/.MainActivity
Start-Sleep -Seconds 5
$processId=Invoke-Device shell pidof com.staros.vr
if (!$processId) { throw "The app did not start." }
$since=(Invoke-Device shell date +%s).Trim()
Invoke-TestGesture --ef lookYaw 0 --ef lookPitch 0 --ez skipTutorial true
Invoke-TestGesture --ei handCeiling $Rate --ez cpuOnly ($CPU.IsPresent.ToString().ToLowerInvariant())
Start-Sleep -Seconds 3
Invoke-TestGesture --ez checkHands true --ei response $Response
for ($i=0; $i -lt 40; $i++) {
    Start-Sleep -Seconds 1
    if ((Invoke-Device logcat -d --pid=$processId -T "$since.000" -s StarQa) -match 'ui done') { break }
}
if ($Photos) {
    $dir="/sdcard/Android/data/com.staros.vr/files/photos"
    Invoke-Device shell mkdir -p $dir
    foreach ($name in @("pointing_up.jpg","right_hands.jpg")) {
        Invoke-Device push (Join-Path $Photos $name) "$dir/$name"
    }
    foreach ($case in @("still","rapid","turn","blur","rotate","cover","pair")) {
        $photo="pointing_up"; $scale="0.83"
        if ($case -eq "pair") { $photo="right_hands"; $scale="0.61" }
        Invoke-TestGesture --es handFeed "$dir/$photo.jpg" --es feedCase $case --ef feedScale $scale --ef feedY 0.5 --ei feedMs 5400
        Start-Sleep -Milliseconds 6100
    }
    # Identical pointing photo through the detector, router, and a real button listener.
    foreach ($case in @("nearButtons","buttons")) {
        $scale=if ($case -eq "nearButtons") { "0.99" } else { "1.05" }
        Invoke-TestGesture --es handFeed "$dir/pointing_up.jpg" --es feedCase $case --ef feedScale $scale --ef feedX 0.5 --ef feedY 0.55 --ei feedMs 6000
        Start-Sleep -Milliseconds 6800
    }
}
$rows=Invoke-Device logcat -d --pid=$processId -T "$since.000" -s StarQa | Select-String 'ui done|optical case=|buttons results='
$rows | ForEach-Object { $_.Line }
if (!($rows -match 'ui done failures=0')) { throw "Check the keyboard locale and UI results." }
if ($Photos -and @($rows -match 'optical case=').Count -ne 7) { throw "An optical trial did not finish." }
if ($Photos -and @($rows -match 'buttons results=.*clicks=1,1,1,1 extra=0').Count -ne 2) { throw "A forward push did not activate exactly once." }
if ($rows -match '(pressed|taps|missing|opacitySteps|swaps|extra)=[1-9]') { throw "Inspect the unexpected detection or interaction." }
