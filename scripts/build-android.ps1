[CmdletBinding()]
param(
    # Opt-in only: enables the apu-core snapshot-read feature in both the
    # host (bindgen) and Android builds. Default OFF — the normal Android
    # build and its behaviour are unchanged. The UniFFI snapshot surface
    # (constructor params, EngineConfig fields) exists either way; this
    # switch only compiles the reader into apu-core.
    [switch]$SnapshotRead
)

$ErrorActionPreference = "Stop"
$Root = Split-Path -Parent $PSScriptRoot
Set-Location $Root

function Fail([string]$Message) {
    throw $Message
}

function Invoke-Native {
    param(
        [Parameter(Mandatory = $true)][string]$Command,
        [Parameter(Mandatory = $true)][string[]]$Arguments
    )
    & $Command @Arguments
    if ($LASTEXITCODE -ne 0) {
        Fail "command failed: $Command"
    }
}

foreach ($Tool in @("cargo", "rustup", "cargo-ndk", "uniffi-bindgen")) {
    if (-not (Get-Command $Tool -ErrorAction SilentlyContinue)) {
        Fail "required tool not found: $Tool"
    }
}

function Find-Ndk {
    if ($env:ANDROID_NDK_HOME) {
        return $env:ANDROID_NDK_HOME
    }
    if ($env:ANDROID_NDK_ROOT) {
        return $env:ANDROID_NDK_ROOT
    }
    $SdkRoot = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { $env:ANDROID_SDK_ROOT }
    if (-not $SdkRoot) {
        Fail "set ANDROID_NDK_HOME to an Android NDK r28 or newer"
    }
    $NdkRoot = Join-Path $SdkRoot "ndk"
    if (-not (Test-Path $NdkRoot)) {
        Fail "set ANDROID_NDK_HOME to an Android NDK r28 or newer"
    }
    $Candidate = Get-ChildItem -Path $NdkRoot -Directory `
        | Sort-Object { [version]$_.Name } `
        | Select-Object -Last 1
    if (-not $Candidate) {
        Fail "set ANDROID_NDK_HOME to an Android NDK r28 or newer"
    }
    return $Candidate.FullName
}

$NdkPath = Find-Ndk
$SourceProperties = Join-Path $NdkPath "source.properties"
if (-not (Test-Path $SourceProperties)) {
    Fail "NDK source.properties not found"
}
$Properties = Get-Content -LiteralPath $SourceProperties -Raw
$RevisionMatch = [regex]::Match($Properties, "(?m)^Pkg\.Revision\s*=\s*(.+?)\s*$")
if (-not $RevisionMatch.Success) {
    Fail "could not read the NDK revision"
}
$NdkRevision = $RevisionMatch.Groups[1].Value
$NdkMajor = 0
if (-not [int]::TryParse($NdkRevision.Split(".")[0], [ref]$NdkMajor)) {
    Fail "could not read the NDK revision"
}
if ($NdkMajor -lt 28) {
    Fail "Android NDK r28 or newer is required"
}
$env:ANDROID_NDK_HOME = $NdkPath
$env:ANDROID_NDK_ROOT = $NdkPath

$BindgenVersion = (& uniffi-bindgen --version | Out-String).Trim()
if ($LASTEXITCODE -ne 0 -or $BindgenVersion -notlike "*0.32.2*") {
    Fail "uniffi-bindgen 0.32.2 is required"
}

Invoke-Native "rustup" @("target", "add", "aarch64-linux-android", "armv7-linux-androideabi")

$Profile = "android-release"
$FeatureArgs = @()
if ($SnapshotRead) { $FeatureArgs += @("--features", "snapshot-read") }
$HostLibrary = Join-Path $Root "target/$Profile/apu_ffi.dll"
if ($IsLinux) {
    $HostLibrary = Join-Path $Root "target/$Profile/libapu_ffi.so"
} elseif ($env:OS -ne "Windows_NT") {
    $HostLibrary = Join-Path $Root "target/$Profile/libapu_ffi.dylib"
}

# bindgen reads UniFFI metadata from host library symbols; strip removes them on Linux/macOS.
$PreviousStrip = $env:CARGO_PROFILE_ANDROID_RELEASE_STRIP
try {
    $env:CARGO_PROFILE_ANDROID_RELEASE_STRIP = "false"
    $HostBuildArgs = @("build", "--locked", "--profile", $Profile, "-p", "apu-ffi") + $FeatureArgs
    Invoke-Native "cargo" $HostBuildArgs
} finally {
    if ($null -eq $PreviousStrip) {
        Remove-Item Env:CARGO_PROFILE_ANDROID_RELEASE_STRIP -ErrorAction SilentlyContinue
    } else {
        $env:CARGO_PROFILE_ANDROID_RELEASE_STRIP = $PreviousStrip
    }
}
if (-not (Test-Path $HostLibrary)) {
    Fail "host cdylib was not produced"
}

$KotlinSourceRoot = if ($env:APU_KOTLIN_SOURCE_ROOT) {
    $env:APU_KOTLIN_SOURCE_ROOT
} else {
    Join-Path $Root "android/app/src/main/java"
}
$KotlinStaging = Join-Path $Root "target/uniffi-kotlin"
if (Test-Path $KotlinStaging) {
    Remove-Item -LiteralPath $KotlinStaging -Recurse -Force
}
Invoke-Native "uniffi-bindgen" @(
    "generate",
    "--config", (Join-Path $Root "crates/apu-ffi/uniffi.toml"),
    "--library", $HostLibrary,
    "--language", "kotlin",
    "--out-dir", $KotlinStaging
)

$GeneratedPackage = Join-Path $KotlinStaging "com/bdhackers/aputui/engine"
if (-not (Test-Path $GeneratedPackage)) {
    Fail "generated Kotlin package was not found"
}
$PackageDestination = Join-Path $KotlinSourceRoot "com/bdhackers/aputui/engine"
if (Test-Path $PackageDestination) {
    Remove-Item -LiteralPath $PackageDestination -Recurse -Force
}
$PackageParent = Split-Path -Parent $PackageDestination
New-Item -ItemType Directory -Path $PackageParent -Force | Out-Null
Copy-Item -LiteralPath $GeneratedPackage -Destination $PackageDestination -Recurse -Force

$JniLibs = Join-Path $Root "android/app/src/main/jniLibs"
New-Item -ItemType Directory -Path $JniLibs -Force | Out-Null
$AndroidBuildArgs = @(
    "ndk",
    "-t", "arm64-v8a",
    "-t", "armeabi-v7a",
    "-o", $JniLibs,
    "build",
    "--locked",
    "--profile", $Profile,
    "-p", "apu-ffi"
) + $FeatureArgs
Invoke-Native "cargo" $AndroidBuildArgs

foreach ($Abi in @("arm64-v8a", "armeabi-v7a")) {
    $Library = Join-Path $JniLibs "$Abi/libapu_ffi.so"
    if (-not (Test-Path $Library)) {
        Fail "missing Android library for $Abi"
    }
}

Write-Host "Android UniFFI build complete."
