package tui

import "testing"

const (
	testHeartbeatFrames = 3
	testDimFrames       = 2
)

func TestTruncateNodeID(t *testing.T) {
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

func TestReconcileDashboardNodes_HeartbeatOnRefresh(t *testing.T) {
	current := []dashboardNode{
		{info: nodeInfo{NodeID: "node-1", IP: "10.0.0.1", Port: 8080}, heartbeatTick: 0},
	}

	// Same node still present on refresh.
	updated := reconcileDashboardNodes(current, []nodeInfo{{NodeID: "node-1", IP: "10.0.0.1", Port: 8080}}, testHeartbeatFrames, testDimFrames)

	if updated[0].heartbeatTick != testHeartbeatFrames {
		t.Errorf("expected heartbeatTick = %d, got %d", testHeartbeatFrames, updated[0].heartbeatTick)
	}
}

func TestReconcileDashboardNodes_DisappearedNodeDims(t *testing.T) {
	current := []dashboardNode{
		{info: nodeInfo{NodeID: "node-1", IP: "10.0.0.1", Port: 8080}},
	}

	// Node disappears.
	updated := reconcileDashboardNodes(current, []nodeInfo{}, testHeartbeatFrames, testDimFrames)

	if !updated[0].dimming {
		t.Error("expected disappeared node to be dimming")
	}
	if updated[0].dimTick != testDimFrames {
		t.Errorf("expected dimTick = %d, got %d", testDimFrames, updated[0].dimTick)
	}
}

func TestReconcileDashboardNodes_NewNodeAdded(t *testing.T) {
	updated := reconcileDashboardNodes(nil, []nodeInfo{{NodeID: "new-node", IP: "10.0.0.5", Port: 7070}}, testHeartbeatFrames, testDimFrames)

	if len(updated) != 1 {
		t.Fatalf("expected 1 node, got %d", len(updated))
	}
	if updated[0].info.NodeID != "new-node" {
		t.Errorf("expected node ID 'new-node', got %q", updated[0].info.NodeID)
	}
	if updated[0].heartbeatTick != testHeartbeatFrames {
		t.Errorf("expected heartbeatTick = %d for new node, got %d", testHeartbeatFrames, updated[0].heartbeatTick)
	}
}

func TestVisibleDashboardNodes_ExcludesExpiredDimmed(t *testing.T) {
	nodes := []dashboardNode{
		{info: nodeInfo{NodeID: "active"}, heartbeatTick: 1},
		{info: nodeInfo{NodeID: "dimmed"}, dimming: true, dimTick: 0}, // expired
	}

	visible := visibleDashboardNodes(nodes)
	if len(visible) != 1 {
		t.Fatalf("expected 1 visible node, got %d", len(visible))
	}
	if visible[0].info.NodeID != "active" {
		t.Errorf("expected visible node to be 'active', got %q", visible[0].info.NodeID)
	}
}
