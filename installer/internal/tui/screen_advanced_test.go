package tui

import (
	"testing"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	tea "github.com/charmbracelet/bubbletea"
)

func newTestAdvancedModel() (AdvancedSettingsModel, *app.AppState) {
	state := &app.AppState{
		Config: domain.DefaultConfig(),
	}
	theme := newNoColorTheme()
	m := NewAdvancedSettingsModel(state, theme, 80, 24)
	return m, state
}

func TestAdvanced_InvalidPort_ShowsError_BlocksSave(t *testing.T) {
	m, _ := newTestAdvancedModel()

	// Set an invalid port (out of range).
	m.inputs[fieldHostPort].SetValue("99999")

	err := m.validateField(fieldHostPort)
	if err == "" {
		t.Fatal("expected validation error for port 99999")
	}
	if m.AllValid() {
		t.Fatal("expected AllValid() to be false with invalid port")
	}
}

func TestAdvanced_InvalidStaleness_ShowsError_BlocksSave(t *testing.T) {
	m, _ := newTestAdvancedModel()

	// Set an invalid staleness (out of range).
	m.inputs[fieldStaleness].SetValue("0")

	err := m.validateField(fieldStaleness)
	if err == "" {
		t.Fatal("expected validation error for staleness 0")
	}
	if m.AllValid() {
		t.Fatal("expected AllValid() to be false with invalid staleness")
	}
}

func TestAdvanced_InvalidRestartPolicy_ShowsError_BlocksSave(t *testing.T) {
	m, _ := newTestAdvancedModel()

	// Set an invalid restart policy.
	m.inputs[fieldRestartPolicy].SetValue("invalid-policy")

	err := m.validateField(fieldRestartPolicy)
	if err == "" {
		t.Fatal("expected validation error for invalid restart policy")
	}
	if m.AllValid() {
		t.Fatal("expected AllValid() to be false with invalid restart policy")
	}
}

func TestAdvanced_ValidValues_SaveCorrectly(t *testing.T) {
	m, state := newTestAdvancedModel()

	// Set all valid values.
	m.inputs[fieldHostPort].SetValue("8080")
	m.inputs[fieldStaleness].SetValue("3000")
	m.inputs[fieldImageTag].SetValue("v2.0.0")
	m.inputs[fieldRestartPolicy].SetValue("always")
	m.inputs[fieldVolumes].SetValue("/data:/app/data")
	m.inputs[fieldEnvVars].SetValue("MY_VAR=hello")

	if !m.AllValid() {
		t.Fatal("expected AllValid() to be true with all valid values")
	}

	// Navigate to the save button and press enter.
	m.cursor = int(fieldCount) // move to submit row
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	// Verify the config was updated.
	if state.Config.HostPort != 8080 {
		t.Errorf("expected HostPort=8080, got %d", state.Config.HostPort)
	}
	if state.Config.StalenessMs != 3000 {
		t.Errorf("expected StalenessMs=3000, got %d", state.Config.StalenessMs)
	}
	if state.Config.ImageTag != "v2.0.0" {
		t.Errorf("expected ImageTag=v2.0.0, got %q", state.Config.ImageTag)
	}
	if state.Config.RestartPolicy != "always" {
		t.Errorf("expected RestartPolicy=always, got %q", state.Config.RestartPolicy)
	}
	if len(state.Config.VolumeMappings) != 1 || state.Config.VolumeMappings[0].HostPath != "/data" {
		t.Errorf("expected volume /data:/app/data, got %v", state.Config.VolumeMappings)
	}
	if len(state.Config.EnvVars) != 1 || state.Config.EnvVars[0].Name != "MY_VAR" {
		t.Errorf("expected env MY_VAR=hello, got %v", state.Config.EnvVars)
	}

	// Verify transition was triggered.
	tr := m.Transition()
	if tr != app.TransitionSaveAdvanced {
		t.Errorf("expected TransitionSaveAdvanced, got %d", tr)
	}
}

func TestAdvanced_InvalidValues_BlockSaveButton(t *testing.T) {
	m, state := newTestAdvancedModel()

	originalPort := state.Config.HostPort

	// Set an invalid port.
	m.inputs[fieldHostPort].SetValue("0")

	// Try to save via the submit button.
	m.cursor = int(fieldCount)
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	// Config should NOT have been updated.
	if state.Config.HostPort != originalPort {
		t.Errorf("expected config unchanged, but HostPort changed to %d", state.Config.HostPort)
	}

	// Transition should NOT have been triggered.
	tr := m.Transition()
	if tr != -1 {
		t.Errorf("expected no transition, got %d", tr)
	}
}

func TestAdvanced_ViewShowsInlineErrors(t *testing.T) {
	m, _ := newTestAdvancedModel()

	// Set invalid values.
	m.inputs[fieldHostPort].SetValue("0")
	m.inputs[fieldRestartPolicy].SetValue("bad")

	// Trigger validation by calling validateField (normally done on keystroke).
	m.errors[fieldHostPort] = m.validateField(fieldHostPort)
	m.errors[fieldRestartPolicy] = m.validateField(fieldRestartPolicy)

	view := m.View()

	if !containsAny(view, "must be 1-65535") {
		t.Error("expected port validation error in view")
	}
	if !containsAny(view, "must be one of") {
		t.Error("expected restart policy validation error in view")
	}
}

func TestAdvanced_PrePopulatesFromConfig(t *testing.T) {
	state := &app.AppState{
		Config: domain.RegistryConfig{
			HostPort:      9090,
			StalenessMs:   5000,
			ImageTag:      "v1.5.0",
			RestartPolicy: "on-failure",
		},
	}
	theme := newNoColorTheme()
	m := NewAdvancedSettingsModel(state, theme, 80, 24)

	if m.inputs[fieldHostPort].Value() != "9090" {
		t.Errorf("expected port pre-populated as 9090, got %q", m.inputs[fieldHostPort].Value())
	}
	if m.inputs[fieldStaleness].Value() != "5000" {
		t.Errorf("expected staleness pre-populated as 5000, got %q", m.inputs[fieldStaleness].Value())
	}
	if m.inputs[fieldImageTag].Value() != "v1.5.0" {
		t.Errorf("expected image tag pre-populated as v1.5.0, got %q", m.inputs[fieldImageTag].Value())
	}
	if m.inputs[fieldRestartPolicy].Value() != "on-failure" {
		t.Errorf("expected restart policy pre-populated as on-failure, got %q", m.inputs[fieldRestartPolicy].Value())
	}
}

// containsAny checks if s contains substr (case-sensitive).
func containsAny(s, substr string) bool {
	return len(s) > 0 && len(substr) > 0 && contains(s, substr)
}

func contains(s, substr string) bool {
	for i := 0; i <= len(s)-len(substr); i++ {
		if s[i:i+len(substr)] == substr {
			return true
		}
	}
	return false
}
