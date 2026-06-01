package tui

import (
	"context"
	"strings"
	"time"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	"github.com/charmbracelet/bubbles/viewport"
	tea "github.com/charmbracelet/bubbletea"
)

// logsState tracks the current phase of the logs screen.
type logsState int

const (
	logsStateLoading logsState = iota
	logsStateViewing
	logsStateEmpty
	logsStateNoContainer
	logsStateError
)

// logsFetchTimeout is the deadline for retrieving initial log output.
const logsFetchTimeout = 5 * time.Second

// logsMaxTail is the maximum number of recent lines to retrieve.
const logsMaxTail = 1000

// Messages emitted by the logs screen async commands.

type logsFetchResultMsg struct {
	lines []string
	err   error
}

type logsFollowStartedMsg struct {
	ch <-chan string
}

type logsFollowLineMsg struct {
	line string
	done bool
}

type logsFollowErrMsg struct {
	err error
}

// LogsModel implements the log viewing screen. It retrieves the last 1000
// lines from the container into a viewport, supports line and page scrolling,
// appends followed lines, and handles absent/empty/error states.
type LogsModel struct {
	state      *app.AppState
	theme      Theme
	docker     driver.DockerClient
	width      int
	height     int
	phase      logsState
	vp         viewport.Model
	content    []string // full log content buffer for viewport rebuilds
	errMsg     string
	transition app.Transition
	followCh   <-chan string
	following  bool
}

// NewLogsModel creates a logs screen model.
func NewLogsModel(state *app.AppState, theme Theme, docker driver.DockerClient, width, height int) LogsModel {
	vp := viewport.New(width-4, logsViewportHeight(height))
	return LogsModel{
		state:      state,
		theme:      theme,
		docker:     docker,
		width:      width,
		height:     height,
		phase:      logsStateLoading,
		vp:         vp,
		transition: -1,
	}
}

// logsViewportHeight computes the viewport height, reserving space for
// the title, status line, and footer.
func logsViewportHeight(termHeight int) int {
	// title(1) + blank(1) + viewport + blank(1) + footer(1) = 4 overhead
	h := termHeight - 4
	if h < 3 {
		h = 3
	}
	return h
}

// SetSize updates the terminal dimensions for layout.
func (m *LogsModel) SetSize(w, h int) {
	m.width = w
	m.height = h
	m.vp.Width = w - 4
	m.vp.Height = logsViewportHeight(h)
}

// Init starts the initial log fetch.
func (m LogsModel) Init() tea.Cmd {
	return m.fetchLogsCmd()
}

// Transition returns the pending screen transition, or -1 if none.
func (m LogsModel) Transition() app.Transition {
	return m.transition
}

// Update handles messages for the logs screen.
func (m LogsModel) Update(msg tea.Msg) (LogsModel, tea.Cmd) {
	switch msg := msg.(type) {
	case tea.KeyMsg:
		key := msg.String()
		switch key {
		case "q", "esc", "backspace":
			m.transition = app.TransitionLogsReturn
			return m, nil
		}

		// Delegate scrolling keys to the viewport when viewing.
		if m.phase == logsStateViewing {
			var cmd tea.Cmd
			m.vp, cmd = m.vp.Update(msg)
			return m, cmd
		}

	case logsFetchResultMsg:
		if msg.err != nil {
			if isContainerNotFound(msg.err) {
				m.phase = logsStateNoContainer
			} else {
				m.phase = logsStateError
				m.errMsg = friendlyLogsError(msg.err)
			}
			return m, nil
		}

		tail := domain.LogTail(msg.lines, logsMaxTail)
		if len(tail) == 0 {
			m.phase = logsStateEmpty
			return m, m.startFollowCmd()
		}

		m.phase = logsStateViewing
		m.content = tail
		m.vp.SetContent(strings.Join(m.content, "\n"))
		m.vp.GotoBottom()
		return m, m.startFollowCmd()

	case logsFollowStartedMsg:
		m.followCh = msg.ch
		m.following = true
		return m, m.listenFollowCmd()

	case logsFollowLineMsg:
		if msg.done {
			m.following = false
			m.followCh = nil
			return m, nil
		}
		if m.phase == logsStateViewing {
			m.appendLine(msg.line)
		} else if m.phase == logsStateEmpty {
			m.phase = logsStateViewing
			m.content = []string{msg.line}
			m.vp.SetContent(msg.line)
			m.vp.GotoBottom()
		}
		return m, m.listenFollowCmd()

	case logsFollowErrMsg:
		m.following = false
		m.followCh = nil
		return m, nil
	}

	return m, nil
}

