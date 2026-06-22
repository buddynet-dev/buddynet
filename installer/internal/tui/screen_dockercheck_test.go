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

func testTheme() Theme { return Theme{Profile: termenv.Ascii} }

func testAppState() *app.AppState {
	return &app.AppState{Platform: domain.PlatformInfo{OS: "linux", Arch: "amd64"}}
}

func extractTransition(cmd tea.Cmd) (app.Transition, bool) {
	if cmd == nil {
		return -1, false
	}
	if t, ok := cmd().(screenTransitionMsg); ok {
		return t.transition, true
	}
	return -1, false
}

// --- DockerCheckModel ---

func TestDockerCheck_CLIMissing(t *testing.T) {
	state := testAppState()
	m := NewDockerCheckModel(state, testTheme(), driver.NewFakeDockerClient())

	_, cmd := m.Update(dockerCLIResultMsg{err: errors.New("not found")})

	if state.DockerCLI {
		t.Fatal("DockerCLI should be false")
	}
	if tr, ok := extractTransition(cmd); !ok || tr != app.TransitionDockerUnavailable {
		t.Fatalf("expected TransitionDockerUnavailable, got %d", tr)
	}
}

func TestDockerCheck_DaemonDown(t *testing.T) {
	state := testAppState()
	m := NewDockerCheckModel(state, testTheme(), driver.NewFakeDockerClient())

	m, _ = m.Update(dockerCLIResultMsg{err: nil})
	if !state.DockerCLI || m.phase != phasePingDaemon {
		t.Fatal("CLI should be detected, phase should be ping")
	}

	_, cmd := m.Update(dockerPingResultMsg{err: errors.New("unreachable")})
	if tr, ok := extractTransition(cmd); !ok || tr != app.TransitionDockerUnavailable {
		t.Fatalf("expected TransitionDockerUnavailable, got %d", tr)
	}
}

func TestDockerCheck_AllOK(t *testing.T) {
	tests := []struct {
		name       string
		exists     bool
		inspectErr error
		wantTr     app.Transition
		wantSt     domain.ContainerStatus
	}{
		{"managed container", true, nil, app.TransitionDockerOKManaged, domain.StatusRunning},
		{"no container", false, nil, app.TransitionDockerOKNoContainer, domain.StatusNotInstalled},
		// Inspect itself failing (CLI + daemon reachable) must not be treated
		// as "not installed" — it should fall through to the menu, which
		// performs its own status refresh.
		{"inspect error", false, errors.New("boom"), app.TransitionDockerOKManaged, domain.StatusNotInstalled},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			state := testAppState()
			m := NewDockerCheckModel(state, testTheme(), driver.NewFakeDockerClient())
			m, _ = m.Update(dockerCLIResultMsg{})
			m, _ = m.Update(dockerPingResultMsg{})

			dockerState := ""
			if tt.exists {
				dockerState = "running"
			}
			_, cmd := m.Update(dockerInspectResultMsg{
				result: domain.InspectResult{Exists: tt.exists, DockerState: dockerState},
				err:    tt.inspectErr,
			})

			if tr, ok := extractTransition(cmd); !ok || tr != tt.wantTr {
				t.Fatalf("transition: got %d, want %d", tr, tt.wantTr)
			}
			if state.Status != tt.wantSt {
				t.Fatalf("status: got %d, want %d", state.Status, tt.wantSt)
			}
		})
	}
}

// --- DockerGuidanceModel ---

func TestDockerGuidance_PlatformSpecificMessages(t *testing.T) {
	tests := []struct {
		os, wantCLI, wantDaemon string
	}{
		{"darwin", "Docker Desktop", "Docker Desktop"},
		{"linux", "package manager", "systemctl"},
		{"windows", "Docker Desktop", "Docker Desktop"},
	}
	for _, tt := range tests {
		state := testAppState()
		state.Platform.OS = tt.os
		fake := driver.NewFakeDockerClient()

		// CLI missing.
		m := NewDockerGuidanceModel(state, testTheme(), fake, true)
		if !strings.Contains(m.View(), tt.wantCLI) {
			t.Errorf("%s CLI missing: view should mention %q", tt.os, tt.wantCLI)
		}

		// Daemon down.
		m2 := NewDockerGuidanceModel(state, testTheme(), fake, false)
		if !strings.Contains(m2.View(), tt.wantDaemon) {
			t.Errorf("%s daemon down: view should mention %q", tt.os, tt.wantDaemon)
		}
	}
}

