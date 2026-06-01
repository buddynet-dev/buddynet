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

// fakeConfigStore is a minimal ConfigStore for testing screens that need one.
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

// ==========================================================================
// Guided Install Flow Tests
// ==========================================================================

func TestGuidedInstall_ConfirmTransitionsToInstall(t *testing.T) {
	// R4.1: Confirming the guided install triggers TransitionConfirmInstall.
	state := &app.AppState{
		Config:   domain.DefaultConfig(),
		Platform: domain.PlatformInfo{OS: "linux", Arch: "amd64"},
	}
	m := NewGuidedInstallModel(state, testTheme(), 80, 24)

	// Complete the typewriter effect by pressing a key.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{' '}})

	// Default selection is "Confirm and install" (index 0).
	if m.selected != guidedItemInstall {
		t.Fatalf("expected default selection on install, got %d", m.selected)
	}

	// Press enter to confirm.
	m, cmd := m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	transition, ok := extractTransition(cmd)
	if !ok {
		t.Fatal("expected a screen transition command")
	}
	if transition != app.TransitionConfirmInstall {
		t.Errorf("expected TransitionConfirmInstall, got %d", transition)
	}
}

func TestGuidedInstall_AdvancedSettingsNavigation(t *testing.T) {
	// R4.6: The guided flow provides a control to open Advanced Settings.
	state := &app.AppState{
		Config:   domain.DefaultConfig(),
		Platform: domain.PlatformInfo{OS: "linux", Arch: "amd64"},
	}
	m := NewGuidedInstallModel(state, testTheme(), 80, 24)

	// Complete the typewriter effect.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{' '}})

	// Navigate down to "Advanced settings".
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyDown})
	if m.selected != guidedItemAdvanced {
		t.Fatalf("expected selection on advanced, got %d", m.selected)
	}

	// Press enter to open advanced settings.
	m, cmd := m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	transition, ok := extractTransition(cmd)
	if !ok {
		t.Fatal("expected a screen transition command")
	}
	if transition != app.TransitionOpenAdvanced {
		t.Errorf("expected TransitionOpenAdvanced, got %d", transition)
	}
}

func TestGuidedInstall_TypewriterSkippable(t *testing.T) {
	// The typewriter effect is skippable with any keypress.
	state := &app.AppState{
		Config:   domain.DefaultConfig(),
		Platform: domain.PlatformInfo{OS: "linux", Arch: "amd64"},
	}
	m := NewGuidedInstallModel(state, testTheme(), 80, 24)

	if m.introDone {
		t.Fatal("expected introDone to be false initially")
	}

	// Press any key to skip the typewriter.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'x'}})

	if !m.introDone {
		t.Error("expected introDone to be true after keypress")
	}
}

func TestGuidedInstall_ViewShowsDefaultsCard(t *testing.T) {
	// R4.2: The guided flow applies defaults without requiring user input.
	state := &app.AppState{
		Config:   domain.DefaultConfig(),
		Platform: domain.PlatformInfo{OS: "linux", Arch: "amd64"},
	}
	m := NewGuidedInstallModel(state, testTheme(), 80, 24)
	m.introDone = true

	view := m.View()

	if !strings.Contains(view, "1881") {
		t.Error("expected default port 1881 in view")
	}
	if !strings.Contains(view, "1500") {
		t.Error("expected default staleness 1500 in view")
	}
}

func TestGuidedInstall_QuitKeyExits(t *testing.T) {
	state := &app.AppState{
		Config:   domain.DefaultConfig(),
		Platform: domain.PlatformInfo{OS: "linux", Arch: "amd64"},
	}
	m := NewGuidedInstallModel(state, testTheme(), 80, 24)
	m.introDone = true

	_, cmd := m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'q'}})
	if cmd == nil {
		t.Fatal("expected a command from 'q'")
	}
	msg := cmd()
	if tr, ok := msg.(screenTransitionMsg); !ok {
		t.Errorf("expected screenTransitionMsg, got %T", msg)
	} else if tr.transition != app.TransitionGuidedBack {
		t.Errorf("expected TransitionGuidedBack, got %v", tr.transition)
	}
}

