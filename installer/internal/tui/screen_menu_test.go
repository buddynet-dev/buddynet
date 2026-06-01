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
	m := NewMenuModel(state, testTheme(), fake, 80, 24)
	return m, state, fake
}

func TestMenu_ShowsAllRequiredItems(t *testing.T) {
	// R8.1: management menu with Start, Stop, Restart, Connected Nodes,
	// View Logs, Update, Change Settings, Uninstall, Quit.
	expected := []string{"Start", "Stop", "Restart", "Connected Nodes", "View Logs", "Update", "Change Settings", "Uninstall", "Quit"}
	for i, label := range expected {
		if menuItems[i].label != label {
			t.Errorf("menuItems[%d].label = %q, want %q", i, menuItems[i].label, label)
		}
	}
	if len(menuItems) != len(expected) {
		t.Errorf("len(menuItems) = %d, want %d", len(menuItems), len(expected))
	}
}

func TestMenu_EachItemHasDescription(t *testing.T) {
	// Each action should have a one-line description in dimmer text below it.
	for i, item := range menuItems {
		if item.desc == "" {
			t.Errorf("menuItems[%d] (%s) has empty description", i, item.label)
		}
	}
}

func TestMenu_ViewShowsStatusAtTop(t *testing.T) {
	// R9.1-R9.3: show current state, address/port, image reference.
	m, _, _ := newTestMenuModel()
	m.loading = false
	m.status = domain.StatusRunning
	m.hostPort = 1881
	m.imageRef = "sfirat/registry:latest"

	view := m.View()

	if !strings.Contains(view, "State:") {
		t.Error("expected 'State:' in menu view")
	}
	if !strings.Contains(view, "[running]") {
		t.Error("expected '[running]' status indicator in menu view")
	}
	if !strings.Contains(view, "192.168.1.10:1881") {
		t.Error("expected address:port in menu view")
	}
	if !strings.Contains(view, "sfirat/registry:latest") {
		t.Error("expected image reference in menu view")
	}
}

func TestMenu_ViewShowsSelectionMarker(t *testing.T) {
	// R14.3: selection marker on focused item.
	m, _, _ := newTestMenuModel()
	m.loading = false
	m.cursor = 0

	view := m.View()
	// The selection prefix for the first item should be present.
	if !strings.Contains(view, "\u25b8 Start") {
		t.Error("expected selection marker on first item")
	}
}

func TestMenu_ArrowKeysNavigate(t *testing.T) {
	// R14.3: Up/Down arrow keys move focus.
	m, _, _ := newTestMenuModel()
	m.loading = false

	if m.cursor != 0 {
		t.Fatalf("expected initial cursor at 0, got %d", m.cursor)
	}

	// Down moves cursor.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyDown})
	if m.cursor != 1 {
		t.Errorf("expected cursor 1 after down, got %d", m.cursor)
	}

	// Down again.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyDown})
	if m.cursor != 2 {
		t.Errorf("expected cursor 2 after second down, got %d", m.cursor)
	}

	// Up moves back.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyUp})
	if m.cursor != 1 {
		t.Errorf("expected cursor 1 after up, got %d", m.cursor)
	}
}

func TestMenu_ArrowKeysClampAtBounds(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false

	// Up at top stays at 0.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyUp})
	if m.cursor != 0 {
		t.Errorf("expected cursor 0 at top bound, got %d", m.cursor)
	}

	// Move to last item.
	m.cursor = len(menuItems) - 1
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyDown})
	if m.cursor != len(menuItems)-1 {
		t.Errorf("expected cursor at last item, got %d", m.cursor)
	}
}

