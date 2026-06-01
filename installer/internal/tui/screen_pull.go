package tui

import (
	"context"
	"fmt"
	"strings"
	"time"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	tea "github.com/charmbracelet/bubbletea"
	"github.com/charmbracelet/lipgloss"
)

// pullPhase tracks the current state of the pull progress screen.
type pullPhase int

const (
	phasePulling pullPhase = iota
	phasePullDone
	phasePullFailed
)

// pullProgressMsg wraps a PullProgress event received from the Docker pull stream.
type pullProgressMsg struct {
	progress domain.PullProgress
}

// pullStartedMsg carries the channel from which subsequent progress events are read.
type pullStartedMsg struct {
	ch  <-chan domain.PullProgress
	err error
}

// pullTickMsg is a periodic tick used to ensure at least one status update per second
// on limited terminals.
type pullTickMsg struct{}

// pullSpinnerTickMsg drives the aquatic spinner animation.
type pullSpinnerTickMsg struct{}

// pullAutoTransitionMsg fires after the typewriter "Done." completes to trigger
// the auto-transition to the next screen.
type pullAutoTransitionMsg struct{}

const (
	pullSpinnerFPS       = 150 * time.Millisecond
	pullDoneTransitDelay = 600 * time.Millisecond
)

// PullProgressModel implements the image pull progress screen.
// It drives a fish/aquatic spinner + a bracket-style progress bar from pullProgressMsg,
// falls back to textual status on limited terminals, shows the pulled reference
// on success, suppresses failure messaging while in progress (R6.6), and offers
// retry on failure.
type PullProgressModel struct {
	state  *app.AppState
	theme  Theme
	docker driver.DockerClient
	width  int
	height int

	phase      pullPhase
	fraction   float64
	status     string
	imageRef   string
	pullErr    error
	selected   int // 0 = retry, 1 = cancel
	transition app.Transition
	hasTransit bool

	// Aquatic spinner state.
	spinnerFrame int

	// Typewriter for the "Done." message on completion.
	typewriter TypewriterModel
	twStarted  bool

	// pullCh holds the active pull progress channel for re-issuing listen commands.
	pullCh <-chan domain.PullProgress

	// indeterminate is true when the pull has no quantifiable progress yet.
	indeterminate bool
	// lastUpdate tracks the last time a status was rendered (for >=1/sec fallback).
	lastUpdate time.Time
}

// NewPullProgressModel creates a PullProgressModel and starts the pull operation.
func NewPullProgressModel(
	state *app.AppState,
	theme Theme,
	docker driver.DockerClient,
	width, height int,
) PullProgressModel {
	imageRef := domain.AssembleImageReference(state.Config.ImageTag)

	return PullProgressModel{
		state:      state,
		theme:      theme,
		docker:     docker,
		width:      width,
		height:     height,
		phase:      phasePulling,
		imageRef:   imageRef,
		lastUpdate: time.Now(),
		transition: -1,
	}
}

// SetSize updates the terminal dimensions for layout.
func (m *PullProgressModel) SetSize(w, h int) {
	m.width = w
	m.height = h
}

// Init starts the spinner tick and the pull operation.
func (m PullProgressModel) Init() tea.Cmd {
	return tea.Batch(
		m.spinnerTickCmd(),
		m.startPullCmd(),
		m.tickCmd(),
	)
}

// Transition returns the pending screen transition, or -1 if none.
func (m PullProgressModel) Transition() app.Transition {
	if !m.hasTransit {
		return -1
	}
	return m.transition
}

// Update handles messages for the pull progress screen.
func (m PullProgressModel) Update(msg tea.Msg) (PullProgressModel, tea.Cmd) {
	switch msg := msg.(type) {
	case pullStartedMsg:
		return m.handlePullStarted(msg)

	case pullProgressMsg:
		return m.handleProgress(msg)

	case pullTickMsg:
		if m.phase == phasePulling {
			m.lastUpdate = time.Now()
			return m, m.tickCmd()
		}
		return m, nil

	case pullSpinnerTickMsg:
		if m.phase == phasePulling {
			m.spinnerFrame = (m.spinnerFrame + 1) % len(fishSpinnerFrames)
			return m, m.spinnerTickCmd()
		}
		return m, nil

	case TypewriterDoneMsg:
		if m.phase == phasePullDone && m.twStarted {
			return m, tea.Tick(pullDoneTransitDelay, func(_ time.Time) tea.Msg {
				return pullAutoTransitionMsg{}
			})
		}
		return m, nil

	case typewriterTickMsg:
		if m.phase == phasePullDone && m.twStarted {
			var cmd tea.Cmd
			m.typewriter, cmd = m.typewriter.Update(msg)
			return m, cmd
		}
		return m, nil

	case pullAutoTransitionMsg:
		if m.phase == phasePullDone {
			m.transition = app.TransitionPullOKPortFree
			m.hasTransit = true
		}
		return m, nil

	case tea.KeyMsg:
		return m.handleKey(msg)
	}

	return m, nil
}

