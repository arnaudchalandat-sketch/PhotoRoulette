# Public APK by default. -Owner builds the one that gives a phone the owner panel, once: the public updates keep it.
# -Code and -Name build another version number, for instance to test an update.
param([switch]$Owner, [int]$Code = 13, [string]$Name = '1.0.0')
$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot
$sdk = "$env:LOCALAPPDATA\Android\Sdk"
$bt = "$sdk\build-tools\37.0.0"
$platform = "$sdk\platforms\android-37.1\android.jar"
$javac = (Get-ChildItem tools\jdk17 -Recurse -Filter javac.exe | Select-Object -First 1).FullName
$javaHome = (Get-Item $javac).Directory.Parent.FullName
$java = Join-Path $javaHome 'bin\java.exe'
$jar = Join-Path $javaHome 'bin\jar.exe'
$keytool = Join-Path $javaHome 'bin\keytool.exe'
$out = 'build-windows'

$keystore = 'signature\photo-roulette-release.keystore'; $alias = 'photoroulette'
$password = [IO.File]::ReadAllText("$PWD\signature\mot-de-passe.txt").Trim()
if ($Owner) { $variant = 'app\src\owner\java'; $target = 'dist\PERSO-ne-pas-partager.apk' }
else { $variant = 'app\src\public\java'; $target = 'dist\PhotoRoulette.apk' }
Remove-Item $out -Recurse -Force -ErrorAction SilentlyContinue
New-Item -ItemType Directory -Force "$out\compiled-res", "$out\gen", "$out\linked", "$out\classes", "$out\dex", "$out\apk" | Out-Null

& "$bt\aapt2.exe" compile --dir app\src\main\res -o "$out\compiled-res\resources.zip"
if ($LASTEXITCODE -ne 0) { throw 'aapt2 compile failed' }
& "$bt\aapt2.exe" link -o "$out\linked\base.apk" `
  --manifest app\src\main\AndroidManifest.xml `
  -I $platform `
  --java "$out\gen" `
  --min-sdk-version 26 `
  --target-sdk-version 35 `
  --version-code $Code `
  --version-name $Name `
  --auto-add-overlay `
  "$out\compiled-res\resources.zip"
if ($LASTEXITCODE -ne 0) { throw 'aapt2 link failed' }

if ($Owner) {
  $ownerKey = [IO.File]::ReadAllText("$PWD\signature\owner.key").Trim()
  Set-Content "$out\gen\OwnerKey.java" "package org.francestudent.photoroulette; final class OwnerKey { static final String VALUE = `"$ownerKey`"; }" -Encoding ascii
}
$javaFiles = @(Get-ChildItem app\src\main\java, $variant, "$out\gen" -Recurse -Filter *.java | ForEach-Object FullName)
& $javac --release 8 -g:none -nowarn -encoding UTF-8 -classpath $platform -d "$out\classes" $javaFiles
if ($LASTEXITCODE -ne 0) { throw 'javac failed' }
$classFiles = @(Get-ChildItem "$out\classes" -Recurse -Filter *.class | ForEach-Object FullName)
$d8Jar = "$bt\lib\d8.jar"
& $java -cp $d8Jar com.android.tools.r8.D8 --min-api 26 --lib $platform --output "$out\dex" $classFiles

if ($LASTEXITCODE -ne 0) { throw 'd8 failed' }
Copy-Item "$out\linked\base.apk" "$out\apk\unsigned.apk"
& $jar uf "$out\apk\unsigned.apk" -C "$out\dex" classes.dex
if (!(Test-Path $keystore)) {
  & $keytool -genkeypair -keystore $keystore -storepass $password -alias $alias -keypass $password -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Photo Roulette' | Out-Null
}
& "$bt\zipalign.exe" -f -p 4 "$out\apk\unsigned.apk" "$out\apk\aligned.apk"
$signer = @('--ks', $keystore, '--ks-key-alias', $alias, '--ks-pass', "pass:$password", '--key-pass', "pass:$password")
if ($Owner) {
  # The first personal builds had another key: this proof lets a phone move on to the official one.
  $old = @('--ks', 'photo-roulette-debug.keystore', '--ks-key-alias', 'androiddebugkey', '--ks-pass', 'pass:android', '--key-pass', 'pass:android')
  $lineage = 'signature\lineage.bin'
  if (!(Test-Path $lineage)) { & "$bt\apksigner.bat" rotate --out $lineage --old-signer $old --new-signer $signer }
  $signer = $old + @('--next-signer') + $signer + @('--lineage', $lineage, '--rotation-min-sdk-version', '28')
}
& "$bt\apksigner.bat" sign $signer --out "$out\apk\PhotoRoulette.apk" "$out\apk\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw 'signature failed' }
& "$bt\zipalign.exe" -c -p 4 "$out\apk\PhotoRoulette.apk"
& "$bt\apksigner.bat" verify "$out\apk\PhotoRoulette.apk"
New-Item -ItemType Directory -Force dist | Out-Null
Copy-Item "$out\apk\PhotoRoulette.apk" $target -Force
Write-Output "Built $target"
