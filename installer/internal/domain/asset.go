package domain

import (
	"errors"
	"fmt"
	"strings"
)

var (
	supportedOS   = map[string]bool{"darwin": true, "linux": true, "windows": true}
	supportedArch = map[string]bool{"amd64": true, "arm64": true}
)

// AssetName returns the release binary name for the given platform.
// Format: buddynet-installer-<os>-<arch>, with a .exe suffix on windows so
// the file is directly executable by name on that platform.
// Returns an error if goos is not in {darwin, linux, windows} or arch is not
// in {amd64, arm64}.
func AssetName(goos, arch string) (string, error) {
	if !supportedOS[goos] {
		return "", fmt.Errorf("unsupported os: %q", goos)
	}
	if !supportedArch[arch] {
		return "", fmt.Errorf("unsupported arch: %q", arch)
	}
	name := "buddynet-installer-" + goos + "-" + arch
	if goos == "windows" {
		name += ".exe"
	}
	return name, nil
}

const assetPrefix = "buddynet-installer-"

// ParseAssetName parses a name produced by AssetName back into its os and arch components.
func ParseAssetName(name string) (goos, arch string, err error) {
	if !strings.HasPrefix(name, assetPrefix) {
		return "", "", errors.New("invalid asset name: missing prefix")
	}

	rest := strings.TrimPrefix(name, assetPrefix)
	rest = strings.TrimSuffix(rest, ".exe")

	parts := strings.SplitN(rest, "-", 2)
	if len(parts) != 2 {
		return "", "", errors.New("invalid asset name: expected os-arch format")
	}

	goos = parts[0]
	arch = parts[1]

	if !supportedOS[goos] {
		return "", "", fmt.Errorf("invalid asset name: unsupported os %q", goos)
	}
	if !supportedArch[arch] {
		return "", "", fmt.Errorf("invalid asset name: unsupported arch %q", arch)
	}

	return goos, arch, nil
}