// ==========================================================================
// Update Ordering Tests
// ==========================================================================

func TestUpdate_Ordering_PullStopRemoveCreate(t *testing.T) {
	// R11.3-R11.4: Update ordering is pull -> stop -> remove -> create.
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.ImageReference = "sfirat/registry:v1.0"
	state.Config.ImageTag = "v1.0"
	state.Status = domain.StatusRunning

	fake := driver.NewFakeDockerClient()
	fake.PullEvents = []domain.PullProgress{
		{Status: "Pulling", Fraction: 0.5, Done: false},
		{Status: "Done", Fraction: 1.0, Done: true},
	}
	cs := &fakeConfigStore{}

	m := NewUpdateModel(state, testTheme(), fake, cs, 80, 24, "v2.0")

	// Step 1: Init starts the pull.
	initCmd := m.Init()
	if initCmd == nil {
		t.Fatal("expected Init to return commands")
	}

	// Execute the pull start command (find it among batched commands).
	// The Init returns a batch of spinnerTick + startPull + pullTick.
	// We need to simulate the pull started message.
	m, _ = m.Update(updatePullStartedMsg{
		ch:  fakePullChannel(fake.PullEvents),
		err: nil,
	})

	if m.phase != updatePhasePulling {
		t.Fatalf("expected updatePhasePulling, got %d", m.phase)
	}

	// Step 2: Feed pull progress events.
	m, _ = m.Update(updatePullProgressMsg{
		progress: domain.PullProgress{Status: "Pulling", Fraction: 0.5},
	})
	m, _ = m.Update(updatePullProgressMsg{
		progress: domain.PullProgress{Status: "Done", Fraction: 1.0, Done: true},
	})

	// After pull completes, should transition to stopping.
	if m.phase != updatePhaseStopping {
		t.Fatalf("expected updatePhaseStopping after pull done, got %d", m.phase)
	}

	// Step 3: Stop completes.
	m, _ = m.Update(updateStopDoneMsg{err: nil})
	if m.phase != updatePhaseRemoving {
		t.Fatalf("expected updatePhaseRemoving after stop, got %d", m.phase)
	}

	// Step 4: Remove completes.
	m, _ = m.Update(updateRemoveDoneMsg{err: nil})
	if m.phase != updatePhaseCreating {
		t.Fatalf("expected updatePhaseCreating after remove, got %d", m.phase)
	}

	// Step 5: Create completes.
	m, _ = m.Update(updateCreateDoneMsg{err: nil})
	if m.phase != updatePhaseDone {
		t.Fatalf("expected updatePhaseDone after create, got %d", m.phase)
	}

	// Verify the config was updated with the new image reference.
	if state.Config.ImageReference != "sfirat/registry:v2.0" {
		t.Errorf("expected ImageReference 'sfirat/registry:v2.0', got %q",
			state.Config.ImageReference)
	}
	if state.Config.ImageTag != "v2.0" {
		t.Errorf("expected ImageTag 'v2.0', got %q", state.Config.ImageTag)
	}
}

// fakePullChannel creates a channel that sends the given events.
func fakePullChannel(events []domain.PullProgress) <-chan domain.PullProgress {
	ch := make(chan domain.PullProgress, len(events))
	for _, ev := range events {
		ch <- ev
	}
	close(ch)
	return ch
}

func TestUpdate_PullFailure_LeavesContainerUntouched(t *testing.T) {
	// R11.2: If pull fails, leave existing container unchanged.
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.ImageReference = "sfirat/registry:v1.0"
	state.Config.ImageTag = "v1.0"
	state.Status = domain.StatusRunning

	fake := driver.NewFakeDockerClient()
	cs := &fakeConfigStore{}

	m := NewUpdateModel(state, testTheme(), fake, cs, 80, 24, "v2.0")

	// Pull starts but fails.
	m, _ = m.Update(updatePullStartedMsg{err: errors.New("network error")})

	if m.phase != updatePhasePullFailed {
		t.Fatalf("expected updatePhasePullFailed, got %d", m.phase)
	}

	// No Docker lifecycle calls should have been made.
	calls := fake.Calls()
	for _, c := range calls {
		if strings.Contains(c, "Stop") || strings.Contains(c, "Remove") ||
			strings.Contains(c, "Create") {
			t.Errorf("unexpected Docker call after pull failure: %s", c)
		}
	}

	// View should indicate the container is untouched.
	view := m.View()
	if !strings.Contains(view, "untouched") {
		t.Error("expected 'untouched' message in pull-failed view")
	}
}

