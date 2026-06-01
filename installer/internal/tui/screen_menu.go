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
	"github.com/charmbracelet/lipgloss"
	"github.com/muesli/termenv"
)

const (
	menuContainerName   = "buddynet-registry"
	menuRefreshInterval = 5 * time.Second
	menuInspectTimeout  = 5 * time.Second

	// lifecycleResultDisplayDuration is how long the lifecycle result message
	// stays visible before the menu returns to normal.
	lifecycleResultDisplayDuration = 3 * time.Second

	// Node dashboard constants (embedded in menu).
	menuNodeRefreshInterval = 2 * time.Second
	menuNodeFetchTimeout    = 3 * time.Second
	menuNodeHeartbeatFrames = 4 // ticks the heart stays coral after refresh
	menuNodeDimFrames       = 3 // ticks a disappeared node stays dimmed
)

// menuAction identifies a management menu action.
type menuAction int

const (
	menuActionStart menuAction = iota
	menuActionStop
	menuActionRestart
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
	{menuActionLogs, "View Logs", "Show recent container output"},
	{menuActionUpdate, "Update", "Pull a newer image and recreate"},
	{menuActionChangeSettings, "Change Settings", "Edit port, image tag, and other options"},
	{menuActionUninstall, "Uninstall", "Remove the container and optionally the image"},
	{menuActionQuit, "Quit", "Exit the installer"},
}

// menuDisplayNode holds a node plus its visual state for the embedded dashboard.
type menuDisplayNode struct {
	info          nodeInfo
	heartbeatTick int
	dimming       bool
	dimTick       int
}

// Messages for the menu screen.

type menuInspectResultMsg struct {
	result domain.InspectResult
	err    error
}

type menuRefreshTickMsg struct{}

// menuNodeFetchResultMsg carries the full node list from the registry.
type menuNodeFetchResultMsg struct {
	nodes []nodeInfo
	err   error
}

// menuNodeRefreshTickMsg triggers the next node list fetch.
type menuNodeRefreshTickMsg struct{}

// menuNodeAnimTickMsg drives heartbeat and wave animations.
type menuNodeAnimTickMsg struct{}

// menuLifecycleRequestMsg signals that a lifecycle action was selected.
type menuLifecycleRequestMsg struct {
	action menuAction
}

// menuFirewallResultMsg carries the result of the firewall check.
type menuFirewallResultMsg struct {
	status domain.FirewallStatus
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

	// Embedded node dashboard state.
	liveNodes     []menuDisplayNode
	nodeCount     int
	nodeErrMsg    string
	nodeWaveFrame int
	nodeLoading   bool

	// Lifecycle action state.
	lifecycleActive  bool   // true while a lifecycle action is in progress
	lifecycleAction  string // human-readable name of the action in progress
	lifecycleResult  string // result message shown after completion
	lifecycleErr     string // error message if the action failed
	lifecycleShowing bool   // true while the result is being displayed

	// Firewall detection state.
	firewall        driver.FirewallChecker
	firewallWarning string // non-empty when a firewall is likely blocking the port
	firewallCommand string // the command to open the port
	firewallChecked bool   // true after the first check completes
}

// NewMenuModel creates a MenuModel ready for Init.
func NewMenuModel(state *app.AppState, theme Theme, docker driver.DockerClient, firewall driver.FirewallChecker, width, height int) MenuModel {
	s := spinner.New()
	s.Spinner = spinner.Spinner{
		Frames: []string{"|", "/", "-", "\\"},
		FPS:    100 * time.Millisecond,
	}

	return MenuModel{
		state:       state,
		theme:       theme,
		docker:      docker,
		spin:        s,
		width:       width,
		height:      height,
		cursor:      0,
		loading:     true,
		nodeLoading: true,
		status:      state.Status,
		firewall:    firewall,
	}
}

// SetSize updates the terminal dimensions for layout.
func (m *MenuModel) SetSize(w, h int) {
	m.width = w
	m.height = h
}

