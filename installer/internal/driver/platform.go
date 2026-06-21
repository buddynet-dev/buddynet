package driver

import (
	"runtime"

	"buddynet.dev/installer/internal/domain"
)

// DetectPlatform returns the host operating system and CPU architecture.
func DetectPlatform() domain.PlatformInfo {
	return domain.PlatformInfo{
		OS:   runtime.GOOS,
		Arch: runtime.GOARCH,
	}
}
