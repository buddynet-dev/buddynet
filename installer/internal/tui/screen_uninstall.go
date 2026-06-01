package tui

import (
	"fmt"
	"os"
	"strings"
	"time"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	"github.com/charmbracelet/bubbles/spinner"
	"github.com/charmbracelet/bubbles/textinput"
	tea "github.com/charmbracelet/bubbletea"
)

// uninstallPhase tracks the current step in the uninstall flow.
type uninstallPhase int

const (
	uninstallPhaseConfirm uninstallPhase = iota
	uninstallPhaseOptions
	uninstallPhaseExecuting
	uninstallPhaseSummary
	uninstallPhaseError
)

// UninstallModel implements the uninstall flow screen.
// Steps: confirm → options → execute → summary.
// Cancel at confirm or options returns to the management menu unchanged.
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

	// Confirm phase: text input requiring "yes".
	confirmInput textinput.Model
	confirmErr   string

	// Options phase: toggle selections.
	removeImage  bool
	deleteConfig bool
	optionCursor int // 0=removeImage, 1=deleteConfig, 2=proceed, 3=cancel

	// Executing phase: spinner.
	spin spinner.Model

	// Summary/error phase: results.
	summary    uninstallSummary
	errSummary string
	errDetail  string
}

// uninstallSummary holds the results of the uninstall operation.
type uninstallSummary struct {
	containerRemoved bool
	imageRemoved     bool
	imageRemoveErr   string
	configDeleted    bool
	configDeleteErr  string
}

// NewUninstallModel creates an uninstall screen model.
func NewUninstallModel(state *app.AppState, theme Theme, docker driver.DockerClient, config driver.ConfigStore, width, height int) UninstallModel {
	ti := textinput.New()
	ti.Placeholder = "type yes to confirm"
	ti.CharLimit = 10
	ti.Width = 20
	ti.Focus()

	s := spinner.New()
	s.Spinner = spinner.Spinner{
		Frames: []string{"o", "O", "0", "O"},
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
		confirmInput: ti,
		spin:         s,
		removeImage:  false,
		deleteConfig: false,
		optionCursor: 2, // default to "Proceed"
	}
}

// SetSize updates the terminal dimensions for layout.
func (m *UninstallModel) SetSize(w, h int) {
	m.width = w
	m.height = h
}

// Init focuses the text input for the confirmation step.
func (m UninstallModel) Init() tea.Cmd {
	return textinput.Blink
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
	case uninstallPhaseOptions:
		return m.updateOptions(msg)
	case uninstallPhaseExecuting:
		return m.updateExecuting(msg)
	case uninstallPhaseSummary:
		return m.updateSummary(msg)
	case uninstallPhaseError:
		return m.updateError(msg)
	}
	return m, nil
}

// updateConfirm handles the confirmation text input phase.
func (m UninstallModel) updateConfirm(msg tea.Msg) (UninstallModel, tea.Cmd) {
	switch msg := msg.(type) {
	case tea.KeyMsg:
		switch msg.String() {
		case "esc", "q", "backspace":
			m.hasTransit = true
			m.transition = app.TransitionUninstallCancel
			return m, nil
		case "enter":
			val := strings.TrimSpace(m.confirmInput.Value())
			if strings.EqualFold(val, "yes") {
				m.phase = uninstallPhaseOptions
				m.confirmErr = ""
				return m, nil
			}
			m.confirmErr = "Type \"yes\" to confirm, or press esc to cancel."
			return m, nil
		}
	}

	var cmd tea.Cmd
	m.confirmInput, cmd = m.confirmInput.Update(msg)
	return m, cmd
}

// updateOptions handles the optional removal toggles phase.
func (m UninstallModel) updateOptions(msg tea.Msg) (UninstallModel, tea.Cmd) {
	switch msg := msg.(type) {
	case tea.KeyMsg:
		switch msg.String() {
		case "esc", "q", "backspace":
			m.hasTransit = true
			m.transition = app.TransitionUninstallCancel
			return m, nil
		case "up", "k":
			if m.optionCursor > 0 {
				m.optionCursor--
			}
		case "down", "j":
			if m.optionCursor < 3 {
				m.optionCursor++
			}
		case " ":
			// Toggle checkboxes.
			switch m.optionCursor {
			case 0:
				m.removeImage = !m.removeImage
			case 1:
				m.deleteConfig = !m.deleteConfig
			}
		case "enter":
			switch m.optionCursor {
			case 0:
				m.removeImage = !m.removeImage
			case 1:
				m.deleteConfig = !m.deleteConfig
			case 2:
				// Proceed with uninstall.
				m.phase = uninstallPhaseExecuting
				return m, tea.Batch(m.spin.Tick, m.executeUninstallCmd())
			case 3:
				// Cancel.
				m.hasTransit = true
				m.transition = app.TransitionUninstallCancel
				return m, nil
			}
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

		// Delete config if requested.
		if m.deleteConfig {
			if err := m.deleteConfigFile(); err != nil {
				m.summary.configDeleteErr = err.Error()
			} else {
				m.summary.configDeleted = true
			}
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
	case uninstallPhaseOptions:
		return m.viewOptions()
	case uninstallPhaseExecuting:
		return m.viewExecuting()
	case uninstallPhaseSummary:
		return m.viewSummary()
	case uninstallPhaseError:
		return m.viewError()
	}
	return ""
}

// viewConfirm renders the confirmation prompt.
func (m UninstallModel) viewConfirm() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("  Uninstall Registry"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	b.WriteString("  This will remove the buddynet-registry container.\n")
	b.WriteString("  This action cannot be undone.\n")
	b.WriteByte('\n')

	// Wave separator.
	sepWidth := 44
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	b.WriteString("  Type \"yes\" to confirm:\n")
	b.WriteByte('\n')
	b.WriteString("  ")
	b.WriteString(m.confirmInput.View())
	b.WriteByte('\n')

	if m.confirmErr != "" {
		b.WriteByte('\n')
		b.WriteString("  ")
		b.WriteString(m.theme.Error.Render(m.confirmErr))
		b.WriteByte('\n')
	}

	b.WriteByte('\n')
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("[enter] confirm  [esc] cancel"))
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(Fish))
	b.WriteByte('\n')

	return b.String()
}

