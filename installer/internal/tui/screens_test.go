package tui

import (
	"errors"
	"strings"
	"testing"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	tea "github.com/charmbracelet/bubbletea"
)

// fakeConfigStore is a minimal ConfigStore for testing.
type fakeConfigStore struct {
	saved   *domain.RegistryConfig
	saveErr error
	path    string
}

func (f *fakeConfigStore) Path() (string, error) { return f.path, nil }
func (f *fakeConfigStore) Load() (domain.RegistryConfig, error) {
	return domain.DefaultConfig(), nil
}
func (f *fakeConfigStore) Save(cfg domain.RegistryConfig) error {
	if f.saveErr != nil {
		return f.saveErr
	}
	f.saved = &cfg
	return nil
}

var _ driver.ConfigStore = (*fakeConfigStore)(nil)

// --- Guided Install ---

func TestGuidedInstall_ConfirmAndAdvanced(t *testing.T) {
	state := &app.AppState{
		Config:   domain.DefaultConfig(),
		Platform: domain.PlatformInfo{OS: "linux", Arch: "amd64"},
	}
	m := NewGuidedInstallModel(state, testTheme(), 80, 24)
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{' '}}) // skip typewriter

	// Default selection is install → confirm triggers transition.
	_, cmd := m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	if tr, ok := extractTransition(cmd); !ok || tr != app.TransitionConfirmInstall {
		t.Fatalf("confirm: got transition %d, ok=%v", tr, ok)
	}

	// Navigate to advanced → triggers that transition.
	m2 := NewGuidedInstallModel(state, testTheme(), 80, 24)
	m2, _ = m2.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{' '}})
	m2, _ = m2.Update(tea.KeyMsg{Type: tea.KeyDown})
	_, cmd = m2.Update(tea.KeyMsg{Type: tea.KeyEnter})
	if tr, ok := extractTransition(cmd); !ok || tr != app.TransitionOpenAdvanced {
		t.Fatalf("advanced: got transition %d, ok=%v", tr, ok)
	}
}

func TestGuidedInstall_TypewriterSkippable(t *testing.T) {
	state := &app.AppState{Config: domain.DefaultConfig(), Platform: domain.PlatformInfo{OS: "linux", Arch: "amd64"}}
	m := NewGuidedInstallModel(state, testTheme(), 80, 24)
	if m.introDone {
		t.Fatal("should start with typewriter active")
	}
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'x'}})
	if !m.introDone {
		t.Fatal("keypress should skip typewriter")
	}
}

func TestGuidedInstall_ViewShowsDefaults(t *testing.T) {
	state := &app.AppState{Config: domain.DefaultConfig(), Platform: domain.PlatformInfo{OS: "linux", Arch: "amd64"}}
	m := NewGuidedInstallModel(state, testTheme(), 80, 24)
	m.introDone = true
	view := m.View()
	if !strings.Contains(view, "1881") || !strings.Contains(view, "1500") {
		t.Fatalf("view should show default port and staleness, got:\n%s", view)
	}
}

// --- Update Flow ---

func TestUpdate_FullSuccessFlow(t *testing.T) {
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.ImageReference = "sfirat/registry:v1.0"
	state.Config.ImageTag = "v1.0"
	state.Status = domain.StatusRunning

	fake := driver.NewFakeDockerClient()
	cs := &fakeConfigStore{}
	m := NewUpdateModel(state, testTheme(), fake, cs, 80, 24, "v2.0")

	// Pull starts.
	m, _ = m.Update(updatePullStartedMsg{ch: fakePullChannel([]domain.PullProgress{{Done: true}})})
	if m.phase != updatePhasePulling {
		t.Fatalf("expected pulling, got %d", m.phase)
	}

	// Pull completes → stopping.
	m, _ = m.Update(updatePullProgressMsg{progress: domain.PullProgress{Done: true}})
	if m.phase != updatePhaseStopping {
		t.Fatalf("expected stopping, got %d", m.phase)
	}

	// Stop → remove → create → done.
	m, _ = m.Update(updateStopDoneMsg{})
	if m.phase != updatePhaseRemoving {
		t.Fatalf("expected removing, got %d", m.phase)
	}
	m, _ = m.Update(updateRemoveDoneMsg{})
	if m.phase != updatePhaseCreating {
		t.Fatalf("expected creating, got %d", m.phase)
	}
	m, _ = m.Update(updateCreateDoneMsg{})
	if m.phase != updatePhaseDone {
		t.Fatalf("expected done, got %d", m.phase)
	}

	// Config updated, view shows both refs.
	if state.Config.ImageReference != "sfirat/registry:v2.0" {
		t.Fatalf("image ref = %q", state.Config.ImageReference)
	}
	view := m.View()
	if !strings.Contains(view, "v1.0") || !strings.Contains(view, "v2.0") {
		t.Fatal("done view should show old and new refs")
	}
}

