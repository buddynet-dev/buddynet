package tui

import (
	"context"
	"fmt"
	"net"
	"strings"
	"time"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	tea "github.com/charmbracelet/bubbletea"
	"github.com/charmbracelet/lipgloss"
)

// containerCreatedMsg signals that the container was created and started.
type containerCreatedMsg struct {
	err            error
	firewallStatus domain.FirewallStatus
}

// RootModel is the top-level Bubbletea model that routes between screens.
type RootModel struct {
	state    *app.AppState
	theme    Theme
	docker   driver.DockerClient
	config   driver.ConfigStore
	port     driver.PortChecker
	firewall driver.FirewallChecker
	width    int
	height   int

	current app.Screen

	// Sub-models for each screen.
	splash    SplashModel
	dockerChk DockerCheckModel
	guidance  DockerGuidanceModel
	guided    GuidedInstallModel
	address   AddressPromptModel
	pull      PullProgressModel
	success   SuccessModel
	menu      MenuModel
	uninstall UninstallModel
	update    UpdateModel
	logs      LogsModel
	nodes     NodesModel
	tooSmall  TooSmallModel
	advanced  AdvancedSettingsModel
	portConf  PortConflictModel
	errScr    ErrorModel

	// creating tracks whether we're in the container-creation phase.
	creating bool

	// prevScreen stores the screen to return to when the terminal is resized
	// back above the minimum threshold.
	prevScreen app.Screen

	// transition holds the active screen transition effect (nil when inactive).
	transition *TransitionModel
}

// NewRootModel creates the root model with all dependencies wired.
func NewRootModel(
	state *app.AppState,
	docker driver.DockerClient,
	config driver.ConfigStore,
	port driver.PortChecker,
	firewall driver.FirewallChecker,
) RootModel {
	theme := NewTheme()

	return RootModel{
		state:    state,
		theme:    theme,
		docker:   docker,
		config:   config,
		port:     port,
		firewall: firewall,
		current:  app.ScreenSplash,
		splash:   NewSplashModel(theme, 80, 24),
	}
}

func (m RootModel) Init() tea.Cmd {
	return m.splash.Init()
}

