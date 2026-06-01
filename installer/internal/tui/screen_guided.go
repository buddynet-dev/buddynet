package tui

import (
	"fmt"
	"strings"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	tea "github.com/charmbracelet/bubbletea"
	"github.com/charmbracelet/lipgloss"
)

// guidedMenuItem identifies a selectable item on the guided install screen.
type guidedMenuItem int

const (
	guidedItemInstall guidedMenuItem = iota
	guidedItemAdvanced
)

// guidedIntroText is the friendly summary shown with a typewriter effect.
const guidedIntroText = "We'll set up the BuddyNet registry on this machine."

// GuidedInstallModel implements the Standard_Mode install screen.
// It applies documented defaults (port 1881, staleness 1500ms) without
// prompting and uses plain-language labels only. The user can confirm
// the install or open Advanced Settings before confirming.
type GuidedInstallModel struct {
	state      *app.AppState
	theme      Theme
	width      int
	height     int
	selected   guidedMenuItem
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
		selected:   guidedItemInstall,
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
		case "up", "k":
			if m.selected > guidedItemInstall {
				m.selected--
			}
		case "down", "j":
			if m.selected < guidedItemAdvanced {
				m.selected++
			}
		case "enter":
			m.done = true
			switch m.selected {
			case guidedItemInstall:
				m.transition = app.TransitionConfirmInstall
			case guidedItemAdvanced:
				m.transition = app.TransitionOpenAdvanced
			}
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

// View renders the guided install screen with a typewriter intro,
// card-style defaults summary, and prominent action buttons.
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

	// Wave separator between intro and card.
	sepWidth := m.cardWidth() - 4
	if sepWidth < 20 {
		sepWidth = 20
	}
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Card-style defaults panel.
	b.WriteString(m.renderDefaultsCard())
	b.WriteByte('\n')

	// Wave separator between card and actions.
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Action buttons with clear visual hierarchy.
	b.WriteString(m.renderActions())

	// Footer key hints with fish motif.
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("up/down: select   enter: confirm   esc: back"))
	b.WriteString("   ")
	b.WriteString(m.theme.KeyHint.Render(Fish))
	b.WriteByte('\n')

	return b.String()
}

// cardWidth computes the width for the defaults card.
func (m GuidedInstallModel) cardWidth() int {
	cardWidth := 52
	if m.width > 0 && m.width-8 < cardWidth {
		cardWidth = m.width - 8
	}
	if cardWidth < 40 {
		cardWidth = 40
	}
	return cardWidth
}

// renderDefaultsCard renders the configuration defaults in a bordered card
// with a title header and generous spacing.
func (m GuidedInstallModel) renderDefaultsCard() string {
	var b strings.Builder

	// Card content: key-value pairs with generous spacing.
	entries := []struct {
		label string
		value string
	}{
		{"Port", fmt.Sprintf("%d", m.state.Config.HostPort)},
		{"Node timeout", fmt.Sprintf("%d ms", m.state.Config.StalenessMs)},
		{"Image", domain.AssembleImageReference(m.state.Config.ImageTag)},
		{"Restart policy", m.state.Config.RestartPolicy},
	}

	cardWidth := m.cardWidth()
	innerWidth := cardWidth - 4 // 2 for border chars, 2 for inner padding

	// Find the longest label for alignment.
	maxLabel := 0
	for _, e := range entries {
		if len(e.label) > maxLabel {
			maxLabel = len(e.label)
		}
	}

	// Card title embedded in the top border.
	cardTitle := " Configuration "
	titleLen := len(cardTitle)
	dashesBeforeTitle := 2
	dashesAfterTitle := innerWidth - dashesBeforeTitle - titleLen
	if dashesAfterTitle < 0 {
		dashesAfterTitle = 0
	}
	topBorder := "  ┌" + strings.Repeat("─", dashesBeforeTitle) + cardTitle + strings.Repeat("─", dashesAfterTitle) + "┐"
	bottomBorder := "  └" + strings.Repeat("─", innerWidth) + "┘"

	b.WriteString(m.theme.Border.Render(topBorder))
	b.WriteByte('\n')

	// Top padding inside card.
	emptyLine := strings.Repeat(" ", innerWidth)
	b.WriteString(m.theme.Border.Render("  │"))
	b.WriteString(emptyLine)
	b.WriteString(m.theme.Border.Render("│"))
	b.WriteByte('\n')

	// Render each entry as a key-value row.
	for _, e := range entries {
		padding := strings.Repeat(" ", maxLabel-len(e.label))
		label := e.label + padding
		separator := "  :  "
		line := "  " + label + separator + e.value

		visible := lipgloss.Width(line)
		if visible < innerWidth {
			line = line + strings.Repeat(" ", innerWidth-visible)
		}

		b.WriteString(m.theme.Border.Render("  │"))
		// Render label in dim, value in normal.
		labelPart := "  " + m.theme.KeyHint.Render(label+separator)
		valuePart := m.theme.Item.Render(e.value)
		combined := labelPart + valuePart
		combinedWidth := lipgloss.Width(combined)
		if combinedWidth < innerWidth {
			combined = combined + strings.Repeat(" ", innerWidth-combinedWidth)
		}
		b.WriteString(combined)
		b.WriteString(m.theme.Border.Render("│"))
		b.WriteByte('\n')
	}

	// Bottom padding inside card.
	b.WriteString(m.theme.Border.Render("  │"))
	b.WriteString(emptyLine)
	b.WriteString(m.theme.Border.Render("│"))
	b.WriteByte('\n')

	b.WriteString(m.theme.Border.Render(bottomBorder))
	b.WriteByte('\n')

	return b.String()
}

// renderActions renders the two action items with visual hierarchy:
// "Confirm and install" is prominent with a bracketed highlight,
// "Advanced settings" is secondary/dimmer.
func (m GuidedInstallModel) renderActions() string {
	var b strings.Builder

	// Confirm and install: prominent styling with brackets to make it stand out.
	confirmPrefix := m.theme.SelectionPrefix(m.selected == guidedItemInstall)
	confirmLabel := "Confirm and install"
	if m.selected == guidedItemInstall {
		b.WriteString("  " + confirmPrefix + m.theme.SelectedItem.Render("[ "+confirmLabel+" ]"))
	} else {
		b.WriteString("  " + confirmPrefix + m.theme.Item.Render("[ "+confirmLabel+" ]"))
	}
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Advanced settings: secondary/dimmer styling, no brackets.
	advPrefix := m.theme.SelectionPrefix(m.selected == guidedItemAdvanced)
	advLabel := "Advanced settings"
	if m.selected == guidedItemAdvanced {
		b.WriteString("  " + advPrefix + m.theme.SelectedItem.Render(advLabel))
	} else {
		b.WriteString("  " + advPrefix + m.theme.KeyHint.Render(advLabel))
	}
	b.WriteByte('\n')
	b.WriteByte('\n')

	return b.String()
}
