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
)

// updatePhase tracks the current state of the update flow.
type updatePhase int

const (
	updatePhasePulling updatePhase = iota
	updatePhaseStopping
	updatePhaseRemoving
	updatePhaseCreating
	updatePhaseDone
	updatePhasePullFailed
	updatePhaseFailedAfterRemoval
)

// Messages for the update flow.

type updatePullStartedMsg struct {
	ch  <-chan domain.PullProgress
	err error
}

type updatePullProgressMsg struct {
	progress domain.PullProgress
}

type updateStopDoneMsg struct {
	err error
}

type updateRemoveDoneMsg struct {
	err error
}

type updateCreateDoneMsg struct {
	err error
}

type updateRecreateDoneMsg struct {
	err error
}

type updateSpinnerTickMsg struct{}
type updatePullTickMsg struct{}

const (
	updateSpinnerFPS    = 150 * time.Millisecond
	updateStopTimeout   = 30 * time.Second
	updateRemoveTimeout = 30 * time.Second
	updateCreateTimeout = 60 * time.Second
)

// UpdateModel implements the update flow screen.
// Steps: resolve tag -> pull new image -> stop old -> record old ref -> remove old -> create new.
type UpdateModel struct {
	state       *app.AppState
	theme       Theme
	docker      driver.DockerClient
	configStore driver.ConfigStore
	width       int
	height      int

	phase      updatePhase
	transition app.Transition
	hasTransit bool

	// Tag resolution.
	userTag     string // user-provided tag override (empty = use config)
	resolvedTag string
	newImageRef string
	oldImageRef string

	// Pull progress state.
	fraction      float64
	status        string
	indeterminate bool
	pullCh        <-chan domain.PullProgress
	pullErr       error

	// Post-pull failure state.
	postRemovalErr error

	// Spinner and UI state.
	spinnerFrame int
	selected     int // 0 = first option, 1 = second option
	lastUpdate   time.Time
}

// NewUpdateModel creates an UpdateModel and initiates the update flow.
func NewUpdateModel(
	state *app.AppState,
	theme Theme,
	docker driver.DockerClient,
	configStore driver.ConfigStore,
	width, height int,
	userTag string,
) UpdateModel {
	resolvedTag := domain.ResolveTag(userTag, state.Config.ImageTag)
	newImageRef := domain.AssembleImageReference(resolvedTag)

	// Record the old image ref from the config before we start.
	oldImageRef := state.Config.ImageReference
	if oldImageRef == "" {
		oldImageRef = domain.AssembleImageReference(state.Config.ImageTag)
	}

	return UpdateModel{
		state:       state,
		theme:       theme,
		docker:      docker,
		configStore: configStore,
		width:       width,
		height:      height,
		phase:       updatePhasePulling,
		transition:  -1,
		userTag:     userTag,
		resolvedTag: resolvedTag,
		newImageRef: newImageRef,
		oldImageRef: oldImageRef,
		lastUpdate:  time.Now(),
	}
}

// SetSize updates the terminal dimensions for layout.
func (m *UpdateModel) SetSize(w, h int) {
	m.width = w
	m.height = h
}

// Init starts the pull operation and spinner.
func (m UpdateModel) Init() tea.Cmd {
	return tea.Batch(
		m.spinnerTickCmd(),
		m.startPullCmd(),
		m.pullTickCmd(),
	)
}

// Transition returns the pending screen transition, or -1 if none.
func (m UpdateModel) Transition() app.Transition {
	if !m.hasTransit {
		return -1
	}
	return m.transition
}

