package tui

import (
	"context"
	"encoding/json"
	"fmt"
	"net/http"
	"strings"
	"time"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	"github.com/charmbracelet/bubbles/spinner"
	tea "github.com/charmbracelet/bubbletea"
)

const (
	menuContainerName   = "buddynet-registry"
	menuRefreshInterval = 5 * time.Second
	menuInspectTimeout  = 5 * time.Second

	// lifecycleResultDisplayDuration is how long the lifecycle result message
	// stays visible before the menu returns to normal.
	lifecycleResultDisplayDuration = 3 * time.Second
)

// menuAction identifies a management menu action.
type menuAction int

const (
	menuActionStart menuAction = iota
	menuActionStop
	menuActionRestart
	menuActionNodes
	menuActionLogs
	menuActionUpdate
	menuActionChangeSettings
	menuActionUninstall
	menuActionQuit
)

// menuEntry holds a menu item's action, label, and description.
type menuEntry struct {
	action menuAction
	label  string
	desc   string
}

// menuItems defines the full management menu entries with descriptions.
var menuItems = []menuEntry{
	{menuActionStart, "Start", "Start the registry container"},
	{menuActionStop, "Stop", "Stop the running container"},
	{menuActionRestart, "Restart", "Stop and restart the container"},
	{menuActionNodes, "Connected Nodes", "Live dashboard of connected nodes"},
	{menuActionLogs, "View Logs", "Show recent container output"},
	{menuActionUpdate, "Update", "Pull a newer image and recreate"},
	{menuActionChangeSettings, "Change Settings", "Edit port, image tag, and other options"},
	{menuActionUninstall, "Uninstall", "Remove the container and optionally the image"},
	{menuActionQuit, "Quit", "Exit the installer"},
}

// Messages for the menu screen.

type menuInspectResultMsg struct {
	result domain.InspectResult
	err    error
}

type menuRefreshTickMsg struct{}

// menuNodeCountMsg carries the result of a background node count fetch.
type menuNodeCountMsg struct {
	count int
	err   error
}

// menuNodeCountTickMsg triggers the next node count refresh.
type menuNodeCountTickMsg struct{}

// menuLifecycleRequestMsg signals that a lifecycle action was selected.
type menuLifecycleRequestMsg struct {
	action menuAction
}

// menuLifecycleClearMsg fires after the result display duration to clear the
// lifecycle result message and return to normal menu state.
type menuLifecycleClearMsg struct{}

// MenuModel implements the management menu and status screen.
type MenuModel struct {
	state  *app.AppState
	theme  Theme
	docker driver.DockerClient
	spin   spinner.Model
	width  int
	height int

	// Selection cursor position.
	cursor int

	// Loading state for status refresh.
	loading    bool // true only on initial load or manual refresh (shows spinner)
	refreshing bool // true during background refresh (keeps current status visible)

	// Status fields populated from Docker inspect.
	status   domain.ContainerStatus
	hostPort int
	imageRef string
	errMsg   string

	// Node count from background refresh.
	nodeCount    int
	nodeCountErr bool

	// Lifecycle action state.
	lifecycleActive  bool   // true while a lifecycle action is in progress
	lifecycleAction  string // human-readable name of the action in progress
	lifecycleResult  string // result message shown after completion
	lifecycleErr     string // error message if the action failed
	lifecycleShowing bool   // true while the result is being displayed
}

// NewMenuModel creates a MenuModel ready for Init.
func NewMenuModel(state *app.AppState, theme Theme, docker driver.DockerClient, width, height int) MenuModel {
	s := spinner.New()
	s.Spinner = spinner.Spinner{
		Frames: []string{"|", "/", "-", "\\"},
		FPS:    100 * time.Millisecond,
	}

	return MenuModel{
		state:   state,
		theme:   theme,
		docker:  docker,
		spin:    s,
		width:   width,
		height:  height,
		cursor:  0,
		loading: true,
		status:  state.Status,
	}
}

// SetSize updates the terminal dimensions for layout.
func (m *MenuModel) SetSize(w, h int) {
	m.width = w
	m.height = h
}

