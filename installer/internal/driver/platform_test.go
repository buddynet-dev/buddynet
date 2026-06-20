package driver

import (
	"runtime"
	"testing"
)

func TestDetectPlatform(t *testing.T) {
	info := DetectPlatform()

	if info.OS != runtime.GOOS {
		t.Errorf("expected OS %q, got %q", runtime.GOOS, info.OS)
	}
	if info.Arch != runtime.GOARCH {
		t.Errorf("expected Arch %q, got %q", runtime.GOARCH, info.Arch)
	}
}
