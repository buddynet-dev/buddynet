package tui

import (
	"context"
	"strings"
	"testing"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	tea "github.com/charmbracelet/bubbletea"
)

// fakePortChecker is a scriptable PortChecker for deterministic testing.
// It records calls in order and returns scripted results from a FIFO queue.
type fakePortChecker struct {
	calls   []int
	results []portCheckEntry
}

type portCheckEntry struct {
	bindable bool
	err      error
}

func newFakePortChecker() *fakePortChecker {
	return &fakePortChecker{}
}

func (f *fakePortChecker) Enqueue(bindable bool, err error) {
	f.results = append(f.results, portCheckEntry{bindable: bindable, err: err})
}

func (f *fakePortChecker) Check(_ context.Context, port int) (bool, error) {
	f.calls = append(f.calls, port)
	if len(f.results) == 0 {
		return true, nil
	}
	r := f.results[0]
	f.results = f.results[1:]
	return r.bindable, r.err
}

// Compile-time interface check.
var _ driver.PortChecker = (*fakePortChecker)(nil)

// --- Integration tests for the port-conflict flow ---

func TestPortConflict_CheckRunsBeforeCreate(t *testing.T) {
	// R7.1: The port check runs BEFORE CreateAndStart is called.
	// When the port is free, the model proceeds to create the container.
	// The call order must be: port check first, then CreateAndStart.
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.HostPort = 9000

	fake := driver.NewFakeDockerClient()
	checker := newFakePortChecker()
	checker.Enqueue(true, nil) // port is free

	m := NewPortConflictModel(state, testTheme(), fake, checker, 80, 24)

	// Init returns the port-check command.
	cmd := m.Init()
	if cmd == nil {
		t.Fatal("expected Init to return a port-check command")
	}

	// Execute the port-check command (simulates Bubbletea runtime).
	msg := cmd()

	// Feed the result back to Update.
	m, cmd = m.Update(msg)

	// The model should now be in the creating phase.
	if m.phase != phasePortCreating {
		t.Fatalf("expected phasePortCreating, got %d", m.phase)
	}

	// Execute the create command.
	if cmd == nil {
		t.Fatal("expected a create command after port check passed")
	}
	msg = cmd()
	m, _ = m.Update(msg)

	// Verify ordering: port check happened before CreateAndStart.
	if len(checker.calls) != 1 {
		t.Fatalf("expected 1 port check call, got %d", len(checker.calls))
	}
	if checker.calls[0] != 9000 {
		t.Errorf("expected port check on 9000, got %d", checker.calls[0])
	}

	calls := fake.Calls()
	if len(calls) != 1 {
		t.Fatalf("expected 1 docker call, got %d: %v", len(calls), calls)
	}
	if !strings.Contains(calls[0], "CreateAndStart") {
		t.Errorf("expected CreateAndStart call, got %q", calls[0])
	}

	// Verify the transition signals success.
	tr := m.Transition()
	if tr != app.TransitionPullOKPortFree {
		t.Errorf("expected TransitionPullOKPortFree, got %d", tr)
	}
}

