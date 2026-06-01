package tui

import (
	"fmt"
	"net"
	"strings"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"github.com/charmbracelet/bubbles/textinput"
	tea "github.com/charmbracelet/bubbletea"
)

// addressMode identifies which option the user has selected.
type addressMode int

const (
	addressModeLocal  addressMode = iota // auto-detect LAN IP
	addressModeCustom                    // user-typed hostname or IP
)

// AddressPromptModel implements the registry address configuration screen.
// It asks "How will other nodes reach this registry?" and offers two options:
// local network (auto-detected LAN IP) or a custom address (hostname/IP).
type AddressPromptModel struct {
	state      *app.AppState
	theme      Theme
	width      int
	height     int
	mode       addressMode
	lanIP      string
	input      textinput.Model
	err        string
	done       bool
	editing    bool // true when the text input is focused (custom mode)
	transition app.Transition
}

// NewAddressPromptModel creates the address prompt screen.
// It auto-detects the LAN IP and pre-populates the text input with it.
func NewAddressPromptModel(state *app.AppState, theme Theme, width, height int) AddressPromptModel {
	ip := detectLANIP()

	ti := textinput.New()
	ti.Placeholder = "registry.myserver.com or 192.168.1.50"
	ti.SetValue(ip)
	ti.CharLimit = 253
	ti.Width = 40

	return AddressPromptModel{
		state:      state,
		theme:      theme,
		width:      width,
		height:     height,
		mode:       addressModeLocal,
		lanIP:      ip,
		input:      ti,
		transition: -1,
	}
}

// SetSize updates the terminal dimensions for layout.
func (m *AddressPromptModel) SetSize(w, h int) {
	m.width = w
	m.height = h
}

// Init returns no initial command.
func (m AddressPromptModel) Init() tea.Cmd {
	return nil
}

// Transition returns the pending screen transition, or -1 if none.
func (m AddressPromptModel) Transition() app.Transition {
	if m.done {
		return m.transition
	}
	return -1
}

// Update handles key input for the address prompt screen.
func (m AddressPromptModel) Update(msg tea.Msg) (AddressPromptModel, tea.Cmd) {
	// When editing the custom text input, delegate most keys to it.
	if m.editing {
		return m.updateEditing(msg)
	}

	switch msg := msg.(type) {
	case tea.KeyMsg:
		switch msg.String() {
		case "up", "k":
			if m.mode == addressModeCustom {
				m.mode = addressModeLocal
				m.err = ""
			}
		case "down", "j":
			if m.mode == addressModeLocal {
				m.mode = addressModeCustom
				m.err = ""
			}
		case "enter":
			return m.confirm()
		case "q", "esc":
			m.done = true
			m.transition = app.TransitionAddressBack
			return m, func() tea.Msg {
				return screenTransitionMsg{transition: app.TransitionAddressBack}
			}
		case "backspace":
			m.done = true
			m.transition = app.TransitionAddressBack
			return m, func() tea.Msg {
				return screenTransitionMsg{transition: app.TransitionAddressBack}
			}
		}
	}

	return m, nil
}

// updateEditing handles input while the text field is focused.
func (m AddressPromptModel) updateEditing(msg tea.Msg) (AddressPromptModel, tea.Cmd) {
	switch msg := msg.(type) {
	case tea.KeyMsg:
		switch msg.String() {
		case "enter":
			return m.confirm()
		case "esc":
			// Exit editing mode, return to option selection.
			m.editing = false
			m.input.Blur()
			return m, nil
		}
	}

	var cmd tea.Cmd
	m.input, cmd = m.input.Update(msg)
	return m, cmd
}