func (m MenuModel) Init() tea.Cmd {
	return tea.Batch(m.spin.Tick, m.inspectCmd(), m.fetchNodeCountCmd())
}

func (m MenuModel) Update(msg tea.Msg) (MenuModel, tea.Cmd) {
	switch msg := msg.(type) {
	case spinner.TickMsg:
		if m.loading || m.lifecycleActive {
			var cmd tea.Cmd
			m.spin, cmd = m.spin.Update(msg)
			return m, cmd
		}

	case menuInspectResultMsg:
		m.loading = false
		m.refreshing = false
		if msg.err != nil {
			m.status = domain.StatusUnavailable
			m.state.Status = domain.StatusUnavailable
			m.hostPort = 0
			m.imageRef = ""
			m.errMsg = "Status query failed"
			return m, m.scheduleRefresh()
		}
		if !msg.result.Exists {
			m.status = domain.StatusNotInstalled
			m.state.Status = domain.StatusNotInstalled
			m.hostPort = 0
			m.imageRef = ""
			m.errMsg = ""
		} else {
			m.status = domain.MapContainerState(msg.result.DockerState, true)
			m.state.Status = m.status
			m.hostPort = msg.result.HostPort
			m.imageRef = msg.result.ImageRef
			m.errMsg = ""
		}
		return m, m.scheduleRefresh()

	case menuRefreshTickMsg:
		// Don't refresh while a lifecycle action is active or showing results.
		if m.lifecycleActive || m.lifecycleShowing {
			return m, nil
		}
		// Background refresh: keep current status visible (no spinner).
		m.refreshing = true
		return m, m.inspectCmd()

	case menuNodeCountMsg:
		if msg.err != nil {
			m.nodeCountErr = true
		} else {
			m.nodeCount = msg.count
			m.nodeCountErr = false
		}
		return m, m.scheduleNodeCountRefresh()

	case menuNodeCountTickMsg:
		if m.status == domain.StatusRunning {
			return m, m.fetchNodeCountCmd()
		}
		// Not running: reset count and schedule next check.
		m.nodeCount = 0
		m.nodeCountErr = false
		return m, m.scheduleNodeCountRefresh()

	case menuLifecycleRequestMsg:
		return m.handleLifecycleRequest(msg)

	case app.LifecycleDoneMsg:
		return m.handleLifecycleDone(msg)

	case menuLifecycleClearMsg:
		m.lifecycleShowing = false
		m.lifecycleResult = ""
		m.lifecycleErr = ""
		// Refresh status after clearing the result.
		m.loading = true
		return m, tea.Batch(m.spin.Tick, m.inspectCmd())

	case tea.KeyMsg:
		// Block navigation while a lifecycle action is in progress.
		if m.lifecycleActive {
			return m, nil
		}
		// While showing lifecycle result, any key clears it.
		if m.lifecycleShowing {
			m.lifecycleShowing = false
			m.lifecycleResult = ""
			m.lifecycleErr = ""
			m.loading = true
			return m, tea.Batch(m.spin.Tick, m.inspectCmd())
		}
		switch msg.String() {
		case "up", "k":
			if m.cursor > 0 {
				m.cursor--
			}
		case "down", "j":
			if m.cursor < len(menuItems)-1 {
				m.cursor++
			}
		case "r":
			m.loading = true
			m.errMsg = ""
			return m, tea.Batch(m.spin.Tick, m.inspectCmd())
		case "enter":
			return m, m.handleSelection()
		case "q":
			return m, tea.Quit
		}
	}

	return m, nil
}

func (m MenuModel) View() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("Registry Management"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Status section at the top.
	b.WriteString(m.renderStatus())
	b.WriteByte('\n')

	// Lifecycle action overlay: spinner during operation, result after.
	if m.lifecycleActive {
		b.WriteString(m.renderLifecycleActive())
		return b.String()
	}
	if m.lifecycleShowing {
		b.WriteString(m.renderLifecycleResult())
		return b.String()
	}

	// Wave separator between status and menu.
	sepWidth := m.menuWidth() - 4
	if sepWidth < 20 {
		sepWidth = 20
	}
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Menu items with selection marker and descriptions.
	b.WriteString(m.renderMenuItems())

	// Footer key hints with fish motif.
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("[up/down] navigate  [enter] select  [r] refresh  [ctrl+c] quit"))
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(Fish))
	b.WriteByte('\n')

	return b.String()
}