func TestMenu_EnterOnStart_EmitsLifecycleRequest(t *testing.T) {
	// R14.4: Enter activates the focused item.
	m, _, _ := newTestMenuModel()
	m.loading = false
	m.cursor = 0 // Start

	_, cmd := m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	if cmd == nil {
		t.Fatal("expected a command from pressing enter on Start")
	}
	msg := cmd()
	req, ok := msg.(menuLifecycleRequestMsg)
	if !ok {
		t.Fatalf("expected menuLifecycleRequestMsg, got %T", msg)
	}
	if req.action != menuActionStart {
		t.Errorf("expected menuActionStart, got %d", req.action)
	}
}

func TestMenu_EnterOnStop_EmitsLifecycleRequest(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false
	m.cursor = 1 // Stop

	_, cmd := m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	if cmd == nil {
		t.Fatal("expected a command from pressing enter on Stop")
	}
	msg := cmd()
	req, ok := msg.(menuLifecycleRequestMsg)
	if !ok {
		t.Fatalf("expected menuLifecycleRequestMsg, got %T", msg)
	}
	if req.action != menuActionStop {
		t.Errorf("expected menuActionStop, got %d", req.action)
	}
}

func TestMenu_EnterOnRestart_EmitsLifecycleRequest(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false
	m.cursor = 2 // Restart

	_, cmd := m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	if cmd == nil {
		t.Fatal("expected a command from pressing enter on Restart")
	}
	msg := cmd()
	req, ok := msg.(menuLifecycleRequestMsg)
	if !ok {
		t.Fatalf("expected menuLifecycleRequestMsg, got %T", msg)
	}
	if req.action != menuActionRestart {
		t.Errorf("expected menuActionRestart, got %d", req.action)
	}
}

func TestMenu_EnterOnNodes_EmitsTransition(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false
	m.cursor = 3 // Connected Nodes

	_, cmd := m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	transition, ok := extractTransition(cmd)
	if !ok {
		t.Fatal("expected a screen transition command for Connected Nodes")
	}
	if transition != app.TransitionOpenNodes {
		t.Errorf("expected TransitionOpenNodes, got %d", transition)
	}
}

func TestMenu_EnterOnLogs_EmitsTransition(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false
	m.cursor = 4 // View Logs

	_, cmd := m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	transition, ok := extractTransition(cmd)
	if !ok {
		t.Fatal("expected a screen transition command for View Logs")
	}
	if transition != app.TransitionOpenLogs {
		t.Errorf("expected TransitionOpenLogs, got %d", transition)
	}
}

func TestMenu_EnterOnUpdate_EmitsTransition(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false
	m.cursor = 5 // Update

	_, cmd := m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	transition, ok := extractTransition(cmd)
	if !ok {
		t.Fatal("expected a screen transition command for Update")
	}
	if transition != app.TransitionOpenUpdate {
		t.Errorf("expected TransitionOpenUpdate, got %d", transition)
	}
}

func TestMenu_EnterOnChangeSettings_EmitsTransition(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false
	m.cursor = 6 // Change Settings

	_, cmd := m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	transition, ok := extractTransition(cmd)
	if !ok {
		t.Fatal("expected a screen transition command for Change Settings")
	}
	if transition != app.TransitionMenuAdvanced {
		t.Errorf("expected TransitionMenuAdvanced, got %d", transition)
	}
}

func TestMenu_EnterOnUninstall_EmitsTransition(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false
	m.cursor = 7 // Uninstall

	_, cmd := m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	transition, ok := extractTransition(cmd)
	if !ok {
		t.Fatal("expected a screen transition command for Uninstall")
	}
	if transition != app.TransitionOpenUninstall {
		t.Errorf("expected TransitionOpenUninstall, got %d", transition)
	}
}

func TestMenu_EnterOnQuit_Quits(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false
	m.cursor = 8 // Quit

	_, cmd := m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	if cmd == nil {
		t.Fatal("expected a command from pressing enter on Quit")
	}
	// tea.Quit returns a special message.
	msg := cmd()
	if _, ok := msg.(tea.QuitMsg); !ok {
		t.Errorf("expected tea.QuitMsg, got %T", msg)
	}
}

