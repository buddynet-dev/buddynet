#!/bin/sh
# Cross-compile the BuddyNet Installer for all supported platforms.
# Produces static binaries (CGO_ENABLED=0) for darwin/linux × amd64/arm64.
#
# Output: dist/buddynet-installer-<os>-<arch>
#
# Usage:
#   ./scripts/build-matrix.sh          # build all targets
#   ./scripts/build-matrix.sh clean    # remove dist/

set -eu

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
DIST_DIR="${PROJECT_ROOT}/dist"
MAIN_PKG="./cmd/installer"
BIN_PREFIX="buddynet-installer"

PLATFORMS="darwin/amd64 darwin/arm64 linux/amd64 linux/arm64"

# --- Clean mode ---

if [ "${1:-}" = "clean" ]; then
    rm -rf "$DIST_DIR"
    printf 'Cleaned %s\n' "$DIST_DIR"
    exit 0
fi

# --- Build ---

mkdir -p "$DIST_DIR"

for platform in $PLATFORMS; do
    os="${platform%/*}"
    arch="${platform#*/}"
    output="${DIST_DIR}/${BIN_PREFIX}-${os}-${arch}"

    printf 'Building %s/%s -> %s\n' "$os" "$arch" "$output"

    CGO_ENABLED=0 GOOS="$os" GOARCH="$arch" \
        go build -trimpath -ldflags="-s -w" -o "$output" "$MAIN_PKG"
done

printf '\nAll binaries built in %s\n' "$DIST_DIR"
ls -lh "$DIST_DIR"
