#!/bin/sh
# BuddyNet Installer bootstrap script (POSIX sh)
# Downloads, verifies, and launches the BuddyNet Installer binary for the host platform.
# Usage: curl -fsSL <url>/install.sh | sh
#
# Environment:
#   BUDDYNET_RELEASE_BASE_URL - override the HTTPS release base URL (must start with https://)

set -eu

# --- Configuration ---

BUDDYNET_RELEASE_BASE_URL="${BUDDYNET_RELEASE_BASE_URL:-https://releases.buddynet.dev/installer/latest}"

# --- Helpers ---

die() {
    printf 'error: %s\n' "$1" >&2
    exit 1
}

cleanup() {
    rm -f "${BINARY_PATH:-}" "${CHECKSUMS_PATH:-}"
}

# --- Validate base URL is HTTPS (R17.4, R17.8) ---

case "$BUDDYNET_RELEASE_BASE_URL" in
    https://*) ;;
    *) die "secure connection required: release URL must use HTTPS (got: $BUDDYNET_RELEASE_BASE_URL)" ;;
esac

# --- Platform detection (R2.1, R2.4) ---

detect_os() {
    _raw="$(uname -s 2>/dev/null)" || die "platform detection failed: unable to determine operating system (uname -s returned an error)"
    case "$_raw" in
        Linux|linux)   echo "linux" ;;
        *)             die "unsupported platform: os=$_raw arch=${ARCH:-unknown}. Only Linux is supported." ;;
    esac
}

detect_arch() {
    _raw="$(uname -m 2>/dev/null)" || die "platform detection failed: unable to determine CPU architecture (uname -m returned an error)"
    case "$_raw" in
        x86_64|amd64)  echo "amd64" ;;
        aarch64|arm64) echo "arm64" ;;
        *)             die "unsupported platform: os=${OS:-unknown} arch=$_raw. Only amd64 and arm64 are supported." ;;
    esac
}

OS="$(detect_os)"
ARCH="$(detect_arch)"

# --- Derive asset name (matches Go domain.AssetName: buddynet-installer-<os>-<arch>) ---

ASSET_NAME="buddynet-installer-${OS}-${ARCH}"

# --- Prepare temp directory ---

WORK_DIR="${TMPDIR:-/tmp}"
BINARY_PATH="${WORK_DIR}/${ASSET_NAME}"
CHECKSUMS_PATH="${WORK_DIR}/SHA256SUMS.buddynet"

trap cleanup EXIT

# --- Download binary (R1.5: HTTPS only, R1.9: 60s stall abort) ---

BINARY_URL="${BUDDYNET_RELEASE_BASE_URL}/${ASSET_NAME}"
CHECKSUMS_URL="${BUDDYNET_RELEASE_BASE_URL}/SHA256SUMS"

printf 'Downloading %s ...\n' "$ASSET_NAME"

if ! curl --proto '=https' --tlsv1.2 -fSL \
    --speed-time 60 --speed-limit 1 \
    -o "$BINARY_PATH" \
    "$BINARY_URL"; then
    rm -f "$BINARY_PATH"
    die "network failure: unable to download binary from $BINARY_URL (connection failed or transfer stalled for 60s)"
fi

# --- Download SHA256SUMS (R1.8: abort if checksum unavailable) ---

printf 'Downloading checksums ...\n'

if ! curl --proto '=https' --tlsv1.2 -fSL \
    --speed-time 60 --speed-limit 1 \
    -o "$CHECKSUMS_PATH" \
    "$CHECKSUMS_URL"; then
    rm -f "$BINARY_PATH" "$CHECKSUMS_PATH"
    die "verification error: unable to retrieve checksum file from $CHECKSUMS_URL"
fi

# --- Extract expected checksum for our asset ---

EXPECTED_CHECKSUM=""

# Standard format: <hash>  <filename> (two spaces, as produced by sha256sum)
EXPECTED_CHECKSUM="$(grep "  ${ASSET_NAME}$" "$CHECKSUMS_PATH" 2>/dev/null | awk '{print $1}')" || true

if [ -z "$EXPECTED_CHECKSUM" ]; then
    # Alternate format: <hash> *<filename> or <hash> <filename> (single space)
    EXPECTED_CHECKSUM="$(grep " [\*]*${ASSET_NAME}$" "$CHECKSUMS_PATH" 2>/dev/null | awk '{print $1}')" || true
fi

if [ -z "$EXPECTED_CHECKSUM" ]; then
    rm -f "$BINARY_PATH" "$CHECKSUMS_PATH"
    die "verification error: checksum for $ASSET_NAME not found in SHA256SUMS"
fi

# --- Compute actual checksum ---

compute_sha256() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum "$1" | awk '{print $1}'
    elif command -v shasum >/dev/null 2>&1; then
        shasum -a 256 "$1" | awk '{print $1}'
    else
        die "no SHA-256 tool available (need sha256sum or shasum)"
    fi
}

ACTUAL_CHECKSUM="$(compute_sha256 "$BINARY_PATH")"

# --- Verify checksum (R1.6, R1.7: delete + exit non-zero on mismatch) ---

if [ "$ACTUAL_CHECKSUM" != "$EXPECTED_CHECKSUM" ]; then
    rm -f "$BINARY_PATH" "$CHECKSUMS_PATH"
    die "verification failed: SHA-256 mismatch for $ASSET_NAME (expected: $EXPECTED_CHECKSUM, got: $ACTUAL_CHECKSUM)"
fi

printf 'Checksum verified.\n'

# --- Launch the installer ---

rm -f "$CHECKSUMS_PATH"
chmod +x "$BINARY_PATH"
exec "$BINARY_PATH"
