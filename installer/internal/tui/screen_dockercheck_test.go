package tui

import (
	"errors"
	"strings"
	"testing"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	tea "github.com/charmbracelet/bubbletea"
	"github.com/muesli/termenv"
)

// helper to create a minimal theme for testing.
func testTheme() Theme {
	return Theme{Profile: termenv.Ascii}
}

// helper to create a default AppState for testing.
func testAppState() *app.AppState {
	return &app.AppState{
		Platform: domain.PlatformInfo{OS: "linux", Arch: "amd64"},
	}
}

// extractTransition runs the returned tea.Cmd and checks if it produces a
// screenTransitionMsg. Returns the transition and true if found.
func extractTransition(cmd tea.Cmd) (app.Transition, bool) {
	if cmd == nil {
		return -1, false
	}
	msg := cmd()
	if t, ok := msg.(screenTransitionMsg); ok {
		return t.transition, true
	}
	return -1, false
}

// --- DockerCheckModel tests ---

func TestDockerCheck_CLIMissing_TransitionsToGuidance(t *testing.T) {
	// R3.3: When DetectCLI returns an error, transition to DockerGuidance.
	state := testAppState()
	fake := driver.NewFakeDockerClient()
	m := NewDockerCheckModel(state, testTheme(), fake)

	// Feed the CLI result with an error.
	m, cmd := m.Update(dockerCLIResultMsg{err: errors.New("docker not found")})

	if state.DockerCLI {
		t.Error("expected DockerCLI to be false after CLI detection failure")
	}
	if state.DockerDaemon {
		t.Error("expected DockerDaemon to be false after CLI detection failure")
	}

	transition, ok := extractTransition(cmd)
	if !ok {
		t.Fatal("expected a screen transition command")
	}
	if transition != app.TransitionDockerUnavailable {
		t.Errorf("expected TransitionDockerUnavailable, got %d", transition)
	}
}

func TestDockerCheck_DaemonDown_TransitionsToGuidance(t *testing.T) {
	// R3.4: When DetectCLI succeeds but Ping fails, transition to DockerGuidance.
	state := testAppState()
	fake := driver.NewFakeDockerClient()
	m := NewDockerCheckModel(state, testTheme(), fake)

	// Step 1: CLI detection succeeds.
	m, _ = m.Update(dockerCLIResultMsg{err: nil})

	if !state.DockerCLI {
		t.Error("expected DockerCLI to be true after successful CLI detection")
	}
	if m.phase != phasePingDaemon {
		t.Errorf("expected phase phasePingDaemon, got %d", m.phase)
	}

	// Step 2: Ping fails.
	m, cmd := m.Update(dockerPingResultMsg{err: errors.New("daemon unreachable")})

	if state.DockerDaemon {
		t.Error("expected DockerDaemon to be false after ping failure")
	}

	transition, ok := extractTransition(cmd)
	if !ok {
		t.Fatal("expected a screen transition command")
	}
	if transition != app.TransitionDockerUnavailable {
		t.Errorf("expected TransitionDockerUnavailable, got %d", transition)
	}
}

func TestDockerCheck_AllOK_ManagedContainer_TransitionsToMenu(t *testing.T) {
	// When CLI, daemon, and inspect all succeed with an existing container,
	// transition to Menu (TransitionDockerOKManaged).
	state := testAppState()
	fake := driver.NewFakeDockerClient()
	m := NewDockerCheckModel(state, testTheme(), fake)

	// CLI OK.
	m, _ = m.Update(dockerCLIResultMsg{err: nil})
	// Ping OK.
	m, _ = m.Update(dockerPingResultMsg{err: nil})
	// Inspect returns an existing running container.
	m, cmd := m.Update(dockerInspectResultMsg{
		result: domain.InspectResult{Exists: true, DockerState: "running"},
		err:    nil,
	})

	transition, ok := extractTransition(cmd)
	if !ok {
		t.Fatal("expected a screen transition command")
	}
	if transition != app.TransitionDockerOKManaged {
		t.Errorf("expected TransitionDockerOKManaged, got %d", transition)
	}
	if state.Status != domain.StatusRunning {
		t.Errorf("expected StatusRunning, got %d", state.Status)
	}
}

