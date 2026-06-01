package tui

import (
	"context"
	"fmt"
	"strconv"
	"strings"
	"time"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	"github.com/charmbracelet/bubbles/textinput"
	tea "github.com/charmbracelet/bubbletea"
)

// portConflictPhase tracks the current state of the port conflict screen.
type portConflictPhase int

const (
	phasePortChecking portConflictPhase = iota
	phasePortConflict
	phasePortInputting
	phasePortRechecking
	phasePortCreating
)

// Messages emitted by port-check and container-create commands.

type portCheckResultMsg struct {
	port     int
	bindable bool
	err      error
}

type portCreateResultMsg struct {
	err error
}

// PortConflictModel implements the port conflict detection and resolution screen.
// It runs the PortChecker before CreateAndStart. On conflict, it names the port
// and offers the user a choice: enter a new port or cancel. Replacement ports
// are validated (1-65535) and re-checked for bindability. On cancel, no container
// is created or modified and the user returns to the origin screen.
type PortConflictModel struct {
	state   *app.AppState
	theme   Theme
	docker  driver.DockerClient
	checker driver.PortChecker
	width   int
	height  int

	phase        portConflictPhase
	conflictPort int
	input        textinput.Model
	inputErr     string
	selected     int // 0 = enter new port, 1 = cancel
	transition   app.Transition
	hasTransition bool
}

// NewPortConflictModel creates a PortConflictModel that will check the configured
// port and proceed to create the container if the port is free.
func NewPortConflictModel(
	state *app.AppState,
	theme Theme,
	docker driver.DockerClient,
	checker driver.PortChecker,
	width, height int,
) PortConflictModel {
	ti := textinput.New()
	ti.Placeholder = "port (1-65535)"
	ti.CharLimit = 5
	ti.Width = 10

	return PortConflictModel{
		state:   state,
		theme:   theme,
		docker:  docker,
		checker: checker,
		width:   width,
		height:  height,
		phase:   phasePortChecking,
		input:   ti,
	}
}

// SetSize updates the terminal dimensions.
func (m *PortConflictModel) SetSize(w, h int) {
	m.width = w
	m.height = h
}

// Init starts the initial port check for the configured host port.
func (m PortConflictModel) Init() tea.Cmd {
	return m.checkPortCmd(m.state.Config.HostPort)
}

// Transition returns the pending screen transition, or -1 if none.
func (m PortConflictModel) Transition() app.Transition {
	if !m.hasTransition {
		return -1
	}
	return m.transition
}

// Update handles messages for the port conflict screen.
func (m PortConflictModel) Update(msg tea.Msg) (PortConflictModel, tea.Cmd) {
	switch msg := msg.(type) {
	case portCheckResultMsg:
		return m.handlePortCheckResult(msg)

	case portCreateResultMsg:
		return m.handleCreateResult(msg)

	case tea.KeyMsg:
		return m.handleKey(msg)
	}

	// Forward to textinput when in input mode.
	if m.phase == phasePortInputting {
		var cmd tea.Cmd
		m.input, cmd = m.input.Update(msg)
		return m, cmd
	}

	return m, nil
}

func (m PortConflictModel) handlePortCheckResult(msg portCheckResultMsg) (PortConflictModel, tea.Cmd) {
	if msg.err != nil {
		// Treat check errors as conflicts to be safe.
		m.phase = phasePortConflict
		m.conflictPort = msg.port
		m.selected = 0
		return m, nil
	}

	if msg.bindable {
		// Port is free. Update the config with the accepted port and create.
		m.state.Config.HostPort = msg.port
		m.phase = phasePortCreating
		return m, m.createContainerCmd()
	}

	// Port is in use. Show conflict (works for both initial check and re-check).
	m.phase = phasePortConflict
	m.conflictPort = msg.port
	m.selected = 0
	return m, nil
}

func (m PortConflictModel) handleCreateResult(msg portCreateResultMsg) (PortConflictModel, tea.Cmd) {
	if msg.err != nil {
		// Creation failed. Transition to error via pull-failed path.
		m.transition = app.TransitionPullFailed
		m.hasTransition = true
		return m, nil
	}

	// Container created and started. Transition to success.
	m.transition = app.TransitionPullOKPortFree
	m.hasTransition = true
	return m, nil
}

func (m PortConflictModel) handleKey(msg tea.KeyMsg) (PortConflictModel, tea.Cmd) {
	switch m.phase {
	case phasePortConflict:
		return m.handleConflictKey(msg)
	case phasePortInputting:
		return m.handleInputKey(msg)
	}
	return m, nil
}

