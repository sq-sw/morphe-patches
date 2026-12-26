#requires -Version 7.4
# Run from the repository root after building and generating the catalog.
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $true
$version = (Get-Content -Raw VERSION).Trim()
if ($version -notmatch '^\d+\.\d+\.\d+$') { throw 'Invalid version' }
if (Test-Path patches-bundle.json) {
    $previous = (Get-Content -Raw patches-bundle.json | ConvertFrom-Json).version
    if ([version]$version -lt [version]$previous) { throw 'Cannot downgrade the published version.' }
    if ($previous -eq $version) { return }
}

if (!$env:GITHUB_REPOSITORY) { throw 'Set GITHUB_REPOSITORY to owner/repository before publishing.' }
$tag = "v$version"
$asset = "patches-$version.mpp"
$commit = git rev-parse HEAD
$tags = gh release list --json tagName --jq '.[].tagName'
if ($tag -notin $tags) {
    Copy-Item music-cleanup.mpp ".work/$asset"
    gh release create $tag ".work/$asset" --title "Music Cleanup $version" --target $commit --notes-file .work/notes.md
}
# A retry may find a published release without the corresponding metadata commit.
$release = gh release view $tag --json assets,publishedAt,body,isDraft,isPrerelease | ConvertFrom-Json
$file = @($release.assets | Where-Object name -eq $asset)
if ($release.isDraft -or $release.isPrerelease -or $file.Count -ne 1 -or $file[0].state -ne 'uploaded') {
    throw "Missing stable release or asset for $tag"
}
$info = [ordered]@{
    created_at = ([datetimeoffset]$release.publishedAt).UtcDateTime.ToString('yyyy-MM-ddTHH:mm:ss')
    description = $release.body.Trim()
    download_url = $file[0].url
    signature_download_url = ''
    version = $version
}
if ($info.download_url -ne "https://github.com/$env:GITHUB_REPOSITORY/releases/download/$tag/$asset") {
    throw 'Unexpected release URL'
}
($info | ConvertTo-Json).Replace("`r`n", "`n") + "`n" | Set-Content -NoNewline patches-bundle.json
git add -- patches-bundle.json patches-list.json
$author = @()
if ($env:GITHUB_ACTIONS -eq 'true') {
    $author = @('-c', 'user.name=github-actions[bot]', '-c', 'user.email=41898282+github-actions[bot]@users.noreply.github.com')
}
git @author commit -m "chore: publish Music Cleanup $tag catalog"
git push origin HEAD:main