func TestMenu_ViewShowsKeyBindings(t *testing.T) {
	// R14.5: key bindings shown in footer.
	m, _, _ := newTestMenuModel()
	m.loading = false

	view := m.View()
	if !strings.Contains(view, "navigate") {
		t.Error("expected navigation key hint in view")
	}
	if !strings.Contains(view, "select") {
		t.Error("expected select key hint in view")
	}
	if !strings.Contains(view, "quit") {
		t.Error("expected quit key hint in view")
	}
}

func TestMenu_InspectResult_UpdatesStatus(t *testing.T) {
	// R9.4: entering the menu queries Docker and updates displayed status.
	m, state, _ := newTestMenuModel()

	// Simulate inspect result arriving.
	m, _ = m.Update(menuInspectResultMsg{
		result: domain.InspectResult{
			Exists:      true,
			DockerState: "running",
			HostPort:    1881,
			ImageRef:    "sfirat/registry:v2.0",
		},
		err: nil,
	})

	if m.loading {
		t.Error("expected loading to be false after inspect result")
	}
	if m.status != domain.StatusRunning {
		t.Errorf("expected StatusRunning, got %d", m.status)
	}
	if state.Status != domain.StatusRunning {
		t.Errorf("expected state.Status to be StatusRunning, got %d", state.Status)
	}
	if m.hostPort != 1881 {
		t.Errorf("expected hostPort 1881, got %d", m.hostPort)
	}
	if m.imageRef != "sfirat/registry:v2.0" {
		t.Errorf("expected imageRef 'sfirat/registry:v2.0', got %q", m.imageRef)
	}
}

func TestMenu_InspectError_ShowsUnavailable(t *testing.T) {
	// R9.6: status query failure marks state as unavailable.
	m, state, _ := newTestMenuModel()

	m, _ = m.Update(menuInspectResultMsg{
		result: domain.InspectResult{},
		err:    errForTest("inspect failed"),
	})

	if m.loading {
		t.Error("expected loading to be false after inspect error")
	}
	if m.status != domain.StatusUnavailable {
		t.Errorf("expected StatusUnavailable, got %d", m.status)
	}
	if state.Status != domain.StatusUnavailable {
		t.Errorf("expected state.Status to be StatusUnavailable, got %d", state.Status)
	}
	if m.errMsg == "" {
		t.Error("expected non-empty error message")
	}
}

func TestMenu_InspectNoContainer_ShowsNotInstalled(t *testing.T) {
	m, state, _ := newTestMenuModel()

	m, _ = m.Update(menuInspectResultMsg{
		result: domain.InspectResult{Exists: false},
		err:    nil,
	})

	if m.status != domain.StatusNotInstalled {
		t.Errorf("expected StatusNotInstalled, got %d", m.status)
	}
	if state.Status != domain.StatusNotInstalled {
		t.Errorf("expected state.Status to be StatusNotInstalled, got %d", state.Status)
	}
}

func TestMenu_RefreshKey_TriggersInspect(t *testing.T) {
	// R9.5: 'r' key triggers a refresh.
	m, _, _ := newTestMenuModel()
	m.loading = false

	m, cmd := m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'r'}})
	if !m.loading {
		t.Error("expected loading to be true after pressing 'r'")
	}
	if cmd == nil {
		t.Error("expected a command from pressing 'r'")
	}
}

func TestMenu_ViewShowsWaveSeparator(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false

	view := m.View()
	if !strings.Contains(view, "~^") {
		t.Error("expected wave separator in menu view")
	}
}

func TestMenu_ViewShowsFishMotif(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false

	view := m.View()
	if !strings.Contains(view, Fish) {
		t.Error("expected fish motif in menu footer")
	}
}

func TestMenu_ViewShowsDescriptions(t *testing.T) {
	// Each menu item should have its description rendered.
	m, _, _ := newTestMenuModel()
	m.loading = false

	view := m.View()
	for _, item := range menuItems {
		if !strings.Contains(view, item.desc) {
			t.Errorf("expected description %q in menu view", item.desc)
		}
	}
}

