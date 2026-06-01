#!/bin/sh
# Upload release assets to a GitLab Release for the current tag.
# Uploads: all binaries from dist/, SHA256SUMS, and the bootstrap script (install.sh).
#
# Expects standard GitLab CI environment variables:
#   CI_API_V4_URL    - GitLab API base (e.g. https://gitlab.com/api/v4)
#   CI_PROJECT_ID    - numeric project ID
#   CI_COMMIT_TAG    - the git tag triggering this pipeline
#   CI_JOB_TOKEN     - CI job token for authentication
#
# Usage:
#   ./scripts/release.sh

set -eu

SCRIPT_DIR="$(cd "$(dirname "$0")" && pwd)"
PROJECT_ROOT="$(cd "$SCRIPT_DIR/.." && pwd)"
DIST_DIR="${PROJECT_ROOT}/dist"
INSTALL_SCRIPT="${PROJECT_ROOT}/install.sh"

# --- Validate environment ---

: "${CI_API_V4_URL:?CI_API_V4_URL is not set}"
: "${CI_PROJECT_ID:?CI_PROJECT_ID is not set}"
: "${CI_COMMIT_TAG:?CI_COMMIT_TAG is not set}"
: "${CI_JOB_TOKEN:?CI_JOB_TOKEN is not set}"

if [ ! -d "$DIST_DIR" ]; then
    printf 'error: dist directory not found at %s\n' "$DIST_DIR" >&2
    printf 'Run ./scripts/build-matrix.sh first.\n' >&2
    exit 1
fi

if [ ! -f "$INSTALL_SCRIPT" ]; then
    printf 'error: bootstrap script not found at %s\n' "$INSTALL_SCRIPT" >&2
    exit 1
fi

CHECKSUMS_FILE="${DIST_DIR}/SHA256SUMS"
if [ ! -f "$CHECKSUMS_FILE" ]; then
    printf 'error: SHA256SUMS not found at %s\n' "$CHECKSUMS_FILE" >&2
    printf 'Run ./scripts/checksums.sh first.\n' >&2
    exit 1
fi

# --- API helpers ---

API_BASE="${CI_API_V4_URL}/projects/${CI_PROJECT_ID}"

create_release() {
    printf 'Creating release for tag %s ...\n' "$CI_COMMIT_TAG"

    status=$(curl -s -o /dev/null -w '%{http_code}' \
        --header "JOB-TOKEN: ${CI_JOB_TOKEN}" \
        --header "Content-Type: application/json" \
        --request POST \
        --data "{\"tag_name\": \"${CI_COMMIT_TAG}\", \"name\": \"${CI_COMMIT_TAG}\", \"description\": \"BuddyNet Installer ${CI_COMMIT_TAG}\"}" \
        "${API_BASE}/releases")

    case "$status" in
        201) printf 'Release created.\n' ;;
        409) printf 'Release already exists, continuing with asset upload.\n' ;;
        *)   printf 'error: failed to create release (HTTP %s)\n' "$status" >&2; exit 1 ;;
    esac
}

upload_asset() {
    _file="$1"
    _name="$(basename "$_file")"

    printf 'Uploading %s ...\n' "$_name"

    # Upload the file to the project's package registry (generic packages) for permanent hosting
    _upload_url="${API_BASE}/packages/generic/buddynet-installer/${CI_COMMIT_TAG}/${_name}"

    _upload_status=$(curl -s -o /dev/null -w '%{http_code}' \
        --header "JOB-TOKEN: ${CI_JOB_TOKEN}" \
        --upload-file "$_file" \
        "$_upload_url")

    case "$_upload_status" in
        201|200) ;;
        *)  printf 'error: failed to upload %s (HTTP %s)\n' "$_name" "$_upload_status" >&2
            exit 1 ;;
    esac

    # Create a release link pointing to the uploaded package file
    _link_url="${API_BASE}/releases/${CI_COMMIT_TAG}/assets/links"
    _direct_url="${_upload_url}"

    _link_status=$(curl -s -o /dev/null -w '%{http_code}' \
        --header "JOB-TOKEN: ${CI_JOB_TOKEN}" \
        --header "Content-Type: application/json" \
        --request POST \
        --data "{\"name\": \"${_name}\", \"url\": \"${_direct_url}\", \"link_type\": \"package\"}" \
        "$_link_url")

    case "$_link_status" in
        201|200) printf '  -> linked to release.\n' ;;
        *)  printf 'warning: failed to link %s to release (HTTP %s)\n' "$_name" "$_link_status" >&2 ;;
    esac
}

# --- Main ---

create_release

# Upload binaries
for binary in "$DIST_DIR"/buddynet-installer-*; do
    [ -f "$binary" ] || continue
    upload_asset "$binary"
done

# Upload checksums
upload_asset "$CHECKSUMS_FILE"

# Upload bootstrap script
upload_asset "$INSTALL_SCRIPT"

printf '\nRelease %s published with all assets.\n' "$CI_COMMIT_TAG"