func (m MenuModel) Init() tea.Cmd {
	return tea.Batch(m.spin.Tick, m.inspectCmd(), m.fetchNodesCmd(), m.nodeAnimTickCmd(), m.firewallCheckCmd())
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

	case menuNodeFetchResultMsg:
		m.nodeLoading = false
		if msg.err != nil {
			m.nodeErrMsg = friendlyNodesError(msg.err)
			m.nodeCount = 0
			return m, m.scheduleNodeRefresh()
		}
		m.nodeErrMsg = ""
		m.reconcileMenuNodes(msg.nodes)
		m.nodeCount = len(msg.nodes)
		return m, m.scheduleNodeRefresh()

	case menuNodeRefreshTickMsg:
		if m.status == domain.StatusRunning {
			return m, m.fetchNodesCmd()
		}
		// Not running: clear nodes.
		m.liveNodes = nil
		m.nodeCount = 0
		m.nodeErrMsg = ""
		return m, m.scheduleNodeRefresh()

	case menuNodeAnimTickMsg:
		m.tickMenuNodeAnimations()
		return m, m.nodeAnimTickCmd()

	case menuLifecycleRequestMsg:
		return m.handleLifecycleRequest(msg)

	case menuFirewallResultMsg:
		m.firewallChecked = true
		if msg.status.IsBlocking {
			m.firewallWarning = fmt.Sprintf("Firewall detected — other nodes may not be able to reach port %d.", m.state.Config.HostPort)
			m.firewallCommand = msg.status.OpenCommand
		}
		return m, nil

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

	// Live node dashboard — front and center.
	b.WriteString(m.renderNodeDashboard())
	b.WriteByte('\n')

	// Wave separator between dashboard and menu.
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

		// Firewall warning (informational only).
		if m.firewallWarning != "" {
			b.WriteString("  ")
			b.WriteString(m.theme.Error.Render(m.firewallWarning))
			b.WriteByte('\n')
			if m.firewallCommand != "" {
				b.WriteString("  ")
				b.WriteString(m.theme.KeyHint.Render("Open the port: " + m.firewallCommand))
				b.WriteByte('\n')
			}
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

// firewallCheckCmd runs the firewall detection in the background.
func (m MenuModel) firewallCheckCmd() tea.Cmd {
	if m.firewall == nil {
		return nil
	}
	fw := m.firewall
	port := m.state.Config.HostPort
	if port == 0 {
		port = 1881
	}
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		status, _ := fw.Check(ctx, port)
		return menuFirewallResultMsg{status: status}
	}
}

// fetchNodesCmd performs an HTTP GET to the registry's /nodes endpoint
// and returns the full node list for the embedded dashboard.
func (m MenuModel) fetchNodesCmd() tea.Cmd {
	port := m.state.Config.HostPort
	if port == 0 {
		port = 1881
	}
	url := fmt.Sprintf("http://localhost:%d/nodes", port)

	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), menuNodeFetchTimeout)
		defer cancel()

		req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
		if err != nil {
			return menuNodeFetchResultMsg{err: err}
		}

		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			return menuNodeFetchResultMsg{err: err}
		}
		defer resp.Body.Close()

		if resp.StatusCode != http.StatusOK {
			return menuNodeFetchResultMsg{err: fmt.Errorf("registry returned status %d", resp.StatusCode)}
		}

		var nodes []nodeInfo
		if err := json.NewDecoder(resp.Body).Decode(&nodes); err != nil {
			return menuNodeFetchResultMsg{err: fmt.Errorf("failed to parse node list: %w", err)}
		}

		return menuNodeFetchResultMsg{nodes: nodes}
	}
}

// scheduleNodeRefresh schedules the next node list fetch.
func (m MenuModel) scheduleNodeRefresh() tea.Cmd {
	return tea.Tick(menuNodeRefreshInterval, func(_ time.Time) tea.Msg {
		return menuNodeRefreshTickMsg{}
	})
}

// nodeAnimTickCmd schedules the next animation tick for heartbeat/wave.
func (m MenuModel) nodeAnimTickCmd() tea.Cmd {
	return tea.Tick(500*time.Millisecond, func(_ time.Time) tea.Msg {
		return menuNodeAnimTickMsg{}
	})
}

// reconcileMenuNodes updates the embedded node list based on the latest fetch.
func (m *MenuModel) reconcileMenuNodes(fetched []nodeInfo) {
	fetchedMap := make(map[string]nodeInfo, len(fetched))
	for _, n := range fetched {
		fetchedMap[n.NodeID] = n
	}

	var updated []menuDisplayNode
	for i := range m.liveNodes {
		dn := m.liveNodes[i]
		if _, exists := fetchedMap[dn.info.NodeID]; exists {
			dn.info = fetchedMap[dn.info.NodeID]
			dn.heartbeatTick = menuNodeHeartbeatFrames
			dn.dimming = false
			dn.dimTick = 0
			updated = append(updated, dn)
			delete(fetchedMap, dn.info.NodeID)
		} else if !dn.dimming {
			dn.dimming = true
			dn.dimTick = menuNodeDimFrames
			dn.heartbeatTick = 0
			updated = append(updated, dn)
		} else {
			updated = append(updated, dn)
		}
	}

	for _, n := range fetched {
		if _, stillNew := fetchedMap[n.NodeID]; stillNew {
			updated = append(updated, menuDisplayNode{
				info:          n,
				heartbeatTick: menuNodeHeartbeatFrames,
			})
		}
	}

	m.liveNodes = updated
}

