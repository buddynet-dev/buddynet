package driver

import (
	"runtime"

	"buddynet.dev/installer/internal/domain"
)

// RuntimePlatformDetector detects the host platform from the Go runtime.
type RuntimePlatformDetector struct{}

func (RuntimePlatformDetector) Detect() domain.PlatformInfo {
	return domain.PlatformInfo{
		OS:   runtime.GOOS,
		Arch: runtime.GOARCH,
	}
}
