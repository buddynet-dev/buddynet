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
	tea "github.com/charmbracelet/bubbletea"
	"github.com/charmbracelet/lipgloss"
	"github.com/muesli/termenv"
)

const (
	nodesRefreshInterval = 2 * time.Second
	nodesFetchTimeout    = 3 * time.Second
	nodesHeartbeatFrames = 3 // number of ticks the heart stays red after refresh
	nodesDimFrames       = 2 // number of ticks a disappeared node stays dimmed
)

// nodeInfo represents a single node returned by the registry API.
type nodeInfo struct {
	NodeID string `json:"nodeId"`
	IP     string `json:"ip"`
	Port   int    `json:"port"`
}

// displayNode holds a node plus its visual state for the dashboard.
type displayNode struct {
	info          nodeInfo
	heartbeatTick int // counts down from nodesHeartbeatFrames to 0
	dimming       bool
	dimTick       int // counts down from nodesDimFrames to 0
}

// Messages for the nodes dashboard.

type nodesFetchResultMsg struct {
	nodes []nodeInfo
	err   error
}

type nodesRefreshTickMsg struct{}

type nodesAnimTickMsg struct{}

// NodesModel implements the live node dashboard screen.
type NodesModel struct {
	state      *app.AppState
	theme      Theme
	width      int
	height     int
	transition app.Transition

	nodes      []displayNode
	errMsg     string
	loading    bool
	waveFrame  int // animation frame for the empty-state wave
	nodeCount  int // latest known node count (exposed for menu status)
}

// NewNodesModel creates a NodesModel ready for Init.
func NewNodesModel(state *app.AppState, theme Theme, width, height int) NodesModel {
	return NodesModel{
		state:      state,
		theme:      theme,
		width:      width,
		height:     height,
		transition: -1,
		loading:    true,
	}
}

// SetSize updates the terminal dimensions for layout.
func (m *NodesModel) SetSize(w, h int) {
	m.width = w
	m.height = h
}

// NodeCount returns the current number of connected nodes.
func (m NodesModel) NodeCount() int {
	return m.nodeCount
}

func (m NodesModel) Init() tea.Cmd {
	return tea.Batch(m.fetchNodesCmd(), m.animTickCmd())
}

// Transition returns the pending screen transition, or -1 if none.
func (m NodesModel) Transition() app.Transition {
	return m.transition
}

func (m NodesModel) Update(msg tea.Msg) (NodesModel, tea.Cmd) {
	switch msg := msg.(type) {
	case tea.KeyMsg:
		switch msg.String() {
		case "esc", "q", "backspace":
			m.transition = app.TransitionNodesReturn
			return m, nil
		}

	case nodesFetchResultMsg:
		m.loading = false
		if msg.err != nil {
			m.errMsg = friendlyNodesError(msg.err)
			m.nodeCount = 0
			return m, m.scheduleRefresh()
		}
		m.errMsg = ""
		m.reconcileNodes(msg.nodes)
		m.nodeCount = len(msg.nodes)
		return m, m.scheduleRefresh()

	case nodesRefreshTickMsg:
		// Only fetch if the container is running.
		if m.state.Status != domain.StatusRunning {
			m.errMsg = "Registry container is not running."
			m.nodeCount = 0
			return m, m.scheduleRefresh()
		}
		return m, m.fetchNodesCmd()

	case nodesAnimTickMsg:
		m.tickAnimations()
		return m, m.animTickCmd()
	}

	return m, nil
}