func TestUpdate_FailureAfterRemoval_OffersRecreate(t *testing.T) {
	// R11.6: If creation fails after removal, offer to recreate from old image.
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.ImageReference = "sfirat/registry:v1.0"
	state.Config.ImageTag = "v1.0"
	state.Status = domain.StatusRunning

	fake := driver.NewFakeDockerClient()
	cs := &fakeConfigStore{}

	m := NewUpdateModel(state, testTheme(), fake, cs, 80, 24, "v2.0")

	// Pull succeeds.
	m, _ = m.Update(updatePullStartedMsg{
		ch:  fakePullChannel([]domain.PullProgress{{Done: true}}),
		err: nil,
	})
	m, _ = m.Update(updatePullProgressMsg{
		progress: domain.PullProgress{Done: true},
	})

	// Stop succeeds.
	m, _ = m.Update(updateStopDoneMsg{err: nil})
	// Remove succeeds.
	m, _ = m.Update(updateRemoveDoneMsg{err: nil})
	// Create fails.
	m, _ = m.Update(updateCreateDoneMsg{err: errors.New("create failed")})

	if m.phase != updatePhaseFailedAfterRemoval {
		t.Fatalf("expected updatePhaseFailedAfterRemoval, got %d", m.phase)
	}

	// View should offer to recreate from old image.
	view := m.View()
	if !strings.Contains(view, "sfirat/registry:v1.0") {
		t.Error("expected old image ref in failed-after-removal view")
	}
}

func TestUpdate_DoneView_ShowsOldAndNewRefs(t *testing.T) {
	// R11.5: On success, display old and new image references.
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.ImageReference = "sfirat/registry:v1.0"
	state.Config.ImageTag = "v1.0"

	fake := driver.NewFakeDockerClient()
	cs := &fakeConfigStore{}

	m := NewUpdateModel(state, testTheme(), fake, cs, 80, 24, "v2.0")

	// Drive through the full successful flow.
	m, _ = m.Update(updatePullStartedMsg{
		ch:  fakePullChannel([]domain.PullProgress{{Done: true}}),
		err: nil,
	})
	m, _ = m.Update(updatePullProgressMsg{
		progress: domain.PullProgress{Done: true},
	})
	m, _ = m.Update(updateStopDoneMsg{err: nil})
	m, _ = m.Update(updateRemoveDoneMsg{err: nil})
	m, _ = m.Update(updateCreateDoneMsg{err: nil})

	if m.phase != updatePhaseDone {
		t.Fatalf("expected updatePhaseDone, got %d", m.phase)
	}

	view := m.View()
	if !strings.Contains(view, "sfirat/registry:v1.0") {
		t.Error("expected old image ref in done view")
	}
	if !strings.Contains(view, "sfirat/registry:v2.0") {
		t.Error("expected new image ref in done view")
	}
}

// ==========================================================================
// Uninstall Ordering Tests
// ==========================================================================

func TestUninstall_ConfirmRequired(t *testing.T) {
	// R12.1: Uninstall requires explicit "yes" confirmation.
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.ImageReference = "sfirat/registry:latest"
	state.Status = domain.StatusRunning

	fake := driver.NewFakeDockerClient()
	cs := &fakeConfigStore{path: "/tmp/test-config.toml"}

	m := NewUninstallModel(state, testTheme(), fake, cs, 80, 24)

	if m.phase != uninstallPhaseConfirm {
		t.Fatalf("expected uninstallPhaseConfirm, got %d", m.phase)
	}

	// Pressing enter without typing "yes" should show an error.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	if m.phase != uninstallPhaseConfirm {
		t.Error("expected to stay in confirm phase without typing yes")
	}
	if m.confirmErr == "" {
		t.Error("expected a confirmation error message")
	}
}