// Update handles messages for the update screen.
func (m UpdateModel) Update(msg tea.Msg) (UpdateModel, tea.Cmd) {
	switch msg := msg.(type) {
	case updatePullStartedMsg:
		return m.handlePullStarted(msg)

	case updatePullProgressMsg:
		return m.handlePullProgress(msg)

	case updatePullTickMsg:
		if m.phase == updatePhasePulling {
			m.lastUpdate = time.Now()
			return m, m.pullTickCmd()
		}
		return m, nil

	case updateSpinnerTickMsg:
		if m.phase == updatePhasePulling || m.phase == updatePhaseStopping ||
			m.phase == updatePhaseRemoving || m.phase == updatePhaseCreating {
			m.spinnerFrame = (m.spinnerFrame + 1) % len(fishSpinnerFrames)
			return m, m.spinnerTickCmd()
		}
		return m, nil

	case updateStopDoneMsg:
		return m.handleStopDone(msg)

	case updateRemoveDoneMsg:
		return m.handleRemoveDone(msg)

	case updateCreateDoneMsg:
		return m.handleCreateDone(msg)

	case updateRecreateDoneMsg:
		return m.handleRecreateDone(msg)

	case tea.KeyMsg:
		return m.handleKey(msg)
	}

	return m, nil
}

func (m UpdateModel) handlePullStarted(msg updatePullStartedMsg) (UpdateModel, tea.Cmd) {
	if msg.err != nil {
		// Pull failed to start: leave existing container untouched.
		m.phase = updatePhasePullFailed
		m.pullErr = msg.err
		m.selected = 0
		return m, nil
	}
	m.pullCh = msg.ch
	return m, m.listenPullCmd()
}

func (m UpdateModel) handlePullProgress(msg updatePullProgressMsg) (UpdateModel, tea.Cmd) {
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
			// Pull failed: leave existing container untouched.
			m.phase = updatePhasePullFailed
			m.pullErr = p.Err
			m.selected = 0
			m.pullCh = nil
			return m, nil
		}
		// Pull succeeded: proceed to stop the old container.
		m.phase = updatePhaseStopping
		m.pullCh = nil
		return m, m.stopContainerCmd()
	}

	return m, m.listenPullCmd()
}

func (m UpdateModel) handleStopDone(msg updateStopDoneMsg) (UpdateModel, tea.Cmd) {
	if msg.err != nil {
		// Stop failed but container still exists. Treat as pull-failed-like:
		// the old container is still there, just show error with retry/cancel.
		m.phase = updatePhasePullFailed
		m.pullErr = fmt.Errorf("failed to stop container: %w", msg.err)
		m.selected = 0
		return m, nil
	}
	// Stop succeeded: proceed to remove the old container.
	m.phase = updatePhaseRemoving
	return m, m.removeContainerCmd()
}

func (m UpdateModel) handleRemoveDone(msg updateRemoveDoneMsg) (UpdateModel, tea.Cmd) {
	if msg.err != nil {
		// Removal failed but container was stopped. Offer recreate from old image.
		m.phase = updatePhaseFailedAfterRemoval
		m.postRemovalErr = fmt.Errorf("failed to remove container: %w", msg.err)
		m.selected = 0
		return m, nil
	}
	// Removal succeeded: create new container from the new image.
	m.phase = updatePhaseCreating
	return m, m.createContainerCmd()
}

func (m UpdateModel) handleCreateDone(msg updateCreateDoneMsg) (UpdateModel, tea.Cmd) {
	if msg.err != nil {
		// Creation failed after removal: offer to recreate from old image.
		m.phase = updatePhaseFailedAfterRemoval
		m.postRemovalErr = fmt.Errorf("failed to create new container: %w", msg.err)
		m.selected = 0
		return m, nil
	}
	// Success: update config with new image reference.
	m.state.Config.ImageReference = m.newImageRef
	m.state.Config.ImageTag = m.resolvedTag
	m.state.Status = domain.StatusRunning
	_ = m.configStore.Save(m.state.Config)
	m.phase = updatePhaseDone
	return m, nil
}

