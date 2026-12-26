#requires -Version 7.4
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
Push-Location "$PSScriptRoot/.."
try {
    $version = (Get-Content -Raw VERSION).Trim()
    if ($version -notmatch '^\d+\.\d+\.\d+$') { throw 'Invalid version' }
    $entry = ((Get-Content -Raw CHANGELOG.md) -split '(?m)^## ', 3)[1].Trim() -split '\r?\n', 2
    if ($entry[0] -ne $version -or !$entry[1].Trim()) { throw "Missing changelog for $version" }
    $entry[1].Trim().Replace("`r`n", "`n") | Set-Content -NoNewline .work/notes.md
    java -cp '.work/kotlinc/*' org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect `
        -classpath .work/morphe.jar -jvm-target 17 -d .work/catalog.jar scripts/Catalog.kt
    java -cp ".work/catalog.jar$([IO.Path]::PathSeparator).work/morphe.jar" CatalogKt
    $catalog = Get-Content -Raw patches-list.json | ConvertFrom-Json
    $docs = Get-Content -Raw PATCHES.md
    foreach ($patch in $catalog.patches) {
        if (!$docs.Contains("**$($patch.name)**")) { throw "Missing documentation for $($patch.name)" }
    }
    Write-Host "Music Cleanup $version, $($catalog.patches.Count) patches"
} finally {
    Pop-Location
}