func TestUninstall_ConfirmYes_ProceedsToOptions(t *testing.T) {
	// R12.1: Typing "yes" and pressing enter proceeds to options.
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.ImageReference = "sfirat/registry:latest"
	state.Status = domain.StatusRunning

	fake := driver.NewFakeDockerClient()
	cs := &fakeConfigStore{path: "/tmp/test-config.toml"}

	m := NewUninstallModel(state, testTheme(), fake, cs, 80, 24)

	// Type "yes" into the text input.
	for _, r := range "yes" {
		m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{r}})
	}
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	if m.phase != uninstallPhaseOptions {
		t.Fatalf("expected uninstallPhaseOptions after typing yes, got %d", m.phase)
	}
}

func TestUninstall_CancelAtConfirm_ReturnsToMenu(t *testing.T) {
	// R12.6: Cancel at confirmation returns to menu unchanged.
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Status = domain.StatusRunning

	fake := driver.NewFakeDockerClient()
	cs := &fakeConfigStore{path: "/tmp/test-config.toml"}

	m := NewUninstallModel(state, testTheme(), fake, cs, 80, 24)

	// Press esc to cancel.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEscape})

	tr := m.Transition()
	if tr != app.TransitionUninstallCancel {
		t.Errorf("expected TransitionUninstallCancel, got %d", tr)
	}

	// No Docker calls should have been made.
	calls := fake.Calls()
	if len(calls) != 0 {
		t.Errorf("expected no Docker calls on cancel, got %v", calls)
	}
}

func TestUninstall_Ordering_StopRemoveOptionalImage(t *testing.T) {
	// R12.2-R12.3: Uninstall ordering is confirm -> stop -> remove container
	// -> optionally remove image.
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.ImageReference = "sfirat/registry:latest"
	state.Status = domain.StatusRunning

	fake := driver.NewFakeDockerClient()
	cs := &fakeConfigStore{path: "/tmp/test-config.toml"}

	m := NewUninstallModel(state, testTheme(), fake, cs, 80, 24)

	// Confirm with "yes".
	for _, r := range "yes" {
		m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{r}})
	}
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	// In options phase: toggle "Remove Docker image" on.
	if m.phase != uninstallPhaseOptions {
		t.Fatalf("expected uninstallPhaseOptions, got %d", m.phase)
	}

	// Cursor starts at 2 (Proceed). Move to 0 (Remove image) and toggle.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyUp}) // 2 -> 1
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyUp}) // 1 -> 0
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{' '}})
	if !m.removeImage {
		t.Fatal("expected removeImage to be true after toggle")
	}

	// Move to "Proceed" and press enter.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyDown}) // 0 -> 1
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyDown}) // 1 -> 2
	m, cmd := m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	if m.phase != uninstallPhaseExecuting {
		t.Fatalf("expected uninstallPhaseExecuting, got %d", m.phase)
	}

	// Execute the uninstall command.
	if cmd == nil {
		t.Fatal("expected an uninstall command")
	}
	// The cmd is a batch (spinner tick + uninstall). Find the uninstall result.
	// Simulate the UninstallDoneMsg directly.
	m, _ = m.Update(app.UninstallDoneMsg{
		ContainerRemoved: true,
		ImageRemoved:     true,
	})

	if m.phase != uninstallPhaseSummary {
		t.Fatalf("expected uninstallPhaseSummary, got %d", m.phase)
	}

	// Verify the summary enumerates acted-on items.
	view := m.View()
	if !strings.Contains(view, "Container") {
		t.Error("expected container removal in summary")
	}
	if !strings.Contains(view, "Docker image") {
		t.Error("expected image removal in summary")
	}

	// State should be updated to not installed.
	if state.Status != domain.StatusNotInstalled {
		t.Errorf("expected StatusNotInstalled, got %d", state.Status)
	}
}

