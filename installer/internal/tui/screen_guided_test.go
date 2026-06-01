package tui

import (
	"strings"
	"testing"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
)

// TestGuidedInstall_LabelHygiene asserts that the Standard_Mode guided-flow
// labels contain no Docker CLI syntax and no Spring Boot property keys.
// Validates: Requirements 4.3
func TestGuidedInstall_LabelHygiene(t *testing.T) {
	state := &app.AppState{
		Config:   domain.DefaultConfig(),
		Platform: domain.PlatformInfo{OS: "linux", Arch: "amd64"},
	}
	m := NewGuidedInstallModel(state, testTheme(), 80, 24)
	view := m.View()

	// Docker CLI syntax that must not appear in the guided flow.
	dockerTerms := []string{
		"docker run",
		"docker pull",
		"docker create",
		"docker start",
		"docker stop",
		"--restart",
		" -v ",
		" -p ",
		" -e ",
		"--volume",
		"--publish",
		"--env",
		"--name",
	}

	for _, term := range dockerTerms {
		if strings.Contains(strings.ToLower(view), strings.ToLower(term)) {
			t.Errorf("guided-flow view contains Docker CLI syntax %q", term)
		}
	}

	// Spring Boot property keys that must not appear in the guided flow.
	springTerms := []string{
		"registry.staleness-threshold-ms",
		"spring.",
		"server.port",
		"application.properties",
	}

	for _, term := range springTerms {
		if strings.Contains(view, term) {
			t.Errorf("guided-flow view contains Spring Boot property key %q", term)
		}
	}
}
