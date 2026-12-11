# Runs gitleaks over the full git history of this repo.
# Usage: pwsh -File scripts/secret-scan.ps1
$ErrorActionPreference = 'Stop'
$version = '8.30.1'
$root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
$tool = Join-Path $env:TEMP "gitleaks-$version\gitleaks.exe"

if (-not (Test-Path $tool)) {
    $dir = Split-Path -Parent $tool
    New-Item -ItemType Directory -Force -Path $dir | Out-Null
    $zip = Join-Path $env:TEMP "gitleaks_$version.zip"
    Invoke-WebRequest -UseBasicParsing -Uri "https://github.com/gitleaks/gitleaks/releases/download/v$version/gitleaks_${version}_windows_x64.zip" -OutFile $zip
    Expand-Archive -Path $zip -DestinationPath $dir -Force
}

& $tool git --no-banner --redact -v $root
exit $LASTEXITCODE