func (m PortConflictModel) handleConflictKey(msg tea.KeyMsg) (PortConflictModel, tea.Cmd) {
	switch msg.String() {
	case "up", "k":
		if m.selected > 0 {
			m.selected--
		}
	case "down", "j":
		if m.selected < 1 {
			m.selected++
		}
	case "esc", "backspace":
		// Back to previous screen (cancel).
		m.transition = app.TransitionPortCancelled
		m.hasTransition = true
	case "enter":
		if m.selected == 0 {
			// Enter new port.
			m.phase = phasePortInputting
			m.input.SetValue("")
			m.input.Focus()
			m.inputErr = ""
			return m, textinput.Blink
		}
		// Cancel.
		m.transition = app.TransitionPortCancelled
		m.hasTransition = true
	}
	return m, nil
}

func (m PortConflictModel) handleInputKey(msg tea.KeyMsg) (PortConflictModel, tea.Cmd) {
	switch msg.String() {
	case "enter":
		return m.submitPort()
	case "esc":
		// Return to conflict choice.
		m.phase = phasePortConflict
		m.inputErr = ""
		m.input.Blur()
		return m, nil
	default:
		var cmd tea.Cmd
		m.input, cmd = m.input.Update(msg)
		return m, cmd
	}
}

func (m PortConflictModel) submitPort() (PortConflictModel, tea.Cmd) {
	raw := strings.TrimSpace(m.input.Value())
	port, err := strconv.Atoi(raw)
	if err != nil || !domain.ValidatePort(port) {
		m.inputErr = "Port must be 1-65535"
		return m, nil
	}

	// Valid range. Re-check bindability.
	m.phase = phasePortRechecking
	m.inputErr = ""
	return m, m.checkPortCmd(port)
}

// View renders the port conflict screen.
func (m PortConflictModel) View() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("Port Check"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	switch m.phase {
	case phasePortChecking:
		b.WriteString("  Checking port ")
		b.WriteString(strconv.Itoa(m.state.Config.HostPort))
		b.WriteString("...")
		b.WriteByte('\n')

	case phasePortConflict:
		b.WriteString("  ")
		b.WriteString(m.theme.Error.Render(
			fmt.Sprintf("Port %d is already in use.", m.conflictPort)))
		b.WriteByte('\n')
		b.WriteByte('\n')
		b.WriteString(m.renderChoices())
		b.WriteByte('\n')
		b.WriteByte('\n')
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render("up/down: select  enter: confirm"))
		b.WriteByte('\n')

	case phasePortInputting:
		b.WriteString("  ")
		b.WriteString(m.theme.Error.Render(
			fmt.Sprintf("Port %d is already in use.", m.conflictPort)))
		b.WriteByte('\n')
		b.WriteByte('\n')
		b.WriteString("  New port: ")
		b.WriteString(m.input.View())
		b.WriteByte('\n')
		if m.inputErr != "" {
			b.WriteString("  ")
			b.WriteString(m.theme.Error.Render(m.inputErr))
			b.WriteByte('\n')
		}
		b.WriteByte('\n')
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render("enter: check  esc: back"))
		b.WriteByte('\n')

	case phasePortRechecking:
		b.WriteString("  Checking port ")
		b.WriteString(strings.TrimSpace(m.input.Value()))
		b.WriteString("...")
		b.WriteByte('\n')

	case phasePortCreating:
		b.WriteString("  Creating container...")
		b.WriteByte('\n')
	}

	return b.String()
}

func (m PortConflictModel) renderChoices() string {
	var b strings.Builder
	items := []string{"Enter a different port", "Cancel"}
	for i, item := range items {
		prefix := m.theme.SelectionPrefix(i == m.selected)
		if i == m.selected {
			b.WriteString("  ")
			b.WriteString(m.theme.SelectedItem.Render(prefix + item))
		} else {
			b.WriteString("  ")
			b.WriteString(m.theme.Item.Render(prefix + item))
		}
		b.WriteByte('\n')
	}
	return strings.TrimRight(b.String(), "\n")
}

// checkPortCmd returns a tea.Cmd that checks whether the given port is bindable.
func (m PortConflictModel) checkPortCmd(port int) tea.Cmd {
	checker := m.checker
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		bindable, err := checker.Check(ctx, port)
		return portCheckResultMsg{port: port, bindable: bindable, err: err}
	}
}

// createContainerCmd returns a tea.Cmd that creates and starts the container
// using the current config.
func (m PortConflictModel) createContainerCmd() tea.Cmd {
	docker := m.docker
	cfg := m.state.Config
	return func() tea.Msg {
		spec := domain.BuildContainerSpec(cfg)
		ctx, cancel := context.WithTimeout(context.Background(), 60*time.Second)
		defer cancel()
		err := docker.CreateAndStart(ctx, spec)
		return portCreateResultMsg{err: err}
	}
}
