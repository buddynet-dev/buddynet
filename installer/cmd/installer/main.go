package main

import (
	"errors"
	"fmt"
	"os"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	"buddynet.dev/installer/internal/tui"
	tea "github.com/charmbracelet/bubbletea"
)

func main() {
	if err := run(); err != nil {
		fmt.Fprintf(os.Stderr, "installer: %v\n", err)
		os.Exit(1)
	}
}

func run() error {
	// Load config (defaults on missing/parse error).
	configStore := driver.NewTOMLConfigStore("")
	cfg, err := configStore.Load()
	if err != nil && !errors.Is(err, driver.ErrNotFound) && !errors.Is(err, driver.ErrParse) {
		cfg = domain.DefaultConfig()
	}

	// Detect platform.
	platform := driver.RuntimePlatformDetector{}.Detect()

	// Build app state.
	state := &app.AppState{
		Config:       cfg,
		ConfigLoaded: err == nil,
		Platform:     platform,
		Status:       domain.StatusNotInstalled,
		LayoutTier:   domain.LayoutStandard,
		ColorEnabled: true,
	}
	if errors.Is(err, driver.ErrParse) {
		state.ConfigParseErr = err
	}

	// Honor NO_COLOR.
	if _, ok := os.LookupEnv("NO_COLOR"); ok {
		state.ColorEnabled = false
	}

	// Create drivers.
	docker := driver.NewCLIDockerClient()
	portChecker := driver.TCPPortChecker{}
	firewallChecker := driver.NewHostFirewallChecker()

	// Create root model and run.
	root := tui.NewRootModel(state, docker, configStore, portChecker, firewallChecker)
	p := tea.NewProgram(root, tea.WithAltScreen())

	_, err = p.Run()
	return err
}