func (m UpdateModel) handleRecreateDone(msg updateRecreateDoneMsg) (UpdateModel, tea.Cmd) {
	if msg.err != nil {
		// Recreate from old image also failed. Show the error but allow return to menu.
		m.postRemovalErr = fmt.Errorf("failed to recreate from old image: %w", msg.err)
		m.selected = 0
		return m, nil
	}
	// Recreated from old image successfully. Return to menu.
	m.state.Status = domain.StatusRunning
	m.transition = app.TransitionUpdateDone
	m.hasTransit = true
	return m, nil
}

func (m UpdateModel) handleKey(msg tea.KeyMsg) (UpdateModel, tea.Cmd) {
	switch msg.String() {
	case "esc", "q", "backspace":
		// Allow escape from terminal states.
		switch m.phase {
		case updatePhaseDone, updatePhasePullFailed, updatePhaseFailedAfterRemoval:
			m.transition = app.TransitionUpdateDone
			m.hasTransit = true
		}
		return m, nil
	}

	switch m.phase {
	case updatePhaseDone:
		if msg.String() == "enter" {
			m.transition = app.TransitionUpdateDone
			m.hasTransit = true
		}
		return m, nil

	case updatePhasePullFailed:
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
				// Retry: restart the pull.
				m.phase = updatePhasePulling
				m.fraction = 0
				m.status = ""
				m.pullErr = nil
				m.indeterminate = false
				m.pullCh = nil
				m.spinnerFrame = 0
				m.lastUpdate = time.Now()
				return m, tea.Batch(
					m.spinnerTickCmd(),
					m.startPullCmd(),
					m.pullTickCmd(),
				)
			}
			// Cancel: return to menu, existing container untouched.
			m.transition = app.TransitionUpdateDone
			m.hasTransit = true
		}
		return m, nil

	case updatePhaseFailedAfterRemoval:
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
				// Recreate from old image.
				m.phase = updatePhaseCreating
				return m, m.recreateFromOldCmd()
			}
			// Return to menu without recreating.
			m.transition = app.TransitionUpdateDone
			m.hasTransit = true
		}
		return m, nil
	}

	return m, nil
}

// View renders the update screen.
func (m UpdateModel) View() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("Update Registry"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	switch m.phase {
	case updatePhasePulling:
		b.WriteString(m.viewPulling())
	case updatePhaseStopping:
		b.WriteString(m.viewStopping())
	case updatePhaseRemoving:
		b.WriteString(m.viewRemoving())
	case updatePhaseCreating:
		b.WriteString(m.viewCreating())
	case updatePhaseDone:
		b.WriteString(m.viewDone())
	case updatePhasePullFailed:
		b.WriteString(m.viewPullFailed())
	case updatePhaseFailedAfterRemoval:
		b.WriteString(m.viewFailedAfterRemoval())
	}

	return b.String()
}

func (m UpdateModel) viewPulling() string {
	var b strings.Builder

	b.WriteString("  Pulling ")
	b.WriteString(m.theme.SelectedItem.Render(m.newImageRef))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Aquatic spinner.
	frame := fishSpinnerFrames[m.spinnerFrame%len(fishSpinnerFrames)]
	b.WriteString("  ")
	b.WriteString(m.theme.Banner.Render(frame))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Progress bar.
	if m.indeterminate {
		b.WriteString("  ")
		b.WriteString(m.renderIndeterminateBar(30))
		b.WriteByte('\n')
	} else {
		b.WriteString("  ")
		b.WriteString(m.renderProgressBar(m.fraction, 30))
		b.WriteByte('\n')
	}

	b.WriteByte('\n')

	// Status line.
	b.WriteString("  ")
	if m.status != "" {
		b.WriteString(m.theme.KeyHint.Render(m.status))
	} else {
		b.WriteString(m.theme.KeyHint.Render("Connecting to registry..."))
	}
	b.WriteByte('\n')

	b.WriteByte('\n')
	b.WriteString(m.renderFooter("ctrl+c: quit"))

	return b.String()
}

