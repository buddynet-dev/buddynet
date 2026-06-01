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

func TestLogsFollowAppend_NewLinesAppendToViewport(t *testing.T) {
	// R10.3: With live following enabled, new log lines emitted by the
	// container append to the logs viewport.
	state := testAppState()
	state.Status = domain.StatusRunning
	state.DockerCLI = true
	state.DockerDaemon = true

	fake := driver.NewFakeDockerClient()
	// Initial log lines returned by the first (non-follow) Logs call.
	fake.LogLines = []string{"line-1", "line-2", "line-3"}

	m := NewLogsModel(state, testTheme(), fake, 80, 24)

	// Step 1: Execute the initial fetch command (Init returns fetchLogsCmd).
	initCmd := m.Init()
	if initCmd == nil {
		t.Fatal("expected Init to return a command")
	}
	fetchResult := initCmd()

	// Step 2: Feed the fetch result into Update.
	m, cmd := m.Update(fetchResult)

	if m.phase != logsStateViewing {
		t.Fatalf("expected phase logsStateViewing after fetch, got %d", m.phase)
	}

	// The viewport should contain the initial 3 lines.
	viewContent := m.vp.View()
	for _, expected := range []string{"line-1", "line-2", "line-3"} {
		if !strings.Contains(viewContent, expected) {
			t.Errorf("expected viewport to contain %q after initial fetch", expected)
		}
	}

	// Step 3: The model should have issued a startFollowCmd.
	if cmd == nil {
		t.Fatal("expected a follow-start command after fetch")
	}

	// For the follow call, set up new canned lines that will be streamed.
	fake.LogLines = []string{"follow-line-A", "follow-line-B"}
	followStartMsg := cmd()

	// Step 4: Feed the follow-started message.
	m, cmd = m.Update(followStartMsg)

	if !m.following {
		t.Fatal("expected model to be in following state")
	}
	if m.followCh == nil {
		t.Fatal("expected followCh to be set")
	}
	if cmd == nil {
		t.Fatal("expected a listen command after follow started")
	}

	// Step 5: Read the first followed line.
	lineMsg := cmd()
	m, cmd = m.Update(lineMsg)

	if !strings.Contains(strings.Join(m.content, "\n"), "follow-line-A") {
		t.Error("expected 'follow-line-A' to be appended to content")
	}
	if cmd == nil {
		t.Fatal("expected another listen command after first follow line")
	}

	// Step 6: Read the second followed line.
	lineMsg = cmd()
	m, cmd = m.Update(lineMsg)

	if !strings.Contains(strings.Join(m.content, "\n"), "follow-line-B") {
		t.Error("expected 'follow-line-B' to be appended to content")
	}
	if cmd == nil {
		t.Fatal("expected another listen command after second follow line")
	}

	// Step 7: Channel closes (done signal).
	doneMsg := cmd()
	m, _ = m.Update(doneMsg)

	if m.following {
		t.Error("expected following to be false after channel closes")
	}

	// Final assertion: all 5 lines (3 initial + 2 followed) are in the content.
	allContent := strings.Join(m.content, "\n")
	for _, expected := range []string{"line-1", "line-2", "line-3", "follow-line-A", "follow-line-B"} {
		if !strings.Contains(allContent, expected) {
			t.Errorf("expected content to contain %q, got: %s", expected, allContent)
		}
	}

	if len(m.content) != 5 {
		t.Errorf("expected 5 lines in content, got %d", len(m.content))
	}
}

func TestLogsFollowAppend_EmptyInitialThenFollowAppends(t *testing.T) {
	// R10.3/R10.5: When the container has no initial output but follow
	// produces lines, the viewport transitions from empty to viewing.
	state := testAppState()
	state.Status = domain.StatusRunning
	state.DockerCLI = true
	state.DockerDaemon = true

	fake := driver.NewFakeDockerClient()
	// No initial lines.
	fake.LogLines = []string{}

	m := NewLogsModel(state, testTheme(), fake, 80, 24)

	// Fetch returns empty.
	initCmd := m.Init()
	fetchResult := initCmd()
	m, cmd := m.Update(fetchResult)

	if m.phase != logsStateEmpty {
		t.Fatalf("expected phase logsStateEmpty, got %d", m.phase)
	}

	// Start follow with new lines.
	if cmd == nil {
		t.Fatal("expected a follow-start command even when empty")
	}
	fake.LogLines = []string{"first-ever-line"}
	followStartMsg := cmd()
	m, cmd = m.Update(followStartMsg)

	if !m.following {
		t.Fatal("expected following state")
	}
	if cmd == nil {
		t.Fatal("expected listen command")
	}

	// Read the first followed line — should transition from empty to viewing.
	lineMsg := cmd()
	m, cmd = m.Update(lineMsg)

	if m.phase != logsStateViewing {
		t.Errorf("expected phase to transition to logsStateViewing, got %d", m.phase)
	}
	if len(m.content) != 1 || m.content[0] != "first-ever-line" {
		t.Errorf("expected content to be [first-ever-line], got %v", m.content)
	}
}

