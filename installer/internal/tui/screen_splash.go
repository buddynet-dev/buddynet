package tui

import (
	"strings"
	"time"

	"buddynet.dev/installer/internal/app"
	tea "github.com/charmbracelet/bubbletea"
)

// splashDoneMsg is emitted when the splash display timer expires.
type splashDoneMsg struct{}

// SplashModel implements the splash screen: renders the ASCII banner inside
// a themed border and auto-transitions to ScreenDockerCheck after a brief delay.
type SplashModel struct {
	theme  Theme
	width  int
	height int
	done   bool
}

// splashDelay is the duration the splash screen is displayed before transitioning.
const splashDelay = 2 * time.Second

// NewSplashModel creates a new splash screen model.
func NewSplashModel(theme Theme, width, height int) SplashModel {
	return SplashModel{
		theme:  theme,
		width:  width,
		height: height,
	}
}

// SetSize updates the terminal dimensions for layout.
func (m *SplashModel) SetSize(w, h int) {
	m.width = w
	m.height = h
}

// Init starts the splash timer.
func (m SplashModel) Init() tea.Cmd {
	return tea.Tick(splashDelay, func(_ time.Time) tea.Msg {
		return splashDoneMsg{}
	})
}

// Transition returns the screen transition triggered by the splash, or -1 if none.
func (m SplashModel) Transition() app.Transition {
	if m.done {
		return app.TransitionSplashDone
	}
	return -1
}

// Update handles messages for the splash screen.
func (m SplashModel) Update(msg tea.Msg) (SplashModel, tea.Cmd) {
	switch msg.(type) {
	case splashDoneMsg:
		m.done = true
	}
	return m, nil
}

// View renders the splash screen with the ASCII banner.
func (m SplashModel) View() string {
	bannerText := m.theme.RenderBanner()

	// Simple layout: banner + footer.
	var b strings.Builder
	b.WriteByte('\n')
	b.WriteString(bannerText)
	b.WriteString("\n\n")
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("ctrl+c: quit"))
	b.WriteByte('\n')

	return b.String()
}
