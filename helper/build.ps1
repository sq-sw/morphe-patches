param(
    [string] $Sdk = "$PSScriptRoot/../.work/helper-sdk",
    [string] $D8Jar = "$PSScriptRoot/../.work/r8.jar"
)

$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$root = Split-Path $PSScriptRoot
$out = (New-Item -ItemType Directory -Path "$root/.work/helper-$([guid]::NewGuid())").FullName
$android = "$Sdk/android.jar"
$signer = "$Sdk/apksigner.jar"
$apk = "$root/music-cleanup-helper.apk"
$key = "$root/.work/helper-local.p12"

$sources = @(Get-ChildItem -LiteralPath $PSScriptRoot -Filter '*.java' -File | Sort-Object Name | ForEach-Object FullName)
javac --release 8 -encoding UTF-8 -cp $android -d "$out/classes" @sources
javac --release 8 -cp "$out/classes" -d "$out/tests" "$root/tests/VerifyHelper.java"
java -ea -cp "$out/classes;$out/tests" app.music.cleanup.mirror.VerifyHelper
jar --create --file "$out/helper.jar" -C "$out/classes" .
java -cp $D8Jar com.android.tools.r8.D8 --min-api 26 --lib $android --output $out "$out/helper.jar"
& "$Sdk/aapt2.exe" link -I $android --manifest "$PSScriptRoot/AndroidManifest.xml" -o "$out/unsigned.apk"
jar --update --file "$out/unsigned.apk" -C $out classes.dex
& "$Sdk/zipalign.exe" -f 4 "$out/unsigned.apk" "$out/aligned.apk"

# Dedicated local test key, independent of any signing keys used for Music.
if (!(Test-Path -LiteralPath $key)) {
    keytool -genkeypair -storetype PKCS12 -keystore $key -storepass android -alias helper -keyalg RSA -keysize 3072 -validity 3650 -dname "CN=Music Cleanup Local Helper"
}
java -jar $signer sign --ks $key --ks-pass pass:android --v4-signing-enabled false --out "$out/signed.apk" "$out/aligned.apk"
java -jar $signer verify --verbose "$out/signed.apk"
Copy-Item -LiteralPath "$out/signed.apk" -Destination $apk