func (m UpdateModel) viewStopping() string {
	var b strings.Builder

	frame := fishSpinnerFrames[m.spinnerFrame%len(fishSpinnerFrames)]
	b.WriteString("  ")
	b.WriteString(m.theme.Banner.Render(frame))
	b.WriteByte('\n')
	b.WriteByte('\n')
	b.WriteString("  Stopping old container...")
	b.WriteByte('\n')

	b.WriteByte('\n')
	b.WriteString(m.renderFooter("ctrl+c: quit"))

	return b.String()
}

func (m UpdateModel) viewRemoving() string {
	var b strings.Builder

	frame := fishSpinnerFrames[m.spinnerFrame%len(fishSpinnerFrames)]
	b.WriteString("  ")
	b.WriteString(m.theme.Banner.Render(frame))
	b.WriteByte('\n')
	b.WriteByte('\n')
	b.WriteString("  Removing old container...")
	b.WriteByte('\n')

	b.WriteByte('\n')
	b.WriteString(m.renderFooter("ctrl+c: quit"))

	return b.String()
}

func (m UpdateModel) viewCreating() string {
	var b strings.Builder

	frame := fishSpinnerFrames[m.spinnerFrame%len(fishSpinnerFrames)]
	b.WriteString("  ")
	b.WriteString(m.theme.Banner.Render(frame))
	b.WriteByte('\n')
	b.WriteByte('\n')
	b.WriteString("  Creating new container from ")
	b.WriteString(m.theme.SelectedItem.Render(m.newImageRef))
	b.WriteString("...")
	b.WriteByte('\n')

	b.WriteByte('\n')
	b.WriteString(m.renderFooter("ctrl+c: quit"))

	return b.String()
}

func (m UpdateModel) viewDone() string {
	var b strings.Builder

	b.WriteString("  Update complete.")
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Show old -> new image refs.
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(m.oldImageRef))
	b.WriteString(m.theme.KeyHint.Render(" -> "))
	b.WriteString(m.theme.SelectedItem.Render(m.newImageRef))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Wave separator.
	sepWidth := m.separatorWidth()
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	b.WriteString(m.renderFooter("[enter] back to menu  [q] back"))

	return b.String()
}

func (m UpdateModel) viewPullFailed() string {
	var b strings.Builder

	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(m.newImageRef))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Friendly error.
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

	if len(suggestions) > 0 {
		b.WriteByte('\n')
		for _, s := range suggestions {
			b.WriteString("    ")
			b.WriteString(m.theme.KeyHint.Render("- " + s))
			b.WriteByte('\n')
		}
	}

	b.WriteByte('\n')
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("Existing container left untouched."))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Wave separator.
	sepWidth := m.separatorWidth()
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Retry / Cancel.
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
	b.WriteString(m.renderFooter("[up/down] select  [enter] confirm  [esc] cancel"))

	return b.String()
}

func (m UpdateModel) viewFailedAfterRemoval() string {
	var b strings.Builder

	// Error summary.
	errMsg := "Update failed after removing old container"
	if m.postRemovalErr != nil {
		friendly := domain.ToFriendlyError(m.postRemovalErr)
		errMsg = friendly.Summary
	}
	b.WriteString("  ")
	b.WriteString(m.theme.Error.Render(errMsg))
	b.WriteByte('\n')
	b.WriteByte('\n')

	b.WriteString("  The old container was removed but the new one could not be created.")
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Wave separator.
	sepWidth := m.separatorWidth()
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Offer to recreate from old image.
	items := []string{
		fmt.Sprintf("Recreate from %s", m.oldImageRef),
		"Return to menu",
	}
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
	b.WriteString(m.renderFooter("[up/down] select  [enter] confirm  [esc] back"))

	return b.String()
}