func TestMenu_QKey_Quits(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false

	_, cmd := m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'q'}})
	if cmd == nil {
		t.Fatal("expected a command from pressing 'q'")
	}
	msg := cmd()
	if _, ok := msg.(tea.QuitMsg); !ok {
		t.Errorf("expected tea.QuitMsg from 'q' key, got %T", msg)
	}
}

func TestMenu_JKNavigation(t *testing.T) {
	// Vim-style j/k navigation.
	m, _, _ := newTestMenuModel()
	m.loading = false

	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'j'}})
	if m.cursor != 1 {
		t.Errorf("expected cursor 1 after 'j', got %d", m.cursor)
	}

	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'k'}})
	if m.cursor != 0 {
		t.Errorf("expected cursor 0 after 'k', got %d", m.cursor)
	}
}

// errForTest is a simple error type for testing.
type errForTest string

func (e errForTest) Error() string { return string(e) }

// --- Lifecycle action tests (task 18.2) ---

func TestMenu_LifecycleRequest_Start_SetsActiveState(t *testing.T) {
	// R8.5: while a lifecycle action is in progress, display a spinner and
	// disable Start/Stop/Restart. When the container is stopped, Start
	// should go through the full lifecycle flow.
	m, state, _ := newTestMenuModel()
	m.loading = false
	// Set status to stopped so Start actually triggers the lifecycle flow.
	state.Status = domain.StatusStopped
	m.status = domain.StatusStopped

	m, cmd := m.Update(menuLifecycleRequestMsg{action: menuActionStart})

	if !m.lifecycleActive {
		t.Error("expected lifecycleActive to be true after start request")
	}
	if m.lifecycleAction != "Starting" {
		t.Errorf("expected lifecycleAction 'Starting', got %q", m.lifecycleAction)
	}
	if cmd == nil {
		t.Error("expected a command (spinner tick + lifecycle cmd)")
	}
}

func TestMenu_LifecycleRequest_Stop_SetsActiveState(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false

	m, _ = m.Update(menuLifecycleRequestMsg{action: menuActionStop})

	if !m.lifecycleActive {
		t.Error("expected lifecycleActive to be true after stop request")
	}
	if m.lifecycleAction != "Stopping" {
		t.Errorf("expected lifecycleAction 'Stopping', got %q", m.lifecycleAction)
	}
}

func TestMenu_LifecycleRequest_Restart_SetsActiveState(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false

	m, _ = m.Update(menuLifecycleRequestMsg{action: menuActionRestart})

	if !m.lifecycleActive {
		t.Error("expected lifecycleActive to be true after restart request")
	}
	if m.lifecycleAction != "Restarting" {
		t.Errorf("expected lifecycleAction 'Restarting', got %q", m.lifecycleAction)
	}
}

func TestMenu_LifecycleDone_Success_ShowsResult(t *testing.T) {
	// R8.2: after start, report the resulting state.
	m, _, _ := newTestMenuModel()
	m.lifecycleActive = true
	m.lifecycleAction = "Starting"

	m, cmd := m.Update(app.LifecycleDoneMsg{
		Action: app.ActionStart,
		Status: domain.StatusRunning,
		Err:    nil,
	})

	if m.lifecycleActive {
		t.Error("expected lifecycleActive to be false after done")
	}
	if !m.lifecycleShowing {
		t.Error("expected lifecycleShowing to be true")
	}
	if m.lifecycleResult == "" {
		t.Error("expected non-empty lifecycleResult")
	}
	if !strings.Contains(m.lifecycleResult, "running") {
		t.Errorf("expected result to mention 'running', got %q", m.lifecycleResult)
	}
	if m.status != domain.StatusRunning {
		t.Errorf("expected status StatusRunning, got %d", m.status)
	}
	if cmd == nil {
		t.Error("expected a clear timer command")
	}
}