func TestUninstall_WithoutImageRemoval_SummaryOmitsImage(t *testing.T) {
	// R12.5: Summary enumerates exactly the acted-on items.
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.ImageReference = "sfirat/registry:latest"
	state.Status = domain.StatusRunning

	fake := driver.NewFakeDockerClient()
	cs := &fakeConfigStore{path: "/tmp/test-config.toml"}

	m := NewUninstallModel(state, testTheme(), fake, cs, 80, 24)

	// Confirm with "yes".
	for _, r := range "yes" {
		m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{r}})
	}
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	// Don't toggle removeImage (leave it false). Proceed directly.
	// Cursor starts at 2 (Proceed).
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	if m.phase != uninstallPhaseExecuting {
		t.Fatalf("expected uninstallPhaseExecuting, got %d", m.phase)
	}

	// Simulate successful uninstall without image removal.
	m, _ = m.Update(app.UninstallDoneMsg{
		ContainerRemoved: true,
		ImageRemoved:     false,
	})

	if m.phase != uninstallPhaseSummary {
		t.Fatalf("expected uninstallPhaseSummary, got %d", m.phase)
	}

	view := m.View()
	if !strings.Contains(view, "Container") {
		t.Error("expected container in summary")
	}
	// Image should NOT appear in the summary since removeImage was false.
	if strings.Contains(view, "Docker image") {
		t.Error("did not expect image removal in summary when not requested")
	}
}

func TestUninstall_Error_ShowsReasonAndReturnsToMenu(t *testing.T) {
	// R12.7: If stopping/removing fails, display reason and return to menu.
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.ImageReference = "sfirat/registry:latest"
	state.Status = domain.StatusRunning

	fake := driver.NewFakeDockerClient()
	cs := &fakeConfigStore{path: "/tmp/test-config.toml"}

	m := NewUninstallModel(state, testTheme(), fake, cs, 80, 24)

	// Confirm with "yes".
	for _, r := range "yes" {
		m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{r}})
	}
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	// Proceed without toggling options.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	// Simulate failure.
	friendlyErr := domain.FriendlyError{
		Summary: "Failed to stop the container.",
		Detail:  "permission denied",
	}
	m, _ = m.Update(app.UninstallDoneMsg{
		Err: &friendlyErr,
	})

	if m.phase != uninstallPhaseError {
		t.Fatalf("expected uninstallPhaseError, got %d", m.phase)
	}

	view := m.View()
	if !strings.Contains(view, "Failed to stop") {
		t.Error("expected error summary in view")
	}

	// Press enter to return to menu.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	tr := m.Transition()
	if tr != app.TransitionUninstallCancel {
		t.Errorf("expected TransitionUninstallCancel on error return, got %d", tr)
	}
}

// ==========================================================================
// Error Screen Toggle Tests
// ==========================================================================

func TestError_DefaultView_HidesDetail(t *testing.T) {
	// R16.2: The default error view does not show raw detail.
	fe := domain.FriendlyError{
		Summary:     "Connection refused.",
		Suggestions: []string{"Check that Docker is running."},
		Detail:      "dial tcp 127.0.0.1:2375: connect: connection refused",
		Recoverable: true,
	}
	m := NewErrorModel(testTheme(), fe, 80, 24)
	// Complete the typewriter by sending a keypress to skip it.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{' '}})

	view := m.View()

	if !strings.Contains(view, "Connection refused") {
		t.Error("expected summary in default view")
	}
	if !strings.Contains(view, "Check that Docker is running") {
		t.Error("expected suggestions in default view")
	}
	if strings.Contains(view, "dial tcp") {
		t.Error("raw detail should be hidden in default view")
	}
	if !strings.Contains(view, "[d] details") {
		t.Error("expected detail toggle hint in view")
	}
}

func TestError_ToggleDetail_ShowsRawOutput(t *testing.T) {
	// R16.3: Pressing 'd' reveals the raw detail in a viewport.
	fe := domain.FriendlyError{
		Summary:     "Connection refused.",
		Suggestions: []string{"Check that Docker is running."},
		Detail:      "dial tcp 127.0.0.1:2375: connect: connection refused",
		Recoverable: true,
	}
	m := NewErrorModel(testTheme(), fe, 80, 24)
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{' '}})

	// Press 'd' to show details.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'d'}})

	if !m.showDetail {
		t.Fatal("expected showDetail to be true after pressing 'd'")
	}

	view := m.View()
	if !strings.Contains(view, "Detail:") {
		t.Error("expected 'Detail:' header in detail view")
	}
	if !strings.Contains(view, "dial tcp") {
		t.Error("expected raw detail text in detail view")
	}
}

