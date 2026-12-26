#requires -Version 7.4
$ErrorActionPreference = 'Stop'
$work = Join-Path $PSScriptRoot '../.work'
New-Item -ItemType Directory -Force "$work/kotlinc" | Out-Null

function Get-VerifiedJar([string] $file, [string] $url, [string] $sha256) {
    $path = Join-Path $work $file
    if (!(Test-Path -LiteralPath $path)) {
        Write-Host "Downloading $file"
        $temp = "$path.$([guid]::NewGuid()).tmp"
        Invoke-WebRequest -Uri $url -OutFile $temp -MaximumRetryCount 3
        if ((Get-FileHash $temp).Hash -ne $sha256) { throw "SHA256 mismatch for $url" }
        Move-Item -LiteralPath $temp -Destination $path
    }
    if ((Get-FileHash $path).Hash -ne $sha256) { throw "SHA256 mismatch for $path" }
}

$maven = 'https://repo.maven.apache.org/maven2/org/jetbrains'
Get-VerifiedJar morphe.jar 'https://github.com/MorpheApp/morphe-desktop/releases/download/v2.1.1/morphe-desktop-2.1.1-all.jar' 3A2EFEFD567B44DDE15971A58D5AA649A32ABA30781D3400DC08D688C720168F
Get-VerifiedJar r8.jar 'https://storage.googleapis.com/r8-releases/raw/8.13.17/r8.jar' 98B7741C0ED50BF86174BEA93A62D1879E838FAE6D7166FD4FAC2787E11B3572
Get-VerifiedJar kotlinc/annotations.jar "$maven/annotations/13.0/annotations-13.0.jar" ACE2A10DC8E2D5FD34925ECAC03E4988B2C0F851650C94B8CEF49BA1BD111478
Get-VerifiedJar kotlinc/compiler.jar "$maven/kotlin/kotlin-compiler-embeddable/2.3.0/kotlin-compiler-embeddable-2.3.0.jar" 8DBD882FA58C3D17E683A27390288315F8B490F8E3E3B1BE4DC3E280D37E285A
Get-VerifiedJar kotlinc/coroutines.jar "$maven/kotlinx/kotlinx-coroutines-core-jvm/1.8.0/kotlinx-coroutines-core-jvm-1.8.0.jar" 9860906A1937490BF5F3B06D2F0E10EF451E65B95B269F22DAF68A3D1F5065C5
Get-VerifiedJar kotlinc/daemon.jar "$maven/kotlin/kotlin-daemon-embeddable/2.3.0/kotlin-daemon-embeddable-2.3.0.jar" 39BCB02D8C293AA678554C8B49D7FF84657021709283C6186E3A40806AF9BD10
Get-VerifiedJar kotlinc/reflect.jar "$maven/kotlin/kotlin-reflect/1.6.10/kotlin-reflect-1.6.10.jar" 3277AC102AE17AAD10A55ABEC75FF5696C8D109790396434B496E75087854203
Get-VerifiedJar kotlinc/stdlib.jar "$maven/kotlin/kotlin-stdlib/2.3.0/kotlin-stdlib-2.3.0.jar" 887587C91713250AD52FE14AD9166D042C33835049890E9437F355FFC5A195B1
