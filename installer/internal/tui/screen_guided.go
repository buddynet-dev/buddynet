package tui

import (
	"strings"

	"buddynet.dev/installer/internal/app"
	tea "github.com/charmbracelet/bubbletea"
)

// guidedIntroText is the friendly summary shown with a typewriter effect.
const guidedIntroText = "We'll set up the BuddyNet registry on this machine."

// GuidedInstallModel implements the Standard_Mode install screen.
// It applies documented defaults (port 1881, staleness 1500ms) without
// prompting and uses plain-language labels only.
type GuidedInstallModel struct {
	state      *app.AppState
	theme      Theme
	width      int
	height     int
	done       bool
	transition app.Transition
	typewriter TypewriterModel
	introDone  bool
}

// NewGuidedInstallModel creates a guided install screen model.
func NewGuidedInstallModel(state *app.AppState, theme Theme, width, height int) GuidedInstallModel {
	return GuidedInstallModel{
		state:      state,
		theme:      theme,
		width:      width,
		height:     height,
		typewriter: NewTypewriterModel(guidedIntroText, 0),
	}
}

// SetSize updates the terminal dimensions for layout.
func (m *GuidedInstallModel) SetSize(w, h int) {
	m.width = w
	m.height = h
}

// Init starts the typewriter animation for the intro text.
func (m GuidedInstallModel) Init() tea.Cmd {
	return m.typewriter.Init()
}

// Transition returns the triggered transition, or -1 if none.
func (m GuidedInstallModel) Transition() app.Transition {
	if m.done {
		return m.transition
	}
	return -1
}

// Update handles key input for navigation and selection.
func (m GuidedInstallModel) Update(msg tea.Msg) (GuidedInstallModel, tea.Cmd) {
	// While the typewriter is running, delegate to it first.
	if !m.introDone {
		switch msg.(type) {
		case typewriterTickMsg:
			var cmd tea.Cmd
			m.typewriter, cmd = m.typewriter.Update(msg)
			if m.typewriter.Done() {
				m.introDone = true
			}
			return m, cmd
		case tea.KeyMsg:
			// Any keypress during typewriter: complete it instantly,
			// but don't process the key as navigation.
			var cmd tea.Cmd
			m.typewriter, cmd = m.typewriter.Update(msg)
			m.introDone = true
			return m, cmd
		}
		return m, nil
	}

	switch msg := msg.(type) {
	case tea.KeyMsg:
		switch msg.String() {
		case "enter":
			m.done = true
			m.transition = app.TransitionConfirmInstall
			return m, func() tea.Msg {
				return screenTransitionMsg{transition: m.transition}
			}
		case "q", "esc":
			m.done = true
			m.transition = app.TransitionGuidedBack
			return m, func() tea.Msg {
				return screenTransitionMsg{transition: m.transition}
			}
		case "backspace":
			m.done = true
			m.transition = app.TransitionGuidedBack
			return m, func() tea.Msg {
				return screenTransitionMsg{transition: m.transition}
			}
		}
	}
	return m, nil
}

// View renders the guided install screen: a typewriter intro followed by a
// single confirm action. There's nothing here to configure — the registry
// always uses its documented defaults — so this is a plain confirmation,
// not a settings form.
func (m GuidedInstallModel) View() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("Install Registry"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Typewriter intro text.
	b.WriteString("  ")
	b.WriteString(m.typewriter.View())
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Only show the rest of the UI once the typewriter is done (or skipped).
	if !m.introDone {
		return b.String()
	}

	sepWidth := 44
	if m.width > 0 && m.width-4 < sepWidth {
		sepWidth = m.width - 4
	}
	if sepWidth < 20 {
		sepWidth = 20
	}
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Action buttons with clear visual hierarchy.
	b.WriteString(m.renderActions())

	// Footer key hints with fish motif.
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("enter: confirm   esc: back"))
	b.WriteString("   ")
	b.WriteString(m.theme.KeyHint.Render(Fish))
	b.WriteByte('\n')

	return b.String()
}

// renderActions renders the "Confirm and install" action button, prominent
// with a bracketed highlight.
func (m GuidedInstallModel) renderActions() string {
	var b strings.Builder

	confirmPrefix := m.theme.SelectionPrefix(true)
	b.WriteString("  " + confirmPrefix + m.theme.SelectedItem.Render("[ Confirm and install ]"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	return b.String()
}
