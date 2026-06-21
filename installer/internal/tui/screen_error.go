package tui

import (
	"fmt"
	"strings"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"github.com/charmbracelet/bubbles/viewport"
	tea "github.com/charmbracelet/bubbletea"
)

// ErrorModel implements the error screen. It renders Summary + Suggestions
// by default, hides raw Detail behind a reveal toggle (shown in a viewport),
// and provides retry/cancel controls for recoverable failures.
// The error summary is displayed with a typewriter effect.
type ErrorModel struct {
	theme       Theme
	friendlyErr domain.FriendlyError
	width       int
	height      int
	showDetail  bool
	detail      viewport.Model
	transition  app.Transition
	typewriter  TypewriterModel
	twDone      bool
}

// NewErrorModel creates an error screen for the given FriendlyError.
func NewErrorModel(theme Theme, fe domain.FriendlyError, width, height int) ErrorModel {
	vp := viewport.New(width-4, detailViewportHeight(height))
	vp.SetContent(fe.Detail)

	return ErrorModel{
		theme:       theme,
		friendlyErr: fe,
		width:       width,
		height:      height,
		detail:      vp,
		transition:  -1,
		typewriter:  NewTypewriterModel(fe.Summary, 0),
	}
}

// detailViewportHeight computes the viewport height for the detail pane,
// reserving space for the summary, suggestions, and controls.
func detailViewportHeight(termHeight int) int {
	// Reserve lines for: title(1) + blank(1) + summary(1) + blank(1)
	// + suggestions header(1) + max suggestions(4) + blank(1)
	// + detail header(1) + blank(1) + footer(1) = ~12 lines overhead
	h := termHeight - 12
	if h < 3 {
		h = 3
	}
	return h
}

// SetSize updates the terminal dimensions for layout.
func (m *ErrorModel) SetSize(w, h int) {
	m.width = w
	m.height = h
	m.detail.Width = w - 4
	m.detail.Height = detailViewportHeight(h)
}

// Init starts the typewriter animation for the error summary.
func (m ErrorModel) Init() tea.Cmd {
	return m.typewriter.Init()
}

// Transition returns the pending screen transition, or -1 if none.
func (m ErrorModel) Transition() app.Transition {
	return m.transition
}

// Update handles key input for the error screen.
func (m ErrorModel) Update(msg tea.Msg) (ErrorModel, tea.Cmd) {
	// Forward typewriter ticks while animating.
	if !m.twDone {
		switch msg.(type) {
		case typewriterTickMsg:
			var cmd tea.Cmd
			m.typewriter, cmd = m.typewriter.Update(msg)
			if m.typewriter.Done() {
				m.twDone = true
			}
			return m, cmd
		case TypewriterDoneMsg:
			m.twDone = true
			return m, nil
		case tea.KeyMsg:
			// Any keypress completes the typewriter instantly.
			var cmd tea.Cmd
			m.typewriter, cmd = m.typewriter.Update(msg)
			m.twDone = true
			return m, cmd
		}
		return m, nil
	}

	switch msg := msg.(type) {
	case tea.KeyMsg:
		key := msg.String()

		if m.showDetail {
			// In detail view: scroll or return.
			switch key {
			case "esc", "backspace":
				m.showDetail = false
				return m, nil
			default:
				var cmd tea.Cmd
				m.detail, cmd = m.detail.Update(msg)
				return m, cmd
			}
		}

		// Default view (summary + suggestions).
		switch key {
		case "d":
			if m.friendlyErr.Detail != "" {
				m.showDetail = true
			}
			return m, nil
		case "r":
			if m.friendlyErr.Recoverable {
				m.transition = app.TransitionErrorReturn
			}
			return m, nil
		case "c", "esc", "backspace":
			m.transition = app.TransitionErrorReturn
			return m, nil
		}
	}

	return m, nil
}

// View renders the error screen.
func (m ErrorModel) View() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("Error"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Summary (typewriter effect)
	b.WriteString("  ")
	b.WriteString(m.theme.Error.Render(m.typewriter.View()))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Only show the rest once the typewriter is done.
	if !m.twDone {
		b.WriteByte('\n')
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render("enter: skip"))
		b.WriteByte('\n')
		return b.String()
	}

	// Suggestions
	if len(m.friendlyErr.Suggestions) > 0 {
		b.WriteString("  Suggestions:\n")
		for _, s := range m.friendlyErr.Suggestions {
			b.WriteString(fmt.Sprintf("    - %s\n", s))
		}
		b.WriteByte('\n')
	}

	if m.showDetail {
		// Detail viewport
		b.WriteString("  Detail:\n")
		b.WriteString(m.renderDetailViewport())
		b.WriteByte('\n')
		b.WriteByte('\n')
		// Footer: return control
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render("[esc] back  [up/down] scroll"))
		b.WriteByte('\n')
	} else {
		// Controls
		var controls []string
		if m.friendlyErr.Detail != "" {
			controls = append(controls, "[d] details")
		}
		if m.friendlyErr.Recoverable {
			controls = append(controls, "[r] retry")
		}
		controls = append(controls, "[c] cancel")

		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render(strings.Join(controls, "  ")))
		b.WriteByte('\n')
	}

	return b.String()
}

// renderDetailViewport renders the viewport content with left padding.
func (m ErrorModel) renderDetailViewport() string {
	content := m.detail.View()
	lines := strings.Split(content, "\n")
	var b strings.Builder
	for i, line := range lines {
		b.WriteString("    ")
		b.WriteString(line)
		if i < len(lines)-1 {
			b.WriteByte('\n')
		}
	}
	return b.String()
}
