param([string]$Serial = 'emulator-5554', [string]$Name)
# Prints every visible element with its bounds, and optionally saves a screenshot in captures/.
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
if ($Name) {
    New-Item -ItemType Directory -Force captures | Out-Null
    & $adb -s $Serial shell screencap -p /sdcard/capture.png | Out-Null
    & $adb -s $Serial pull /sdcard/capture.png "captures/$Name.png" | Out-Null
}
& $adb -s $Serial shell uiautomator dump /sdcard/window.xml | Out-Null
[xml]$x = (& $adb -s $Serial exec-out cat /sdcard/window.xml) -join ''
$x.SelectNodes('//node') | Where-Object { $_.text -or $_.'content-desc' } | ForEach-Object {
    "$($_.bounds) $($_.class -replace '.*\.') | $($_.text) | $($_.'content-desc')"
}
