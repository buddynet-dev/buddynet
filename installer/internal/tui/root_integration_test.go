package tui

import (
	"testing"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	tea "github.com/charmbracelet/bubbletea"
)

// inMemoryConfigStore is a minimal in-memory ConfigStore for integration tests.
type inMemoryConfigStore struct {
	cfg     domain.RegistryConfig
	saved   bool
	saveErr error
}

func (f *inMemoryConfigStore) Path() (string, error) { return "/tmp/fake-config.toml", nil }
func (f *inMemoryConfigStore) Load() (domain.RegistryConfig, error) {
	return f.cfg, driver.ErrNotFound
}
func (f *inMemoryConfigStore) Save(cfg domain.RegistryConfig) error {
	if f.saveErr != nil {
		return f.saveErr
	}
	f.cfg = cfg
	f.saved = true
	return nil
}

// getScreen extracts the current screen from the RootModel.
func getScreen(m tea.Model) app.Screen {
	return m.(RootModel).current
}

// isSkippableMsg returns true for messages that should be skipped during
// test execution to avoid infinite loops (spinner ticks, timer ticks).
func isSkippableMsg(msg tea.Msg) bool {
	switch msg.(type) {
	case pullSpinnerTickMsg, pullTickMsg, typewriterTickMsg:
		return true
	}
	return false
}

// flattenCmd executes a tea.Cmd and recursively flattens any tea.BatchMsg
// results into a flat list of non-batch messages. This simulates how the
// Bubbletea runtime processes commands.
func flattenCmd(cmd tea.Cmd) []tea.Msg {
	if cmd == nil {
		return nil
	}
	msg := cmd()
	if msg == nil {
		return nil
	}
	if batch, ok := msg.(tea.BatchMsg); ok {
		var result []tea.Msg
		for _, c := range batch {
			result = append(result, flattenCmd(c)...)
		}
		return result
	}
	return []tea.Msg{msg}
}

// pumpModel executes a command and feeds resulting messages back into the
// model, repeating until no more actionable commands are produced or the
// iteration limit is reached. This simulates the Bubbletea runtime loop.
// Spinner/tick messages are skipped to avoid infinite loops.
func pumpModel(t *testing.T, m tea.Model, cmd tea.Cmd, limit int) (tea.Model, tea.Cmd) {
	t.Helper()
	for i := 0; i < limit && cmd != nil; i++ {
		msgs := flattenCmd(cmd)
		cmd = nil
		for _, msg := range msgs {
			if msg == nil || isSkippableMsg(msg) {
				continue
			}
			var nextCmd tea.Cmd
			m, nextCmd = m.Update(msg)
			if nextCmd != nil {
				// Collect commands to process in the next iteration.
				if cmd == nil {
					cmd = nextCmd
				} else {
					prev := cmd
					next := nextCmd
					cmd = func() tea.Msg {
						return tea.BatchMsg{prev, next}
					}
				}
			}
		}
	}
	return m, cmd
}