func (m PullProgressModel) handlePullStarted(msg pullStartedMsg) (PullProgressModel, tea.Cmd) {
	if msg.err != nil {
		m.phase = phasePullFailed
		m.pullErr = msg.err
		m.selected = 0
		return m, nil
	}

	m.pullCh = msg.ch
	return m, m.listenCmd()
}

func (m PullProgressModel) handleProgress(msg pullProgressMsg) (PullProgressModel, tea.Cmd) {
	p := msg.progress

	if p.Status != "" {
		m.status = p.Status
	}
	m.indeterminate = p.Indeterminate
	if !p.Indeterminate {
		m.fraction = p.Fraction
	}
	m.lastUpdate = time.Now()

	if p.Done {
		if p.Err != nil {
			m.phase = phasePullFailed
			m.pullErr = p.Err
			m.selected = 0
		} else {
			m.phase = phasePullDone
			m.state.Config.ImageReference = m.imageRef
			m.typewriter = NewTypewriterModel("Done.", 0)
			m.twStarted = true
			return m, m.typewriter.Init()
		}
		m.pullCh = nil
		return m, nil
	}

	return m, m.listenCmd()
}

func (m PullProgressModel) handleKey(msg tea.KeyMsg) (PullProgressModel, tea.Cmd) {
	switch m.phase {
	case phasePullDone:
		if m.twStarted && !m.typewriter.Done() {
			var cmd tea.Cmd
			m.typewriter, cmd = m.typewriter.Update(msg)
			return m, cmd
		}
		if msg.String() == "enter" {
			m.transition = app.TransitionPullOKPortFree
			m.hasTransit = true
		}
		return m, nil

	case phasePullFailed:
		switch msg.String() {
		case "up", "k":
			if m.selected > 0 {
				m.selected--
			}
		case "down", "j":
			if m.selected < 1 {
				m.selected++
			}
		case "enter":
			if m.selected == 0 {
				m.phase = phasePulling
				m.fraction = 0
				m.status = ""
				m.pullErr = nil
				m.indeterminate = false
				m.pullCh = nil
				m.spinnerFrame = 0
				m.twStarted = false
				m.lastUpdate = time.Now()
				return m, tea.Batch(
					m.spinnerTickCmd(),
					m.startPullCmd(),
					m.tickCmd(),
				)
			}
			m.transition = app.TransitionPullFailed
			m.hasTransit = true
		}
		return m, nil
	}

	return m, nil
}

// View renders the pull progress screen.
func (m PullProgressModel) View() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("Pulling Image"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	switch m.phase {
	case phasePulling:
		b.WriteString(m.viewPulling())
	case phasePullDone:
		b.WriteString(m.viewDone())
	case phasePullFailed:
		b.WriteString(m.viewFailed())
	}

	return b.String()
}

// fishSpinnerFrames cycles through aquatic-themed frames: a swimming fish
// that glides back and forth with trailing bubbles.
var fishSpinnerFrames = []string{
	"  ><>  .  ",
	"  ><>   o ",
	"   ><>  . ",
	"    ><> o ",
	"   ><>  . ",
	"  ><>   o ",
	"  ><>  .  ",
	" ><>  o   ",
}

