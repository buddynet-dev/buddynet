package app

import "buddynet.dev/installer/internal/domain"

// Screen identifies the currently active TUI screen.
type Screen int

const (
	ScreenSplash Screen = iota
	ScreenDockerCheck
	ScreenDockerGuidance
	ScreenGuidedInstall
	ScreenAdvancedSettings
	ScreenAddressPrompt
	ScreenPullProgress
	ScreenPortConflict
	ScreenMenu
	ScreenLogs
	ScreenUpdate
	ScreenUninstall
	ScreenError
	ScreenSuccess
	ScreenTooSmall
	ScreenNodes
)

// AppState holds the shared application state accessible to all screens.
type AppState struct {
	Config         domain.RegistryConfig
	ConfigLoaded   bool   // false means running on defaults (R13.6)
	ConfigParseErr error  // set when Config_File exists but is unparseable (R13.4)
	Platform       domain.PlatformInfo
	DockerCLI      bool   // true when the docker CLI is available
	DockerDaemon   bool   // true when the docker daemon is reachable
	Status         domain.ContainerStatus
	LayoutTier     domain.LayoutTier // Standard | Reduced | TooSmall
	ColorEnabled   bool              // false when NO_COLOR is set (R15.1)
}

// Transition represents a trigger that causes the screen router to compute
// the next active screen.
type Transition int

const (
	// Splash transitions
	TransitionSplashDone Transition = iota

	// DockerCheck transitions
	TransitionDockerUnavailable
	TransitionDockerOKManaged
	TransitionDockerOKNoContainer

	// DockerGuidance transitions
	TransitionRecheck

	// GuidedInstall transitions
	TransitionOpenAdvanced
	TransitionConfirmInstall

	// AddressPrompt transitions
	TransitionAddressConfirmed

	// AdvancedSettings transitions
	TransitionSaveAdvanced

	// PullProgress transitions
	TransitionPullOKPortFree
	TransitionPullOKPortConflict
	TransitionPullFailed

	// PortConflict transitions
	TransitionPortAccepted
	TransitionPortCancelled

	// Menu transitions
	TransitionOpenLogs
	TransitionOpenUpdate
	TransitionOpenUninstall
	TransitionMenuAdvanced
	TransitionOpenNodes

	// Logs transitions
	TransitionLogsReturn

	// Nodes transitions
	TransitionNodesReturn

	// Update transitions
	TransitionUpdateDone

	// Uninstall transitions
	TransitionUninstallCancel
	TransitionUninstallConfirmed

	// Error transitions
	TransitionErrorReturn

	// Success transitions
	TransitionSuccessReturn
	TransitionSuccessQuit

	// Back navigation transitions
	TransitionGuidedBack  // guided install → docker check
	TransitionAddressBack // address prompt → guided install
)

// RequiresDocker returns true for screens that need Docker to be available
// (both CLI and daemon reachable) before they can function.
func RequiresDocker(s Screen) bool {
	switch s {
	case ScreenGuidedInstall,
		ScreenAddressPrompt,
		ScreenPullProgress,
		ScreenPortConflict,
		ScreenMenu,
		ScreenLogs,
		ScreenNodes,
		ScreenUpdate,
		ScreenUninstall:
		return true
	default:
		return false
	}
}

// Route computes the next screen given the current application state and a
// transition event. If the target screen requires Docker and Docker is not
// available, the transition is blocked and the current screen is returned
// unchanged.
func Route(state *AppState, current Screen, t Transition) Screen {
	next := computeNext(current, t, state)

	// Docker-availability gating (R3.5): block transitions to screens that
	// require Docker when the daemon is not reachable.
	if RequiresDocker(next) && !dockerAvailable(state) {
		return current
	}

	return next
}

// dockerAvailable returns true when both the Docker CLI and daemon are
// reachable.
func dockerAvailable(state *AppState) bool {
	return state.DockerCLI && state.DockerDaemon
}

// computeNext applies the state-machine transition table without gating.
func computeNext(current Screen, t Transition, state *AppState) Screen {
	switch current {
	case ScreenSplash:
		if t == TransitionSplashDone {
			return ScreenDockerCheck
		}

	case ScreenDockerCheck:
		switch t {
		case TransitionDockerUnavailable:
			return ScreenDockerGuidance
		case TransitionDockerOKManaged:
			return ScreenMenu
		case TransitionDockerOKNoContainer:
			return ScreenGuidedInstall
		}

	case ScreenDockerGuidance:
		if t == TransitionRecheck {
			return ScreenDockerCheck
		}

	case ScreenGuidedInstall:
		switch t {
		case TransitionOpenAdvanced:
			return ScreenAdvancedSettings
		case TransitionConfirmInstall:
			return ScreenAddressPrompt
		case TransitionGuidedBack:
			return ScreenDockerCheck
		}

	case ScreenAddressPrompt:
		switch t {
		case TransitionAddressConfirmed:
			return ScreenPullProgress
		case TransitionAddressBack:
			return ScreenGuidedInstall
		}

	case ScreenAdvancedSettings:
		if t == TransitionSaveAdvanced {
			return routeAdvancedSave(state)
		}

	case ScreenPullProgress:
		switch t {
		case TransitionPullOKPortFree:
			return ScreenSuccess
		case TransitionPullOKPortConflict:
			return ScreenPortConflict
		case TransitionPullFailed:
			return ScreenError
		}

	case ScreenPortConflict:
		switch t {
		case TransitionPortAccepted:
			return ScreenPullProgress
		case TransitionPortCancelled:
			return ScreenGuidedInstall
		}

	case ScreenMenu:
		switch t {
		case TransitionOpenLogs:
			return ScreenLogs
		case TransitionOpenUpdate:
			return ScreenUpdate
		case TransitionOpenUninstall:
			return ScreenUninstall
		case TransitionMenuAdvanced:
			return ScreenAdvancedSettings
		case TransitionOpenNodes:
			return ScreenNodes
		}

	case ScreenLogs:
		if t == TransitionLogsReturn {
			return ScreenMenu
		}

	case ScreenNodes:
		if t == TransitionNodesReturn {
			return ScreenMenu
		}

	case ScreenUpdate:
		if t == TransitionUpdateDone {
			return ScreenMenu
		}

	case ScreenUninstall:
		switch t {
		case TransitionUninstallCancel:
			return ScreenMenu
		case TransitionUninstallConfirmed:
			return ScreenSuccess
		}

	case ScreenError:
		if t == TransitionErrorReturn {
			return ScreenMenu
		}

	case ScreenSuccess:
		if t == TransitionSuccessReturn {
			return ScreenMenu
		}
	}

	// Unknown or inapplicable transition: stay on the current screen.
	return current
}

// routeAdvancedSave determines where to go after saving advanced settings.
// If a managed container already exists, return to the menu; otherwise return
// to the guided install flow.
func routeAdvancedSave(state *AppState) Screen {
	if state.Status == domain.StatusNotInstalled {
		return ScreenGuidedInstall
	}
	return ScreenMenu
}
