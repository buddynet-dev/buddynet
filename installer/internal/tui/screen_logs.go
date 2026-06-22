package tui

import (
	"fmt"
	"os/exec"
	"runtime"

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

// logsCtrlCHint is printed before control hands off to `docker logs -f`, since
// the TUI chrome (which would otherwise show "ctrl+c: quit") is not rendered
// while the subprocess owns the terminal directly.
const logsCtrlCHint = "Following logs — press Ctrl+C to stop and return to the menu."

// Init launches `docker logs -f` with direct terminal access. The hint is
// printed by the same shell command rather than via Go's stdout, since it
// must appear after tea.ExecProcess hands off the real terminal, not before.
func (m LogsModel) Init() tea.Cmd {
	var cmd *exec.Cmd
	if runtime.GOOS == "windows" {
		// No POSIX sh on native Windows; cmd.exe is always present.
		script := fmt.Sprintf("echo %s & docker logs -f --tail 200 %s", logsCtrlCHint, containerName)
		cmd = exec.Command("cmd", "/C", script)
	} else {
		script := fmt.Sprintf("printf '%%s\\n\\n' '%s'; exec docker logs -f --tail 200 %s", logsCtrlCHint, containerName)
		cmd = exec.Command("sh", "-c", script)
	}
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