// confirm validates and stores the chosen address.
func (m AddressPromptModel) confirm() (AddressPromptModel, tea.Cmd) {
	switch m.mode {
	case addressModeLocal:
		m.state.Config.RegistryAddress = m.lanIP
		m.done = true
		m.transition = app.TransitionAddressConfirmed
		m.err = ""
		return m, func() tea.Msg {
			return screenTransitionMsg{transition: app.TransitionAddressConfirmed}
		}

	case addressModeCustom:
		if !m.editing {
			// First enter on custom mode: focus the text input.
			m.editing = true
			m.input.Focus()
			return m, textinput.Blink
		}
		// Second enter: validate and confirm.
		addr := strings.TrimSpace(m.input.Value())
		if !domain.ValidateRegistryAddress(addr) {
			m.err = "Enter a valid hostname or IP address"
			return m, nil
		}
		m.state.Config.RegistryAddress = addr
		m.done = true
		m.transition = app.TransitionAddressConfirmed
		m.err = ""
		return m, func() tea.Msg {
			return screenTransitionMsg{transition: app.TransitionAddressConfirmed}
		}
	}

	return m, nil
}

// View renders the address prompt screen.
func (m AddressPromptModel) View() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("Registry Address"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	b.WriteString("  How will other nodes reach this registry?\n")
	b.WriteByte('\n')

	// Option 1: Local network (auto-detect).
	prefix1 := m.theme.SelectionPrefix(m.mode == addressModeLocal && !m.editing)
	label1 := fmt.Sprintf("Local network  [%s]", m.lanIP)
	if m.mode == addressModeLocal && !m.editing {
		b.WriteString("  " + prefix1 + m.theme.SelectedItem.Render(label1))
	} else {
		b.WriteString("  " + prefix1 + m.theme.Item.Render(label1))
	}
	b.WriteByte('\n')

	// Option 2: Custom address.
	prefix2 := m.theme.SelectionPrefix(m.mode == addressModeCustom && !m.editing)
	label2 := "Custom address"
	if m.mode == addressModeCustom && !m.editing {
		b.WriteString("  " + prefix2 + m.theme.SelectedItem.Render(label2))
	} else {
		b.WriteString("  " + prefix2 + m.theme.Item.Render(label2))
	}
	b.WriteByte('\n')

	// Show text input when custom mode is selected.
	if m.mode == addressModeCustom {
		b.WriteByte('\n')
		if m.editing {
			b.WriteString("    " + m.input.View())
		} else {
			// Show the current value as static text; enter will focus it.
			val := m.input.Value()
			if val == "" {
				val = m.input.Placeholder
			}
			b.WriteString("    " + m.theme.KeyHint.Render(val))
		}
		b.WriteByte('\n')
	}

	// Validation error.
	if m.err != "" {
		b.WriteByte('\n')
		b.WriteString("  " + m.theme.Error.Render(m.err))
		b.WriteByte('\n')
	}

	b.WriteByte('\n')

	// Key hints.
	b.WriteString("  ")
	if m.editing {
		b.WriteString(m.theme.KeyHint.Render("enter: confirm   esc: back to options"))
	} else if m.mode == addressModeCustom {
		b.WriteString(m.theme.KeyHint.Render("enter: edit/confirm   up/down: select   esc: back"))
	} else {
		b.WriteString(m.theme.KeyHint.Render("enter: confirm   up/down: select   esc: back"))
	}
	b.WriteByte('\n')

	return b.String()
}

// detectLANIP returns the machine's LAN IP address using net.Interfaces.
// Falls back to "localhost" if no suitable address is found.
func detectLANIP() string {
	ifaces, err := net.Interfaces()
	if err != nil {
		return "localhost"
	}

	for _, iface := range ifaces {
		// Skip loopback and down interfaces.
		if iface.Flags&net.FlagLoopback != 0 {
			continue
		}
		if iface.Flags&net.FlagUp == 0 {
			continue
		}

		addrs, err := iface.Addrs()
		if err != nil {
			continue
		}

		for _, addr := range addrs {
			var ip net.IP
			switch v := addr.(type) {
			case *net.IPNet:
				ip = v.IP
			case *net.IPAddr:
				ip = v.IP
			}

			// Only consider non-loopback IPv4 addresses.
			if ip == nil || ip.IsLoopback() {
				continue
			}
			if ip4 := ip.To4(); ip4 != nil {
				return ip4.String()
			}
		}
	}

	return "localhost"
}
