package tui

import (
	"fmt"
	"strings"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	tea "github.com/charmbracelet/bubbletea"
)

// SecurityReviewModel implements the pre-run security review screen.
// It displays the full image reference, warns about mutable tags and
// unauthenticated port exposure, and provides proceed/cancel controls.
type SecurityReviewModel struct {
	state      *app.AppState
	theme      Theme
	width      int
	height     int
	focused    int // 0 = proceed, 1 = cancel, 2 = pin tag (when latest)
	pinning    bool
	pinInput   string
	transition app.Transition
}

const (
	secFocusProceed = iota
	secFocusCancel
	secFocusPin
)

// NewSecurityReviewModel creates a new security review screen.
func NewSecurityReviewModel(state *app.AppState, theme Theme, width, height int) SecurityReviewModel {
	return SecurityReviewModel{
		state:      state,
		theme:      theme,
		width:      width,
		height:     height,
		focused:    secFocusProceed,
		transition: -1,
	}
}

// SetSize updates the terminal dimensions for layout.
func (m *SecurityReviewModel) SetSize(w, h int) {
	m.width = w
	m.height = h
}

// Init returns nil; no async work needed on entry.
func (m SecurityReviewModel) Init() tea.Cmd {
	return nil
}

// Transition returns the triggered transition, or -1 if none.
func (m SecurityReviewModel) Transition() app.Transition {
	return m.transition
}

// Update handles key input for the security review screen.
func (m SecurityReviewModel) Update(msg tea.Msg) (SecurityReviewModel, tea.Cmd) {
	switch msg := msg.(type) {
	case tea.KeyMsg:
		if m.pinning {
			return m.updatePinInput(msg)
		}
		return m.updateNavigation(msg)
	}
	return m, nil
}

// updatePinInput handles key events while the user is entering a pinned tag.
func (m SecurityReviewModel) updatePinInput(msg tea.KeyMsg) (SecurityReviewModel, tea.Cmd) {
	switch msg.String() {
	case "enter":
		if m.pinInput != "" {
			m.state.Config.ImageTag = m.pinInput
			m.pinning = false
			m.pinInput = ""
			m.focused = secFocusProceed
		}
	case "esc":
		m.pinning = false
		m.pinInput = ""
		m.focused = secFocusPin
	case "backspace":
		if len(m.pinInput) > 0 {
			m.pinInput = m.pinInput[:len(m.pinInput)-1]
		}
	default:
		if len(msg.String()) == 1 {
			m.pinInput += msg.String()
		}
	}
	return m, nil
}

// updateNavigation handles key events for the main control navigation.
func (m SecurityReviewModel) updateNavigation(msg tea.KeyMsg) (SecurityReviewModel, tea.Cmd) {
	maxFocus := secFocusCancel
	if m.isLatestTag() {
		maxFocus = secFocusPin
	}

	switch msg.String() {
	case "up", "k":
		if m.focused > 0 {
			m.focused--
		}
	case "down", "j":
		if m.focused < maxFocus {
			m.focused++
		}
	case "enter":
		switch m.focused {
		case secFocusProceed:
			m.transition = app.TransitionProceedPull
		case secFocusCancel:
			m.transition = app.TransitionSecurityCancel
		case secFocusPin:
			m.pinning = true
			m.pinInput = ""
		}
	}
	return m, nil
}

// View renders the security review screen.
func (m SecurityReviewModel) View() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("Security Review"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Display the full image reference.
	imageRef := domain.AssembleImageReference(m.state.Config.ImageTag)
	b.WriteString("  Image: ")
	b.WriteString(m.theme.SelectedItem.Render(imageRef))
	b.WriteByte('\n')
	b.WriteString(fmt.Sprintf("  Port:  %d -> 1881/tcp", m.state.Config.HostPort))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Warning: latest tag is mutable.
	if m.isLatestTag() {
		b.WriteString(m.renderWarningBlock(
			"Tag \"latest\" is mutable",
			"The image may change between pulls. Pin to a specific version",
			"for reproducible deployments.",
		))
		b.WriteByte('\n')
	}

	// Warning: no authentication on the exposed port.
	b.WriteString(m.renderWarningBlock(
		"No authentication",
		fmt.Sprintf("Port %d is exposed without built-in auth.", m.state.Config.HostPort),
		"Run this registry on a trusted network only.",
	))
	b.WriteByte('\n')

	// Pin input mode.
	if m.pinning {
		b.WriteString("  Enter tag to pin: ")
		b.WriteString(m.pinInput)
		b.WriteString("_")
		b.WriteByte('\n')
		b.WriteByte('\n')
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render("enter: confirm  esc: cancel"))
		b.WriteByte('\n')
		return b.String()
	}

	// Controls.
	b.WriteString(m.renderControls())
	b.WriteByte('\n')

	// Footer key hints.
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("up/down: select  enter: confirm  ctrl+c: quit"))
	b.WriteByte('\n')

	return b.String()
}

// isLatestTag returns true when the configured image tag is "latest".
func (m SecurityReviewModel) isLatestTag() bool {
	return m.state.Config.ImageTag == "latest"
}

// renderWarningBlock renders a warning with a title and description lines.
func (m SecurityReviewModel) renderWarningBlock(title string, lines ...string) string {
	var b strings.Builder
	warningLabel := m.theme.Error.Render("[!] " + title)
	b.WriteString("  ")
	b.WriteString(warningLabel)
	b.WriteByte('\n')
	for _, line := range lines {
		b.WriteString("      ")
		b.WriteString(line)
		b.WriteByte('\n')
	}
	return b.String()
}

// renderControls renders the proceed/cancel/pin controls with selection markers.
func (m SecurityReviewModel) renderControls() string {
	var b strings.Builder

	items := []struct {
		idx   int
		label string
	}{
		{secFocusProceed, "Proceed"},
		{secFocusCancel, "Cancel"},
	}
	if m.isLatestTag() {
		items = append(items, struct {
			idx   int
			label string
		}{secFocusPin, "Pin to a specific tag"})
	}

	for _, item := range items {
		prefix := m.theme.SelectionPrefix(m.focused == item.idx)
		if m.focused == item.idx {
			b.WriteString("  ")
			b.WriteString(prefix)
			b.WriteString(m.theme.SelectedItem.Render(item.label))
		} else {
			b.WriteString("  ")
			b.WriteString(prefix)
			b.WriteString(m.theme.Item.Render(item.label))
		}
		b.WriteByte('\n')
	}

	return b.String()
}
