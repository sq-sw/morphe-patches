param(
    [string] $MorpheJar = '.work/morphe.jar',
    [ValidateSet('FULL', 'STRIP_FAST')] [string] $Mode = 'FULL'
)

$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    $archives = @(Get-ChildItem -File | Where-Object Extension -In '.apkm', '.apks' | Sort-Object Name)
    if (!$archives.Count) { throw 'Place the original Music APKM or APKS archives next to verify.ps1.' }
    $output = New-Item -ItemType Directory -Path ".work/check-$Mode-$([guid]::NewGuid())"
    $files = @()
    foreach ($archive in $archives) {
        $base = Join-Path $output.FullName ($files.Count + 1).ToString()
        Write-Host "Checking $($archive.Name)"
        & java -Xmx4g -jar $MorpheJar patch --bytecode-mode $Mode --validate --unsigned -p music-cleanup.mpp `
            -o "$base.apk" -r "$base.json" $archive.FullName *> "$base.log"
        if ($LASTEXITCODE) { throw "Patching failed, see $base.log" }
        $report = Get-Content -Raw -LiteralPath "$base.json" | ConvertFrom-Json
        if (!$report.success -or $report.packageName -ne 'ru.yandex.music' -or
            $report.failedPatches.Count -or $report.appliedPatches.Count -ne 15 -or
            'Hide Concerts tab' -in $report.appliedPatches -or 'Limit queue restore delay' -notin $report.appliedPatches) {
            throw "Unexpected patch results in $base.json"
        }
        $files += "$base.apk"
    }
    & java -cp $MorpheJar tests/VerifyMusic.java @files
    if ($LASTEXITCODE) { throw "APK checks failed in $output" }
    Write-Host "Verified $($files.Count) archive(s). Results in $output"
} finally {
    Pop-Location
}
