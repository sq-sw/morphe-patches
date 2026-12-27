param(
    [string] $MorpheJar = "$PSScriptRoot/.work/morphe.jar",
    [string] $KotlinLibraries = "$PSScriptRoot/.work/kotlinc",
    [string] $D8Jar = "$PSScriptRoot/.work/r8.jar"
)

$ErrorActionPreference = 'Stop'
$MorpheJar = (Resolve-Path -LiteralPath $MorpheJar).Path
$KotlinLibraries = (Resolve-Path -LiteralPath $KotlinLibraries).Path
$D8Jar = (Resolve-Path -LiteralPath $D8Jar).Path
Push-Location $PSScriptRoot
try {
    $version = (Get-Content -Raw VERSION).Trim()
    if ($version -notmatch '^\d+\.\d+\.\d+$') { throw 'Expected a semantic version in VERSION.' }
    $sources = @(Get-ChildItem patches/src/main/kotlin -Recurse -Filter '*.kt' | Sort-Object Name | ForEach-Object FullName)
    $build = New-Item -ItemType Directory -Path (Join-Path '.work' ([guid]::NewGuid().ToString())) -Force
    $classes = Join-Path $build.FullName 'patches.jar'
    $manifest = Join-Path $build.FullName 'manifest.mf'
    $bundle = Join-Path $build.FullName 'music-cleanup.mpp'
    $classpath = "$MorpheJar$([IO.Path]::PathSeparator)$KotlinLibraries"
    & java -cp "$KotlinLibraries/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -classpath $classpath -jvm-target 17 -d $classes @sources
    if ($LASTEXITCODE) { throw "Kotlin compilation failed ($LASTEXITCODE)." }

    & java -cp $D8Jar com.android.tools.r8.D8 --min-api 26 --classpath $MorpheJar --output $build.FullName $classes
    if ($LASTEXITCODE) { throw "D8 compilation failed ($LASTEXITCODE)." }

    @(
        'Name: Music Cleanup'
        "Version: $version"
        'Description: Patches for Yandex Music, Weather, Mail and Anixart'
        'Patcher-Version: 2.3.0'
        'License: GPLv3'
        ''
    ) | Set-Content -Encoding ascii $manifest
    Copy-Item -LiteralPath $classes -Destination $bundle
    & jar --update --file $bundle --manifest $manifest -C $build.FullName classes.dex LICENSE NOTICE
    if ($LASTEXITCODE) { throw "Bundle packaging failed ($LASTEXITCODE)." }
    Copy-Item -LiteralPath $bundle -Destination (Join-Path $PSScriptRoot 'music-cleanup.mpp')
} finally {
    Pop-Location
}
