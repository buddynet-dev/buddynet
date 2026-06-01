package tui

import (
	"strings"
	"testing"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	tea "github.com/charmbracelet/bubbletea"
)

func newTestNodesModel() NodesModel {
	state := testAppState()
	state.Config = domain.DefaultConfig()
	state.Config.RegistryAddress = "192.168.1.10"
	state.Status = domain.StatusRunning
	return NewNodesModel(state, testTheme(), 80, 24)
}

func TestNodes_EscReturnsToMenu(t *testing.T) {
	m := newTestNodesModel()
	m.loading = false

	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyEsc})

	if m.Transition() != app.TransitionNodesReturn {
		t.Errorf("expected TransitionNodesReturn, got %d", m.Transition())
	}
}

func TestNodes_QReturnsToMenu(t *testing.T) {
	m := newTestNodesModel()
	m.loading = false

	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'q'}})

	if m.Transition() != app.TransitionNodesReturn {
		t.Errorf("expected TransitionNodesReturn, got %d", m.Transition())
	}
}

func TestNodes_FetchResult_UpdatesNodeList(t *testing.T) {
	m := newTestNodesModel()

	nodes := []nodeInfo{
		{NodeID: "abcdef12-3456-7890-abcd-ef1234567890", IP: "10.0.0.1", Port: 8080},
		{NodeID: "12345678-abcd-ef12-3456-7890abcdef12", IP: "10.0.0.2", Port: 9090},
	}

	m, _ = m.Update(nodesFetchResultMsg{nodes: nodes})

	if m.loading {
		t.Error("expected loading to be false after fetch result")
	}
	if m.nodeCount != 2 {
		t.Errorf("expected nodeCount 2, got %d", m.nodeCount)
	}
	if len(m.nodes) != 2 {
		t.Errorf("expected 2 display nodes, got %d", len(m.nodes))
	}
}

func TestNodes_FetchError_ShowsFriendlyMessage(t *testing.T) {
	m := newTestNodesModel()

	m, _ = m.Update(nodesFetchResultMsg{err: errForTest("connection refused")})

	if m.loading {
		t.Error("expected loading to be false after fetch error")
	}
	if m.errMsg == "" {
		t.Error("expected non-empty error message")
	}
	if !strings.Contains(m.errMsg, "reach") {
		t.Errorf("expected friendly error about reaching registry, got %q", m.errMsg)
	}
}

func TestNodes_EmptyList_ShowsNoNodesMessage(t *testing.T) {
	m := newTestNodesModel()
	m, _ = m.Update(nodesFetchResultMsg{nodes: []nodeInfo{}})

	view := m.View()
	if !strings.Contains(view, "No nodes connected") {
		t.Error("expected 'No nodes connected' in view when list is empty")
	}
}

func TestNodes_ViewShowsTable(t *testing.T) {
	m := newTestNodesModel()
	m.nodes = []displayNode{
		{info: nodeInfo{NodeID: "abcdef12-3456", IP: "10.0.0.1", Port: 8080}, heartbeatTick: 2},
	}
	m.nodeCount = 1
	m.loading = false

	view := m.View()
	if !strings.Contains(view, "abcdef12") {
		t.Error("expected truncated node ID in view")
	}
	if !strings.Contains(view, "10.0.0.1") {
		t.Error("expected IP in view")
	}
	if !strings.Contains(view, "8080") {
		t.Error("expected port in view")
	}
}

func TestNodes_ViewShowsNodeCount(t *testing.T) {
	m := newTestNodesModel()
	m.loading = false
	m.nodeCount = 3

	view := m.View()
	if !strings.Contains(view, "3 connected") {
		t.Error("expected '3 connected' in view")
	}
}

