package tui

import (
	"time"

	tea "github.com/charmbracelet/bubbletea"
)

// DefaultTypewriterDelay is the default interval between revealing characters.
const DefaultTypewriterDelay = 30 * time.Millisecond

// TypewriterDoneMsg is emitted when the full text has been revealed
// (either by completing the animation or by a keypress skip).
type TypewriterDoneMsg struct{}

// typewriterTickMsg is the internal tick that reveals the next character.
type typewriterTickMsg struct{}

// TypewriterModel renders text character-by-character with a configurable delay.
// It follows the Bubbletea component pattern (Init/Update/View).
// Any keypress completes the text instantly (skips the animation).
type TypewriterModel struct {
	text     string
	revealed int
	delay    time.Duration
	done     bool
}

// NewTypewriterModel creates a TypewriterModel that will reveal the given text
// one character at a time with the specified delay between characters.
// Pass 0 for delay to use DefaultTypewriterDelay.
func NewTypewriterModel(text string, delay time.Duration) TypewriterModel {
	if delay <= 0 {
		delay = DefaultTypewriterDelay
	}
	return TypewriterModel{
		text:  text,
		delay: delay,
	}
}

// Init starts the typewriter tick sequence.
func (m TypewriterModel) Init() tea.Cmd {
	if len(m.text) == 0 {
		m.done = true
		return func() tea.Msg { return TypewriterDoneMsg{} }
	}
	return tea.Tick(m.delay, func(_ time.Time) tea.Msg {
		return typewriterTickMsg{}
	})
}

// Update handles tick and key messages.
func (m TypewriterModel) Update(msg tea.Msg) (TypewriterModel, tea.Cmd) {
	if m.done {
		return m, nil
	}

	switch msg.(type) {
	case tea.KeyMsg:
		// Any keypress completes the text instantly.
		m.revealed = len([]rune(m.text))
		m.done = true
		return m, func() tea.Msg { return TypewriterDoneMsg{} }

	case typewriterTickMsg:
		runes := []rune(m.text)
		m.revealed++
		if m.revealed >= len(runes) {
			m.revealed = len(runes)
			m.done = true
			return m, func() tea.Msg { return TypewriterDoneMsg{} }
		}
		return m, tea.Tick(m.delay, func(_ time.Time) tea.Msg {
			return typewriterTickMsg{}
		})
	}

	return m, nil
}

// View returns the currently revealed portion of the text.
func (m TypewriterModel) View() string {
	runes := []rune(m.text)
	if m.revealed >= len(runes) {
		return m.text
	}
	return string(runes[:m.revealed])
}

// Done returns true when the full text has been revealed.
func (m TypewriterModel) Done() bool {
	return m.done
}
