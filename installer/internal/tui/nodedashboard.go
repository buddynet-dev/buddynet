package tui

import (
	"fmt"
	"strings"

	"github.com/charmbracelet/lipgloss"
	"github.com/muesli/termenv"
)

// nodeInfo represents a single node returned by the registry API.
type nodeInfo struct {
	NodeID string `json:"nodeId"`
	IP     string `json:"ip"`
	Port   int    `json:"port"`
}

// dashboardNode holds a node plus its visual animation state for the
// embedded node dashboard in MenuModel.
type dashboardNode struct {
	info          nodeInfo
	heartbeatTick int // counts down from heartbeatFrames to 0
	dimming       bool
	dimTick       int // counts down from dimFrames to 0
}

// reconcileDashboardNodes updates a dashboard node list against the latest
// fetch. Nodes still present get their heartbeat reset. Nodes that
// disappeared enter the dimming state. New nodes are added.
func reconcileDashboardNodes(current []dashboardNode, fetched []nodeInfo, heartbeatFrames, dimFrames int) []dashboardNode {
	fetchedMap := make(map[string]nodeInfo, len(fetched))
	for _, n := range fetched {
		fetchedMap[n.NodeID] = n
	}

	var updated []dashboardNode
	for i := range current {
		dn := current[i]
		if _, exists := fetchedMap[dn.info.NodeID]; exists {
			// Still present: pulse the heartbeat.
			dn.info = fetchedMap[dn.info.NodeID]
			dn.heartbeatTick = heartbeatFrames
			dn.dimming = false
			dn.dimTick = 0
			updated = append(updated, dn)
			delete(fetchedMap, dn.info.NodeID)
		} else if !dn.dimming {
			// Just disappeared: start dimming.
			dn.dimming = true
			dn.dimTick = dimFrames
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
			updated = append(updated, dashboardNode{
				info:          n,
				heartbeatTick: heartbeatFrames,
			})
		}
	}

	return updated
}

// tickDashboardAnimations decrements per-node animation counters in place.
func tickDashboardAnimations(nodes []dashboardNode) {
	for i := range nodes {
		if nodes[i].heartbeatTick > 0 {
			nodes[i].heartbeatTick--
		}
		if nodes[i].dimming && nodes[i].dimTick > 0 {
			nodes[i].dimTick--
		}
	}
}

// visibleDashboardNodes drops fully-dimmed nodes.
func visibleDashboardNodes(nodes []dashboardNode) []dashboardNode {
	var visible []dashboardNode
	for _, dn := range nodes {
		if dn.dimming && dn.dimTick <= 0 {
			continue // fully faded out
		}
		visible = append(visible, dn)
	}
	return visible
}

// dashboardWaveAnimation returns a wave string that shifts based on frame.
func dashboardWaveAnimation(frame int) string {
	waves := []string{
		"~^~^~^~^~^~^~^~^~",
		"^~^~^~^~^~^~^~^~^",
		"~^~^~^~^~^~^~^~^~",
		"^~^~^~^~^~^~^~^~^",
	}
	return waves[frame%len(waves)]
}

// renderDashboardTableHeader renders the "Node ID  IP  Port  Pulse" header
// using the given style (caller prepends the 2-space indent).
func renderDashboardTableHeader(style lipgloss.Style) string {
	return style.Render(fmt.Sprintf("%-10s %-16s %-7s %s", "Node ID", "IP", "Port", "Pulse"))
}

// renderDashboardHeart returns the heart indicator, bold if requested.
func renderDashboardHeart(t Theme, dn dashboardNode, bold bool) string {
	if dn.dimming {
		return "."
	}
	if dn.heartbeatTick > 0 {
		// Flashing red/coral heart.
		if t.Profile == termenv.Ascii {
			return "<3"
		}
		style := lipgloss.NewStyle().Foreground(colorStopped)
		if bold {
			style = style.Bold(true)
		}
		return style.Render("<3")
	}
	// Resting heart.
	if t.Profile == termenv.Ascii {
		return "<3"
	}
	return lipgloss.NewStyle().Foreground(colorDim).Render("<3")
}

// renderDashboardNodeRow renders one "  NodeID  IP  Port  Heart" row
// (2-space indent baked in).
func renderDashboardNodeRow(t Theme, dn dashboardNode, bold bool) string {
	nodeID := truncateNodeID(dn.info.NodeID)
	ip := dn.info.IP
	port := fmt.Sprintf("%d", dn.info.Port)
	heart := renderDashboardHeart(t, dn, bold)

	row := fmt.Sprintf("  %-10s %-16s %-7s %s", nodeID, ip, port, heart)

	if dn.dimming {
		return t.KeyHint.Render(row)
	}
	return t.Item.Render(row)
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
