package tui

import (
	"time"

	tea "github.com/charmbracelet/bubbletea"
	"github.com/charmbracelet/lipgloss"
	"github.com/muesli/termenv"
)

// TransitionPhase represents the current phase of a screen transition.
type TransitionPhase int

const (
	// TransitionPhaseDimming renders the old content with dimmed styling.
	TransitionPhaseDimming TransitionPhase = iota
	// TransitionPhaseShowing renders the new content normally.
	TransitionPhaseShowing
	// TransitionPhaseDone indicates the transition is complete.
	TransitionPhaseDone
)

// transitionDimDuration is how long the old content stays dimmed before
// the new content appears. Kept short for a snappy feel.
const transitionDimDuration = 80 * time.Millisecond

// transitionDimDoneMsg signals that the dimming phase has elapsed.
type transitionDimDoneMsg struct{}

// TransitionModel manages a brief fade effect between screen changes.
// When a screen change is triggered, it captures the old screen's rendered
// content, dims it for one phase, then shows the new content.
// Total transition time is under 200ms.
type TransitionModel struct {
	phase      TransitionPhase
	oldContent string
	dimStyle   lipgloss.Style
}

// NewTransitionModel creates a TransitionModel that will dim the given old
// content before yielding to the new screen. The dimStyle applies a faded
// foreground to the old content during the dimming phase.
func NewTransitionModel(oldContent string, theme Theme) TransitionModel {
	var dimStyle lipgloss.Style
	if theme.Profile == termenv.Ascii {
		// Ascii / no-color mode: just render plain (no color to dim).
		dimStyle = lipgloss.NewStyle()
	} else {
		dimStyle = lipgloss.NewStyle().Foreground(colorDim)
	}

	return TransitionModel{
		phase:      TransitionPhaseDimming,
		oldContent: oldContent,
		dimStyle:   dimStyle,
	}
}

// Init starts the dimming timer.
func (m TransitionModel) Init() tea.Cmd {
	return tea.Tick(transitionDimDuration, func(_ time.Time) tea.Msg {
		return transitionDimDoneMsg{}
	})
}

// Update handles transition timing messages.
func (m TransitionModel) Update(msg tea.Msg) (TransitionModel, tea.Cmd) {
	switch msg.(type) {
	case transitionDimDoneMsg:
		if m.phase == TransitionPhaseDimming {
			m.phase = TransitionPhaseShowing
			return m, nil
		}
	}
	return m, nil
}

// Phase returns the current transition phase.
func (m TransitionModel) Phase() TransitionPhase {
	return m.phase
}

// Done returns true when the transition is complete and the new content
// should be rendered by the parent.
func (m TransitionModel) Done() bool {
	return m.phase == TransitionPhaseShowing || m.phase == TransitionPhaseDone
}

// View renders the transition effect. During the dimming phase, it returns
// the old content with dimmed styling. Once done, it returns empty string
// (the parent should render the new screen directly).
func (m TransitionModel) View() string {
	switch m.phase {
	case TransitionPhaseDimming:
		return m.dimStyle.Render(m.oldContent)
	default:
		return ""
	}
}
