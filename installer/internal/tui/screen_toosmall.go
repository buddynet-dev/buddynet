package tui

import (
	"fmt"
	"strings"

	tea "github.com/charmbracelet/bubbletea"
)

// TooSmallModel implements the fallback screen displayed when the terminal
// dimensions are below the minimum supported size (80 columns by 24 rows).
// It renders a no-color plain-text message, keeps the application running,
// and keeps the quit control reachable.
type TooSmallModel struct {
	width  int
	height int
}

// NewTooSmallModel creates a TooSmallModel with the current terminal dimensions.
func NewTooSmallModel(width, height int) TooSmallModel {
	return TooSmallModel{
		width:  width,
		height: height,
	}
}

// SetSize updates the terminal dimensions.
func (m *TooSmallModel) SetSize(w, h int) {
	m.width = w
	m.height = h
}

// Init returns nil; no initialization commands are needed.
func (m TooSmallModel) Init() tea.Cmd {
	return nil
}

// Update handles messages. The quit key (ctrl+c) is handled by the root model,
// so this screen simply passes through without consuming messages.
func (m TooSmallModel) Update(msg tea.Msg) (TooSmallModel, tea.Cmd) {
	return m, nil
}

// View renders the plain-text message about minimum terminal size.
// No color escapes are emitted regardless of the terminal profile.
func (m TooSmallModel) View() string {
	var b strings.Builder

	b.WriteString("Terminal too small\n")
	b.WriteByte('\n')
	b.WriteString(fmt.Sprintf("  Current size: %dx%d\n", m.width, m.height))
	b.WriteString("  Minimum size: 80x24\n")
	b.WriteByte('\n')
	b.WriteString("  Resize your terminal to continue.\n")
	b.WriteByte('\n')
	b.WriteString("  ctrl+c: quit\n")

	return b.String()
}