func (m RootModel) Update(msg tea.Msg) (tea.Model, tea.Cmd) {
	// Global messages.
	switch msg := msg.(type) {
	case tea.WindowSizeMsg:
		m.width = msg.Width
		m.height = msg.Height
		m.state.LayoutTier = domain.SelectLayoutTier(msg.Width, msg.Height)
		m.splash.SetSize(msg.Width, msg.Height)

		// Switch to/from the TooSmall screen based on terminal dimensions.
		if m.state.LayoutTier == domain.LayoutTooSmall {
			if m.current != app.ScreenTooSmall {
				m.prevScreen = m.current
				m.current = app.ScreenTooSmall
				m.tooSmall = NewTooSmallModel(msg.Width, msg.Height)
			} else {
				m.tooSmall.SetSize(msg.Width, msg.Height)
			}
		} else if m.current == app.ScreenTooSmall {
			// Terminal is large enough again — restore the previous screen.
			m.current = m.prevScreen
		}
		return m, nil

	case tea.KeyMsg:
		if msg.String() == "ctrl+c" {
			return m, tea.Quit
		}

	case containerCreatedMsg:
		m.creating = false
		m.current = app.ScreenSuccess
		if msg.err != nil {
			m.success = SuccessModel{
				theme:      m.theme,
				width:      m.width,
				height:     m.height,
				kind:       SuccessInstall,
				address:    fmt.Sprintf("Error: %v", msg.err),
				port:       m.state.Config.HostPort,
				typewriter: NewTypewriterModel("Registry is running.", 0),
				selected:   successActionContinue,
			}
		} else {
			// Update state to reflect the running container so the
			// management menu shows the correct status.
			m.state.Status = domain.StatusRunning

			addr := m.state.Config.RegistryAddress
			if addr == "" {
				addr = getLocalIP()
			}

			var fwWarning, fwCommand string
			if msg.firewallStatus.IsBlocking {
				fwWarning = fmt.Sprintf("Firewall detected — other nodes may not be able to reach port %d.", m.state.Config.HostPort)
				fwCommand = msg.firewallStatus.OpenCommand
			}

			m.success = NewSuccessModelInstall(m.theme, m.width, m.height, SuccessInstallParams{
				Address:         addr,
				Port:            m.state.Config.HostPort,
				FirewallWarning: fwWarning,
				FirewallCommand: fwCommand,
			})
		}
		return m, m.success.Init()
	}

	// Handle screen transitions from sub-models.
	if msg, ok := msg.(screenTransitionMsg); ok {
		return m.handleTransition(msg.transition)
	}

	// Delegate to the active screen.
	switch m.current {
	case app.ScreenSplash:
		var cmd tea.Cmd
		m.splash, cmd = m.splash.Update(msg)
		if t := m.splash.Transition(); t >= 0 {
			return m.handleTransition(t)
		}
		return m, cmd

	case app.ScreenDockerCheck:
		var cmd tea.Cmd
		m.dockerChk, cmd = m.dockerChk.Update(msg)
		return m, cmd

	case app.ScreenDockerGuidance:
		var cmd tea.Cmd
		m.guidance, cmd = m.guidance.Update(msg)
		return m, cmd

	case app.ScreenGuidedInstall:
		var cmd tea.Cmd
		m.guided, cmd = m.guided.Update(msg)
		return m, cmd

	case app.ScreenAddressPrompt:
		var cmd tea.Cmd
		m.address, cmd = m.address.Update(msg)
		if t := m.address.Transition(); t >= 0 {
			return m.handleTransition(t)
		}
		return m, cmd

	case app.ScreenPullProgress:
		var cmd tea.Cmd
		m.pull, cmd = m.pull.Update(msg)
		if t := m.pull.Transition(); t >= 0 {
			return m.handleTransition(t)
		}
		return m, cmd

	case app.ScreenSuccess:
		var cmd tea.Cmd
		m.success, cmd = m.success.Update(msg)
		if t := m.success.Transition(); t >= 0 {
			if t == app.TransitionSuccessQuit {
				return m, tea.Quit
			}
			return m.handleTransition(t)
		}
		return m, cmd

	case app.ScreenMenu:
		var cmd tea.Cmd
		m.menu, cmd = m.menu.Update(msg)
		return m, cmd

	case app.ScreenLogs:
		var cmd tea.Cmd
		m.logs, cmd = m.logs.Update(msg)
		if t := m.logs.Transition(); t >= 0 {
			return m.handleTransition(t)
		}
		return m, cmd

	case app.ScreenNodes:
		var cmd tea.Cmd
		m.nodes, cmd = m.nodes.Update(msg)
		if t := m.nodes.Transition(); t >= 0 {
			return m.handleTransition(t)
		}
		return m, cmd

	case app.ScreenUpdate:
		var cmd tea.Cmd
		m.update, cmd = m.update.Update(msg)
		if t := m.update.Transition(); t >= 0 {
			return m.handleTransition(t)
		}
		return m, cmd

	case app.ScreenUninstall:
		var cmd tea.Cmd
		m.uninstall, cmd = m.uninstall.Update(msg)
		if t := m.uninstall.Transition(); t >= 0 {
			return m.handleTransition(t)
		}
		return m, cmd

	case app.ScreenAdvancedSettings:
		var cmd tea.Cmd
		m.advanced, cmd = m.advanced.Update(msg)
		if t := m.advanced.Transition(); t >= 0 {
			return m.handleTransition(t)
		}
		return m, cmd

	case app.ScreenPortConflict:
		var cmd tea.Cmd
		m.portConf, cmd = m.portConf.Update(msg)
		if t := m.portConf.Transition(); t >= 0 {
			return m.handleTransition(t)
		}
		return m, cmd

	case app.ScreenError:
		var cmd tea.Cmd
		m.errScr, cmd = m.errScr.Update(msg)
		if t := m.errScr.Transition(); t >= 0 {
			return m.handleTransition(t)
		}
		return m, cmd
	}

	return m, nil
}

