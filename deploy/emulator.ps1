param([switch]$Headless, [switch]$InstallOnly)
$ErrorActionPreference = "Stop"
$root = Split-Path $PSScriptRoot -Parent
$work = Join-Path $root ".build"
$sdk = Join-Path $work "sdk"
if (!(Test-Path "$sdk\emulator\emulator.exe")) { $sdk = $env:ANDROID_HOME }
$env:ANDROID_HOME = $sdk
$env:ANDROID_SDK_ROOT = $sdk
$env:ANDROID_AVD_HOME = "$work\avd"
$env:ANDROID_EMULATOR_HOME = "$work\emu-home"
$adb = "$sdk\platform-tools\adb.exe"
$emu = "$sdk\emulator\emulator.exe"
$serial = "emulator-5582"
$avd = "$env:ANDROID_AVD_HOME\MuseLab.avd"
if (!(Test-Path "$sdk\system-images\android-34\default\x86_64\system.img")) {
    throw "Install system-images;android-34;default;x86_64 under ANDROID_HOME first."
}
New-Item -Type Directory $avd,$env:ANDROID_EMULATOR_HOME -Force | Out-Null
@("avd.ini.encoding=UTF-8","path=$avd","target=android-34") | Set-Content "$env:ANDROID_AVD_HOME\MuseLab.ini" -Encoding utf8NoBOM
@"
AvdId=MuseLab
avd.ini.displayname=Muse Lab
abi.type=x86_64
hw.cpu.arch=x86_64
hw.cpu.ncore=2
hw.keyboard=yes
hw.lcd.width=720
hw.lcd.height=1440
hw.lcd.density=320
hw.ramSize=1536
vm.heapSize=192
hw.gpu.enabled=yes
hw.gpu.mode=swiftshader_indirect
hw.audioInput=no
hw.audioOutput=no
hw.camera.front=none
hw.camera.back=none
disk.dataPartition.size=2048M
image.sysdir.1=system-images\android-34\default\x86_64\
tag.id=default
tag.display=Default
"@ | Set-Content "$avd\config.ini" -Encoding ascii
if (!(& $adb devices | Select-String "^$serial\s")) {
    if ($InstallOnly) { throw "MuseLab is offline." }
    $argsList = @("-avd","MuseLab","-port","5582","-no-snapshot","-no-audio","-no-boot-anim","-gpu","swiftshader_indirect","-no-metrics")
    if ($Headless) { $argsList += "-no-window" }
    $style = if ($Headless) { 'Hidden' } else { 'Normal' }
    $proc = Start-Process $emu -ArgumentList $argsList -WindowStyle $style -PassThru -RedirectStandardOutput "$work\emulator.log" -RedirectStandardError "$work\emulator.err"
    Write-Output "MuseLab PID $($proc.Id)"
}
$until = (Get-Date).AddSeconds(180)
do {
    Start-Sleep 3
    if ($proc -and $proc.HasExited -and $proc.ExitCode -ne 0) {
        Get-Content "$work\emulator.log","$work\emulator.err" -Tail 12
        throw "Emulator exited."
    }
    if ((Get-Date) -gt $until) { throw "Emulator did not boot. See .build/emulator.log" }
    $ready = & $adb -s $serial shell getprop sys.boot_completed 2>$null
} until ($ready -eq "1")
$name = & $adb -s $serial emu avd name
if ($name[0] -ne "MuseLab") { throw "Port 5582 belongs to another emulator." }
& $adb -s $serial reverse tcp:8765 tcp:8765
if ($LASTEXITCODE) { throw "adb reverse failed" }
foreach ($module in "app","practice") {
    $apk = "$root\android-executor\$module\build\outputs\apk\debug\$module-debug.apk"
    if (!(Test-Path $apk)) { $apk = "$root\dist\$module-debug.apk" }
    & $adb -s $serial install -r $apk
    if ($LASTEXITCODE) { throw "Install failed: $module" }
}
& $adb -s $serial shell am start -W -n dev.muse.hand/.MainActivity
Write-Output "Use http://127.0.0.1:8765 inside MuseLab."