func TestUpdate_PullFailure_LeavesContainerUntouched(t *testing.T) {
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.ImageReference = "sfirat/registry:v1.0"
	state.Status = domain.StatusRunning

	fake := driver.NewFakeDockerClient()
	m := NewUpdateModel(state, testTheme(), fake, &fakeConfigStore{}, 80, 24, "v2.0")

	m, _ = m.Update(updatePullStartedMsg{err: errors.New("network error")})
	if m.phase != updatePhasePullFailed {
		t.Fatalf("expected pull failed, got %d", m.phase)
	}
	for _, c := range fake.Calls() {
		if strings.Contains(c, "Stop") || strings.Contains(c, "Remove") || strings.Contains(c, "Create") {
			t.Fatalf("unexpected Docker call after pull failure: %s", c)
		}
	}
}

func TestUpdate_FailureAfterRemoval_OffersRecreate(t *testing.T) {
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.ImageReference = "sfirat/registry:v1.0"
	state.Status = domain.StatusRunning

	fake := driver.NewFakeDockerClient()
	m := NewUpdateModel(state, testTheme(), fake, &fakeConfigStore{}, 80, 24, "v2.0")

	m, _ = m.Update(updatePullStartedMsg{ch: fakePullChannel([]domain.PullProgress{{Done: true}})})
	m, _ = m.Update(updatePullProgressMsg{progress: domain.PullProgress{Done: true}})
	m, _ = m.Update(updateStopDoneMsg{})
	m, _ = m.Update(updateRemoveDoneMsg{})
	m, _ = m.Update(updateCreateDoneMsg{err: errors.New("create failed")})

	if m.phase != updatePhaseFailedAfterRemoval {
		t.Fatalf("expected failed after removal, got %d", m.phase)
	}
	if !strings.Contains(m.View(), "v1.0") {
		t.Fatal("should offer recreate from old image")
	}
}

func fakePullChannel(events []domain.PullProgress) <-chan domain.PullProgress {
	ch := make(chan domain.PullProgress, len(events))
	for _, ev := range events {
		ch <- ev
	}
	close(ch)
	return ch
}

// --- Uninstall ---

func TestUninstall_RequiresYesConfirmation(t *testing.T) {
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.ImageReference = "sfirat/registry:latest"
	state.Status = domain.StatusRunning
	fake := driver.NewFakeDockerClient()
	m := NewUninstallModel(state, testTheme(), fake, &fakeConfigStore{path: "/tmp/cfg"}, 80, 24)

	// Enter without typing "yes" → stays in confirm.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	if m.phase != uninstallPhaseConfirm || m.confirmErr == "" {
		t.Fatal("should reject empty confirmation")
	}

	// Type "yes" → proceeds.
	m2 := NewUninstallModel(state, testTheme(), fake, &fakeConfigStore{path: "/tmp/cfg"}, 80, 24)
	for _, r := range "yes" {
		m2, _ = m2.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{r}})
	}
	m2, _ = m2.Update(tea.KeyMsg{Type: tea.KeyEnter})
	if m2.phase != uninstallPhaseOptions {
		t.Fatalf("expected options after yes, got %d", m2.phase)
	}
}

func TestUninstall_CancelReturnsToMenu(t *testing.T) {
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Status = domain.StatusRunning
	fake := driver.NewFakeDockerClient()
	m := NewUninstallModel(state, testTheme(), fake, &fakeConfigStore{path: "/tmp/cfg"}, 80, 24)

	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEscape})
	if m.Transition() != app.TransitionUninstallCancel {
		t.Fatal("esc should cancel")
	}
	if len(fake.Calls()) != 0 {
		t.Fatal("no Docker calls on cancel")
	}
}

