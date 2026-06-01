package tui

import (
	"fmt"
	"strings"

	"buddynet.dev/installer/internal/app"
	tea "github.com/charmbracelet/bubbletea"
	"github.com/charmbracelet/lipgloss"
)

// SuccessKind distinguishes the operation that completed successfully.
type SuccessKind int

const (
	SuccessInstall   SuccessKind = iota // first-time install completed
	SuccessUpdate                       // image update completed
	SuccessUninstall                    // uninstall completed
)

// successAction identifies a selectable action on the success screen.
type successAction int

const (
	successActionContinue successAction = iota
	successActionQuit
)

// SuccessModel implements the success outcome screen.
// After install: shows a typewriter message, the reachable address/port,
// a hint about next steps, and offers continue or quit.
// After update: displays old and new image references.
type SuccessModel struct {
	theme    Theme
	width    int
	height   int
	kind     SuccessKind
	address  string // reachable address (install)
	port     int    // host port (install)
	oldImage string // previous image reference (update)
	newImage string // new image reference (update)

	firewallWarning string // non-empty when firewall is blocking
	firewallCommand string // command to open the port

	typewriter TypewriterModel
	twDone     bool
	selected   successAction
	transition app.Transition
	hasTransit bool
}

// SuccessInstallParams holds the data needed for an install success screen.
type SuccessInstallParams struct {
	Address         string
	Port            int
	FirewallWarning string // non-empty when a firewall is likely blocking the port
	FirewallCommand string // the command to open the port
}

// SuccessUpdateParams holds the data needed for an update success screen.
type SuccessUpdateParams struct {
	OldImage string
	NewImage string
}

// NewSuccessModelInstall creates a success screen for a completed install.
func NewSuccessModelInstall(theme Theme, width, height int, params SuccessInstallParams) SuccessModel {
	return SuccessModel{
		theme:           theme,
		width:           width,
		height:          height,
		kind:            SuccessInstall,
		address:         params.Address,
		port:            params.Port,
		firewallWarning: params.FirewallWarning,
		firewallCommand: params.FirewallCommand,
		typewriter:      NewTypewriterModel("Registry is running.", 0),
		selected:        successActionContinue,
	}
}

// NewSuccessModelUpdate creates a success screen for a completed update.
func NewSuccessModelUpdate(theme Theme, width, height int, params SuccessUpdateParams) SuccessModel {
	return SuccessModel{
		theme:      theme,
		width:      width,
		height:     height,
		kind:       SuccessUpdate,
		oldImage:   params.OldImage,
		newImage:   params.NewImage,
		typewriter: NewTypewriterModel("Registry updated.", 0),
		selected:   successActionContinue,
	}
}

// SetSize updates the terminal dimensions for layout.
func (m *SuccessModel) SetSize(w, h int) {
	m.width = w
	m.height = h
}

// Init starts the typewriter animation.
func (m SuccessModel) Init() tea.Cmd {
	return m.typewriter.Init()
}

// Transition returns the screen transition when the user acts, or -1.
func (m SuccessModel) Transition() app.Transition {
	if m.hasTransit {
		return m.transition
	}
	return -1
}

// Update handles typewriter ticks and key input.
func (m SuccessModel) Update(msg tea.Msg) (SuccessModel, tea.Cmd) {
	// If typewriter is still animating, forward messages to it.
	if !m.twDone {
		switch msg.(type) {
		case typewriterTickMsg:
			var cmd tea.Cmd
			m.typewriter, cmd = m.typewriter.Update(msg)
			if m.typewriter.Done() {
				m.twDone = true
			}
			return m, cmd
		case tea.KeyMsg:
			// Any keypress during typewriter completes it instantly.
			var cmd tea.Cmd
			m.typewriter, cmd = m.typewriter.Update(msg)
			m.twDone = true
			return m, cmd
		case TypewriterDoneMsg:
			m.twDone = true
			return m, nil
		}
		return m, nil
	}

	// Typewriter done: handle navigation.
	switch msg := msg.(type) {
	case tea.KeyMsg:
		switch msg.String() {
		case "up", "k":
			if m.selected > successActionContinue {
				m.selected--
			}
		case "down", "j":
			if m.selected < successActionQuit {
				m.selected++
			}
		case "enter":
			m.hasTransit = true
			switch m.selected {
			case successActionContinue:
				m.transition = app.TransitionSuccessReturn
			case successActionQuit:
				m.transition = app.TransitionSuccessQuit
			}
		case "q":
			m.hasTransit = true
			m.transition = app.TransitionSuccessQuit
		}
	}
	return m, nil
}

// View renders the success screen content.
func (m SuccessModel) View() string {
	var b strings.Builder

	switch m.kind {
	case SuccessInstall:
		b.WriteString(m.viewInstall())
	case SuccessUpdate:
		b.WriteString(m.viewUpdate())
	case SuccessUninstall:
		b.WriteString(m.viewUninstall())
	}

	return b.String()
}