func TestDockerCheck_AllOK_NoContainer_TransitionsToGuidedInstall(t *testing.T) {
	// When CLI and daemon are OK but no managed container exists,
	// transition to GuidedInstall (TransitionDockerOKNoContainer).
	state := testAppState()
	fake := driver.NewFakeDockerClient()
	m := NewDockerCheckModel(state, testTheme(), fake)

	// CLI OK.
	m, _ = m.Update(dockerCLIResultMsg{err: nil})
	// Ping OK.
	m, _ = m.Update(dockerPingResultMsg{err: nil})
	// Inspect returns no container.
	m, cmd := m.Update(dockerInspectResultMsg{
		result: domain.InspectResult{Exists: false},
		err:    nil,
	})

	transition, ok := extractTransition(cmd)
	if !ok {
		t.Fatal("expected a screen transition command")
	}
	if transition != app.TransitionDockerOKNoContainer {
		t.Errorf("expected TransitionDockerOKNoContainer, got %d", transition)
	}
	if state.Status != domain.StatusNotInstalled {
		t.Errorf("expected StatusNotInstalled, got %d", state.Status)
	}
}

// --- DockerGuidanceModel tests ---

func TestDockerGuidance_CLIMissing_ShowsPlatformGuidance_macOS(t *testing.T) {
	// R3.3: DockerGuidanceModel with cliMissing=true on macOS shows install guidance.
	state := testAppState()
	state.Platform.OS = "darwin"
	fake := driver.NewFakeDockerClient()
	m := NewDockerGuidanceModel(state, testTheme(), fake, true)

	view := m.View()
	if !strings.Contains(view, "Docker CLI not found") {
		t.Error("expected CLI-missing message in view")
	}
	if !strings.Contains(view, "Docker Desktop") {
		t.Error("expected macOS-specific guidance mentioning Docker Desktop")
	}
}

func TestDockerGuidance_CLIMissing_ShowsPlatformGuidance_Linux(t *testing.T) {
	// R3.3: DockerGuidanceModel with cliMissing=true on Linux shows install guidance.
	state := testAppState()
	state.Platform.OS = "linux"
	fake := driver.NewFakeDockerClient()
	m := NewDockerGuidanceModel(state, testTheme(), fake, true)

	view := m.View()
	if !strings.Contains(view, "Docker CLI not found") {
		t.Error("expected CLI-missing message in view")
	}
	if !strings.Contains(view, "package manager") {
		t.Error("expected Linux-specific guidance mentioning package manager")
	}
}

func TestDockerGuidance_DaemonDown_ShowsStartGuidance_macOS(t *testing.T) {
	// R3.4: DockerGuidanceModel with cliMissing=false on macOS shows daemon start guidance.
	state := testAppState()
	state.Platform.OS = "darwin"
	fake := driver.NewFakeDockerClient()
	m := NewDockerGuidanceModel(state, testTheme(), fake, false)

	view := m.View()
	if !strings.Contains(view, "daemon is not reachable") {
		t.Error("expected daemon-down message in view")
	}
	if !strings.Contains(view, "Docker Desktop") {
		t.Error("expected macOS-specific guidance for starting Docker Desktop")
	}
}

func TestDockerGuidance_DaemonDown_ShowsStartGuidance_Linux(t *testing.T) {
	// R3.4: DockerGuidanceModel with cliMissing=false on Linux shows daemon start guidance.
	state := testAppState()
	state.Platform.OS = "linux"
	fake := driver.NewFakeDockerClient()
	m := NewDockerGuidanceModel(state, testTheme(), fake, false)

	view := m.View()
	if !strings.Contains(view, "daemon is not reachable") {
		t.Error("expected daemon-down message in view")
	}
	if !strings.Contains(view, "systemctl") {
		t.Error("expected Linux-specific guidance mentioning systemctl")
	}
}

func TestDockerGuidance_RecheckSuccess_ManagedContainer_TransitionsToMenu(t *testing.T) {
	// R3.6: Re-check succeeds with a managed container → TransitionDockerOKManaged.
	state := testAppState()
	fake := driver.NewFakeDockerClient()
	m := NewDockerGuidanceModel(state, testTheme(), fake, true)

	// Press 'r' to trigger re-check.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'r'}})
	if !m.checking {
		t.Fatal("expected model to be in checking state after pressing 'r'")
	}

	// Feed the re-check result: Docker is available, managed container exists.
	m, cmd := m.Update(dockerRecheckResultMsg{
		cliOK:       true,
		daemonOK:    true,
		managed:     true,
		dockerState: "running",
	})

	if m.checking {
		t.Error("expected checking to be false after result received")
	}

	transition, ok := extractTransition(cmd)
	if !ok {
		t.Fatal("expected a screen transition command")
	}
	if transition != app.TransitionDockerOKManaged {
		t.Errorf("expected TransitionDockerOKManaged, got %d", transition)
	}
	if !state.DockerCLI || !state.DockerDaemon {
		t.Error("expected DockerCLI and DockerDaemon to be true after successful re-check")
	}
}