func (m RootModel) handleTransition(t app.Transition) (tea.Model, tea.Cmd) {
	// Capture old content for the transition effect.
	oldContent := m.viewCurrentScreen()

	// Confirm install: proceed to address prompt.
	if t == app.TransitionConfirmInstall {
		m.current = app.ScreenAddressPrompt
		m.address = NewAddressPromptModel(m.state, m.theme, m.width, m.height)
		return m.startTransition(oldContent, m.address.Init())
	}

	// Address confirmed: proceed to pull.
	if t == app.TransitionAddressConfirmed {
		m.current = app.ScreenPullProgress
		m.pull = NewPullProgressModel(m.state, m.theme, m.docker, m.width, m.height)
		return m.startTransition(oldContent, m.pull.Init())
	}

	// Address back: return to guided install.
	if t == app.TransitionAddressBack {
		m.current = app.ScreenGuidedInstall
		m.guided = NewGuidedInstallModel(m.state, m.theme, m.width, m.height)
		return m.startTransition(oldContent, m.guided.Init())
	}

	// Uninstall confirmed: show success screen for uninstall (no container creation).
	if t == app.TransitionUninstallConfirmed {
		m.current = app.ScreenSuccess
		m.success = SuccessModel{
			theme:      m.theme,
			width:      m.width,
			height:     m.height,
			kind:       SuccessUninstall,
			typewriter: NewTypewriterModel("Registry removed.", 0),
			twDone:     true,
			selected:   successActionQuit,
		}
		return m.startTransition(oldContent, nil)
	}

	// Save config when advanced settings are saved and returning to menu.
	if t == app.TransitionSaveAdvanced && m.state.Status != domain.StatusNotInstalled {
		_ = m.config.Save(m.state.Config)
	}

	next := app.Route(m.state, m.current, t)
	if next == m.current {
		return m, nil
	}

	m.current = next

	switch next {
	case app.ScreenDockerCheck:
		m.dockerChk = NewDockerCheckModel(m.state, m.theme, m.docker)
		return m.startTransition(oldContent, m.dockerChk.Init())

	case app.ScreenDockerGuidance:
		cliMissing := !m.state.DockerCLI
		m.guidance = NewDockerGuidanceModel(m.state, m.theme, m.docker, cliMissing)
		return m.startTransition(oldContent, m.guidance.Init())

	case app.ScreenGuidedInstall:
		m.guided = NewGuidedInstallModel(m.state, m.theme, m.width, m.height)
		return m.startTransition(oldContent, m.guided.Init())

	case app.ScreenAddressPrompt:
		m.address = NewAddressPromptModel(m.state, m.theme, m.width, m.height)
		return m.startTransition(oldContent, m.address.Init())

	case app.ScreenPullProgress:
		m.pull = NewPullProgressModel(m.state, m.theme, m.docker, m.width, m.height)
		return m.startTransition(oldContent, m.pull.Init())

	case app.ScreenSuccess:
		// Pull done. Now create the container and save config.
		m.creating = true
		return m, m.createContainerCmd()

	case app.ScreenMenu:
		// Returning user: container already exists.
		m.menu = NewMenuModel(m.state, m.theme, m.docker, m.firewall, m.width, m.height)
		return m.startTransition(oldContent, m.menu.Init())

	case app.ScreenLogs:
		m.logs = NewLogsModel(m.state, m.theme, m.docker, m.width, m.height)
		return m.startTransition(oldContent, m.logs.Init())

	case app.ScreenNodes:
		m.nodes = NewNodesModel(m.state, m.theme, m.width, m.height)
		return m.startTransition(oldContent, m.nodes.Init())

	case app.ScreenUpdate:
		m.update = NewUpdateModel(m.state, m.theme, m.docker, m.config, m.width, m.height, "")
		return m.startTransition(oldContent, m.update.Init())

	case app.ScreenUninstall:
		m.uninstall = NewUninstallModel(m.state, m.theme, m.docker, m.config, m.width, m.height)
		return m.startTransition(oldContent, m.uninstall.Init())

	case app.ScreenAdvancedSettings:
		m.advanced = NewAdvancedSettingsModel(m.state, m.theme, m.width, m.height)
		return m.startTransition(oldContent, m.advanced.Init())

	case app.ScreenPortConflict:
		m.portConf = NewPortConflictModel(m.state, m.theme, m.docker, m.port, m.width, m.height)
		return m.startTransition(oldContent, m.portConf.Init())

	case app.ScreenError:
		// Build a FriendlyError from the last known failure context.
		fe := domain.FriendlyError{
			Summary:     "An unexpected error occurred.",
			Suggestions: []string{"Return to the menu and try again."},
			Recoverable: true,
		}
		if m.pull.pullErr != nil {
			fe = domain.ToFriendlyError(m.pull.pullErr)
			fe.Recoverable = true
		}
		m.errScr = NewErrorModel(m.theme, fe, m.width, m.height)
		return m.startTransition(oldContent, m.errScr.Init())
	}

	return m, nil
}

