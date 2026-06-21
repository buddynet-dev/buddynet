#!/bin/sh
# Generate SHA-256 checksums for all built binaries.
# Reads binaries from dist/ and writes dist/SHA256SUMS.
#
# Output format: <sha256>  <filename>  (two-space separator, filename only — no path)
#
# Usage:
#   ./scripts/checksums.sh

set -eu

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
DIST_DIR="${PROJECT_ROOT}/dist"
CHECKSUMS_FILE="${DIST_DIR}/SHA256SUMS"
BIN_PREFIX="buddynet-installer"

# --- Validate dist directory exists and has binaries ---

if [ ! -d "$DIST_DIR" ]; then
    printf 'error: dist directory not found at %s\n' "$DIST_DIR" >&2
    printf 'Run ./scripts/build-matrix.sh first.\n' >&2
    exit 1
fi

# --- Detect SHA-256 tool ---

if command -v sha256sum >/dev/null 2>&1; then
    sha256_cmd="sha256sum"
elif command -v shasum >/dev/null 2>&1; then
    sha256_cmd="shasum -a 256"
else
    printf 'error: no SHA-256 tool available (need sha256sum or shasum)\n' >&2
    exit 1
fi

# --- Compute checksums ---

found=0
: > "$CHECKSUMS_FILE"

for binary in "$DIST_DIR"/${BIN_PREFIX}-*; do
    [ -f "$binary" ] || continue
    filename="$(basename "$binary")"
    hash="$(cd "$DIST_DIR" && $sha256_cmd "$filename" | awk '{print $1}')"
    printf '%s  %s\n' "$hash" "$filename" >> "$CHECKSUMS_FILE"
    found=$((found + 1))
done

if [ "$found" -eq 0 ]; then
    rm -f "$CHECKSUMS_FILE"
    printf 'error: no binaries matching %s-* found in %s\n' "$BIN_PREFIX" "$DIST_DIR" >&2
    printf 'Run ./scripts/build-matrix.sh first.\n' >&2
    exit 1
fi

printf 'SHA256SUMS written (%d binaries):\n' "$found"
cat "$CHECKSUMS_FILE"
