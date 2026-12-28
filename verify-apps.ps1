param(
    [string] $MorpheJar = '.work/morphe.jar',
    [ValidateSet('FULL', 'STRIP_FAST')] [string] $Mode = 'FULL'
)

$ErrorActionPreference = 'Stop'
Push-Location $PSScriptRoot
try {
    $output = New-Item -ItemType Directory -Path ".work/apps-$Mode-$([guid]::NewGuid())"
    $files = @()
    $expected = @('Anixart - Hide ads', 'Anixart - Limit analytics')
    foreach ($release in '2', '3') {
        $archive = Get-Item -LiteralPath "anixart_v11-$release.apk"
        $base = Join-Path $output.FullName "Anixart-11-$release"
        Write-Host "Checking $($archive.Name) in $output"
        & java -Xmx4g -jar $MorpheJar patch --bytecode-mode $Mode --validate --unsigned -p music-cleanup.mpp `
            -o "$base.apk" -r "$base.json" $archive.FullName *> "$base.log"
        if ($LASTEXITCODE) { throw "Patching failed, see $base.log" }
        $report = Get-Content -Raw -LiteralPath "$base.json" | ConvertFrom-Json
        if (!$report.success -or $report.packageName -ne 'com.swiftsoft.anixartd' -or
            $report.packageVersion -ne "11.$release" -or $report.failedPatches.Count -or
            (Compare-Object $expected $report.appliedPatches)) { throw "Unexpected patch results in $base.json" }
        $files += "$base.apk"
    }
    & java -Xmx2g -cp $MorpheJar tests/VerifyApps.java @files
    if ($LASTEXITCODE) { throw "APK checks failed in $output" }
    Write-Host "Verified $($files.Count) archive(s). Results in $output"
} finally {
    Pop-Location
}