// renderFooter renders the wave separator + key hints + fish motif.
func (m UpdateModel) renderFooter(hints string) string {
	var b strings.Builder

	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(hints))
	b.WriteString("   ")
	b.WriteString(m.theme.KeyHint.Render(Fish))
	b.WriteByte('\n')

	return b.String()
}

// renderProgressBar renders a bracket-enclosed block progress bar.
func (m UpdateModel) renderProgressBar(fraction float64, barWidth int) string {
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

	return fmt.Sprintf("[%s%s] %3d%%", filledStr, emptyStr, pct)
}

// renderIndeterminateBar renders a pulsing indeterminate progress bar.
func (m UpdateModel) renderIndeterminateBar(barWidth int) string {
	if barWidth < 4 {
		barWidth = 4
	}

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

	return bar.String() + "  ..."
}

// separatorWidth returns the width for wave separators.
func (m UpdateModel) separatorWidth() int {
	sepWidth := 40
	if m.width > 0 && m.width-8 < sepWidth {
		sepWidth = m.width - 8
	}
	if sepWidth < 10 {
		sepWidth = 10
	}
	return sepWidth
}

// Commands.

func (m UpdateModel) startPullCmd() tea.Cmd {
	docker := m.docker
	imageRef := m.newImageRef
	return func() tea.Msg {
		ctx := context.Background()
		ch, err := docker.Pull(ctx, imageRef)
		return updatePullStartedMsg{ch: ch, err: err}
	}
}

func (m UpdateModel) listenPullCmd() tea.Cmd {
	ch := m.pullCh
	if ch == nil {
		return nil
	}
	return func() tea.Msg {
		p, ok := <-ch
		if !ok {
			return updatePullProgressMsg{progress: domain.PullProgress{Done: true}}
		}
		return updatePullProgressMsg{progress: p}
	}
}

func (m UpdateModel) stopContainerCmd() tea.Cmd {
	docker := m.docker
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), updateStopTimeout)
		defer cancel()
		err := docker.Stop(ctx, "buddynet-registry")
		return updateStopDoneMsg{err: err}
	}
}

func (m UpdateModel) removeContainerCmd() tea.Cmd {
	docker := m.docker
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), updateRemoveTimeout)
		defer cancel()
		err := docker.RemoveContainer(ctx, "buddynet-registry")
		return updateRemoveDoneMsg{err: err}
	}
}

func (m UpdateModel) createContainerCmd() tea.Cmd {
	docker := m.docker
	cfg := m.state.Config
	resolvedTag := m.resolvedTag
	return func() tea.Msg {
		spec := domain.BuildUpdateSpec(cfg, resolvedTag)
		ctx, cancel := context.WithTimeout(context.Background(), updateCreateTimeout)
		defer cancel()
		err := docker.CreateAndStart(ctx, spec)
		return updateCreateDoneMsg{err: err}
	}
}

func (m UpdateModel) recreateFromOldCmd() tea.Cmd {
	docker := m.docker
	cfg := m.state.Config
	oldRef := m.oldImageRef
	return func() tea.Msg {
		// Parse the tag from the old image ref (format: "sfirat/registry:<tag>").
		oldTag := cfg.ImageTag
		if idx := strings.LastIndex(oldRef, ":"); idx >= 0 {
			oldTag = oldRef[idx+1:]
		}

		spec := domain.BuildUpdateSpec(cfg, oldTag)
		ctx, cancel := context.WithTimeout(context.Background(), updateCreateTimeout)
		defer cancel()
		err := docker.CreateAndStart(ctx, spec)
		return updateRecreateDoneMsg{err: err}
	}
}

func (m UpdateModel) spinnerTickCmd() tea.Cmd {
	return tea.Tick(updateSpinnerFPS, func(_ time.Time) tea.Msg {
		return updateSpinnerTickMsg{}
	})
}

func (m UpdateModel) pullTickCmd() tea.Cmd {
	return tea.Tick(time.Second, func(_ time.Time) tea.Msg {
		return updatePullTickMsg{}
	})
}
