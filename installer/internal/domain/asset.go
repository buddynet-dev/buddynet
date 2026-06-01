package domain

import (
	"errors"
	"fmt"
	"strings"
)

var (
	supportedOS   = map[string]bool{"darwin": true, "linux": true}
	supportedArch = map[string]bool{"amd64": true, "arm64": true}
)

// AssetName returns the release binary name for the given platform.
// Format: buddynet-installer-<os>-<arch>.
// Returns an error if os is not in {darwin, linux} or arch is not in {amd64, arm64}.
func AssetName(os, arch string) (string, error) {
	if !supportedOS[os] {
		return "", fmt.Errorf("unsupported os: %q", os)
	}
	if !supportedArch[arch] {
		return "", fmt.Errorf("unsupported arch: %q", arch)
	}
	return "buddynet-installer-" + os + "-" + arch, nil
}

const assetPrefix = "buddynet-installer-"

// ParseAssetName parses a name produced by AssetName back into its os and arch components.
func ParseAssetName(name string) (os, arch string, err error) {
	if !strings.HasPrefix(name, assetPrefix) {
		return "", "", errors.New("invalid asset name: missing prefix")
	}

	rest := strings.TrimPrefix(name, assetPrefix)

	parts := strings.SplitN(rest, "-", 2)
	if len(parts) != 2 {
		return "", "", errors.New("invalid asset name: expected os-arch format")
	}

	os = parts[0]
	arch = parts[1]

	if !supportedOS[os] {
		return "", "", fmt.Errorf("invalid asset name: unsupported os %q", os)
	}
	if !supportedArch[arch] {
		return "", "", fmt.Errorf("invalid asset name: unsupported arch %q", arch)
	}

	return os, arch, nil
}
