package tui

import (
	"fmt"
	"os"
	"path/filepath"
	"strings"
	"time"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	"github.com/charmbracelet/bubbles/spinner"
	tea "github.com/charmbracelet/bubbletea"
)

// uninstallPhase tracks the current step in the uninstall flow.
type uninstallPhase int

const (
	uninstallPhaseConfirm uninstallPhase = iota
	uninstallPhaseExecuting
	uninstallPhaseSummary
	uninstallPhaseError
)

// UninstallModel implements the uninstall flow screen.
// Steps: confirm → execute → summary. Cancel at confirm returns to the
// management menu unchanged. Confirming performs a clean wipe: the
// container, its Docker image, the saved configuration file, and the
// installed buddynet binary itself are all removed.
type UninstallModel struct {
	state  *app.AppState
	theme  Theme
	docker driver.DockerClient
	config driver.ConfigStore
	width  int
	height int

	phase      uninstallPhase
	transition app.Transition
	hasTransit bool

	// Confirm phase: Uninstall/Cancel choice.
	selected int // 0 = Uninstall, 1 = Cancel

	// Executing phase: spinner.
	spin spinner.Model

	// Summary/error phase: results.
	summary    uninstallSummary
	errSummary string
	errDetail  string

	// deleteBinary removes the installed buddynet binary from disk. Defaults
	// to deleteInstalledBinary; overridable in tests so they don't operate on
	// the actual test binary.
	deleteBinary func() error
}

// uninstallSummary holds the results of the uninstall operation.
type uninstallSummary struct {
	containerRemoved bool
	imageRemoved     bool
	imageRemoveErr   string
	configDeleted    bool
	configDeleteErr  string
	binaryDeleted    bool
	binaryDeleteErr  string
}

// NewUninstallModel creates an uninstall screen model.
func NewUninstallModel(state *app.AppState, theme Theme, docker driver.DockerClient, config driver.ConfigStore, width, height int) UninstallModel {
	s := spinner.New()
	s.Spinner = spinner.Spinner{
		Frames: BubbleFrames,
		FPS:    150 * time.Millisecond,
	}

	return UninstallModel{
		state:        state,
		theme:        theme,
		docker:       docker,
		config:       config,
		width:        width,
		height:       height,
		phase:        uninstallPhaseConfirm,
		transition:   -1,
		selected:     1, // default to "Cancel"
		spin:         s,
		deleteBinary: deleteInstalledBinary,
	}
}

// SetSize updates the terminal dimensions for layout.
func (m *UninstallModel) SetSize(w, h int) {
	m.width = w
	m.height = h
}

// Init returns no initial command.
func (m UninstallModel) Init() tea.Cmd {
	return nil
}

// Transition returns the pending screen transition, or -1 if none.
func (m UninstallModel) Transition() app.Transition {
	if m.hasTransit {
		return m.transition
	}
	return -1
}

// Update handles messages for the uninstall screen.
func (m UninstallModel) Update(msg tea.Msg) (UninstallModel, tea.Cmd) {
	switch m.phase {
	case uninstallPhaseConfirm:
		return m.updateConfirm(msg)
	case uninstallPhaseExecuting:
		return m.updateExecuting(msg)
	case uninstallPhaseSummary:
		return m.updateSummary(msg)
	case uninstallPhaseError:
		return m.updateError(msg)
	}
	return m, nil
}

// updateConfirm handles the "are you sure" confirmation phase.
func (m UninstallModel) updateConfirm(msg tea.Msg) (UninstallModel, tea.Cmd) {
	if msg, ok := msg.(tea.KeyMsg); ok {
		switch msg.String() {
		case "esc", "q", "backspace":
			m.hasTransit = true
			m.transition = app.TransitionUninstallCancel
			return m, nil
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
				m.phase = uninstallPhaseExecuting
				return m, tea.Batch(m.spin.Tick, m.executeUninstallCmd())
			}
			m.hasTransit = true
			m.transition = app.TransitionUninstallCancel
			return m, nil
		}
	}
	return m, nil
}

