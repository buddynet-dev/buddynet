package tui

import (
	"strings"
	"testing"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	tea "github.com/charmbracelet/bubbletea"
)

func newTestMenuModel() (MenuModel, *app.AppState, *driver.FakeDockerClient) {
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.RegistryAddress = "192.168.1.10"
	state.Config.ImageReference = "sfirat/registry:latest"
	state.Status = domain.StatusRunning
	fake := driver.NewFakeDockerClient()
	m := NewMenuModel(state, testTheme(), fake, nil, 80, 24)
	return m, state, fake
}

func TestMenu_ItemsMatchSpec(t *testing.T) {
	expected := []string{"Start", "Stop", "Restart", "View Logs", "Update", "Change Settings", "Uninstall", "Quit"}
	if len(menuItems) != len(expected) {
		t.Fatalf("len(menuItems) = %d, want %d", len(menuItems), len(expected))
	}
	for i, label := range expected {
		if menuItems[i].label != label {
			t.Errorf("menuItems[%d] = %q, want %q", i, menuItems[i].label, label)
		}
		if menuItems[i].desc == "" {
			t.Errorf("menuItems[%d] (%s) has empty description", i, label)
		}
	}
}

func TestMenu_EnterEmitsCorrectAction(t *testing.T) {
	tests := []struct {
		cursor     int
		wantAction interface{} // menuActionX or app.Transition or "quit"
	}{
		{0, menuActionStart},
		{1, menuActionStop},
		{2, menuActionRestart},
		{3, app.TransitionOpenLogs},
		{4, app.TransitionOpenUpdate},
		{5, app.TransitionMenuAdvanced},
		{6, app.TransitionOpenUninstall},
		{7, "quit"},
	}

	for _, tt := range tests {
		m, _, _ := newTestMenuModel()
		m.loading = false
		m.cursor = tt.cursor

		_, cmd := m.Update(tea.KeyMsg{Type: tea.KeyEnter})
		if cmd == nil {
			t.Fatalf("cursor=%d: expected command", tt.cursor)
		}
		msg := cmd()

		switch want := tt.wantAction.(type) {
		case menuAction:
			req, ok := msg.(menuLifecycleRequestMsg)
			if !ok {
				t.Fatalf("cursor=%d: expected menuLifecycleRequestMsg, got %T", tt.cursor, msg)
			}
			if req.action != want {
				t.Errorf("cursor=%d: action=%d, want=%d", tt.cursor, req.action, want)
			}
		case app.Transition:
			tr, ok := msg.(screenTransitionMsg)
			if !ok {
				t.Fatalf("cursor=%d: expected screenTransitionMsg, got %T", tt.cursor, msg)
			}
			if tr.transition != want {
				t.Errorf("cursor=%d: transition=%d, want=%d", tt.cursor, tr.transition, want)
			}
		case string: // "quit"
			if _, ok := msg.(tea.QuitMsg); !ok {
				t.Fatalf("cursor=%d: expected tea.QuitMsg, got %T", tt.cursor, msg)
			}
		}
	}
}

func TestMenu_Navigation(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false

	// Down moves cursor, up moves back, clamped at bounds.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyDown})
	if m.cursor != 1 {
		t.Fatalf("down: got %d, want 1", m.cursor)
	}
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyUp})
	if m.cursor != 0 {
		t.Fatalf("up: got %d, want 0", m.cursor)
	}
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyUp})
	if m.cursor != 0 {
		t.Fatal("up at top should clamp")
	}

	// j/k vim navigation
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'j'}})
	if m.cursor != 1 {
		t.Fatal("j should move down")
	}
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'k'}})
	if m.cursor != 0 {
		t.Fatal("k should move up")
	}
}

func TestMenu_ViewShowsStatus(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false
	m.status = domain.StatusRunning
	m.hostPort = 1881
	m.imageRef = "sfirat/registry:latest"

	view := m.View()
	for _, want := range []string{"[running]", "192.168.1.10:1881", "sfirat/registry:latest"} {
		if !strings.Contains(view, want) {
			t.Errorf("view missing %q", want)
		}
	}
}

func TestMenu_InspectUpdatesStatus(t *testing.T) {
	m, state, _ := newTestMenuModel()

	m, _ = m.Update(menuInspectResultMsg{
		result: domain.InspectResult{Exists: true, DockerState: "running", HostPort: 1881, ImageRef: "sfirat/registry:v2.0"},
	})

	if m.status != domain.StatusRunning || state.Status != domain.StatusRunning {
		t.Fatal("expected running")
	}
	if m.imageRef != "sfirat/registry:v2.0" {
		t.Fatalf("imageRef = %q", m.imageRef)
	}
}

func TestMenu_InspectError_ShowsUnavailable(t *testing.T) {
	m, state, _ := newTestMenuModel()
	m, _ = m.Update(menuInspectResultMsg{err: errForTest("fail")})

	if m.status != domain.StatusUnavailable || state.Status != domain.StatusUnavailable {
		t.Fatal("expected unavailable on inspect error")
	}
}

func TestMenu_LifecycleFlow(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false
	// Set status to stopped so Start goes through the full lifecycle path
	// (not the idempotent shortcut for already-running).
	m.status = domain.StatusStopped

	// Request start → sets active state.
	m, _ = m.Update(menuLifecycleRequestMsg{action: menuActionStart})
	if !m.lifecycleActive || m.lifecycleAction != "Starting" {
		t.Fatal("expected lifecycle active with Starting")
	}

	// Navigation blocked during lifecycle.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyDown})
	if m.cursor != 0 {
		t.Fatal("navigation should be blocked during lifecycle")
	}

	// Done → shows result.
	m, _ = m.Update(app.LifecycleDoneMsg{Action: app.ActionStart, Status: domain.StatusRunning})
	if m.lifecycleActive || !m.lifecycleShowing {
		t.Fatal("expected showing result after done")
	}
	if !strings.Contains(m.lifecycleResult, "running") {
		t.Fatalf("result = %q, want 'running'", m.lifecycleResult)
	}

	// Any key clears result.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'x'}})
	if m.lifecycleShowing || m.lifecycleResult != "" {
		t.Fatal("keypress should clear result")
	}
}

func TestMenu_LifecycleError(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.lifecycleActive = true

	fe := domain.FriendlyError{Summary: "timeout", Recoverable: true}
	m, _ = m.Update(app.LifecycleDoneMsg{Action: app.ActionStart, Status: domain.StatusStopped, Err: &fe})

	if m.lifecycleErr != "timeout" {
		t.Fatalf("lifecycleErr = %q, want 'timeout'", m.lifecycleErr)
	}
	if m.status != domain.StatusStopped {
		t.Fatal("expected stopped after error")
	}
}

func TestMenu_RefreshKey(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false

	m, cmd := m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'r'}})
	if !m.loading || cmd == nil {
		t.Fatal("'r' should trigger refresh")
	}
}

func TestMenu_RefreshSuppressedDuringLifecycle(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.lifecycleActive = true
	m, cmd := m.Update(menuRefreshTickMsg{})
	if m.refreshing || cmd != nil {
		t.Fatal("refresh should be suppressed during lifecycle")
	}
}

type errForTest string

func (e errForTest) Error() string { return string(e) }