func TestNodes_ReconcileNodes_HeartbeatOnRefresh(t *testing.T) {
	m := newTestNodesModel()
	m.nodes = []displayNode{
		{info: nodeInfo{NodeID: "node-1", IP: "10.0.0.1", Port: 8080}, heartbeatTick: 0},
	}

	// Same node still present on refresh.
	m.reconcileNodes([]nodeInfo{{NodeID: "node-1", IP: "10.0.0.1", Port: 8080}})

	if m.nodes[0].heartbeatTick != nodesHeartbeatFrames {
		t.Errorf("expected heartbeatTick = %d, got %d", nodesHeartbeatFrames, m.nodes[0].heartbeatTick)
	}
}

func TestNodes_ReconcileNodes_DisappearedNodeDims(t *testing.T) {
	m := newTestNodesModel()
	m.nodes = []displayNode{
		{info: nodeInfo{NodeID: "node-1", IP: "10.0.0.1", Port: 8080}},
	}

	// Node disappears.
	m.reconcileNodes([]nodeInfo{})

	if !m.nodes[0].dimming {
		t.Error("expected disappeared node to be dimming")
	}
	if m.nodes[0].dimTick != nodesDimFrames {
		t.Errorf("expected dimTick = %d, got %d", nodesDimFrames, m.nodes[0].dimTick)
	}
}

func TestNodes_ReconcileNodes_NewNodeAdded(t *testing.T) {
	m := newTestNodesModel()
	m.nodes = []displayNode{}

	m.reconcileNodes([]nodeInfo{{NodeID: "new-node", IP: "10.0.0.5", Port: 7070}})

	if len(m.nodes) != 1 {
		t.Fatalf("expected 1 node, got %d", len(m.nodes))
	}
	if m.nodes[0].info.NodeID != "new-node" {
		t.Errorf("expected node ID 'new-node', got %q", m.nodes[0].info.NodeID)
	}
	if m.nodes[0].heartbeatTick != nodesHeartbeatFrames {
		t.Errorf("expected heartbeatTick = %d for new node, got %d", nodesHeartbeatFrames, m.nodes[0].heartbeatTick)
	}
}

func TestNodes_VisibleNodes_ExcludesExpiredDimmed(t *testing.T) {
	m := newTestNodesModel()
	m.nodes = []displayNode{
		{info: nodeInfo{NodeID: "active"}, heartbeatTick: 1},
		{info: nodeInfo{NodeID: "dimmed"}, dimming: true, dimTick: 0}, // expired
	}

	visible := m.visibleNodes()
	if len(visible) != 1 {
		t.Fatalf("expected 1 visible node, got %d", len(visible))
	}
	if visible[0].info.NodeID != "active" {
		t.Errorf("expected visible node to be 'active', got %q", visible[0].info.NodeID)
	}
}

func TestNodes_TruncateNodeID(t *testing.T) {
	cases := []struct {
		input string
		want  string
	}{
		{"abcdef12-3456-7890-abcd-ef1234567890", "abcdef12"},
		{"short", "short"},
		{"12345678", "12345678"},
		{"123456789", "12345678"},
	}
	for _, tc := range cases {
		got := truncateNodeID(tc.input)
		if got != tc.want {
			t.Errorf("truncateNodeID(%q) = %q, want %q", tc.input, got, tc.want)
		}
	}
}

func TestNodes_NotRunning_ShowsError(t *testing.T) {
	m := newTestNodesModel()
	m.state.Status = domain.StatusStopped
	m.loading = false

	m, _ = m.Update(nodesRefreshTickMsg{})

	if m.errMsg == "" {
		t.Error("expected error message when container is not running")
	}
	if !strings.Contains(m.errMsg, "not running") {
		t.Errorf("expected 'not running' in error, got %q", m.errMsg)
	}
}

func TestNodes_ViewShowsFooter(t *testing.T) {
	m := newTestNodesModel()
	m.loading = false

	view := m.View()
	if !strings.Contains(view, "esc") {
		t.Error("expected 'esc' key hint in footer")
	}
	if !strings.Contains(view, Fish) {
		t.Error("expected fish motif in footer")
	}
}