// View renders the logs screen.
func (m LogsModel) View() string {
	var b strings.Builder

	// Title with following indicator.
	b.WriteString(m.theme.Title.Render("Registry Logs"))
	if m.following {
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render("[following]"))
	}
	b.WriteByte('\n')
	b.WriteByte('\n')

	switch m.phase {
	case logsStateLoading:
		b.WriteString("  Loading logs...")
		b.WriteByte('\n')

	case logsStateViewing:
		for _, line := range strings.Split(m.vp.View(), "\n") {
			b.WriteString("  ")
			b.WriteString(line)
			b.WriteByte('\n')
		}

	case logsStateEmpty:
		b.WriteString("  no output yet")
		b.WriteByte('\n')

	case logsStateNoContainer:
		b.WriteString("  No registry container found.")
		b.WriteByte('\n')

	case logsStateError:
		b.WriteString("  ")
		b.WriteString(m.theme.Error.Render(m.errMsg))
		b.WriteByte('\n')
	}

	b.WriteByte('\n')

	// Footer with key bindings and fish motif.
	switch m.phase {
	case logsStateViewing:
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render("[up/down] scroll line  [pgup/pgdn] scroll page  [q/esc] back"))
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render(Fish))
		b.WriteByte('\n')
	case logsStateError, logsStateNoContainer:
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render("[q/esc] back to menu"))
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render(Fish))
		b.WriteByte('\n')
	default:
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render("[q/esc] back"))
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render(Fish))
		b.WriteByte('\n')
	}

	return b.String()
}

// appendLine adds a line to the content buffer and updates the viewport.
func (m *LogsModel) appendLine(line string) {
	atBottom := m.vp.AtBottom()
	m.content = append(m.content, line)
	m.vp.SetContent(strings.Join(m.content, "\n"))
	if atBottom {
		m.vp.GotoBottom()
	}
}

// fetchLogsCmd retrieves the initial log lines from the container.
func (m LogsModel) fetchLogsCmd() tea.Cmd {
	docker := m.docker
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), logsFetchTimeout)
		defer cancel()

		ch, err := docker.Logs(ctx, "buddynet-registry", domain.LogOptions{
			Tail:   logsMaxTail,
			Follow: false,
		})
		if err != nil {
			return logsFetchResultMsg{err: err}
		}

		var lines []string
		for line := range ch {
			lines = append(lines, line)
		}

		if ctx.Err() != nil {
			return logsFetchResultMsg{err: ctx.Err()}
		}

		return logsFetchResultMsg{lines: lines}
	}
}

// startFollowCmd begins following new log lines by opening a follow stream
// and returning the channel for subsequent reads.
func (m LogsModel) startFollowCmd() tea.Cmd {
	docker := m.docker
	return func() tea.Msg {
		ch, err := docker.Logs(context.Background(), "buddynet-registry", domain.LogOptions{
			Tail:   0,
			Follow: true,
		})
		if err != nil {
			return logsFollowErrMsg{err: err}
		}
		return logsFollowStartedMsg{ch: ch}
	}
}

// listenFollowCmd reads the next line from the follow channel.
// It blocks until a line arrives or the channel closes. The 1s requirement
// is satisfied by the Docker driver emitting lines promptly; this Cmd
// simply relays them into the Bubbletea update loop without artificial delay.
func (m LogsModel) listenFollowCmd() tea.Cmd {
	if m.followCh == nil {
		return nil
	}
	ch := m.followCh
	return func() tea.Msg {
		line, ok := <-ch
		if !ok {
			return logsFollowLineMsg{done: true}
		}
		return logsFollowLineMsg{line: line}
	}
}

// isContainerNotFound checks if the error indicates the container does not exist.
func isContainerNotFound(err error) bool {
	if err == nil {
		return false
	}
	msg := strings.ToLower(err.Error())
	return strings.Contains(msg, "no such container") ||
		strings.Contains(msg, "not found") ||
		strings.Contains(msg, "no such")
}

// friendlyLogsError converts a raw error into a plain-language message.
func friendlyLogsError(err error) string {
	if err == nil {
		return ""
	}
	if err == context.DeadlineExceeded || strings.Contains(err.Error(), "deadline exceeded") {
		return "Timed out retrieving logs. The container may be unresponsive."
	}
	return "Could not retrieve logs. Check that Docker is running."
}
