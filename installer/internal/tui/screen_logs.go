package tui

import (
	"os/exec"

	"buddynet.dev/installer/internal/app"
	tea "github.com/charmbracelet/bubbletea"
)

// logsExecDoneMsg signals that `docker logs -f` exited and terminal control
// has been restored to the TUI.
type logsExecDoneMsg struct {
	err error
}

// LogsModel hands the terminal directly to `docker logs -f`, giving the user
// the container's live log output with native scrolling and Ctrl+C-to-return.
type LogsModel struct {
	transition app.Transition
}

// NewLogsModel creates a logs screen model.
func NewLogsModel() LogsModel {
	return LogsModel{transition: -1}
}

// Init launches `docker logs -f` with direct terminal access.
func (m LogsModel) Init() tea.Cmd {
	cmd := exec.Command("docker", "logs", "-f", "--tail", "200", containerName)
	return tea.ExecProcess(cmd, func(err error) tea.Msg {
		return logsExecDoneMsg{err: err}
	})
}

// Transition returns the pending screen transition, or -1 if none.
func (m LogsModel) Transition() app.Transition {
	return m.transition
}

// Update returns to the menu once `docker logs -f` exits.
func (m LogsModel) Update(msg tea.Msg) (LogsModel, tea.Cmd) {
	if _, ok := msg.(logsExecDoneMsg); ok {
		m.transition = app.TransitionLogsReturn
	}
	return m, nil
}

// View is shown only for the brief moment before the terminal is handed off
// to `docker logs -f`.
func (m LogsModel) View() string {
	return "  Launching docker logs -f...\n"
}