// updateExecuting handles the spinner and uninstall result.
func (m UninstallModel) updateExecuting(msg tea.Msg) (UninstallModel, tea.Cmd) {
	switch msg := msg.(type) {
	case spinner.TickMsg:
		var cmd tea.Cmd
		m.spin, cmd = m.spin.Update(msg)
		return m, cmd

	case app.UninstallDoneMsg:
		if msg.Err != nil {
			m.phase = uninstallPhaseError
			m.errSummary = msg.Err.Summary
			m.errDetail = msg.Err.Detail
			return m, nil
		}

		// Build summary.
		m.summary.containerRemoved = msg.ContainerRemoved
		m.summary.imageRemoved = msg.ImageRemoved
		if msg.ImageRemoveErr != nil {
			m.summary.imageRemoveErr = msg.ImageRemoveErr.Summary
		}

		if err := m.deleteConfigFile(); err != nil {
			m.summary.configDeleteErr = err.Error()
		} else {
			m.summary.configDeleted = true
		}

		if err := m.deleteBinary(); err != nil {
			m.summary.binaryDeleteErr = err.Error()
		} else {
			m.summary.binaryDeleted = true
		}

		// Update app state to reflect removal.
		m.state.Status = domain.StatusNotInstalled

		m.phase = uninstallPhaseSummary
		return m, nil
	}
	return m, nil
}

// updateSummary handles the summary display phase.
func (m UninstallModel) updateSummary(msg tea.Msg) (UninstallModel, tea.Cmd) {
	if msg, ok := msg.(tea.KeyMsg); ok {
		switch msg.String() {
		case "enter", "q", "esc", "backspace":
			m.hasTransit = true
			m.transition = app.TransitionUninstallConfirmed
			return m, nil
		}
	}
	return m, nil
}

// updateError handles the error display phase.
func (m UninstallModel) updateError(msg tea.Msg) (UninstallModel, tea.Cmd) {
	if msg, ok := msg.(tea.KeyMsg); ok {
		switch msg.String() {
		case "enter", "q", "esc", "backspace":
			m.hasTransit = true
			m.transition = app.TransitionUninstallCancel
			return m, nil
		}
	}
	return m, nil
}

// View renders the uninstall screen content.
func (m UninstallModel) View() string {
	switch m.phase {
	case uninstallPhaseConfirm:
		return m.viewConfirm()
	case uninstallPhaseExecuting:
		return m.viewExecuting()
	case uninstallPhaseSummary:
		return m.viewSummary()
	case uninstallPhaseError:
		return m.viewError()
	}
	return ""
}

// viewConfirm renders the "are you sure" confirmation prompt.
func (m UninstallModel) viewConfirm() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("  Uninstall Registry"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	b.WriteString("  This will stop and remove the buddynet-registry container,\n")
	b.WriteString("  its Docker image, your saved configuration, and the buddynet\n")
	b.WriteString("  binary itself. This action cannot be undone.\n")
	b.WriteByte('\n')

	// Wave separator.
	sepWidth := 44
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	b.WriteString(m.theme.RenderSimpleChoices([]string{"Uninstall", "Cancel"}, m.selected))
	b.WriteByte('\n')

	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("up/down: select   enter: confirm   esc: cancel"))
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(Fish))
	b.WriteByte('\n')

	return b.String()
}

// viewExecuting renders the spinner during uninstall execution.
func (m UninstallModel) viewExecuting() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("  Uninstalling"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	b.WriteString(fmt.Sprintf("  %s Removing registry...\n", m.spin.View()))
	b.WriteByte('\n')

	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("This may take a moment."))
	b.WriteByte('\n')

	return b.String()
}