func TestDockerGuidance_RecheckSuccess_NoContainer_TransitionsToGuidedInstall(t *testing.T) {
	// R3.6: Re-check succeeds with no managed container → TransitionDockerOKNoContainer.
	state := testAppState()
	fake := driver.NewFakeDockerClient()
	m := NewDockerGuidanceModel(state, testTheme(), fake, false)

	// Press 'r' to trigger re-check.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'r'}})
	if !m.checking {
		t.Fatal("expected model to be in checking state after pressing 'r'")
	}

	// Feed the re-check result: Docker is available, no managed container.
	m, cmd := m.Update(dockerRecheckResultMsg{
		cliOK:    true,
		daemonOK: true,
		managed:  false,
	})

	if m.checking {
		t.Error("expected checking to be false after result received")
	}

	transition, ok := extractTransition(cmd)
	if !ok {
		t.Fatal("expected a screen transition command")
	}
	if transition != app.TransitionDockerOKNoContainer {
		t.Errorf("expected TransitionDockerOKNoContainer, got %d", transition)
	}
	if state.Status != domain.StatusNotInstalled {
		t.Errorf("expected StatusNotInstalled, got %d", state.Status)
	}
}

func TestDockerGuidance_RecheckTimeout_StaysOnGuidanceScreen(t *testing.T) {
	// R3.7: Re-check times out → stays on guidance screen, shows unavailable message,
	// keeps re-check control available.
	state := testAppState()
	fake := driver.NewFakeDockerClient()
	m := NewDockerGuidanceModel(state, testTheme(), fake, true)

	// Press 'r' to trigger re-check.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'r'}})
	if !m.checking {
		t.Fatal("expected model to be in checking state after pressing 'r'")
	}

	// Feed the re-check result: timed out.
	m, cmd := m.Update(dockerRecheckResultMsg{timedOut: true})

	if m.checking {
		t.Error("expected checking to be false after timeout")
	}
	if !m.timeout {
		t.Error("expected timeout flag to be set")
	}
	if cmd != nil {
		t.Error("expected no transition command on timeout (stay on current screen)")
	}

	// Verify the view shows the timeout message and re-check control.
	view := m.View()
	if !strings.Contains(view, "Docker remains unavailable") {
		t.Error("expected timeout message 'Docker remains unavailable' in view")
	}
	if !strings.Contains(view, "[r] re-check") {
		t.Error("expected re-check control '[r] re-check' to remain available in view")
	}
}

func TestDockerGuidance_RecheckControl_ShowsInInitialView(t *testing.T) {
	// R3.3/R3.4: The re-check control is always visible in the initial state.
	state := testAppState()
	fake := driver.NewFakeDockerClient()
	m := NewDockerGuidanceModel(state, testTheme(), fake, true)

	view := m.View()
	if !strings.Contains(view, "[r] re-check") {
		t.Error("expected re-check control '[r] re-check' in initial view")
	}
}

func TestDockerGuidance_RecheckIgnoredWhileChecking(t *testing.T) {
	// Pressing 'r' while already checking should not start another check.
	state := testAppState()
	fake := driver.NewFakeDockerClient()
	m := NewDockerGuidanceModel(state, testTheme(), fake, true)

	// First press starts the check.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'r'}})
	if !m.checking {
		t.Fatal("expected checking to be true")
	}

	// Second press while checking should be ignored.
	m, cmd := m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'r'}})
	if cmd != nil {
		t.Error("expected no command from pressing 'r' while already checking")
	}
	if !m.checking {
		t.Error("expected checking to remain true")
	}
}

func TestDockerGuidance_RecheckAvailableAfterTimeout(t *testing.T) {
	// R3.7: After a timeout, the user can press 'r' again to re-check.
	state := testAppState()
	fake := driver.NewFakeDockerClient()
	m := NewDockerGuidanceModel(state, testTheme(), fake, true)

	// First re-check times out.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'r'}})
	m, _ = m.Update(dockerRecheckResultMsg{timedOut: true})

	if !m.timeout {
		t.Fatal("expected timeout to be set")
	}
	if m.checking {
		t.Fatal("expected checking to be false after timeout")
	}

	// Press 'r' again — should start a new check.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'r'}})
	if !m.checking {
		t.Error("expected checking to be true after pressing 'r' post-timeout")
	}
	if m.timeout {
		t.Error("expected timeout to be cleared on new re-check")
	}
}