// viewInstall renders the install success screen with typewriter effect,
// prominent address display, next-step hint, and action options.
func (m SuccessModel) viewInstall() string {
	var b strings.Builder

	// Header with fish motif.
	b.WriteString(m.theme.Title.Render("  " + Fish + "  Setup Complete"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Typewriter celebratory message.
	b.WriteString("    ")
	b.WriteString(m.theme.SelectedItem.Render(m.typewriter.View()))
	b.WriteByte('\n')

	// Only show the rest once the typewriter is done.
	if !m.twDone {
		b.WriteByte('\n')
		b.WriteString("    ")
		b.WriteString(m.theme.KeyHint.Render("enter: skip"))
		b.WriteByte('\n')
		return b.String()
	}

	b.WriteByte('\n')

	// Wave separator.
	sepWidth := 44
	if m.width > 0 && m.width-6 < sepWidth {
		sepWidth = m.width - 6
	}
	b.WriteString("    ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Prominent address display in a double-line box.
	addrLine := fmt.Sprintf("  %s:%d  ", m.address, m.port)
	boxWidth := lipgloss.Width(addrLine) + 2
	topBorder := "\u2554" + strings.Repeat("\u2550", boxWidth) + "\u2557"
	bottomBorder := "\u255a" + strings.Repeat("\u2550", boxWidth) + "\u255d"

	b.WriteString("    ")
	b.WriteString(m.theme.Border.Render(topBorder))
	b.WriteByte('\n')
	b.WriteString("    ")
	b.WriteString(m.theme.Border.Render("\u2551"))
	b.WriteString(m.theme.Title.Render(addrLine))
	b.WriteString(m.theme.Border.Render("\u2551"))
	b.WriteByte('\n')
	b.WriteString("    ")
	b.WriteString(m.theme.Border.Render(bottomBorder))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Next-step hint.
	b.WriteString("    ")
	b.WriteString(m.theme.Item.Render("Other nodes can now connect to this address."))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Wave separator.
	b.WriteString("    ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Action options.
	m.renderActions(&b)

	return b.String()
}

// viewUpdate renders the update success screen.
func (m SuccessModel) viewUpdate() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("  " + Fish + "  Update Complete"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Typewriter message.
	b.WriteString("    ")
	b.WriteString(m.theme.SelectedItem.Render(m.typewriter.View()))
	b.WriteByte('\n')
	b.WriteByte('\n')

	if !m.twDone {
		b.WriteString("    ")
		b.WriteString(m.theme.KeyHint.Render("enter: skip"))
		b.WriteByte('\n')
		return b.String()
	}

	b.WriteString(fmt.Sprintf("    Old image:  %s\n", m.theme.KeyHint.Render(m.oldImage)))
	b.WriteString(fmt.Sprintf("    New image:  %s\n", m.theme.Item.Render(m.newImage)))
	b.WriteByte('\n')

	m.renderActions(&b)

	return b.String()
}

// viewUninstall renders the uninstall success screen.
func (m SuccessModel) viewUninstall() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("  " + Fish + "  Uninstall Complete"))
	b.WriteByte('\n')
	b.WriteByte('\n')
	b.WriteString("    Registry removed.\n")
	b.WriteByte('\n')

	// Uninstall only offers quit.
	b.WriteString("    ")
	b.WriteString(m.theme.KeyHint.Render("[enter] quit   [q] quit"))
	b.WriteByte('\n')

	return b.String()
}

// renderActions renders the "Continue to management" / "Quit" action list.
func (m SuccessModel) renderActions(b *strings.Builder) {
	items := []struct {
		id    successAction
		label string
		desc  string
	}{
		{successActionContinue, "Continue to management", "View status, logs, and lifecycle controls"},
		{successActionQuit, "Quit", "Exit the installer"},
	}

	for _, item := range items {
		prefix := m.theme.SelectionPrefix(m.selected == item.id)
		b.WriteString("    ")
		if m.selected == item.id {
			b.WriteString(m.theme.SelectedItem.Render(prefix + item.label))
		} else {
			b.WriteString(m.theme.Item.Render(prefix + item.label))
		}
		b.WriteByte('\n')
		// Show description in dim text below the selected item.
		if m.selected == item.id {
			b.WriteString("        ")
			b.WriteString(m.theme.KeyHint.Render(item.desc))
			b.WriteByte('\n')
		}
	}

	b.WriteByte('\n')

	// Footer with fish motif and key hints.
	b.WriteString("    ")
	b.WriteString(m.theme.KeyHint.Render("up/down: select   enter: confirm   q: quit"))
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(Fish))
	b.WriteByte('\n')
}
