param(
    [string] $MorpheJar = '.work/morphe.jar',
    [ValidateSet('FULL', 'STRIP_FAST')] [string] $Mode = 'FULL',
    [switch] $PlusPrefetch,
    [switch] $ShowCookieScreen,
    [switch] $ShowFavoriteArtists
)

$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    $archives = @(Get-ChildItem -File | Where-Object {
        $_.Name -like 'ru.yandex.music_*.apkm' -or $_.Name -like 'Яндекс.Музыка_*.apks'
    } | Sort-Object Name)
    if (!$archives.Count) { throw 'Place the original Music APKM or APKS archives next to verify.ps1.' }
    $output = New-Item -ItemType Directory -Path ".work/check-$Mode-$([guid]::NewGuid())"
    $files = @()
    $prefetchName = 'Prefetch Plus menu resources'
    $cookieName = 'Hide cookie consent screen'
    $favoriteName = 'Hide Favorite Artists announcement'
    $expectedCount = 18 + [int]$PlusPrefetch.IsPresent - [int]$ShowCookieScreen.IsPresent - [int]$ShowFavoriteArtists.IsPresent
    $selection = @()
    if ($PlusPrefetch) { $selection = @('-e', $prefetchName) }
    if ($ShowCookieScreen) { $selection += @('-d', $cookieName) }
    if ($ShowFavoriteArtists) { $selection += @('-d', $favoriteName) }
    foreach ($archive in $archives) {
        $base = Join-Path $output.FullName ($files.Count + 1).ToString()
        Write-Host "Checking $($archive.Name)"
        & java -Xmx4g -jar $MorpheJar patch --bytecode-mode $Mode --validate --unsigned -p music-cleanup.mpp @selection `
            -o "$base.apk" -r "$base.json" $archive.FullName *> "$base.log"
        if ($LASTEXITCODE) { throw "Patching failed, see $base.log" }
        $report = Get-Content -Raw -LiteralPath "$base.json" | ConvertFrom-Json
        if (!$report.success -or $report.packageName -ne 'ru.yandex.music' -or
            $report.failedPatches.Count -or $report.appliedPatches.Count -ne $expectedCount -or
            ($favoriteName -in $report.appliedPatches) -eq $ShowFavoriteArtists.IsPresent -or
            ($cookieName -in $report.appliedPatches) -eq $ShowCookieScreen.IsPresent -or
            'Limit VPN and network data collection' -notin $report.appliedPatches -or
            'Disable screenshot detection' -notin $report.appliedPatches -or
            ($prefetchName -in $report.appliedPatches) -ne $PlusPrefetch.IsPresent -or
            'Hide Concerts tab' -in $report.appliedPatches -or 'Limit queue restore delay' -notin $report.appliedPatches) {
            throw "Unexpected patch results in $base.json"
        }
        $files += "$base.apk"
    }
    & java "-DplusPrefetch=$($PlusPrefetch.IsPresent)" "-DshowCookieScreen=$($ShowCookieScreen.IsPresent)" `
        "-DshowFavoriteArtists=$($ShowFavoriteArtists.IsPresent)" -cp $MorpheJar tests/VerifyMusic.java @files
    if ($LASTEXITCODE) { throw "APK checks failed in $output" }
    Write-Host "Verified $($files.Count) archive(s). Results in $output"
} finally {
    Pop-Location
}