// renderStatus renders the status block at the top of the menu.
func (m MenuModel) renderStatus() string {
	var b strings.Builder

	// State line.
	b.WriteString("  State:   ")
	if m.loading {
		b.WriteString(fmt.Sprintf("%s querying...", m.spin.View()))
	} else {
		b.WriteString(m.theme.StatusIndicator(m.status))
	}
	b.WriteByte('\n')

	// Error message when status is unavailable.
	if m.errMsg != "" && !m.loading {
		b.WriteString("  ")
		b.WriteString(m.theme.Error.Render(m.errMsg))
		b.WriteByte('\n')
	}

	// Address and image reference (shown regardless of state when available).
	if !m.loading {
		addr := m.state.Config.RegistryAddress
		if addr == "" {
			addr = getLocalIP()
		}
		port := m.hostPort
		if port == 0 {
			port = m.state.Config.HostPort
		}
		b.WriteString(fmt.Sprintf("  Address: %s:%d\n", addr, port))

		imgRef := m.imageRef
		if imgRef == "" {
			imgRef = m.state.Config.ImageReference
		}
		if imgRef != "" {
			b.WriteString(fmt.Sprintf("  Image:   %s\n", imgRef))
		}

		// Node count (only shown when container is running).
		if m.status == domain.StatusRunning && !m.nodeCountErr {
			b.WriteString(fmt.Sprintf("  Nodes:   %d connected\n", m.nodeCount))
		}
	}

	return b.String()
}

// renderMenuItems renders the list of menu actions with selection marker
// and dimmer description text below each item.
func (m MenuModel) renderMenuItems() string {
	var b strings.Builder

	// Compute description style (dimmer than normal items).
	descStyle := m.theme.KeyHint

	for i, item := range menuItems {
		selected := i == m.cursor

		// Selection marker.
		prefix := m.theme.SelectionPrefix(selected)

		// Label line.
		b.WriteString("  ")
		b.WriteString(prefix)
		if selected {
			b.WriteString(m.theme.SelectedItem.Render(item.label))
		} else {
			b.WriteString(m.theme.Item.Render(item.label))
		}
		b.WriteByte('\n')

		// Description line (indented to align with label text after marker).
		b.WriteString("    ")
		b.WriteString(descStyle.Render(item.desc))
		b.WriteByte('\n')

		// Add spacing between items (except after the last one).
		if i < len(menuItems)-1 {
			b.WriteByte('\n')
		}
	}

	b.WriteByte('\n')
	return b.String()
}

// menuWidth computes the available width for menu content.
func (m MenuModel) menuWidth() int {
	w := m.width
	if w < 60 {
		w = 60
	}
	return w
}

// renderLifecycleActive renders the spinner overlay while a lifecycle action
// is in progress. Menu navigation is disabled during this state (R8.5).
func (m MenuModel) renderLifecycleActive() string {
	var b strings.Builder

	sepWidth := m.menuWidth() - 4
	if sepWidth < 20 {
		sepWidth = 20
	}
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Spinner + action label.
	b.WriteString("  ")
	b.WriteString(m.spin.View())
	b.WriteString(" ")
	b.WriteString(m.theme.Item.Render(m.lifecycleAction + " registry..."))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Footer.
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("[ctrl+c] quit"))
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(Fish))
	b.WriteByte('\n')

	return b.String()
}