// startTransition switches to a new screen. The transition overlay is disabled
// to prevent flickering — screen changes are instant.
func (m RootModel) startTransition(oldContent string, screenCmd tea.Cmd) (tea.Model, tea.Cmd) {
	m.transition = nil
	return m, screenCmd
}

// viewCurrentScreen returns the rendered content of the currently active screen
// (without chrome wrapping), used to capture content for transition effects.
func (m RootModel) viewCurrentScreen() string {
	switch m.current {
	case app.ScreenSplash:
		return m.splash.View()
	case app.ScreenDockerCheck:
		return m.dockerChk.View()
	case app.ScreenDockerGuidance:
		return m.guidance.View()
	case app.ScreenGuidedInstall:
		return m.guided.View()
	case app.ScreenAddressPrompt:
		return m.address.View()
	case app.ScreenPullProgress:
		return m.pull.View()
	case app.ScreenSuccess:
		return m.success.View()
	case app.ScreenMenu:
		return m.menu.View()
	case app.ScreenLogs:
		return m.logs.View()
	case app.ScreenNodes:
		return m.nodes.View()
	case app.ScreenUpdate:
		return m.update.View()
	case app.ScreenUninstall:
		return m.uninstall.View()
	case app.ScreenTooSmall:
		return m.tooSmall.View()
	case app.ScreenAdvancedSettings:
		return m.advanced.View()
	case app.ScreenPortConflict:
		return m.portConf.View()
	case app.ScreenError:
		return m.errScr.View()
	default:
		return ""
	}
}

// createContainerCmd creates the container and saves config.
func (m RootModel) createContainerCmd() tea.Cmd {
	docker := m.docker
	configStore := m.config
	state := m.state
	firewall := m.firewall
	return func() tea.Msg {
		spec := domain.BuildContainerSpec(state.Config)

		// Create and start the container.
		createCtx, createCancel := context.WithTimeout(context.Background(), 60*time.Second)
		defer createCancel()
		err := docker.CreateAndStart(createCtx, spec)
		if err != nil {
			return containerCreatedMsg{err: err}
		}

		// Save config with the image reference.
		state.Config.ImageReference = spec.ImageRef
		_ = configStore.Save(state.Config)

		// Check firewall status (best-effort, errors are ignored).
		var fwStatus domain.FirewallStatus
		if firewall != nil {
			fwCtx, fwCancel := context.WithTimeout(context.Background(), 5*time.Second)
			defer fwCancel()
			fwStatus, _ = firewall.Check(fwCtx, state.Config.HostPort)
		}

		return containerCreatedMsg{err: nil, firewallStatus: fwStatus}
	}
}