// tickMenuNodeAnimations decrements animation counters and advances the wave frame.
func (m *MenuModel) tickMenuNodeAnimations() {
	m.nodeWaveFrame++

	for i := range m.liveNodes {
		if m.liveNodes[i].heartbeatTick > 0 {
			m.liveNodes[i].heartbeatTick--
		}
		if m.liveNodes[i].dimming && m.liveNodes[i].dimTick > 0 {
			m.liveNodes[i].dimTick--
		}
	}
}

// visibleMenuNodes returns nodes that are active or still dimming.
func (m MenuModel) visibleMenuNodes() []menuDisplayNode {
	var visible []menuDisplayNode
	for _, dn := range m.liveNodes {
		if dn.dimming && dn.dimTick <= 0 {
			continue
		}
		visible = append(visible, dn)
	}
	return visible
}

// renderNodeDashboard renders the live node table embedded in the menu.
func (m MenuModel) renderNodeDashboard() string {
	var b strings.Builder

	// Section header with node count and refresh indicator.
	header := fmt.Sprintf("  Connected Nodes (%d)", m.nodeCount)
	if m.status == domain.StatusRunning {
		b.WriteString(m.theme.Title.Render(header))
		b.WriteString("  ")
		// Spinning refresh indicator.
		b.WriteString(m.theme.KeyHint.Render(m.nodeRefreshIndicator()))
	} else {
		b.WriteString(m.theme.KeyHint.Render(header))
	}
	b.WriteByte('\n')

	// If container is not running, show a note and return.
	if m.status != domain.StatusRunning {
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render("Start the registry to see connected nodes."))
		b.WriteByte('\n')
		return b.String()
	}

	// Loading state.
	if m.nodeLoading {
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render("Fetching nodes..."))
		b.WriteByte('\n')
		return b.String()
	}

	// Error state.
	if m.nodeErrMsg != "" {
		b.WriteString("  ")
		b.WriteString(m.theme.Error.Render(m.nodeErrMsg))
		b.WriteByte('\n')
		return b.String()
	}

	// Get visible nodes (active + dimming).
	visible := m.visibleMenuNodes()

	if len(visible) == 0 {
		// Empty state with wave animation.
		b.WriteString("  ")
		b.WriteString(m.theme.Item.Render("No nodes connected"))
		b.WriteByte('\n')
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render(m.menuWaveAnimation()))
		b.WriteByte('\n')
		return b.String()
	}

	// Table header.
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(fmt.Sprintf("%-10s %-16s %-7s %s", "Node ID", "IP", "Port", "Pulse")))
	b.WriteByte('\n')

	// Separator.
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(strings.Repeat("─", 44)))
	b.WriteByte('\n')

	// Node rows.
	for _, dn := range visible {
		b.WriteString(m.renderMenuNodeRow(dn))
		b.WriteByte('\n')
	}

	return b.String()
}

// renderMenuNodeRow renders a single node row with heartbeat indicator.
func (m MenuModel) renderMenuNodeRow(dn menuDisplayNode) string {
	nodeID := truncateNodeID(dn.info.NodeID)
	ip := dn.info.IP
	port := fmt.Sprintf("%d", dn.info.Port)
	heart := m.renderMenuHeart(dn)

	row := fmt.Sprintf("  %-10s %-16s %-7s %s", nodeID, ip, port, heart)

	if dn.dimming {
		return m.theme.KeyHint.Render(row)
	}
	return m.theme.Item.Render(row)
}

// renderMenuHeart returns the heart indicator with appropriate styling.
func (m MenuModel) renderMenuHeart(dn menuDisplayNode) string {
	if dn.dimming {
		return "."
	}
	if dn.heartbeatTick > 0 {
		// Flashing coral heart — alive pulse.
		if m.theme.Profile == termenv.Ascii {
			return "<3"
		}
		return lipgloss.NewStyle().Foreground(colorStopped).Bold(true).Render("<3")
	}
	// Resting heart — dim.
	if m.theme.Profile == termenv.Ascii {
		return "<3"
	}
	return lipgloss.NewStyle().Foreground(colorDim).Render("<3")
}

// nodeRefreshIndicator returns a cycling indicator showing the dashboard is live.
func (m MenuModel) nodeRefreshIndicator() string {
	frames := []string{".", "o", "O", "o"}
	return frames[m.nodeWaveFrame%len(frames)]
}

// menuWaveAnimation returns a wave string for the empty node state.
func (m MenuModel) menuWaveAnimation() string {
	waves := []string{
		"~^~^~^~^~^~^~^~^~",
		"^~^~^~^~^~^~^~^~^",
		"~^~^~^~^~^~^~^~^~",
		"^~^~^~^~^~^~^~^~^",
	}
	return waves[m.nodeWaveFrame%len(waves)]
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