func (m NodesModel) View() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("Connected Nodes"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	if m.loading {
		b.WriteString("  Loading...")
		b.WriteByte('\n')
		b.WriteByte('\n')
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render("[esc] back"))
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render(Fish))
		b.WriteByte('\n')
		return b.String()
	}

	if m.errMsg != "" {
		b.WriteString("  ")
		b.WriteString(m.theme.Error.Render(m.errMsg))
		b.WriteByte('\n')
		b.WriteByte('\n')
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render("[esc] back"))
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render(Fish))
		b.WriteByte('\n')
		return b.String()
	}

	// Filter out fully-removed nodes (dimming expired).
	visible := m.visibleNodes()

	if len(visible) == 0 {
		b.WriteString("  ")
		b.WriteString(m.theme.Item.Render("No nodes connected"))
		b.WriteByte('\n')
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render(m.waveAnimation()))
		b.WriteByte('\n')
	} else {
		// Table header.
		b.WriteString(m.renderTableHeader())
		b.WriteByte('\n')

		// Separator.
		sepWidth := m.tableWidth()
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render(strings.Repeat("─", sepWidth)))
		b.WriteByte('\n')

		// Table rows.
		for _, dn := range visible {
			b.WriteString(m.renderNodeRow(dn))
			b.WriteByte('\n')
		}
	}

	b.WriteByte('\n')

	// Status line.
	b.WriteString(fmt.Sprintf("  Nodes: %d connected", m.nodeCount))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Footer.
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("[esc] back  [auto-refresh: 2s]"))
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(Fish))
	b.WriteByte('\n')

	return b.String()
}

// renderTableHeader renders the column headers for the node table.
func (m NodesModel) renderTableHeader() string {
	var b strings.Builder
	b.WriteString("  ")
	b.WriteString(m.theme.Title.Render(fmt.Sprintf("%-10s %-16s %-7s %s", "Node ID", "IP", "Port", "Pulse")))
	return b.String()
}

// renderNodeRow renders a single node row with heartbeat indicator.
func (m NodesModel) renderNodeRow(dn displayNode) string {
	var b strings.Builder

	nodeID := truncateNodeID(dn.info.NodeID)
	ip := dn.info.IP
	port := fmt.Sprintf("%d", dn.info.Port)

	// Heart indicator: flashes coral when heartbeat is active.
	heart := m.renderHeart(dn)

	row := fmt.Sprintf("  %-10s %-16s %-7s %s", nodeID, ip, port, heart)

	if dn.dimming {
		// Dimmed style for disappearing nodes.
		b.WriteString(m.theme.KeyHint.Render(row))
	} else {
		b.WriteString(m.theme.Item.Render(row))
	}

	return b.String()
}

// renderHeart returns the heart indicator with appropriate styling.
func (m NodesModel) renderHeart(dn displayNode) string {
	if dn.dimming {
		return "."
	}
	if dn.heartbeatTick > 0 {
		// Flashing red/coral heart.
		if m.theme.Profile == termenv.Ascii {
			return "<3"
		}
		return lipgloss.NewStyle().Foreground(colorStopped).Render("<3")
	}
	// Resting heart.
	if m.theme.Profile == termenv.Ascii {
		return "<3"
	}
	return lipgloss.NewStyle().Foreground(colorDim).Render("<3")
}

// tableWidth returns the width of the table content area.
func (m NodesModel) tableWidth() int {
	w := m.width - 4
	if w < 40 {
		w = 40
	}
	if w > 60 {
		w = 60
	}
	return w
}

// waveAnimation returns a wave string that shifts based on the current frame.
func (m NodesModel) waveAnimation() string {
	waves := []string{
		"~^~^~^~^~^~^~^~^~",
		"^~^~^~^~^~^~^~^~^",
		"~^~^~^~^~^~^~^~^~",
		"^~^~^~^~^~^~^~^~^",
	}
	return waves[m.waveFrame%len(waves)]
}

// reconcileNodes updates the display nodes list based on the latest fetch.
// Nodes still present get their heartbeat reset. Nodes that disappeared
// enter the dimming state. New nodes are added.
func (m *NodesModel) reconcileNodes(fetched []nodeInfo) {
	fetchedMap := make(map[string]nodeInfo, len(fetched))
	for _, n := range fetched {
		fetchedMap[n.NodeID] = n
	}

	// Update existing nodes.
	var updated []displayNode
	for i := range m.nodes {
		dn := m.nodes[i]
		if _, exists := fetchedMap[dn.info.NodeID]; exists {
			// Still present: pulse the heartbeat.
			dn.info = fetchedMap[dn.info.NodeID]
			dn.heartbeatTick = nodesHeartbeatFrames
			dn.dimming = false
			dn.dimTick = 0
			updated = append(updated, dn)
			delete(fetchedMap, dn.info.NodeID)
		} else if !dn.dimming {
			// Just disappeared: start dimming.
			dn.dimming = true
			dn.dimTick = nodesDimFrames
			dn.heartbeatTick = 0
			updated = append(updated, dn)
		} else {
			// Already dimming: keep it (will be removed when dimTick reaches 0).
			updated = append(updated, dn)
		}
	}

	// Add new nodes.
	for _, n := range fetched {
		if _, stillNew := fetchedMap[n.NodeID]; stillNew {
			updated = append(updated, displayNode{
				info:          n,
				heartbeatTick: nodesHeartbeatFrames,
			})
		}
	}

	m.nodes = updated
}

