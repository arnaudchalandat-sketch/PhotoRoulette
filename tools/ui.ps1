param([string]$Serial = 'emulator-5554', [string]$Tap, [string]$Type, [int]$Wait = 2)
# Taps the element with the given text, types some text, then prints every text on screen.
$adb = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
function Nodes {
    & $adb -s $Serial shell uiautomator dump /sdcard/window.xml | Out-Null
    [xml]$x = (& $adb -s $Serial exec-out cat /sdcard/window.xml) -join ''
    $x.SelectNodes('//node')
}
if ($Tap) {
    $n = Nodes | Where-Object { $_.text -like $Tap -or $_.hint -like $Tap } | Select-Object -First 1
    if (!$n) { Write-Output "NOT FOUND: $Tap" }
    else {
 $c = [regex]::Matches($n.bounds, '\d+') | ForEach-Object { [int]$_.Value }
 & $adb -s $Serial shell input tap ([int](($c[0] + $c[2]) / 2)) ([int](($c[1] + $c[3]) / 2))
    }
}
if ($Type) { & $adb -s $Serial shell input text $Type; & $adb -s $Serial shell input keyevent 111 }
Start-Sleep -Seconds $Wait
Nodes | Where-Object { $_.text } | ForEach-Object { $(if ($_.enabled -eq 'false') { '(off) ' }) + $_.text }