func TestMenu_LifecycleDone_StopSuccess_ShowsStopped(t *testing.T) {
	// R8.3: after stop, report the resulting state.
	m, _, _ := newTestMenuModel()
	m.lifecycleActive = true
	m.lifecycleAction = "Stopping"

	m, _ = m.Update(app.LifecycleDoneMsg{
		Action: app.ActionStop,
		Status: domain.StatusStopped,
		Err:    nil,
	})

	if !strings.Contains(m.lifecycleResult, "stopped") {
		t.Errorf("expected result to mention 'stopped', got %q", m.lifecycleResult)
	}
	if m.status != domain.StatusStopped {
		t.Errorf("expected status StatusStopped, got %d", m.status)
	}
}

func TestMenu_LifecycleDone_Error_ShowsFriendlyError(t *testing.T) {
	// R8.6: failure shows plain-language reason + resulting state.
	m, _, _ := newTestMenuModel()
	m.lifecycleActive = true

	friendlyErr := domain.FriendlyError{
		Summary:     "The start operation did not complete within 30 seconds.",
		Suggestions: []string{"Check that Docker is running."},
		Detail:      "context deadline exceeded",
		Recoverable: true,
	}

	m, _ = m.Update(app.LifecycleDoneMsg{
		Action: app.ActionStart,
		Status: domain.StatusStopped,
		Err:    &friendlyErr,
	})

	if m.lifecycleActive {
		t.Error("expected lifecycleActive to be false after error")
	}
	if !m.lifecycleShowing {
		t.Error("expected lifecycleShowing to be true")
	}
	if m.lifecycleErr == "" {
		t.Error("expected non-empty lifecycleErr")
	}
	if m.lifecycleErr != friendlyErr.Summary {
		t.Errorf("expected lifecycleErr = %q, got %q", friendlyErr.Summary, m.lifecycleErr)
	}
	if m.status != domain.StatusStopped {
		t.Errorf("expected status StatusStopped after error, got %d", m.status)
	}
}

func TestMenu_LifecycleActive_BlocksNavigation(t *testing.T) {
	// R8.5: disable Start/Stop/Restart during operation.
	m, _, _ := newTestMenuModel()
	m.lifecycleActive = true
	m.cursor = 0

	// Arrow keys should be blocked.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyDown})
	if m.cursor != 0 {
		t.Errorf("expected cursor to stay at 0 during lifecycle, got %d", m.cursor)
	}

	// Enter should be blocked.
	m, cmd := m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	if cmd != nil {
		t.Error("expected no command from enter during lifecycle")
	}
}

func TestMenu_LifecycleShowing_AnyKeyClearsResult(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.lifecycleShowing = true
	m.lifecycleResult = "Registry is running."

	m, cmd := m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'x'}})

	if m.lifecycleShowing {
		t.Error("expected lifecycleShowing to be false after keypress")
	}
	if m.lifecycleResult != "" {
		t.Error("expected lifecycleResult to be cleared")
	}
	if !m.loading {
		t.Error("expected loading to be true (refresh after clear)")
	}
	if cmd == nil {
		t.Error("expected a command (refresh)")
	}
}

func TestMenu_LifecycleClearMsg_ClearsResult(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.lifecycleShowing = true
	m.lifecycleResult = "Registry is running."

	m, cmd := m.Update(menuLifecycleClearMsg{})

	if m.lifecycleShowing {
		t.Error("expected lifecycleShowing to be false after clear msg")
	}
	if m.lifecycleResult != "" {
		t.Error("expected lifecycleResult to be cleared")
	}
	if !m.loading {
		t.Error("expected loading to be true (refresh after clear)")
	}
	if cmd == nil {
		t.Error("expected a command (refresh)")
	}
}