func (m RootModel) View() string {
	if m.creating {
		return m.renderChrome("Creating container...\n\n  Starting the registry...\n\n  " + m.theme.KeyHint.Render("starting the registry container...") + "\n")
	}

	var content string

	switch m.current {
	case app.ScreenSplash:
		return m.splash.View()
	case app.ScreenDockerCheck:
		content = m.dockerChk.View()
	case app.ScreenDockerGuidance:
		content = m.guidance.View()
	case app.ScreenGuidedInstall:
		content = m.guided.View()
	case app.ScreenAddressPrompt:
		content = m.address.View()
	case app.ScreenPullProgress:
		content = m.pull.View()
	case app.ScreenSuccess:
		content = m.success.View()
	case app.ScreenMenu:
		content = m.menu.View()
	case app.ScreenLogs:
		content = m.logs.View()
	case app.ScreenNodes:
		content = m.nodes.View()
	case app.ScreenUpdate:
		content = m.update.View()
	case app.ScreenUninstall:
		content = m.uninstall.View()
	case app.ScreenAdvancedSettings:
		content = m.advanced.View()
	case app.ScreenTooSmall:
		content = m.tooSmall.View()
	case app.ScreenPortConflict:
		content = m.portConf.View()
	case app.ScreenError:
		content = m.errScr.View()
	default:
		content = "..."
	}

	return m.renderChrome(content)
}

// renderChrome wraps screen content in the shared TUI frame: a titled top
// border carrying the brand and current screen, the content area, and a bottom
// border carrying the key hints. The frame fills the full terminal height.
func (m RootModel) renderChrome(content string) string {
	var b strings.Builder

	// Determine frame width.
	width := m.width
	if width < 60 {
		width = 60
	}
	if width > 120 {
		width = 120
	}
	innerWidth := width - 2

	// Top border: brand on the left, current screen on the right.
	b.WriteString(m.titledBorder("┌", "┐", "BuddyNet", screenDisplayName(m.current), innerWidth))
	b.WriteByte('\n')

	// Content lines inside the border.
	lines := strings.Split(content, "\n")
	for len(lines) > 0 && strings.TrimSpace(lines[len(lines)-1]) == "" {
		lines = lines[:len(lines)-1]
	}

	// Total height budget used by: top border (1) + bottom border (1) = 2.
	availableLines := m.height - 2
	if availableLines < 1 {
		availableLines = 1
	}

	for _, line := range lines {
		b.WriteString(m.theme.Border.Render("│"))
		b.WriteString(padToWidth(line, innerWidth))
		b.WriteString(m.theme.Border.Render("│"))
		b.WriteByte('\n')
	}

	// Pad with empty bordered lines to fill the terminal height.
	emptyLine := strings.Repeat(" ", innerWidth)
	for i := len(lines); i < availableLines; i++ {
		b.WriteString(m.theme.Border.Render("│"))
		b.WriteString(emptyLine)
		b.WriteString(m.theme.Border.Render("│"))
		b.WriteByte('\n')
	}

	// Bottom border: key hints on the left.
	b.WriteString(m.titledBorder("└", "┘", m.chromeFooterHints(), "", innerWidth))

	return b.String()
}

// chromeFooterHints returns the key hint string for the bottom border,
// showing "esc: back" for screens that have a back path and "ctrl+c: quit"
// for top-level screens.
func (m RootModel) chromeFooterHints() string {
	if m.screenHasBack() {
		return "esc: back | ctrl+c: quit"
	}
	return "ctrl+c: quit"
}

// screenHasBack returns true if the current screen has a back navigation path.
func (m RootModel) screenHasBack() bool {
	switch m.current {
	case app.ScreenGuidedInstall,
		app.ScreenAddressPrompt,
		app.ScreenAdvancedSettings,
		app.ScreenLogs,
		app.ScreenNodes,
		app.ScreenUpdate,
		app.ScreenUninstall,
		app.ScreenError,
		app.ScreenPortConflict:
		return true
	default:
		return false
	}
}