// renderLifecycleResult renders the result message after a lifecycle action
// completes. Shows success or error, then clears after a delay or on keypress.
func (m MenuModel) renderLifecycleResult() string {
	var b strings.Builder

	sepWidth := m.menuWidth() - 4
	if sepWidth < 20 {
		sepWidth = 20
	}
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	if m.lifecycleErr != "" {
		// Error result.
		b.WriteString("  ")
		b.WriteString(m.theme.Error.Render(m.lifecycleErr))
		b.WriteByte('\n')
		b.WriteByte('\n')
		b.WriteString("  State: ")
		b.WriteString(m.theme.StatusIndicator(m.status))
		b.WriteByte('\n')
	} else {
		// Success result.
		b.WriteString("  ")
		b.WriteString(m.theme.Title.Render(m.lifecycleResult))
		b.WriteByte('\n')
	}

	b.WriteByte('\n')

	// Footer.
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("[any key] continue  [ctrl+c] quit"))
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(Fish))
	b.WriteByte('\n')

	return b.String()
}

func (m MenuModel) inspectCmd() tea.Cmd {
	docker := m.docker
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), menuInspectTimeout)
		defer cancel()
		result, err := docker.Inspect(ctx, menuContainerName)
		return menuInspectResultMsg{result: result, err: err}
	}
}

func (m MenuModel) scheduleRefresh() tea.Cmd {
	return tea.Tick(menuRefreshInterval, func(_ time.Time) tea.Msg {
		return menuRefreshTickMsg{}
	})
}

// fetchNodeCountCmd performs an HTTP GET to the registry's /nodes endpoint
// and returns the count of connected nodes.
func (m MenuModel) fetchNodeCountCmd() tea.Cmd {
	addr := m.state.Config.RegistryAddress
	if addr == "" {
		addr = "localhost"
	}
	port := m.state.Config.HostPort
	if port == 0 {
		port = 1881
	}
	url := fmt.Sprintf("http://%s:%d/nodes", addr, port)

	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), 3*time.Second)
		defer cancel()

		req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
		if err != nil {
			return menuNodeCountMsg{err: err}
		}

		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			return menuNodeCountMsg{err: err}
		}
		defer resp.Body.Close()

		if resp.StatusCode != http.StatusOK {
			return menuNodeCountMsg{err: fmt.Errorf("status %d", resp.StatusCode)}
		}

		var nodes []struct{}
		if err := json.NewDecoder(resp.Body).Decode(&nodes); err != nil {
			return menuNodeCountMsg{err: err}
		}

		return menuNodeCountMsg{count: len(nodes)}
	}
}

// scheduleNodeCountRefresh schedules the next node count fetch.
func (m MenuModel) scheduleNodeCountRefresh() tea.Cmd {
	return tea.Tick(nodesRefreshInterval, func(_ time.Time) tea.Msg {
		return menuNodeCountTickMsg{}
	})
}

func (m MenuModel) handleSelection() tea.Cmd {
	if m.cursor < 0 || m.cursor >= len(menuItems) {
		return nil
	}

	selected := menuItems[m.cursor]

	switch selected.action {
	case menuActionQuit:
		return tea.Quit
	case menuActionLogs:
		return func() tea.Msg {
			return screenTransitionMsg{transition: app.TransitionOpenLogs}
		}
	case menuActionNodes:
		return func() tea.Msg {
			return screenTransitionMsg{transition: app.TransitionOpenNodes}
		}
	case menuActionUpdate:
		return func() tea.Msg {
			return screenTransitionMsg{transition: app.TransitionOpenUpdate}
		}
	case menuActionUninstall:
		return func() tea.Msg {
			return screenTransitionMsg{transition: app.TransitionOpenUninstall}
		}
	case menuActionChangeSettings:
		return func() tea.Msg {
			return screenTransitionMsg{transition: app.TransitionMenuAdvanced}
		}
	case menuActionStart:
		return func() tea.Msg {
			return menuLifecycleRequestMsg{action: menuActionStart}
		}
	case menuActionStop:
		return func() tea.Msg {
			return menuLifecycleRequestMsg{action: menuActionStop}
		}
	case menuActionRestart:
		return func() tea.Msg {
			return menuLifecycleRequestMsg{action: menuActionRestart}
		}
	}

	return nil
}