// viewOptions renders the optional removal toggles.
func (m UninstallModel) viewOptions() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("  Uninstall Options"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	b.WriteString("  The container will be stopped and removed.\n")
	b.WriteString("  Choose what else to remove:\n")
	b.WriteByte('\n')

	// Wave separator.
	sepWidth := 44
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteByte('\n')
	b.WriteByte('\n')

	// Checkbox items.
	type optionItem struct {
		label   string
		checked bool
		desc    string
	}
	options := []optionItem{
		{"Remove Docker image", m.removeImage, "Frees disk space; image will be re-pulled on reinstall"},
		{"Delete configuration", m.deleteConfig, "Removes saved port, address, and other settings"},
	}

	for i, opt := range options {
		selected := i == m.optionCursor
		prefix := m.theme.SelectionPrefix(selected)

		check := "[ ]"
		if opt.checked {
			check = "[x]"
		}

		b.WriteString("  ")
		b.WriteString(prefix)
		if selected {
			b.WriteString(m.theme.SelectedItem.Render(fmt.Sprintf("%s %s", check, opt.label)))
		} else {
			b.WriteString(m.theme.Item.Render(fmt.Sprintf("%s %s", check, opt.label)))
		}
		b.WriteByte('\n')

		// Description below.
		b.WriteString("        ")
		b.WriteString(m.theme.KeyHint.Render(opt.desc))
		b.WriteByte('\n')
		b.WriteByte('\n')
	}

	// Action buttons.
	type actionItem struct {
		label string
	}
	actions := []actionItem{
		{"Proceed with uninstall"},
		{"Cancel"},
	}

	for i, act := range actions {
		idx := i + 2 // offset by the 2 checkbox items
		selected := idx == m.optionCursor
		prefix := m.theme.SelectionPrefix(selected)

		b.WriteString("  ")
		b.WriteString(prefix)
		if selected {
			b.WriteString(m.theme.SelectedItem.Render(act.label))
		} else {
			b.WriteString(m.theme.Item.Render(act.label))
		}
		b.WriteByte('\n')
	}

	b.WriteByte('\n')
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("[up/down] navigate  [space/enter] toggle  [esc] cancel"))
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

	// Container is always removed on success.
	if m.summary.containerRemoved {
		b.WriteString("    ")
		b.WriteString(m.theme.Item.Render("[x] Container (buddynet-registry)"))
		b.WriteByte('\n')
	}

	// Image removal.
	if m.removeImage {
		if m.summary.imageRemoved {
			b.WriteString("    ")
			b.WriteString(m.theme.Item.Render("[x] Docker image"))
			b.WriteByte('\n')
		} else if m.summary.imageRemoveErr != "" {
			b.WriteString("    ")
			b.WriteString(m.theme.Error.Render("[!] Docker image (failed: " + m.summary.imageRemoveErr + ")"))
			b.WriteByte('\n')
		}
	}

	// Config deletion.
	if m.deleteConfig {
		if m.summary.configDeleted {
			b.WriteString("    ")
			b.WriteString(m.theme.Item.Render("[x] Configuration file"))
			b.WriteByte('\n')
		} else if m.summary.configDeleteErr != "" {
			b.WriteString("    ")
			b.WriteString(m.theme.Error.Render("[!] Configuration file (failed: " + m.summary.configDeleteErr + ")"))
			b.WriteByte('\n')
		}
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
	imageRef := m.state.Config.ImageReference
	return app.UninstallCmd(m.docker, app.UninstallOptions{
		RemoveImage: m.removeImage,
		ImageRef:    imageRef,
	})
}

// deleteConfigFile removes the configuration file from disk.
func (m UninstallModel) deleteConfigFile() error {
	path, err := m.config.Path()
	if err != nil {
		return err
	}
	return os.Remove(path)
}