// tickAnimations decrements animation counters and advances the wave frame.
func (m *NodesModel) tickAnimations() {
	m.waveFrame++

	for i := range m.nodes {
		if m.nodes[i].heartbeatTick > 0 {
			m.nodes[i].heartbeatTick--
		}
		if m.nodes[i].dimming && m.nodes[i].dimTick > 0 {
			m.nodes[i].dimTick--
		}
	}
}

// visibleNodes returns nodes that are either active or still in the dimming phase.
func (m NodesModel) visibleNodes() []displayNode {
	var visible []displayNode
	for _, dn := range m.nodes {
		if dn.dimming && dn.dimTick <= 0 {
			continue // fully faded out
		}
		visible = append(visible, dn)
	}
	return visible
}

// fetchNodesCmd performs an HTTP GET to the registry's /nodes endpoint.
// Always uses localhost since the installer runs on the same machine as the container.
// The configured RegistryAddress is for other nodes to reach this registry, not for local access.
func (m NodesModel) fetchNodesCmd() tea.Cmd {
	port := m.state.Config.HostPort
	if port == 0 {
		port = 1881
	}
	url := fmt.Sprintf("http://localhost:%d/nodes", port)

	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), nodesFetchTimeout)
		defer cancel()

		req, err := http.NewRequestWithContext(ctx, http.MethodGet, url, nil)
		if err != nil {
			return nodesFetchResultMsg{err: err}
		}

		resp, err := http.DefaultClient.Do(req)
		if err != nil {
			return nodesFetchResultMsg{err: err}
		}
		defer resp.Body.Close()

		if resp.StatusCode != http.StatusOK {
			return nodesFetchResultMsg{err: fmt.Errorf("registry returned status %d", resp.StatusCode)}
		}

		var nodes []nodeInfo
		if err := json.NewDecoder(resp.Body).Decode(&nodes); err != nil {
			return nodesFetchResultMsg{err: fmt.Errorf("failed to parse node list: %w", err)}
		}

		return nodesFetchResultMsg{nodes: nodes}
	}
}

// scheduleRefresh schedules the next node list fetch after the refresh interval.
func (m NodesModel) scheduleRefresh() tea.Cmd {
	return tea.Tick(nodesRefreshInterval, func(_ time.Time) tea.Msg {
		return nodesRefreshTickMsg{}
	})
}

// animTickCmd schedules the next animation tick (500ms for smooth heartbeat/wave).
func (m NodesModel) animTickCmd() tea.Cmd {
	return tea.Tick(500*time.Millisecond, func(_ time.Time) tea.Msg {
		return nodesAnimTickMsg{}
	})
}

// truncateNodeID returns the first 8 characters of a node UUID.
func truncateNodeID(id string) string {
	if len(id) > 8 {
		return id[:8]
	}
	return id
}

// friendlyNodesError converts a raw error into a user-friendly message.
func friendlyNodesError(err error) string {
	if err == nil {
		return ""
	}
	msg := err.Error()
	if strings.Contains(msg, "connection refused") ||
		strings.Contains(msg, "no such host") ||
		strings.Contains(msg, "dial tcp") {
		return "Cannot reach the registry. Is the container running?"
	}
	if strings.Contains(msg, "timeout") || strings.Contains(msg, "deadline") {
		return "Registry is not responding. It may be starting up."
	}
	return "Could not fetch node list from the registry."
}
