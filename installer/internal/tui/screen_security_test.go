package tui

import (
	"strings"
	"testing"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	tea "github.com/charmbracelet/bubbletea"
)

func TestSecurityReview_LatestTag_ShowsMutabilityWarning(t *testing.T) {
	// R17.2: When the image tag is "latest", the view displays a warning
	// that the tag is mutable.
	state := testAppState()
	state.Config = domain.DefaultConfig() // ImageTag = "latest"

	m := NewSecurityReviewModel(state, testTheme(), 80, 24)
	view := m.View()

	if !strings.Contains(view, "latest") {
		t.Error("expected view to mention 'latest' tag")
	}
	if !strings.Contains(view, "mutable") {
		t.Error("expected view to contain mutability warning for latest tag")
	}
}

func TestSecurityReview_LatestTag_ShowsPinPrompt(t *testing.T) {
	// R17.2: When the image tag is "latest", the view presents a control
	// to pin to a specific version tag.
	state := testAppState()
	state.Config = domain.DefaultConfig() // ImageTag = "latest"

	m := NewSecurityReviewModel(state, testTheme(), 80, 24)
	view := m.View()

	if !strings.Contains(view, "Pin to a specific tag") {
		t.Error("expected view to contain pin prompt control when tag is latest")
	}
}

func TestSecurityReview_NonLatestTag_NoPinPrompt(t *testing.T) {
	// R17.2: When the image tag is NOT "latest", no pin prompt is shown.
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.ImageTag = "1.2.3"

	m := NewSecurityReviewModel(state, testTheme(), 80, 24)
	view := m.View()

	if strings.Contains(view, "mutable") {
		t.Error("expected no mutability warning for non-latest tag")
	}
	if strings.Contains(view, "Pin to a specific tag") {
		t.Error("expected no pin prompt for non-latest tag")
	}
}

func TestSecurityReview_NoAuthWarning(t *testing.T) {
	// R17.3: The view always warns that the registry exposes the port
	// without authentication and recommends a trusted network.
	state := testAppState()
	state.Config = domain.DefaultConfig()

	m := NewSecurityReviewModel(state, testTheme(), 80, 24)
	view := m.View()

	if !strings.Contains(view, "No authentication") {
		t.Error("expected view to contain no-authentication warning")
	}
	if !strings.Contains(view, "trusted network") {
		t.Error("expected view to recommend running on a trusted network only")
	}
}

func TestSecurityReview_NoAuthWarning_NonLatestTag(t *testing.T) {
	// R17.3: The no-auth warning is present regardless of the tag.
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.ImageTag = "v2.0.0"

	m := NewSecurityReviewModel(state, testTheme(), 80, 24)
	view := m.View()

	if !strings.Contains(view, "No authentication") {
		t.Error("expected no-auth warning even with non-latest tag")
	}
	if !strings.Contains(view, "trusted network") {
		t.Error("expected trusted network recommendation even with non-latest tag")
	}
}

func TestSecurityReview_DisplaysFullImageReference(t *testing.T) {
	// R17.7: The view displays the full assembled image reference including tag.
	state := testAppState()
	state.Config = domain.DefaultConfig() // ImageTag = "latest"

	m := NewSecurityReviewModel(state, testTheme(), 80, 24)
	view := m.View()

	expectedRef := "sfirat/registry:latest"
	if !strings.Contains(view, expectedRef) {
		t.Errorf("expected view to contain full image reference %q", expectedRef)
	}
}

func TestSecurityReview_DisplaysFullImageReference_CustomTag(t *testing.T) {
	// R17.7: The full image reference includes the user-specified tag.
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.ImageTag = "3.1.4"

	m := NewSecurityReviewModel(state, testTheme(), 80, 24)
	view := m.View()

	expectedRef := "sfirat/registry:3.1.4"
	if !strings.Contains(view, expectedRef) {
		t.Errorf("expected view to contain full image reference %q", expectedRef)
	}
}

func TestSecurityReview_ProceedTransition(t *testing.T) {
	// Pressing enter on the Proceed control triggers TransitionProceedPull.
	state := testAppState()
	state.Config = domain.DefaultConfig()

	m := NewSecurityReviewModel(state, testTheme(), 80, 24)
	// Default focus is on Proceed (index 0).
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	if m.Transition() != app.TransitionProceedPull {
		t.Errorf("expected TransitionProceedPull, got %d", m.Transition())
	}
}

func TestSecurityReview_CancelTransition(t *testing.T) {
	// Navigating to Cancel and pressing enter triggers TransitionSecurityCancel.
	state := testAppState()
	state.Config = domain.DefaultConfig()

	m := NewSecurityReviewModel(state, testTheme(), 80, 24)
	// Move focus down to Cancel.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyDown})
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	if m.Transition() != app.TransitionSecurityCancel {
		t.Errorf("expected TransitionSecurityCancel, got %d", m.Transition())
	}
}

func TestSecurityReview_PinInput_ChangesTag(t *testing.T) {
	// R17.2: Selecting the pin control and entering a tag updates the config.
	state := testAppState()
	state.Config = domain.DefaultConfig() // ImageTag = "latest"

	m := NewSecurityReviewModel(state, testTheme(), 80, 24)
	// Navigate to Pin control (Proceed=0, Cancel=1, Pin=2).
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyDown})
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyDown})
	// Activate pin input.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	if !m.pinning {
		t.Fatal("expected model to be in pinning mode")
	}

	// Type a tag.
	for _, ch := range "1.0.0" {
		m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{ch}})
	}
	// Confirm.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	if m.pinning {
		t.Error("expected pinning mode to end after confirming")
	}
	if state.Config.ImageTag != "1.0.0" {
		t.Errorf("expected ImageTag to be '1.0.0', got %q", state.Config.ImageTag)
	}
}