func TestLogsFollowAppend_ExitReturnsToMenu(t *testing.T) {
	// R10.4: Pressing 'q' exits the logs view and returns to the menu.
	state := testAppState()
	state.Status = domain.StatusRunning

	fake := driver.NewFakeDockerClient()
	fake.LogLines = []string{"some-log"}

	m := NewLogsModel(state, testTheme(), fake, 80, 24)

	// Fetch and enter viewing state.
	fetchResult := m.Init()()
	m, _ = m.Update(fetchResult)

	if m.phase != logsStateViewing {
		t.Fatalf("expected logsStateViewing, got %d", m.phase)
	}

	// Press 'q' to exit.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'q'}})

	if m.Transition() != app.TransitionLogsReturn {
		t.Errorf("expected TransitionLogsReturn, got %d", m.Transition())
	}
}

func TestLogsFollowAppend_EscReturnsToMenu(t *testing.T) {
	// R10.4: Pressing 'esc' also exits the logs view and returns to the menu.
	state := testAppState()
	state.Status = domain.StatusRunning

	fake := driver.NewFakeDockerClient()
	fake.LogLines = []string{"some-log"}

	m := NewLogsModel(state, testTheme(), fake, 80, 24)

	// Fetch and enter viewing state.
	fetchResult := m.Init()()
	m, _ = m.Update(fetchResult)

	// Press 'esc' to exit.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEscape})

	if m.Transition() != app.TransitionLogsReturn {
		t.Errorf("expected TransitionLogsReturn from esc, got %d", m.Transition())
	}
}

func TestLogsFollowAppend_FollowingIndicatorShown(t *testing.T) {
	// R10.3: A "[following]" indicator is shown when live-tailing.
	state := testAppState()
	state.Status = domain.StatusRunning

	fake := driver.NewFakeDockerClient()
	fake.LogLines = []string{"line-1"}

	m := NewLogsModel(state, testTheme(), fake, 80, 24)

	// Fetch initial lines.
	fetchResult := m.Init()()
	m, cmd := m.Update(fetchResult)

	// Start follow.
	fake.LogLines = []string{"follow-line"}
	followStartMsg := cmd()
	m, _ = m.Update(followStartMsg)

	if !m.following {
		t.Fatal("expected following to be true")
	}

	view := m.View()
	if !strings.Contains(view, "[following]") {
		t.Errorf("expected view to contain [following] indicator, got:\n%s", view)
	}
}

func TestLogsFollowAppend_EmptyShowsNoOutputYet(t *testing.T) {
	// R10.5: "no output yet" is shown when the log is empty.
	state := testAppState()
	state.Status = domain.StatusRunning

	fake := driver.NewFakeDockerClient()
	fake.LogLines = []string{}

	m := NewLogsModel(state, testTheme(), fake, 80, 24)

	// Fetch returns empty.
	fetchResult := m.Init()()
	m, _ = m.Update(fetchResult)

	if m.phase != logsStateEmpty {
		t.Fatalf("expected logsStateEmpty, got %d", m.phase)
	}

	view := m.View()
	if !strings.Contains(view, "no output yet") {
		t.Errorf("expected view to contain 'no output yet', got:\n%s", view)
	}
}

func TestLogsFollowAppend_ErrorOnFetch(t *testing.T) {
	// R10.7: Error handling if logs retrieval fails.
	state := testAppState()
	state.Status = domain.StatusRunning

	fake := driver.NewFakeDockerClient()
	fake.DefaultLogsErr = fmt.Errorf("connection refused")

	m := NewLogsModel(state, testTheme(), fake, 80, 24)

	// Fetch fails.
	fetchResult := m.Init()()
	m, _ = m.Update(fetchResult)

	if m.phase != logsStateError {
		t.Fatalf("expected logsStateError, got %d", m.phase)
	}

	view := m.View()
	if !strings.Contains(view, "Could not retrieve logs") {
		t.Errorf("expected friendly error message in view, got:\n%s", view)
	}
}

func TestLogsFollowAppend_ContainerNotFound(t *testing.T) {
	// R10.7: When container doesn't exist, show appropriate message.
	state := testAppState()
	state.Status = domain.StatusNotInstalled

	fake := driver.NewFakeDockerClient()
	fake.DefaultLogsErr = fmt.Errorf("no such container: buddynet-registry")

	m := NewLogsModel(state, testTheme(), fake, 80, 24)

	// Fetch fails with not-found.
	fetchResult := m.Init()()
	m, _ = m.Update(fetchResult)

	if m.phase != logsStateNoContainer {
		t.Fatalf("expected logsStateNoContainer, got %d", m.phase)
	}

	view := m.View()
	if !strings.Contains(view, "No registry container found") {
		t.Errorf("expected 'No registry container found' in view, got:\n%s", view)
	}
}