func TestPortConflict_ConflictScreen_ReplacementValidationAndRecheck(t *testing.T) {
	// R7.2, R7.3, R7.4, R7.5: When port is in use, the conflict screen appears.
	// The user enters a replacement port which is validated (1-65535) and re-checked.
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.HostPort = 1881

	fake := driver.NewFakeDockerClient()
	checker := newFakePortChecker()
	checker.Enqueue(false, nil) // initial port 1881 is in use
	checker.Enqueue(true, nil)  // replacement port 8080 is free

	m := NewPortConflictModel(state, testTheme(), fake, checker, 80, 24)

	// Run the initial port check.
	cmd := m.Init()
	msg := cmd()
	m, _ = m.Update(msg)

	// Should be in conflict phase now.
	if m.phase != phasePortConflict {
		t.Fatalf("expected phasePortConflict, got %d", m.phase)
	}
	if m.conflictPort != 1881 {
		t.Errorf("expected conflictPort=1881, got %d", m.conflictPort)
	}

	// View should name the conflicting port.
	view := m.View()
	if !strings.Contains(view, "1881") {
		t.Error("expected conflict view to name port 1881")
	}
	if !strings.Contains(view, "already in use") {
		t.Error("expected conflict view to indicate port is in use")
	}

	// Select "Enter a different port" (already selected=0) and press enter.
	m, cmd = m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	if m.phase != phasePortInputting {
		t.Fatalf("expected phasePortInputting after selecting enter-new-port, got %d", m.phase)
	}

	// Try an invalid port (out of range): type "99999" and press enter.
	for _, r := range "99999" {
		m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{r}})
	}
	m, cmd = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	// Should still be in input phase with a validation error.
	if m.phase != phasePortInputting {
		t.Fatalf("expected to stay in phasePortInputting for invalid port, got %d", m.phase)
	}
	if m.inputErr == "" {
		t.Error("expected a validation error for port 99999")
	}

	// The invalid port should NOT have triggered a port check call.
	if len(checker.calls) != 1 {
		t.Errorf("expected only 1 port check call so far (initial), got %d", len(checker.calls))
	}

	// Now enter a valid replacement port: clear input, type "8080", press enter.
	// First press esc to go back, then re-enter input mode.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEsc})
	if m.phase != phasePortConflict {
		t.Fatalf("expected phasePortConflict after esc, got %d", m.phase)
	}

	// Re-select "Enter a different port" and press enter.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	if m.phase != phasePortInputting {
		t.Fatalf("expected phasePortInputting, got %d", m.phase)
	}

	// Type "8080" and submit.
	for _, r := range "8080" {
		m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{r}})
	}
	m, cmd = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	// Should be in rechecking phase now.
	if m.phase != phasePortRechecking {
		t.Fatalf("expected phasePortRechecking for valid port 8080, got %d", m.phase)
	}

	// Execute the re-check command.
	if cmd == nil {
		t.Fatal("expected a port re-check command")
	}
	msg = cmd()
	m, cmd = m.Update(msg)

	// Port 8080 is free, so should proceed to creating.
	if m.phase != phasePortCreating {
		t.Fatalf("expected phasePortCreating after re-check passed, got %d", m.phase)
	}

	// Verify port checks: initial (1881) + re-check (8080).
	if len(checker.calls) != 2 {
		t.Fatalf("expected 2 port check calls, got %d: %v", len(checker.calls), checker.calls)
	}
	if checker.calls[0] != 1881 {
		t.Errorf("expected first check on 1881, got %d", checker.calls[0])
	}
	if checker.calls[1] != 8080 {
		t.Errorf("expected second check on 8080, got %d", checker.calls[1])
	}

	// Verify the config was updated with the replacement port.
	if state.Config.HostPort != 8080 {
		t.Errorf("expected config HostPort=8080, got %d", state.Config.HostPort)
	}

	// Execute the create command and verify CreateAndStart is called.
	if cmd == nil {
		t.Fatal("expected a create command")
	}
	msg = cmd()
	m, _ = m.Update(msg)

	calls := fake.Calls()
	if len(calls) != 1 {
		t.Fatalf("expected 1 docker call, got %d: %v", len(calls), calls)
	}
	if !strings.Contains(calls[0], "CreateAndStart") {
		t.Errorf("expected CreateAndStart, got %q", calls[0])
	}
}

func TestPortConflict_ReplacementPortConflict_ShowsWarningAgain(t *testing.T) {
	// R7.5: If a replacement port is also in use, the conflict warning appears again.
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.HostPort = 1881

	fake := driver.NewFakeDockerClient()
	checker := newFakePortChecker()
	checker.Enqueue(false, nil) // initial port 1881 in use
	checker.Enqueue(false, nil) // replacement port 3000 also in use

	m := NewPortConflictModel(state, testTheme(), fake, checker, 80, 24)

	// Initial check: port in use.
	cmd := m.Init()
	msg := cmd()
	m, _ = m.Update(msg)

	if m.phase != phasePortConflict {
		t.Fatalf("expected phasePortConflict, got %d", m.phase)
	}

	// Enter replacement port 3000.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter}) // select "Enter a different port"
	for _, r := range "3000" {
		m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{r}})
	}
	m, cmd = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	// Execute the re-check.
	if cmd == nil {
		t.Fatal("expected a re-check command")
	}
	msg = cmd()
	m, _ = m.Update(msg)

	// Should show conflict again for port 3000.
	if m.phase != phasePortConflict {
		t.Fatalf("expected phasePortConflict for replacement port, got %d", m.phase)
	}
	if m.conflictPort != 3000 {
		t.Errorf("expected conflictPort=3000, got %d", m.conflictPort)
	}

	// No container should have been created.
	calls := fake.Calls()
	if len(calls) != 0 {
		t.Errorf("expected no docker calls, got %d: %v", len(calls), calls)
	}
}

func TestPortConflict_CancelLeavesNoContainerCreated(t *testing.T) {
	// R7.6: When the user cancels at the port-conflict prompt, no container is
	// created (CreateAndStart is never called) and the transition signals cancel.
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.HostPort = 1881

	fake := driver.NewFakeDockerClient()
	checker := newFakePortChecker()
	checker.Enqueue(false, nil) // port 1881 is in use

	m := NewPortConflictModel(state, testTheme(), fake, checker, 80, 24)

	// Run the initial port check.
	cmd := m.Init()
	msg := cmd()
	m, _ = m.Update(msg)

	if m.phase != phasePortConflict {
		t.Fatalf("expected phasePortConflict, got %d", m.phase)
	}

	// Navigate to "Cancel" (index 1) and press enter.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'j'}}) // down
	if m.selected != 1 {
		t.Fatalf("expected selected=1 after pressing down, got %d", m.selected)
	}
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	// Verify the transition is PortCancelled.
	tr := m.Transition()
	if tr != app.TransitionPortCancelled {
		t.Errorf("expected TransitionPortCancelled, got %d", tr)
	}

	// Verify CreateAndStart was never called.
	calls := fake.Calls()
	if len(calls) != 0 {
		t.Errorf("expected no docker calls after cancel, got %d: %v", len(calls), calls)
	}
}
