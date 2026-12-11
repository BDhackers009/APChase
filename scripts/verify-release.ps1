# Fails if debug-only / dangerous symbols leak into a release APK.
# Usage: pwsh -File scripts/verify-release.ps1 -Apk path\to\app-release.apk
[CmdletBinding()]
param(
    [string]$Apk = (Join-Path (Split-Path -Parent $PSScriptRoot) 'android/app/build/outputs/apk/release/app-release.apk'),
    [string[]]$Forbidden = @('mockSign', 'setMockSign', 'Test sign', 'MOCK_SIGN_DELAY_MS')
)

$ErrorActionPreference = 'Stop'
if (-not (Test-Path $Apk)) { throw "APK not found: $Apk" }

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($Apk)
$hits = New-Object System.Collections.Generic.List[string]
try {
    foreach ($entry in $zip.Entries) {
        if (-not $entry.FullName.EndsWith('.dex')) { continue }
        $ms = New-Object System.IO.MemoryStream
        $entry.Open().CopyTo($ms)
        $text = [System.Text.Encoding]::UTF8.GetString($ms.ToArray())
        foreach ($needle in $Forbidden) {
            if ($text.Contains($needle)) { $hits.Add("$($entry.FullName): $needle") }
        }
    }
} finally { $zip.Dispose() }

Write-Output "apk=$Apk"
Write-Output "size=$((Get-Item $Apk).Length)"
Write-Output "sha256=$((Get-FileHash $Apk -Algorithm SHA256).Hash.ToLowerInvariant())"

if ($hits.Count -gt 0) {
    Write-Output 'FORBIDDEN SYMBOLS PRESENT:'
    $hits | ForEach-Object { Write-Output "  $_" }
    exit 1
}
Write-Output 'release gate: clean'
exit 0
