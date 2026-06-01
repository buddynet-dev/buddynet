package domain_test

import (
	"testing"

	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/gen"
	"pgregory.net/rapid"
)

// Feature: registry-installer, Property 14: Platform asset selection
// **Validates: Requirements 2.2, 2.3**
func TestProperty14_PlatformAssetSelection(t *testing.T) {
	validOS := map[string]bool{"darwin": true, "linux": true}
	validArch := map[string]bool{"amd64": true, "arm64": true}

	rapid.Check(t, func(t *rapid.T) {
		platform := gen.GenPlatform(t)
		os := platform.OS
		arch := platform.Arch

		name, err := domain.AssetName(os, arch)
		shouldSucceed := validOS[os] && validArch[arch]

		if shouldSucceed {
			if err != nil {
				t.Fatalf("AssetName(%q, %q) returned unexpected error: %v", os, arch, err)
			}

			// Round-trip: ParseAssetName must recover the original pair
			parsedOS, parsedArch, parseErr := domain.ParseAssetName(name)
			if parseErr != nil {
				t.Fatalf("ParseAssetName(%q) returned unexpected error: %v", name, parseErr)
			}
			if parsedOS != os {
				t.Fatalf("ParseAssetName(%q) OS = %q, want %q", name, parsedOS, os)
			}
			if parsedArch != arch {
				t.Fatalf("ParseAssetName(%q) arch = %q, want %q", name, parsedArch, arch)
			}
		} else {
			if err == nil {
				t.Fatalf("AssetName(%q, %q) = %q, expected error for unsupported platform", os, arch, name)
			}
		}
	})
}