// handleLifecycleRequest starts the lifecycle operation with a spinner.
// If the container is already in the target state, it shows the result
// immediately without calling Docker (idempotent shortcut).
func (m MenuModel) handleLifecycleRequest(msg menuLifecycleRequestMsg) (MenuModel, tea.Cmd) {
	// Idempotent shortcut: if already in the target state, show result instantly.
	switch msg.action {
	case menuActionStart:
		if m.status == domain.StatusRunning {
			m.lifecycleResult = "Registry is already running."
			m.lifecycleShowing = true
			return m, tea.Tick(lifecycleResultDisplayDuration, func(_ time.Time) tea.Msg {
				return menuLifecycleClearMsg{}
			})
		}
	case menuActionStop:
		if m.status == domain.StatusStopped {
			m.lifecycleResult = "Registry is already stopped."
			m.lifecycleShowing = true
			return m, tea.Tick(lifecycleResultDisplayDuration, func(_ time.Time) tea.Msg {
				return menuLifecycleClearMsg{}
			})
		}
	}

	m.lifecycleActive = true
	m.lifecycleResult = ""
	m.lifecycleErr = ""
	m.lifecycleShowing = false

	var cmd tea.Cmd
	switch msg.action {
	case menuActionStart:
		m.lifecycleAction = "Starting"
		cmd = app.StartCmd(m.docker)
	case menuActionStop:
		m.lifecycleAction = "Stopping"
		cmd = app.StopCmd(m.docker)
	case menuActionRestart:
		m.lifecycleAction = "Restarting"
		cmd = app.RestartCmd(m.docker)
	default:
		m.lifecycleActive = false
		return m, nil
	}

	return m, tea.Batch(m.spin.Tick, cmd)
}

// handleLifecycleDone processes the result of a lifecycle action.
func (m MenuModel) handleLifecycleDone(msg app.LifecycleDoneMsg) (MenuModel, tea.Cmd) {
	m.lifecycleActive = false

	// Update the displayed status from the result.
	m.status = msg.Status
	m.state.Status = msg.Status

	if msg.Err != nil {
		// Action failed: show the friendly error.
		m.lifecycleErr = msg.Err.Summary
		m.lifecycleResult = ""
		m.lifecycleShowing = true
	} else {
		// Action succeeded: show the resulting state.
		m.lifecycleErr = ""
		m.lifecycleResult = m.lifecycleResultMessage(msg.Action, msg.Status)
		m.lifecycleShowing = true
	}

	// Schedule clearing the result message after a delay.
	clearCmd := tea.Tick(lifecycleResultDisplayDuration, func(_ time.Time) tea.Msg {
		return menuLifecycleClearMsg{}
	})

	return m, clearCmd
}

// lifecycleResultMessage produces a human-readable result message for a
// completed lifecycle action, handling idempotent cases gracefully.
func (m MenuModel) lifecycleResultMessage(action app.LifecycleAction, status domain.ContainerStatus) string {
	stateLabel := statusLabel(status)

	switch action {
	case app.ActionStart:
		if status == domain.StatusRunning {
			// Could be idempotent (was already running) or freshly started.
			// Either way, the result is the same friendly message.
			return fmt.Sprintf("Registry is %s.", stateLabel)
		}
		return fmt.Sprintf("Registry is now %s.", stateLabel)
	case app.ActionStop:
		if status == domain.StatusStopped {
			return fmt.Sprintf("Registry is %s.", stateLabel)
		}
		return fmt.Sprintf("Registry is now %s.", stateLabel)
	case app.ActionRestart:
		return fmt.Sprintf("Registry restarted. State: %s.", stateLabel)
	default:
		return fmt.Sprintf("State: %s.", stateLabel)
	}
}

// statusLabel returns a plain-text label for a container status.
func statusLabel(s domain.ContainerStatus) string {
	switch s {
	case domain.StatusRunning:
		return "running"
	case domain.StatusStopped:
		return "stopped"
	case domain.StatusNotInstalled:
		return "not installed"
	case domain.StatusUnavailable:
		return "unavailable"
	default:
		return "unknown"
	}
}

// Transition returns the pending screen transition, or -1 if none.
// The menu itself does not trigger transitions directly via this method;
// transitions are emitted as tea.Cmd messages. This satisfies the interface
// pattern used by other screens.
func (m MenuModel) Transition() app.Transition {
	return -1
}