// viewSummary renders the summary of what was removed.
func (m UninstallModel) viewSummary() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("  " + Fish + "  Uninstall Complete"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Wave separator.
	sepWidth := 44
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	b.WriteString("  Removed:\n")
	b.WriteByte('\n')

	if m.summary.containerRemoved {
		b.WriteString("    ")
		b.WriteString(m.theme.Item.Render("[x] Container (buddynet-registry)"))
		b.WriteByte('\n')
	}

	if m.summary.imageRemoved {
		b.WriteString("    ")
		b.WriteString(m.theme.Item.Render("[x] Docker image"))
		b.WriteByte('\n')
	} else if m.summary.imageRemoveErr != "" {
		b.WriteString("    ")
		b.WriteString(m.theme.Error.Render("[!] Docker image (failed: " + m.summary.imageRemoveErr + ")"))
		b.WriteByte('\n')
	}

	if m.summary.configDeleted {
		b.WriteString("    ")
		b.WriteString(m.theme.Item.Render("[x] Configuration file"))
		b.WriteByte('\n')
	} else if m.summary.configDeleteErr != "" {
		b.WriteString("    ")
		b.WriteString(m.theme.Error.Render("[!] Configuration file (failed: " + m.summary.configDeleteErr + ")"))
		b.WriteByte('\n')
	}

	if m.summary.binaryDeleted {
		b.WriteString("    ")
		b.WriteString(m.theme.Item.Render("[x] Installed buddynet binary"))
		b.WriteByte('\n')
	} else if m.summary.binaryDeleteErr != "" {
		b.WriteString("    ")
		b.WriteString(m.theme.Error.Render("[!] Installed buddynet binary (failed: " + m.summary.binaryDeleteErr + ")"))
		b.WriteByte('\n')
	}

	b.WriteByte('\n')
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("[enter] done"))
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(Fish))
	b.WriteByte('\n')

	return b.String()
}

// viewError renders the error state with reason and resulting state.
func (m UninstallModel) viewError() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("  Uninstall Failed"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	b.WriteString("  ")
	b.WriteString(m.theme.Error.Render(m.errSummary))
	b.WriteByte('\n')
	b.WriteByte('\n')

	if m.errDetail != "" {
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render("Detail: " + m.errDetail))
		b.WriteByte('\n')
		b.WriteByte('\n')
	}

	b.WriteString("  The container may still exist in its current state.\n")
	b.WriteByte('\n')

	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("[enter] return to menu"))
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(Fish))
	b.WriteByte('\n')

	return b.String()
}

// executeUninstallCmd returns a tea.Cmd that performs the uninstall operation.
func (m UninstallModel) executeUninstallCmd() tea.Cmd {
	return app.UninstallCmd(m.docker, app.UninstallOptions{
		RemoveImage: true,
		ImageRef:    m.state.Config.ImageReference,
	})
}

// deleteConfigFile removes the configuration file from disk. A missing file
// is not an error: the desired end state (no saved configuration) is
// already met.
func (m UninstallModel) deleteConfigFile() error {
	path, err := m.config.Path()
	if err != nil {
		return err
	}
	if err := os.Remove(path); err != nil && !os.IsNotExist(err) {
		return err
	}
	return nil
}

// deleteInstalledBinary removes the running buddynet binary from disk, so
// uninstalling leaves nothing left on PATH. This is safe on Unix: a process
// can unlink its own open executable file and keeps running normally — the
// installer finishes rendering this screen and exits before anyone could
// notice the file is gone.
func deleteInstalledBinary() error {
	path, err := os.Executable()
	if err != nil {
		return err
	}
	return removeBinaryAt(path)
}

// removeBinaryAt resolves symlinks and removes the file at path. A path that
// no longer exists is not an error: the desired end state (the binary is
// gone) is already met. Split out from deleteInstalledBinary so the removal
// logic is testable without operating on the actual test binary.
func removeBinaryAt(path string) error {
	resolved, err := filepath.EvalSymlinks(path)
	if err != nil {
		if os.IsNotExist(err) {
			return nil
		}
		return err
	}
	if err := os.Remove(resolved); err != nil && !os.IsNotExist(err) {
		return err
	}
	return nil
}