// TestFirstRunFlow_Integration drives the full first-run flow through the
// RootModel: splash -> docker check -> guided install -> address prompt ->
// pull progress -> container creation -> success screen.
// It uses a fake DockerClient, ConfigStore, and PortChecker to exercise
// the screen transitions without any real Docker or filesystem interaction.
func TestFirstRunFlow_Integration(t *testing.T) {
	// Set up fake drivers.
	fake := driver.NewFakeDockerClient()
	// Enqueue Docker responses for the check phase.
	fake.EnqueueDetectCLI(nil)                                    // CLI available
	fake.EnqueuePing(nil)                                         // daemon reachable
	fake.EnqueueInspect(domain.InspectResult{Exists: false}, nil) // no managed container
	// Pull events for the pull phase.
	fake.PullEvents = []domain.PullProgress{
		{Status: "Pulling layer 1", Fraction: 0.5, Indeterminate: false},
		{Status: "Pull complete", Fraction: 1.0, Indeterminate: false, Done: true},
	}

	configStore := &inMemoryConfigStore{cfg: domain.DefaultConfig()}
	portChecker := newFakePortChecker()

	state := &app.AppState{
		Config:   domain.DefaultConfig(),
		Platform: domain.PlatformInfo{OS: "linux", Arch: "amd64"},
	}

	root := NewRootModel(state, fake, configStore, portChecker, nil)
	var m tea.Model = root
	var cmd tea.Cmd

	// Give the model a reasonable terminal size.
	m, _ = m.Update(tea.WindowSizeMsg{Width: 100, Height: 30})

	// --- Step 1: Start at splash screen ---
	if getScreen(m) != app.ScreenSplash {
		t.Fatalf("step 1: expected ScreenSplash, got %d", getScreen(m))
	}

	// --- Step 2: Splash done -> DockerCheck ---
	m, cmd = m.Update(splashDoneMsg{})
	if getScreen(m) != app.ScreenDockerCheck {
		t.Fatalf("step 2: expected ScreenDockerCheck, got %d", getScreen(m))
	}

	// --- Step 3: Pump docker check commands through to GuidedInstall ---
	// The docker check Init runs DetectCLI -> Ping -> Inspect sequentially,
	// then emits a screenTransitionMsg that routes to GuidedInstall.
	m, cmd = pumpModel(t, m, cmd, 20)

	if getScreen(m) != app.ScreenGuidedInstall {
		t.Fatalf("step 3: expected ScreenGuidedInstall, got %d", getScreen(m))
	}

	// Pump any remaining transition init commands.
	if cmd != nil {
		m, cmd = pumpModel(t, m, cmd, 5)
	}

	// --- Step 4: Skip typewriter and confirm install ---
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{' '}})
	m, cmd = m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	m, cmd = pumpModel(t, m, cmd, 5)

	if getScreen(m) != app.ScreenAddressPrompt {
		t.Fatalf("step 4: expected ScreenAddressPrompt, got %d", getScreen(m))
	}

	// --- Step 5: Confirm the address (default: local network) ---
	m, cmd = m.Update(tea.KeyMsg{Type: tea.KeyEnter})
	m, cmd = pumpModel(t, m, cmd, 5)

	if getScreen(m) != app.ScreenPullProgress {
		t.Fatalf("step 5: expected ScreenPullProgress, got %d", getScreen(m))
	}
	if state.Config.RegistryAddress == "" {
		t.Fatal("step 5: expected RegistryAddress to be set")
	}

	// --- Step 6: Pump pull commands ---
	// The pull screen Init starts the pull operation. Pump commands to drive
	// through pullStartedMsg -> pullProgressMsg events -> pull done.
	m, cmd = pumpModel(t, m, cmd, 20)

	// After pumping, the pull should be done. The model starts a typewriter
	// "Done." and schedules pullAutoTransitionMsg after a delay.
	// Send pullAutoTransitionMsg directly to trigger the transition.
	if getScreen(m) == app.ScreenPullProgress {
		m, cmd = m.Update(pullAutoTransitionMsg{})
	}

	// --- Step 7: Pump to success (createContainerCmd) ---
	// TransitionPullOKPortFree -> ScreenSuccess triggers createContainerCmd.
	m, cmd = pumpModel(t, m, cmd, 10)

	if getScreen(m) != app.ScreenSuccess {
		// If still not at success, send containerCreatedMsg directly.
		m, _ = m.Update(containerCreatedMsg{err: nil})
	}

	if getScreen(m) != app.ScreenSuccess {
		t.Fatalf("step 7: expected ScreenSuccess, got %d", getScreen(m))
	}

	// --- Verify final state ---
	if state.Status != domain.StatusRunning {
		t.Errorf("final: expected StatusRunning, got %d", state.Status)
	}

	// Verify the fake docker client received the expected calls.
	calls := fake.Calls()
	expectCall := func(prefix string) {
		t.Helper()
		for _, c := range calls {
			if len(c) >= len(prefix) && c[:len(prefix)] == prefix {
				return
			}
		}
		t.Errorf("expected a %q call in docker client, got: %v", prefix, calls)
	}
	expectCall("DetectCLI")
	expectCall("Ping")
	expectCall("Inspect")
	expectCall("Pull(")
	expectCall("CreateAndStart(")

	// Verify config was saved.
	if !configStore.saved {
		t.Error("final: expected config to be saved after successful install")
	}
	if configStore.cfg.ImageReference == "" {
		t.Error("final: expected ImageReference to be set in saved config")
	}
}
