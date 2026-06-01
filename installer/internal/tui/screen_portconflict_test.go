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

type fakePortChecker struct {
	calls   []int
	results []portCheckEntry
}
type portCheckEntry struct {
	bindable bool
	err      error
}

func newFakePortChecker() *fakePortChecker { return &fakePortChecker{} }

func (f *fakePortChecker) Enqueue(bindable bool, err error) {
	f.results = append(f.results, portCheckEntry{bindable, err})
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

var _ driver.PortChecker = (*fakePortChecker)(nil)

func initPortConflict(port int, checker *fakePortChecker) (PortConflictModel, *driver.FakeDockerClient) {
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.HostPort = port
	fake := driver.NewFakeDockerClient()
	m := NewPortConflictModel(state, testTheme(), fake, checker, 80, 24)
	// Run initial check.
	msg := m.Init()()
	m, _ = m.Update(msg)
	return m, fake
}

func TestPortConflict_FreePort_ProceedsToCreate(t *testing.T) {
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.HostPort = 9000
	checker := newFakePortChecker()
	checker.Enqueue(true, nil)
	fake := driver.NewFakeDockerClient()
	m := NewPortConflictModel(state, testTheme(), fake, checker, 80, 24)

	// Run init (port check).
	initMsg := m.Init()()
	m, cmd := m.Update(initMsg)
	if m.phase != phasePortCreating {
		t.Fatalf("expected creating, got %d", m.phase)
	}

	// Execute the create command.
	if cmd == nil {
		t.Fatal("expected create command")
	}
	m, _ = m.Update(cmd())

	if m.Transition() != app.TransitionPullOKPortFree {
		t.Fatal("should transition to port-free success")
	}
	calls := fake.Calls()
	if len(calls) != 1 || !strings.Contains(calls[0], "CreateAndStart") {
		t.Fatalf("expected CreateAndStart, got %v", calls)
	}
}

func TestPortConflict_InUse_ShowsConflict_ReplacementWorks(t *testing.T) {
	checker := newFakePortChecker()
	checker.Enqueue(false, nil) // 1881 in use
	checker.Enqueue(true, nil)  // 8080 free
	m, _ := initPortConflict(1881, checker)

	if m.phase != phasePortConflict {
		t.Fatalf("expected conflict, got %d", m.phase)
	}
	if !strings.Contains(m.View(), "1881") || !strings.Contains(m.View(), "already in use") {
		t.Fatal("conflict view should name the port")
	}

	// Select "Enter a different port" and type valid replacement.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	if m.phase != phasePortInputting {
		t.Fatalf("expected inputting, got %d", m.phase)
	}

	// Invalid port first.
	for _, r := range "99999" {
		m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{r}})
	}
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	if m.inputErr == "" {
		t.Fatal("99999 should fail validation")
	}
	if len(checker.calls) != 1 {
		t.Fatal("invalid port should not trigger check")
	}

	// Go back and re-enter with valid port.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEsc})
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter}) // re-enter input
	for _, r := range "8080" {
		m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{r}})
	}
	m, cmd := m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	if m.phase != phasePortRechecking {
		t.Fatalf("expected rechecking, got %d", m.phase)
	}

	// Execute recheck.
	msg := cmd()
	m, _ = m.Update(msg)
	if m.phase != phasePortCreating {
		t.Fatalf("expected creating after recheck, got %d", m.phase)
	}
	if checker.calls[1] != 8080 {
		t.Fatalf("recheck port: got %d, want 8080", checker.calls[1])
	}
}

func TestPortConflict_ReplacementAlsoInUse_ShowsConflictAgain(t *testing.T) {
	checker := newFakePortChecker()
	checker.Enqueue(false, nil) // 1881 in use
	checker.Enqueue(false, nil) // 3000 also in use
	m, fake := initPortConflict(1881, checker)

	// Enter replacement 3000.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	for _, r := range "3000" {
		m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{r}})
	}
	m, cmd := m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	msg := cmd()
	m, _ = m.Update(msg)

	if m.phase != phasePortConflict || m.conflictPort != 3000 {
		t.Fatalf("expected conflict on 3000, got phase=%d port=%d", m.phase, m.conflictPort)
	}
	if len(fake.Calls()) != 0 {
		t.Fatal("no container should be created")
	}
}

func TestPortConflict_Cancel(t *testing.T) {
	checker := newFakePortChecker()
	checker.Enqueue(false, nil)
	m, fake := initPortConflict(1881, checker)

	// Navigate to Cancel and press enter.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'j'}})
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEnter})

	if m.Transition() != app.TransitionPortCancelled {
		t.Fatal("should cancel")
	}
	if len(fake.Calls()) != 0 {
		t.Fatal("no Docker calls on cancel")
	}
}