// titledBorder draws a horizontal frame line with an optional left label and an
// optional right label embedded in the border. Corners and dashes are drawn in
// the border style; labels are drawn in the dim key-hint style so they read as
// chrome rather than content. innerWidth is the visible width between corners.
func (m RootModel) titledBorder(leftCorner, rightCorner, leftLabel, rightLabel string, innerWidth int) string {
	const lead = 1 // dashes before the first label

	var left, right string
	leftLen, rightLen := 0, 0
	if leftLabel != "" {
		left = " " + leftLabel + " "
		leftLen = lipgloss.Width(left)
	}
	if rightLabel != "" {
		right = " " + rightLabel + " "
		rightLen = lipgloss.Width(right)
	}

	dashes := innerWidth - 2*lead - leftLen - rightLen
	if dashes < 0 {
		dashes = 0
	}

	var b strings.Builder
	b.WriteString(m.theme.Border.Render(leftCorner + strings.Repeat("─", lead)))
	if left != "" {
		b.WriteString(m.theme.KeyHint.Render(left))
	}
	b.WriteString(m.theme.Border.Render(strings.Repeat("─", dashes)))
	if right != "" {
		b.WriteString(m.theme.KeyHint.Render(right))
	}
	b.WriteString(m.theme.Border.Render(strings.Repeat("─", lead) + rightCorner))
	return b.String()
}

// padToWidth pads a string with spaces to fill the given visible width,
// or truncates if the visible content exceeds the width.
// Uses lipgloss.Width() for accurate measurement with ANSI escape sequences.
func padToWidth(s string, width int) string {
	visible := lipgloss.Width(s)
	if visible >= width {
		// Truncate: we need to cut the string so its visible width fits.
		// Walk runes and measure until we hit the width limit.
		result := truncateToWidth(s, width)
		return result
	}
	return s + strings.Repeat(" ", width-visible)
}

// truncateToWidth cuts a string so its visible width does not exceed maxWidth.
// It preserves ANSI sequences (they contribute zero visible width).
func truncateToWidth(s string, maxWidth int) string {
	// Use a simple approach: progressively build the string and check width.
	runes := []rune(s)
	for i := len(runes); i > 0; i-- {
		candidate := string(runes[:i])
		if lipgloss.Width(candidate) <= maxWidth {
			// Pad any remaining space.
			remaining := maxWidth - lipgloss.Width(candidate)
			if remaining > 0 {
				return candidate + strings.Repeat(" ", remaining)
			}
			return candidate
		}
	}
	return strings.Repeat(" ", maxWidth)
}

// screenDisplayName returns a human-readable name for the current screen.
func screenDisplayName(s app.Screen) string {
	switch s {
	case app.ScreenSplash:
		return "Welcome"
	case app.ScreenDockerCheck:
		return "Docker Check"
	case app.ScreenDockerGuidance:
		return "Docker Setup"
	case app.ScreenGuidedInstall:
		return "Install"
	case app.ScreenAdvancedSettings:
		return "Advanced Settings"
	case app.ScreenAddressPrompt:
		return "Address"
	case app.ScreenPullProgress:
		return "Pulling Image"
	case app.ScreenPortConflict:
		return "Port Conflict"
	case app.ScreenMenu:
		return "Management"
	case app.ScreenLogs:
		return "Logs"
	case app.ScreenNodes:
		return "Connected Nodes"
	case app.ScreenUpdate:
		return "Update"
	case app.ScreenUninstall:
		return "Uninstall"
	case app.ScreenError:
		return "Error"
	case app.ScreenSuccess:
		return "Success"
	case app.ScreenTooSmall:
		return "Resize Terminal"
	default:
		return "BuddyNet"
	}
}

// getLocalIP returns the machine's LAN IP for display purposes.
func getLocalIP() string {
	conn, err := net.Dial("udp", "8.8.8.8:80")
	if err != nil {
		return "localhost"
	}
	defer conn.Close()
	addr := conn.LocalAddr().(*net.UDPAddr)
	return addr.IP.String()
}