func TestDockerGuidance_Recheck(t *testing.T) {
	tests := []struct {
		name   string
		result dockerRecheckResultMsg
		wantTr app.Transition
		wantOK bool
	}{
		{"managed", dockerRecheckResultMsg{cliOK: true, daemonOK: true, managed: true, dockerState: "running"}, app.TransitionDockerOKManaged, true},
		{"no container", dockerRecheckResultMsg{cliOK: true, daemonOK: true, managed: false}, app.TransitionDockerOKNoContainer, true},
		{"timeout", dockerRecheckResultMsg{timedOut: true}, -1, false},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			state := testAppState()
			m := NewDockerGuidanceModel(state, testTheme(), driver.NewFakeDockerClient(), true)

			m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'r'}})
			if !m.checking {
				t.Fatal("should be checking after 'r'")
			}

			m, cmd := m.Update(tt.result)
			if m.checking {
				t.Fatal("should not be checking after result")
			}

			if tt.wantOK {
				tr, ok := extractTransition(cmd)
				if !ok || tr != tt.wantTr {
					t.Fatalf("transition: got %d, want %d", tr, tt.wantTr)
				}
			} else {
				if cmd != nil {
					t.Fatal("timeout should not produce transition")
				}
				if !m.timeout {
					t.Fatal("timeout flag should be set")
				}
			}
		})
	}
}

func TestDockerGuidance_RecheckCmd_InspectError(t *testing.T) {
	fake := driver.NewFakeDockerClient()
	fake.EnqueueInspect(domain.InspectResult{}, errors.New("boom"))

	state := testAppState()
	m := NewDockerGuidanceModel(state, testTheme(), fake, true)

	msg := m.recheckCmd()().(dockerRecheckResultMsg)
	if !msg.cliOK || !msg.daemonOK || !msg.managed {
		t.Fatalf("inspect error: got %+v, want cliOK/daemonOK/managed all true", msg)
	}
}

func TestDockerGuidance_RecheckIgnoredWhileChecking(t *testing.T) {
	state := testAppState()
	m := NewDockerGuidanceModel(state, testTheme(), driver.NewFakeDockerClient(), true)
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'r'}})
	_, cmd := m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'r'}})
	if cmd != nil {
		t.Fatal("second 'r' while checking should be ignored")
	}
}

// TestDockerGuidance_AutoRecheck verifies that the guidance screen checks
// Docker availability on its own tick, without the user pressing "r" — so
// starting Docker Desktop is enough to move on.
func TestDockerGuidance_AutoRecheck(t *testing.T) {
	state := testAppState()
	m := NewDockerGuidanceModel(state, testTheme(), driver.NewFakeDockerClient(), true)

	m, cmd := m.Update(guidanceAutoRecheckTickMsg{})
	if !m.checking {
		t.Fatal("should be checking after auto-recheck tick")
	}
	if cmd == nil {
		t.Fatal("expected a command batch (spinner + recheck + next tick)")
	}

	_, cmd = m.Update(dockerRecheckResultMsg{cliOK: true, daemonOK: true, managed: false})
	tr, ok := extractTransition(cmd)
	if !ok || tr != app.TransitionDockerOKNoContainer {
		t.Fatalf("transition: got %d, ok=%v, want %d", tr, ok, app.TransitionDockerOKNoContainer)
	}
}

// TestDockerGuidance_AutoRecheckFailure_NoTimeoutBanner verifies that a
// failed automatic re-check stays quiet (just keeps polling) instead of
// showing the alarming "Docker remains unavailable" banner, which is
// reserved for an explicit manual "r" press.
func TestDockerGuidance_AutoRecheckFailure_NoTimeoutBanner(t *testing.T) {
	state := testAppState()
	m := NewDockerGuidanceModel(state, testTheme(), driver.NewFakeDockerClient(), true)

	m, _ = m.Update(guidanceAutoRecheckTickMsg{})
	m, cmd := m.Update(dockerRecheckResultMsg{cliOK: false})

	if m.timeout {
		t.Fatal("automatic re-check failure should not set the timeout banner")
	}
	if m.checking {
		t.Fatal("should not be checking after result")
	}
	if cmd != nil {
		t.Fatal("failed auto-recheck should not produce a transition")
	}
}

// TestDockerGuidance_AutoRecheckTick_SkipsWhileChecking verifies that a tick
// arriving while a check is already in flight only reschedules the next
// tick, without starting a second concurrent check.
func TestDockerGuidance_AutoRecheckTick_SkipsWhileChecking(t *testing.T) {
	state := testAppState()
	m := NewDockerGuidanceModel(state, testTheme(), driver.NewFakeDockerClient(), true)

	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'r'}})
	if !m.checking {
		t.Fatal("should be checking after 'r'")
	}

	_, cmd := m.Update(guidanceAutoRecheckTickMsg{})
	if cmd == nil {
		t.Fatal("expected the next tick to be rescheduled")
	}
}