func TestError_ToggleDetail_BackHidesDetail(t *testing.T) {
	// R16.3: Pressing esc/backspace in detail view returns to default view.
	fe := domain.FriendlyError{
		Summary:     "Connection refused.",
		Suggestions: []string{"Check Docker."},
		Detail:      "raw error output",
		Recoverable: true,
	}
	m := NewErrorModel(testTheme(), fe, 80, 24)
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{' '}})

	// Show detail.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'d'}})
	if !m.showDetail {
		t.Fatal("expected showDetail to be true")
	}

	// Press esc to hide detail.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEscape})
	if m.showDetail {
		t.Error("expected showDetail to be false after pressing esc")
	}

	view := m.View()
	if strings.Contains(view, "raw error output") {
		t.Error("raw detail should be hidden after pressing esc")
	}
}

func TestError_NoDetail_HidesToggle(t *testing.T) {
	// When there is no detail, the 'd' hint should not appear.
	fe := domain.FriendlyError{
		Summary:     "Something went wrong.",
		Suggestions: []string{"Try again."},
		Detail:      "",
		Recoverable: true,
	}
	m := NewErrorModel(testTheme(), fe, 80, 24)
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{' '}})

	view := m.View()
	if strings.Contains(view, "[d] details") {
		t.Error("should not show detail toggle when Detail is empty")
	}

	// Pressing 'd' should not toggle anything.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'d'}})
	if m.showDetail {
		t.Error("showDetail should remain false when Detail is empty")
	}
}

func TestError_RetryControl_Recoverable(t *testing.T) {
	// R16.4: Recoverable errors show a retry control.
	fe := domain.FriendlyError{
		Summary:     "Pull failed.",
		Suggestions: []string{"Check network."},
		Detail:      "timeout",
		Recoverable: true,
	}
	m := NewErrorModel(testTheme(), fe, 80, 24)
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{' '}})

	view := m.View()
	if !strings.Contains(view, "[r] retry") {
		t.Error("expected retry control for recoverable error")
	}

	// Press 'r' to retry.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'r'}})
	tr := m.Transition()
	if tr != app.TransitionErrorReturn {
		t.Errorf("expected TransitionErrorReturn on retry, got %d", tr)
	}
}

func TestError_CancelControl(t *testing.T) {
	// R16.4: Cancel control returns to the origin screen.
	fe := domain.FriendlyError{
		Summary:     "Something failed.",
		Suggestions: []string{"Try again."},
		Detail:      "error detail",
		Recoverable: false,
	}
	m := NewErrorModel(testTheme(), fe, 80, 24)
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{' '}})

	view := m.View()
	if !strings.Contains(view, "[c] cancel") {
		t.Error("expected cancel control in view")
	}
	// Non-recoverable should NOT show retry.
	if strings.Contains(view, "[r] retry") {
		t.Error("should not show retry for non-recoverable error")
	}

	// Press 'c' to cancel.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'c'}})
	tr := m.Transition()
	if tr != app.TransitionErrorReturn {
		t.Errorf("expected TransitionErrorReturn on cancel, got %d", tr)
	}
}

func TestError_TypewriterEffect_SkippableWithKeypress(t *testing.T) {
	// The error summary typewriter is skippable.
	fe := domain.FriendlyError{
		Summary:     "A long error message that would animate.",
		Suggestions: []string{"Do something."},
		Detail:      "raw",
		Recoverable: true,
	}
	m := NewErrorModel(testTheme(), fe, 80, 24)

	if m.twDone {
		t.Fatal("expected typewriter to not be done initially")
	}

	// Press any key to skip.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{' '}})

	if !m.twDone {
		t.Error("expected typewriter to be done after keypress")
	}
}
