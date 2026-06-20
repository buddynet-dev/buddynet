package app

import (
	"testing"

	"buddynet.dev/installer/internal/domain"
)

// R3.6: When Docker check succeeds and a managed container exists
// (Status != StatusNotInstalled), route to ScreenMenu.
func TestRoute_DockerOKManaged_RoutesToMenu(t *testing.T) {
	tests := []struct {
		name   string
		status domain.ContainerStatus
	}{
		{"running container", domain.StatusRunning},
		{"stopped container", domain.StatusStopped},
		{"unavailable container", domain.StatusUnavailable},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			state := &AppState{
				DockerCLI:    true,
				DockerDaemon: true,
				Status:       tt.status,
			}

			got := Route(state, ScreenDockerCheck, TransitionDockerOKManaged)
			if got != ScreenMenu {
				t.Errorf("expected ScreenMenu, got %d", got)
			}
		})
	}
}

// Regression: DockerGuidanceModel's re-check (manual "[r]" or automatic)
// emits the same TransitionDockerOKManaged/TransitionDockerOKNoContainer
// transitions as the initial DockerCheck screen, but ScreenDockerGuidance's
// case in computeNext only handled TransitionRecheck — so a successful
// re-check updated AppState correctly but never advanced the visible
// screen. A user who started Docker Desktop after landing on the guidance
// screen would see no change no matter how many times they re-checked.
func TestRoute_DockerGuidanceRecheck_AdvancesScreen(t *testing.T) {
	tests := []struct {
		name       string
		transition Transition
		status     domain.ContainerStatus
		want       Screen
	}{
		{"managed container found", TransitionDockerOKManaged, domain.StatusRunning, ScreenMenu},
		{"no container found", TransitionDockerOKNoContainer, domain.StatusNotInstalled, ScreenGuidedInstall},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			state := &AppState{
				DockerCLI:    true,
				DockerDaemon: true,
				Status:       tt.status,
			}

			got := Route(state, ScreenDockerGuidance, tt.transition)
			if got != tt.want {
				t.Errorf("expected %d, got %d", tt.want, got)
			}
		})
	}
}

// R4.1: When Docker check succeeds and no managed container exists
// (Status == StatusNotInstalled), route to ScreenGuidedInstall.
func TestRoute_DockerOKNoContainer_RoutesToGuidedInstall(t *testing.T) {
	state := &AppState{
		DockerCLI:    true,
		DockerDaemon: true,
		Status:       domain.StatusNotInstalled,
	}

	got := Route(state, ScreenDockerCheck, TransitionDockerOKNoContainer)
	if got != ScreenGuidedInstall {
		t.Errorf("expected ScreenGuidedInstall, got %d", got)
	}
}

// R3.5: Docker-availability gating - when Docker is not available,
// transitions to Docker-requiring screens are blocked (returns current screen).
func TestRoute_DockerUnavailable_BlocksDockerRequiringScreens(t *testing.T) {
	unavailableStates := []struct {
		name         string
		dockerCLI    bool
		dockerDaemon bool
	}{
		{"CLI missing", false, false},
		{"CLI present but daemon down", true, false},
		{"both missing", false, false},
	}

	// Transitions that would normally reach Docker-requiring screens.
	blockedTransitions := []struct {
		name       string
		from       Screen
		transition Transition
		wouldReach Screen
	}{
		{"DockerCheck -> GuidedInstall", ScreenDockerCheck, TransitionDockerOKNoContainer, ScreenGuidedInstall},
		{"DockerCheck -> Menu", ScreenDockerCheck, TransitionDockerOKManaged, ScreenMenu},
		{"GuidedInstall -> PullProgress", ScreenGuidedInstall, TransitionConfirmInstall, ScreenPullProgress},
		{"Menu -> Logs", ScreenMenu, TransitionOpenLogs, ScreenLogs},
		{"Menu -> Update", ScreenMenu, TransitionOpenUpdate, ScreenUpdate},
		{"Menu -> Uninstall", ScreenMenu, TransitionOpenUninstall, ScreenUninstall},
	}

	for _, us := range unavailableStates {
		for _, bt := range blockedTransitions {
			t.Run(us.name+"/"+bt.name, func(t *testing.T) {
				state := &AppState{
					DockerCLI:    us.dockerCLI,
					DockerDaemon: us.dockerDaemon,
					Status:       domain.StatusRunning,
				}

				got := Route(state, bt.from, bt.transition)
				if got != bt.from {
					t.Errorf("expected transition to be blocked (stay on %d), got %d", bt.from, got)
				}
			})
		}
	}
}

// R3.5: Informational screens remain reachable even when Docker is unavailable.
// Splash, docker guidance, error, success, and too-small do not require Docker.
func TestRoute_DockerUnavailable_InformationalScreensReachable(t *testing.T) {
	state := &AppState{
		DockerCLI:    false,
		DockerDaemon: false,
		Status:       domain.StatusNotInstalled,
	}

	reachableTransitions := []struct {
		name     string
		from     Screen
		trans    Transition
		expected Screen
	}{
		{"Splash -> DockerCheck", ScreenSplash, TransitionSplashDone, ScreenDockerCheck},
		{"DockerCheck -> DockerGuidance", ScreenDockerCheck, TransitionDockerUnavailable, ScreenDockerGuidance},
		{"DockerGuidance -> DockerCheck (recheck)", ScreenDockerGuidance, TransitionRecheck, ScreenDockerCheck},
		{"PullProgress -> Error (pull failed)", ScreenPullProgress, TransitionPullFailed, ScreenError},
		{"PullProgress -> Success (pull succeeded)", ScreenPullProgress, TransitionPullOK, ScreenSuccess},
	}

	for _, rt := range reachableTransitions {
		t.Run(rt.name, func(t *testing.T) {
			got := Route(state, rt.from, rt.trans)
			if got != rt.expected {
				t.Errorf("expected %d, got %d", rt.expected, got)
			}
		})
	}
}

// RequiresDocker correctly classifies screens.
func TestRequiresDocker_Classification(t *testing.T) {
	dockerRequired := []Screen{
		ScreenGuidedInstall,
		ScreenPullProgress,
		ScreenMenu,
		ScreenLogs,
		ScreenUpdate,
		ScreenUninstall,
	}

	dockerNotRequired := []Screen{
		ScreenSplash,
		ScreenDockerCheck,
		ScreenDockerGuidance,
		ScreenError,
		ScreenSuccess,
		ScreenTooSmall,
	}

	for _, s := range dockerRequired {
		if !RequiresDocker(s) {
			t.Errorf("expected RequiresDocker(%d) = true", s)
		}
	}

	for _, s := range dockerNotRequired {
		if RequiresDocker(s) {
			t.Errorf("expected RequiresDocker(%d) = false", s)
		}
	}
}
