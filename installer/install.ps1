# BuddyNet Installer bootstrap script (Windows PowerShell)
# Downloads, verifies, and launches the BuddyNet Installer binary for Windows.
# Usage: irm <url>/install.ps1 | iex
#
# Environment:
#   BUDDYNET_RELEASE_BASE_URL - override the HTTPS release base URL (must start with https://)
#   BUDDYNET_INSTALL_DIR      - override the install directory (default: $env:LOCALAPPDATA\buddynet)
#
# MVP scope: gets "irm | iex" working and leaves a "buddynet" alias usable on
# PATH. Does not implement an uninstall flow for Windows.

$ErrorActionPreference = 'Stop'

# Avoid the (sometimes very slow) progress-bar rendering in Windows PowerShell 5.1.
$ProgressPreference = 'SilentlyContinue'

# Ensure TLS 1.2 is available even on older Windows PowerShell defaults.
[Net.ServicePointManager]::SecurityProtocol = [Net.ServicePointManager]::SecurityProtocol -bor [Net.SecurityProtocolType]::Tls12

# --- Helpers ---

function Die($Message) {
    Write-Host "error: $Message" -ForegroundColor Red
    throw $Message
}

# --- Configuration ---

$ReleaseBaseUrl = if ($env:BUDDYNET_RELEASE_BASE_URL) { $env:BUDDYNET_RELEASE_BASE_URL } else { 'https://buddynet.selimhan.dev' }
$InstallDir = if ($env:BUDDYNET_INSTALL_DIR) { $env:BUDDYNET_INSTALL_DIR } else { Join-Path $env:LOCALAPPDATA 'buddynet' }

# --- Validate base URL is HTTPS ---

if ($ReleaseBaseUrl -notmatch '^https://') {
    Die "secure connection required: release URL must use HTTPS (got: $ReleaseBaseUrl)"
}

# --- Architecture detection ---

function Get-Arch {
    # PROCESSOR_ARCHITEW6432 is set when running a 32-bit PowerShell on a
    # 64-bit Windows install (WOW64); it holds the real underlying arch in
    # that case, overriding the misleading "x86" in PROCESSOR_ARCHITECTURE.
    $arch = $env:PROCESSOR_ARCHITECTURE
    if ($env:PROCESSOR_ARCHITEW6432) {
        $arch = $env:PROCESSOR_ARCHITEW6432
    }
    switch ($arch) {
        'AMD64' { return 'amd64' }
        'ARM64' { return 'arm64' }
        default { Die "unsupported platform: arch=$arch. Only amd64 and arm64 are supported." }
    }
}

$Arch = Get-Arch

# --- Derive asset name (matches Go domain.AssetName: buddynet-installer-<os>-<arch>.exe) ---

$AssetName = "buddynet-installer-windows-$Arch.exe"

# --- Prepare temp paths ---

$BinaryPath = Join-Path $env:TEMP $AssetName
$ChecksumsPath = Join-Path $env:TEMP 'SHA256SUMS.buddynet'

function Remove-TempFiles {
    Remove-Item -Path $BinaryPath -ErrorAction SilentlyContinue
    Remove-Item -Path $ChecksumsPath -ErrorAction SilentlyContinue
}

try {
    # --- Download binary ---

    $BinaryUrl = "$ReleaseBaseUrl/$AssetName"
    $ChecksumsUrl = "$ReleaseBaseUrl/SHA256SUMS"

    Write-Host "Downloading $AssetName ..."
    try {
        Invoke-WebRequest -Uri $BinaryUrl -OutFile $BinaryPath -UseBasicParsing
    } catch {
        Die "network failure: unable to download binary from $BinaryUrl ($($_.Exception.Message))"
    }

    # --- Download SHA256SUMS ---

    Write-Host 'Downloading checksums ...'
    try {
        Invoke-WebRequest -Uri $ChecksumsUrl -OutFile $ChecksumsPath -UseBasicParsing
    } catch {
        Die "verification error: unable to retrieve checksum file from $ChecksumsUrl ($($_.Exception.Message))"
    }

    # --- Extract expected checksum for our asset ---

    $checksumLine = Get-Content -Path $ChecksumsPath |
        Where-Object { $_ -match "\s\*?$([regex]::Escape($AssetName))$" } |
        Select-Object -First 1

    if (-not $checksumLine) {
        Die "verification error: checksum for $AssetName not found in SHA256SUMS"
    }
    $expectedChecksum = ($checksumLine -split '\s+')[0].ToLower()

    # --- Verify checksum ---

    $actualChecksum = (Get-FileHash -Path $BinaryPath -Algorithm SHA256).Hash.ToLower()

    if ($actualChecksum -ne $expectedChecksum) {
        Die "verification failed: SHA-256 mismatch for $AssetName (expected: $expectedChecksum, got: $actualChecksum)"
    }

    Write-Host 'Checksum verified.'

    # --- Install the binary so "buddynet" is available afterwards ---

    $InstallPath = Join-Path $InstallDir 'buddynet.exe'

    New-Item -ItemType Directory -Path $InstallDir -Force | Out-Null
    Move-Item -Path $BinaryPath -Destination $InstallPath -Force

    Write-Host "Installed buddynet to $InstallPath"

    # --- Add to PATH: persist for new shells, and pick it up in this one too ---

    $userPath = [Environment]::GetEnvironmentVariable('PATH', 'User')
    $userPathParts = @(); if ($userPath) { $userPathParts = $userPath -split ';' }
    if ($userPathParts -notcontains $InstallDir) {
        $newUserPath = if ($userPath) { "$userPath;$InstallDir" } else { $InstallDir }
        [Environment]::SetEnvironmentVariable('PATH', $newUserPath, 'User')
        Write-Host "Added $InstallDir to your User PATH (new terminals will pick it up automatically)."
    }
    if (($env:PATH -split ';') -notcontains $InstallDir) {
        $env:PATH = "$env:PATH;$InstallDir"
    }

    # --- Launch the installer ---

    & $InstallPath
} finally {
    Remove-TempFiles
}