// viewPulling renders the in-progress pull view.
// R6.6: failure messaging is suppressed while in progress.
func (m PullProgressModel) viewPulling() string {
	var b strings.Builder

	// Image reference being pulled.
	b.WriteString("  Pulling ")
	b.WriteString(m.theme.SelectedItem.Render(m.imageRef))
	b.WriteByte('\n')
	b.WriteByte('\n')

	isLimited := m.state.LayoutTier == domain.LayoutReduced || m.width < 50

	// Aquatic spinner frame.
	frame := fishSpinnerFrames[m.spinnerFrame%len(fishSpinnerFrames)]

	if isLimited {
		// Textual fallback for limited terminals (R6.3).
		b.WriteString("  ")
		b.WriteString(m.theme.Banner.Render(frame))
		b.WriteByte('\n')
		b.WriteString("  ")
		if m.status != "" {
			b.WriteString(m.status)
		} else {
			b.WriteString("Downloading...")
		}
		if !m.indeterminate {
			b.WriteString(fmt.Sprintf(" (%d%%)", int(m.fraction*100)))
		}
		b.WriteByte('\n')
	} else {
		// Fish spinner on its own line for visual breathing room.
		b.WriteString("  ")
		b.WriteString(m.theme.Banner.Render(frame))
		b.WriteByte('\n')
		b.WriteByte('\n')

		// Bracket-style progress bar.
		if m.indeterminate {
			// Indeterminate: show a pulsing placeholder bar.
			b.WriteString("  ")
			b.WriteString(m.renderIndeterminateBar(30))
			b.WriteByte('\n')
		} else {
			b.WriteString("  ")
			b.WriteString(m.renderProgressBar(m.fraction, 30))
			b.WriteByte('\n')
		}

		b.WriteByte('\n')

		// Status line below the bar showing what Docker is doing.
		b.WriteString("  ")
		if m.status != "" {
			b.WriteString(m.theme.KeyHint.Render(m.status))
		} else {
			b.WriteString(m.theme.KeyHint.Render("Connecting to registry..."))
		}
		b.WriteByte('\n')
	}

	b.WriteByte('\n')

	// Wave separator before footer.
	sepWidth := m.separatorWidth()
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Contextual tooltip: pulling from Docker Hub.
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("pulling image from Docker Hub..."))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Footer with key hints and fish motif.
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("ctrl+c: quit"))
	b.WriteString("   ")
	b.WriteString(m.theme.KeyHint.Render(Fish))
	b.WriteByte('\n')

	return b.String()
}

// renderProgressBar renders a bracket-enclosed block progress bar.
// Format: [████░░░░░░] 42%
func (m PullProgressModel) renderProgressBar(fraction float64, barWidth int) string {
	if barWidth < 4 {
		barWidth = 4
	}

	filled := int(fraction * float64(barWidth))
	if filled > barWidth {
		filled = barWidth
	}
	if filled < 0 {
		filled = 0
	}

	empty := barWidth - filled
	pct := int(fraction * 100)

	filledStr := strings.Repeat("\u2588", filled)
	emptyStr := strings.Repeat("\u2591", empty)

	// Apply theme colors to the bar segments.
	if m.theme.Profile != 0 {
		filledStyle := lipgloss.NewStyle().Foreground(colorRunning)
		emptyStyle := lipgloss.NewStyle().Foreground(colorDim)
		return fmt.Sprintf("[%s%s] %3d%%",
			filledStyle.Render(filledStr),
			emptyStyle.Render(emptyStr),
			pct)
	}

	return fmt.Sprintf("[%s%s] %3d%%", filledStr, emptyStr, pct)
}

// renderIndeterminateBar renders a pulsing indeterminate progress bar.
// The pulse position cycles based on the spinner frame.
func (m PullProgressModel) renderIndeterminateBar(barWidth int) string {
	if barWidth < 4 {
		barWidth = 4
	}

	// Create a sliding highlight effect.
	pulseWidth := 4
	pos := (m.spinnerFrame * 2) % (barWidth + pulseWidth)

	var bar strings.Builder
	bar.WriteByte('[')
	for i := 0; i < barWidth; i++ {
		if i >= pos-pulseWidth && i < pos {
			bar.WriteRune('\u2588')
		} else {
			bar.WriteRune('\u2591')
		}
	}
	bar.WriteByte(']')

	if m.theme.Profile != 0 {
		return lipgloss.NewStyle().Foreground(colorDim).Render(bar.String()) + "  ..."
	}
	return bar.String() + "  ..."
}

