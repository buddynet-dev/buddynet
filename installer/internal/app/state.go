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
	ScreenSecurityReview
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
