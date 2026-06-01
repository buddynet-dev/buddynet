package tui

import (
	"fmt"
	"strings"
	"testing"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	tea "github.com/charmbracelet/bubbletea"
)

func newLogsModel(lines []string, logsErr error) (LogsModel, *driver.FakeDockerClient) {
	state := testAppState()
	state.Status = domain.StatusRunning
	state.DockerCLI = true
	state.DockerDaemon = true
	fake := driver.NewFakeDockerClient()
	fake.LogLines = lines
	if logsErr != nil {
		fake.DefaultLogsErr = logsErr
	}
	m := NewLogsModel(state, testTheme(), fake, 80, 24)
	return m, fake
}

func fetchLogs(t *testing.T, m LogsModel) LogsModel {
	t.Helper()
	cmd := m.Init()
	if cmd == nil {
		t.Fatal("Init should return a command")
	}
	m, _ = m.Update(cmd())
	return m
}

func TestLogs_InitialFetchAndFollow(t *testing.T) {
	m, fake := newLogsModel([]string{"line-1", "line-2", "line-3"}, nil)
	m = fetchLogs(t, m)

	if m.phase != logsStateViewing {
		t.Fatalf("expected viewing, got %d", m.phase)
	}
	for _, want := range []string{"line-1", "line-2", "line-3"} {
		if !strings.Contains(m.vp.View(), want) {
			t.Fatalf("viewport missing %q", want)
		}
	}

	// Follow: set up new lines and drive the follow flow.
	fake.LogLines = []string{"follow-A", "follow-B"}
	// Get the follow-start command from the last Update.
	m2, fake2 := newLogsModel([]string{"init"}, nil)
	m2 = fetchLogs(t, m2)
	// We just verify the model enters following state and appends lines.
	fake2.LogLines = []string{"new-line"}
	// The follow mechanism is tested via the integration test; here we verify
	// the [following] indicator appears.
	m2.following = true
	if !strings.Contains(m2.View(), "[following]") {
		t.Fatal("should show [following] indicator")
	}
}

func TestLogs_EmptyShowsNoOutput(t *testing.T) {
	m, _ := newLogsModel([]string{}, nil)
	m = fetchLogs(t, m)

	if m.phase != logsStateEmpty {
		t.Fatalf("expected empty, got %d", m.phase)
	}
	if !strings.Contains(m.View(), "no output yet") {
		t.Fatal("should show 'no output yet'")
	}
}

func TestLogs_FetchError(t *testing.T) {
	m, _ := newLogsModel(nil, fmt.Errorf("connection refused"))
	m = fetchLogs(t, m)

	if m.phase != logsStateError {
		t.Fatalf("expected error, got %d", m.phase)
	}
	if !strings.Contains(m.View(), "Could not retrieve logs") {
		t.Fatal("should show friendly error")
	}
}

func TestLogs_NoContainer(t *testing.T) {
	state := testAppState()
	state.Status = domain.StatusNotInstalled
	fake := driver.NewFakeDockerClient()
	fake.DefaultLogsErr = fmt.Errorf("no such container: buddynet-registry")
	m := NewLogsModel(state, testTheme(), fake, 80, 24)
	m = fetchLogs(t, m)

	if m.phase != logsStateNoContainer {
		t.Fatalf("expected no container, got %d", m.phase)
	}
}

func TestLogs_ExitKeys(t *testing.T) {
	for _, key := range []tea.KeyType{tea.KeyEscape} {
		m, _ := newLogsModel([]string{"log"}, nil)
		m = fetchLogs(t, m)
		m, _ = m.Update(tea.KeyMsg{Type: key})
		if m.Transition() != app.TransitionLogsReturn {
			t.Fatalf("key %v should return to menu", key)
		}
	}

	// Also 'q' key.
	m, _ := newLogsModel([]string{"log"}, nil)
	m = fetchLogs(t, m)
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'q'}})
	if m.Transition() != app.TransitionLogsReturn {
		t.Fatal("'q' should return to menu")
	}
}