// viewDone renders the successful pull completion view (R6.4).
// Shows the completed bar, the image reference, and a typewriter "Done."
// before auto-transitioning.
func (m PullProgressModel) viewDone() string {
	var b strings.Builder

	// Image reference that was pulled.
	b.WriteString("  Pulled ")
	b.WriteString(m.theme.SelectedItem.Render(m.imageRef))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Completed progress bar at 100%.
	b.WriteString("  ")
	b.WriteString(m.renderProgressBar(1.0, 30))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Wave separator.
	sepWidth := m.separatorWidth()
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Typewriter "Done." effect.
	b.WriteString("  ")
	if m.twStarted {
		b.WriteString(m.theme.Title.Render(m.typewriter.View()))
	}
	b.WriteByte('\n')

	// Show skip hint while typewriter is animating.
	if m.twStarted && !m.typewriter.Done() {
		b.WriteByte('\n')
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render("enter: skip"))
		b.WriteByte('\n')
	}

	return b.String()
}

// viewFailed renders the pull failure view with retry/cancel controls (R6.5).
func (m PullProgressModel) viewFailed() string {
	var b strings.Builder

	// Image reference that failed.
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(m.imageRef))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Friendly error summary.
	errMsg := "Pull failed"
	var suggestions []string
	if m.pullErr != nil {
		friendly := domain.ToFriendlyError(m.pullErr)
		errMsg = friendly.Summary
		suggestions = friendly.Suggestions
	}
	b.WriteString("  ")
	b.WriteString(m.theme.Error.Render(errMsg))
	b.WriteByte('\n')

	// Show suggestions if available.
	if len(suggestions) > 0 {
		b.WriteByte('\n')
		for _, s := range suggestions {
			b.WriteString("    ")
			b.WriteString(m.theme.KeyHint.Render("- " + s))
			b.WriteByte('\n')
		}
	}

	b.WriteByte('\n')

	// Wave separator before actions.
	sepWidth := m.separatorWidth()
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Retry / Cancel controls.
	items := []string{"Retry", "Cancel"}
	for i, item := range items {
		prefix := m.theme.SelectionPrefix(i == m.selected)
		b.WriteString("  ")
		if i == m.selected {
			b.WriteString(m.theme.SelectedItem.Render(prefix + item))
		} else {
			b.WriteString(m.theme.Item.Render(prefix + item))
		}
		b.WriteByte('\n')
	}

	b.WriteByte('\n')

	// Footer with key hints and fish motif.
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("up/down: select   enter: confirm   ctrl+c: quit"))
	b.WriteString("   ")
	b.WriteString(m.theme.KeyHint.Render(Fish))
	b.WriteByte('\n')

	return b.String()
}

// separatorWidth returns the width for wave separators, adapting to terminal size.
func (m PullProgressModel) separatorWidth() int {
	sepWidth := 40
	if m.width > 0 && m.width-8 < sepWidth {
		sepWidth = m.width - 8
	}
	if sepWidth < 10 {
		sepWidth = 10
	}
	return sepWidth
}

// startPullCmd returns a tea.Cmd that initiates the Docker pull and returns
// a pullStartedMsg with the progress channel.
func (m PullProgressModel) startPullCmd() tea.Cmd {
	docker := m.docker
	imageRef := m.imageRef
	return func() tea.Msg {
		ctx := context.Background()
		ch, err := docker.Pull(ctx, imageRef)
		return pullStartedMsg{ch: ch, err: err}
	}
}

// listenCmd returns a tea.Cmd that reads the next event from the pull channel.
func (m PullProgressModel) listenCmd() tea.Cmd {
	ch := m.pullCh
	if ch == nil {
		return nil
	}
	return func() tea.Msg {
		p, ok := <-ch
		if !ok {
			return pullProgressMsg{progress: domain.PullProgress{Done: true}}
		}
		return pullProgressMsg{progress: p}
	}
}

// tickCmd returns a tea.Cmd that fires a pullTickMsg after 1 second.
func (m PullProgressModel) tickCmd() tea.Cmd {
	return tea.Tick(time.Second, func(_ time.Time) tea.Msg {
		return pullTickMsg{}
	})
}

// spinnerTickCmd returns a tea.Cmd that fires a pullSpinnerTickMsg for the
// aquatic spinner animation.
func (m PullProgressModel) spinnerTickCmd() tea.Cmd {
	return tea.Tick(pullSpinnerFPS, func(_ time.Time) tea.Msg {
		return pullSpinnerTickMsg{}
	})
}