func TestMenu_LifecycleActive_ViewShowsSpinner(t *testing.T) {
	// R8.5: display a spinner while lifecycle action is in progress.
	m, _, _ := newTestMenuModel()
	m.loading = false
	m.lifecycleActive = true
	m.lifecycleAction = "Starting"

	view := m.View()

	if !strings.Contains(view, "Starting registry...") {
		t.Error("expected 'Starting registry...' in view during lifecycle")
	}
	// Should NOT show the menu items.
	if strings.Contains(view, "View Logs") {
		t.Error("expected menu items to be hidden during lifecycle action")
	}
}

func TestMenu_LifecycleShowing_ViewShowsResult(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.loading = false
	m.lifecycleShowing = true
	m.lifecycleResult = "Registry is running."
	m.status = domain.StatusRunning

	view := m.View()

	if !strings.Contains(view, "Registry is running.") {
		t.Error("expected lifecycle result in view")
	}
	if !strings.Contains(view, "any key") {
		t.Error("expected 'any key' hint in view")
	}
}

func TestMenu_LifecycleShowing_ErrorViewShowsStateAndError(t *testing.T) {
	// R8.6: failure shows plain-language reason + resulting state.
	m, _, _ := newTestMenuModel()
	m.loading = false
	m.lifecycleShowing = true
	m.lifecycleErr = "The start operation did not complete within 30 seconds."
	m.status = domain.StatusStopped

	view := m.View()

	if !strings.Contains(view, "did not complete within 30 seconds") {
		t.Error("expected error message in view")
	}
	if !strings.Contains(view, "[stopped]") {
		t.Error("expected resulting state indicator in error view")
	}
}

func TestMenu_LifecycleIdempotent_StartOnRunning(t *testing.T) {
	// R8.7: Start on already-running = no error, just show "already running".
	m, _, _ := newTestMenuModel()
	m.lifecycleActive = true

	m, _ = m.Update(app.LifecycleDoneMsg{
		Action: app.ActionStart,
		Status: domain.StatusRunning,
		Err:    nil,
	})

	if m.lifecycleErr != "" {
		t.Errorf("expected no error for idempotent start, got %q", m.lifecycleErr)
	}
	if !strings.Contains(m.lifecycleResult, "running") {
		t.Errorf("expected result to mention 'running', got %q", m.lifecycleResult)
	}
}

func TestMenu_LifecycleIdempotent_StopOnStopped(t *testing.T) {
	// R8.8: Stop on already-stopped = no error, just show "already stopped".
	m, _, _ := newTestMenuModel()
	m.lifecycleActive = true

	m, _ = m.Update(app.LifecycleDoneMsg{
		Action: app.ActionStop,
		Status: domain.StatusStopped,
		Err:    nil,
	})

	if m.lifecycleErr != "" {
		t.Errorf("expected no error for idempotent stop, got %q", m.lifecycleErr)
	}
	if !strings.Contains(m.lifecycleResult, "stopped") {
		t.Errorf("expected result to mention 'stopped', got %q", m.lifecycleResult)
	}
}

func TestMenu_RefreshSuppressedDuringLifecycle(t *testing.T) {
	// Auto-refresh should not fire while a lifecycle action is active.
	m, _, _ := newTestMenuModel()
	m.lifecycleActive = true
	m.loading = false

	m, cmd := m.Update(menuRefreshTickMsg{})

	if m.loading {
		t.Error("expected loading to remain false during lifecycle")
	}
	if cmd != nil {
		t.Error("expected no command from refresh tick during lifecycle")
	}
}

func TestMenu_RefreshSuppressedWhileShowingResult(t *testing.T) {
	m, _, _ := newTestMenuModel()
	m.lifecycleShowing = true
	m.loading = false

	m, cmd := m.Update(menuRefreshTickMsg{})

	if m.loading {
		t.Error("expected loading to remain false while showing result")
	}
	if cmd != nil {
		t.Error("expected no command from refresh tick while showing result")
	}
}