func TestUninstall_FullFlow_WithAndWithoutImageRemoval(t *testing.T) {
	for _, removeImage := range []bool{true, false} {
		state := testAppState()
		state.Config = domain.DefaultConfig()
		state.Config.ImageReference = "sfirat/registry:latest"
		state.Status = domain.StatusRunning
		fake := driver.NewFakeDockerClient()
		m := NewUninstallModel(state, testTheme(), fake, &fakeConfigStore{path: "/tmp/cfg"}, 80, 24)

		// Confirm.
		for _, r := range "yes" {
			m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{r}})
		}
		m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

		// Toggle image removal if needed.
		if removeImage {
			m, _ = m.Update(tea.KeyMsg{Type: tea.KeyUp})
			m, _ = m.Update(tea.KeyMsg{Type: tea.KeyUp})
			m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{' '}})
			m, _ = m.Update(tea.KeyMsg{Type: tea.KeyDown})
			m, _ = m.Update(tea.KeyMsg{Type: tea.KeyDown})
		}
		m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

		// Simulate completion.
		m, _ = m.Update(app.UninstallDoneMsg{ContainerRemoved: true, ImageRemoved: removeImage})

		if m.phase != uninstallPhaseSummary {
			t.Fatalf("removeImage=%v: expected summary, got %d", removeImage, m.phase)
		}
		view := m.View()
		if !strings.Contains(view, "Container") {
			t.Fatalf("removeImage=%v: summary missing container", removeImage)
		}
		hasImage := strings.Contains(view, "Docker image")
		if hasImage != removeImage {
			t.Fatalf("removeImage=%v: image in summary=%v", removeImage, hasImage)
		}
	}
}

func TestUninstall_Error_ShowsReasonAndReturns(t *testing.T) {
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.ImageReference = "sfirat/registry:latest"
	state.Status = domain.StatusRunning
	fake := driver.NewFakeDockerClient()
	m := NewUninstallModel(state, testTheme(), fake, &fakeConfigStore{path: "/tmp/cfg"}, 80, 24)

	for _, r := range "yes" {
		m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{r}})
	}
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter}) // proceed

	fe := domain.FriendlyError{Summary: "permission denied"}
	m, _ = m.Update(app.UninstallDoneMsg{Err: &fe})

	if m.phase != uninstallPhaseError {
		t.Fatalf("expected error phase, got %d", m.phase)
	}
	if !strings.Contains(m.View(), "permission denied") {
		t.Fatal("error view should show summary")
	}

	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	if m.Transition() != app.TransitionUninstallCancel {
		t.Fatal("enter on error should return to menu")
	}
}

// --- Error Screen ---

func TestError_HidesDetailByDefault_TogglesWithD(t *testing.T) {
	fe := domain.FriendlyError{
		Summary:     "Connection refused.",
		Suggestions: []string{"Check Docker."},
		Detail:      "dial tcp 127.0.0.1:2375: connection refused",
		Recoverable: true,
	}
	m := NewErrorModel(testTheme(), fe, 80, 24)
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{' '}}) // skip typewriter

	view := m.View()
	if strings.Contains(view, "dial tcp") {
		t.Fatal("raw detail should be hidden by default")
	}
	if !strings.Contains(view, "[d] details") {
		t.Fatal("should show detail toggle hint")
	}

	// Toggle on.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'d'}})
	if !strings.Contains(m.View(), "dial tcp") {
		t.Fatal("detail should be visible after 'd'")
	}

	// Toggle off with esc.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEscape})
	if strings.Contains(m.View(), "dial tcp") {
		t.Fatal("detail should be hidden after esc")
	}
}

func TestError_NoDetail_HidesToggle(t *testing.T) {
	fe := domain.FriendlyError{Summary: "Oops.", Suggestions: []string{"Try again."}, Recoverable: true}
	m := NewErrorModel(testTheme(), fe, 80, 24)
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{' '}})

	if strings.Contains(m.View(), "[d] details") {
		t.Fatal("no toggle when Detail is empty")
	}
}

func TestError_RecoverableShowsRetry_NonRecoverableDoesNot(t *testing.T) {
	for _, recoverable := range []bool{true, false} {
		fe := domain.FriendlyError{Summary: "fail", Suggestions: []string{"x"}, Detail: "d", Recoverable: recoverable}
		m := NewErrorModel(testTheme(), fe, 80, 24)
		m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{' '}})

		view := m.View()
		hasRetry := strings.Contains(view, "[r] retry")
		if hasRetry != recoverable {
			t.Fatalf("recoverable=%v: retry shown=%v", recoverable, hasRetry)
		}
	}
}
