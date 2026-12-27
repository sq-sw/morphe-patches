param(
    [string] $MorpheJar = '.work/morphe.jar',
    [ValidateSet('FULL', 'STRIP_FAST')] [string] $Mode = 'FULL'
)

$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    $output = New-Item -ItemType Directory -Path ".work/apps-$Mode-$([guid]::NewGuid())"
    $files = @()
    $apps = [ordered]@{
        'ru.yandex.weatherplugin' = @('Weather', 'ru.yandex.weatherplugin_26.12.31-260120031_*.apkm')
        'ru.yandex.mail' = @('Mail', 'ru.yandex.mail_9.36.0-129350_*.apkm')
        'com.swiftsoft.anixartd' = @('Anixart', 'anixart_v11-2.apk')
    }
    foreach ($package in $apps.Keys) {
        $title, $pattern = $apps[$package]
        $archives = @(Get-ChildItem -File -Filter $pattern)
        if (!$archives.Count) { throw "Missing $pattern" }
        $names = @('Hide ads', 'Limit analytics')
        if ($title -ne 'Anixart') {
            $names += @('Fix install conflict', 'Separate Yandex ID', 'Disable screenshot detection', 'Limit network data')
        }
        $expected = $names | ForEach-Object { "$title - $_" }
        foreach ($archive in $archives) {
            $base = Join-Path $output.FullName "$title-$($files.Count)"
            Write-Host "Checking $($archive.Name) in $output"
            & java -Xmx4g -jar $MorpheJar patch --bytecode-mode $Mode --validate --unsigned -p music-cleanup.mpp `
                -o "$base.apk" -r "$base.json" $archive.FullName *> "$base.log"
            if ($LASTEXITCODE) { throw "Patching failed, see $base.log" }
            $report = Get-Content -Raw -LiteralPath "$base.json" | ConvertFrom-Json
            if (!$report.success -or $report.packageName -ne $package -or $report.failedPatches.Count -or
                (Compare-Object $expected $report.appliedPatches)) { throw "Unexpected patch results in $base.json" }
            $files += "$base.apk"
        }
    }
    & java -Xmx2g -cp $MorpheJar tests/VerifyApps.java @files
    if ($LASTEXITCODE) { throw "APK checks failed in $output" }
    Write-Host "Verified $($files.Count) archive(s). Results in $output"
} finally {
    Pop-Location
}
