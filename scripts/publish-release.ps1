# Publishes a signed release APK and updates releases/latest.json in the
# public snapshot bucket. Requires the OCI CLI to be configured.
#
# Usage:
#   pwsh -File scripts/publish-release.ps1 -Notes "first public build"
#   pwsh -File scripts/publish-release.ps1 -Apk path\to.apk -Version 0.1.1 -VersionCode 2
[CmdletBinding()]
param(
    [string]$Apk,
    [string]$Version,
    [int]$VersionCode,
    [string]$Notes = "",
    [string]$Bucket = "apchase-snapshots",
    [string]$BaseUrl = "https://objectstorage.ap-singapore-1.oraclecloud.com/n/ax9oxhda7yii/b/apchase-snapshots/o",
    [switch]$DryRun
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
$GradleFile = Join-Path $Root "android/app/build.gradle.kts"

if (-not $Apk) {
    $Apk = Join-Path $Root "android/app/build/outputs/apk/release/app-release.apk"
}
if (-not (Test-Path $Apk)) { throw "APK not found: $Apk (run gradlew assembleRelease first)" }

if (-not $Version -or -not $VersionCode) {
    $g = Get-Content $GradleFile -Raw
    if (-not $VersionCode) {
        $m = [regex]::Match($g, 'versionCode\s*=\s*(\d+)')
        if (-not $m.Success) { throw "cannot read versionCode from build.gradle.kts" }
        $VersionCode = [int]$m.Groups[1].Value
    }
    if (-not $Version) {
        $m = [regex]::Match($g, 'versionName\s*=\s*"([^"]+)"')
        if (-not $m.Success) { throw "cannot read versionName from build.gradle.kts" }
        $Version = $m.Groups[1].Value
    }
}

$file = Get-Item $Apk
$sha = (Get-FileHash $Apk -Algorithm SHA256).Hash.ToLowerInvariant()
$apkKey = "releases/$Version/apchase-$Version.apk"
$apkUrl = "$BaseUrl/$apkKey"
$latestKey = "releases/latest.json"

$manifest = [ordered]@{
    schema_version = 1
    version_code   = $VersionCode
    version_name   = $Version
    apk_url        = $apkUrl
    sha256         = $sha
    size_bytes     = $file.Length
    published_at   = (Get-Date).ToUniversalTime().ToString("yyyy-MM-ddTHH:mm:ssZ")
    notes          = $Notes
}
$manifestJson = $manifest | ConvertTo-Json -Compress
$tmp = Join-Path $env:TEMP "apchase-latest.json"
Set-Content -Path $tmp -Value $manifestJson -NoNewline -Encoding utf8

Write-Output "apk=$($file.FullName)"
Write-Output "version=$Version ($VersionCode)"
Write-Output "sha256=$sha"
Write-Output "size=$($file.Length)"
Write-Output "manifest=$manifestJson"

if ($DryRun) { Write-Output "dry_run=true"; exit 0 }

& oci os object put --bucket-name $Bucket --file $Apk --name $apkKey --content-type "application/vnd.android.package-archive" --cache-control "public, max-age=31536000, immutable" --force | Out-Null
if ($LASTEXITCODE -ne 0) { throw "APK upload failed" }

& oci os object put --bucket-name $Bucket --file $tmp --name $latestKey --content-type "application/json" --cache-control "public, max-age=300" --force | Out-Null
if ($LASTEXITCODE -ne 0) { throw "manifest upload failed" }

Remove-Item $tmp -Force -ErrorAction SilentlyContinue
Write-Output "published=$apkUrl"
Write-Output "latest=$BaseUrl/$latestKey"
