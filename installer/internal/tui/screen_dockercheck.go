package tui

import (
	"context"
	"fmt"
	"strings"
	"time"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	"github.com/charmbracelet/bubbles/spinner"
	tea "github.com/charmbracelet/bubbletea"
)

// dockerCheckPhase tracks the current detection step.
type dockerCheckPhase int

const (
	phaseDetectCLI dockerCheckPhase = iota
	phasePingDaemon
	phaseInspectContainer
	phaseDone
)

// guidanceReason indicates why Docker is unavailable.
type guidanceReason int

const (
	reasonCLIMissing guidanceReason = iota
	reasonDaemonDown
)

// Messages emitted by async Docker detection commands.

type dockerCLIResultMsg struct {
	err error
}

type dockerPingResultMsg struct {
	err error
}

type dockerInspectResultMsg struct {
	result domain.InspectResult
	err    error
}

// screenTransitionMsg signals the root model to change screens.
type screenTransitionMsg struct {
	transition app.Transition
}

// DockerCheckModel implements the Docker availability check screen.
// It runs DetectCLI and Ping sequentially via tea.Cmd, then inspects
// for a managed container to determine the next screen.
type DockerCheckModel struct {
	state  *app.AppState
	theme  Theme
	docker driver.DockerClient
	spin   spinner.Model
	phase  dockerCheckPhase
	status string
}

// NewDockerCheckModel creates a DockerCheckModel ready for Init.
func NewDockerCheckModel(state *app.AppState, theme Theme, docker driver.DockerClient) DockerCheckModel {
	s := spinner.New()
	s.Spinner = spinner.Spinner{
		Frames: []string{"|", "/", "-", "\\"},
		FPS:    100 * time.Millisecond,
	}
	return DockerCheckModel{
		state:  state,
		theme:  theme,
		docker: docker,
		spin:   s,
		phase:  phaseDetectCLI,
		status: "Checking Docker CLI...",
	}
}

func (m DockerCheckModel) Init() tea.Cmd {
	return tea.Batch(m.spin.Tick, m.detectCLICmd())
}

func (m DockerCheckModel) Update(msg tea.Msg) (DockerCheckModel, tea.Cmd) {
	switch msg := msg.(type) {
	case spinner.TickMsg:
		var cmd tea.Cmd
		m.spin, cmd = m.spin.Update(msg)
		return m, cmd

	case dockerCLIResultMsg:
		if msg.err != nil {
			m.state.DockerCLI = false
			m.state.DockerDaemon = false
			return m, func() tea.Msg {
				return screenTransitionMsg{transition: app.TransitionDockerUnavailable}
			}
		}
		m.state.DockerCLI = true
		m.phase = phasePingDaemon
		m.status = "Checking Docker daemon..."
		return m, m.pingDaemonCmd()

	case dockerPingResultMsg:
		if msg.err != nil {
			m.state.DockerDaemon = false
			return m, func() tea.Msg {
				return screenTransitionMsg{transition: app.TransitionDockerUnavailable}
			}
		}
		m.state.DockerDaemon = true
		m.phase = phaseInspectContainer
		m.status = "Checking for managed container..."
		return m, m.inspectContainerCmd()

	case dockerInspectResultMsg:
		m.phase = phaseDone
		if msg.err != nil {
			// Inspect failed even though the CLI and daemon are reachable —
			// let the management menu's own status refresh sort this out
			// rather than routing to Guided Install as if nothing were
			// installed.
			return m, func() tea.Msg {
				return screenTransitionMsg{transition: app.TransitionDockerOKManaged}
			}
		}
		if !msg.result.Exists {
			m.state.Status = domain.StatusNotInstalled
			return m, func() tea.Msg {
				return screenTransitionMsg{transition: app.TransitionDockerOKNoContainer}
			}
		}
		m.state.Status = domain.MapContainerState(msg.result.DockerState, true)
		return m, func() tea.Msg {
			return screenTransitionMsg{transition: app.TransitionDockerOKManaged}
		}
	}

	return m, nil
}

func (m DockerCheckModel) View() string {
	var b strings.Builder
	b.WriteString(m.theme.Title.Render("Docker Check"))
	b.WriteByte('\n')
	b.WriteByte('\n')
	b.WriteString(fmt.Sprintf("  %s %s", m.spin.View(), m.status))
	b.WriteByte('\n')
	return b.String()
}

func (m DockerCheckModel) detectCLICmd() tea.Cmd {
	docker := m.docker
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
		defer cancel()
		err := docker.DetectCLI(ctx)
		return dockerCLIResultMsg{err: err}
	}
}

func (m DockerCheckModel) pingDaemonCmd() tea.Cmd {
	docker := m.docker
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		defer cancel()
		err := docker.Ping(ctx)
		return dockerPingResultMsg{err: err}
	}
}

func (m DockerCheckModel) inspectContainerCmd() tea.Cmd {
	docker := m.docker
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
		defer cancel()
		result, err := docker.Inspect(ctx, containerName)
		return dockerInspectResultMsg{result: result, err: err}
	}
}

// guidanceAutoRecheckInterval is how often the guidance screen automatically
// re-checks Docker availability while it's displayed, so a user who starts
// Docker Desktop doesn't have to remember to press "r" — the screen notices
// on its own and moves on.
const guidanceAutoRecheckInterval = 4 * time.Second

// guidanceAutoRecheckTickMsg triggers the next automatic re-check.
type guidanceAutoRecheckTickMsg struct{}

// DockerGuidanceModel displays platform-specific guidance when Docker is
// unavailable and provides a re-check control.
type DockerGuidanceModel struct {
	state    *app.AppState
	theme    Theme
	docker   driver.DockerClient
	reason   guidanceReason
	spin     spinner.Model
	checking bool
	auto     bool // true while the in-flight check was triggered automatically
	timeout  bool
}

// NewDockerGuidanceModel creates a guidance screen for the given reason.
func NewDockerGuidanceModel(state *app.AppState, theme Theme, docker driver.DockerClient, cliMissing bool) DockerGuidanceModel {
	reason := reasonDaemonDown
	if cliMissing {
		reason = reasonCLIMissing
	}
	s := spinner.New()
	s.Spinner = spinner.Spinner{
		Frames: []string{"|", "/", "-", "\\"},
		FPS:    100 * time.Millisecond,
	}
	return DockerGuidanceModel{
		state:  state,
		theme:  theme,
		docker: docker,
		reason: reason,
		spin:   s,
	}
}

func (m DockerGuidanceModel) Init() tea.Cmd {
	return m.scheduleAutoRecheck()
}

// scheduleAutoRecheck schedules the next automatic re-check tick.
func (m DockerGuidanceModel) scheduleAutoRecheck() tea.Cmd {
	return tea.Tick(guidanceAutoRecheckInterval, func(_ time.Time) tea.Msg {
		return guidanceAutoRecheckTickMsg{}
	})
}

func (m DockerGuidanceModel) Update(msg tea.Msg) (DockerGuidanceModel, tea.Cmd) {
	switch msg := msg.(type) {
	case tea.KeyMsg:
		if msg.String() == "r" && !m.checking {
			m.checking = true
			m.auto = false
			m.timeout = false
			return m, tea.Batch(m.spin.Tick, m.recheckCmd())
		}

	case guidanceAutoRecheckTickMsg:
		if m.checking {
			return m, m.scheduleAutoRecheck()
		}
		m.checking = true
		m.auto = true
		return m, tea.Batch(m.spin.Tick, m.recheckCmd(), m.scheduleAutoRecheck())

	case spinner.TickMsg:
		if m.checking {
			var cmd tea.Cmd
			m.spin, cmd = m.spin.Update(msg)
			return m, cmd
		}

	case dockerRecheckResultMsg:
		m.checking = false
		if msg.timedOut {
			if !m.auto {
				m.timeout = true
			}
			return m, nil
		}
		if msg.cliOK && msg.daemonOK {
			m.state.DockerCLI = true
			m.state.DockerDaemon = true
			// Route based on managed container existence.
			if msg.managed {
				m.state.Status = domain.MapContainerState(msg.dockerState, true)
				return m, func() tea.Msg {
					return screenTransitionMsg{transition: app.TransitionDockerOKManaged}
				}
			}
			m.state.Status = domain.StatusNotInstalled
			return m, func() tea.Msg {
				return screenTransitionMsg{transition: app.TransitionDockerOKNoContainer}
			}
		}
		// Still unavailable after re-check (not a timeout, just failed).
		m.state.DockerCLI = msg.cliOK
		m.state.DockerDaemon = msg.daemonOK
		if !msg.cliOK {
			m.reason = reasonCLIMissing
		} else {
			m.reason = reasonDaemonDown
		}
		if !m.auto {
			m.timeout = true
		}
		return m, nil
	}

	return m, nil
}

func (m DockerGuidanceModel) View() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("Docker Unavailable"))
	b.WriteByte('\n')
	b.WriteByte('\n')

	switch m.reason {
	case reasonCLIMissing:
		b.WriteString("  Docker CLI not found.\n")
		b.WriteByte('\n')
		switch m.state.Platform.OS {
		case "darwin", "windows":
			b.WriteString("  Install Docker Desktop from docker.com\n")
		default:
			b.WriteString("  Install Docker Engine via your package manager\n")
		}
	case reasonDaemonDown:
		b.WriteString("  Docker CLI found, but the daemon is not reachable.\n")
		b.WriteByte('\n')
		switch m.state.Platform.OS {
		case "darwin", "windows":
			b.WriteString("  Start Docker Desktop and wait for it to initialize.\n")
		default:
			b.WriteString("  Start the Docker daemon: sudo systemctl start docker\n")
		}
	}

	b.WriteByte('\n')

	if m.checking {
		b.WriteString(fmt.Sprintf("  %s Checking...\n", m.spin.View()))
	} else if m.timeout {
		b.WriteString("  ")
		b.WriteString(m.theme.Error.Render("Docker remains unavailable."))
		b.WriteByte('\n')
		b.WriteByte('\n')
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render("[r] re-check"))
		b.WriteByte('\n')
	} else {
		b.WriteString("  ")
		b.WriteString(m.theme.KeyHint.Render("Checking automatically — press [r] to check now"))
		b.WriteByte('\n')
	}

	return b.String()
}

// dockerRecheckResultMsg carries the result of a re-check attempt.
type dockerRecheckResultMsg struct {
	cliOK       bool
	daemonOK    bool
	managed     bool
	dockerState string
	timedOut    bool
}

// recheckCmd runs the full detection sequence (CLI, daemon, inspect) and
// returns a single result message. Timeouts are enforced per-step.
func (m DockerGuidanceModel) recheckCmd() tea.Cmd {
	docker := m.docker
	return func() tea.Msg {
		// Step 1: Detect CLI (5s timeout).
		cliCtx, cliCancel := context.WithTimeout(context.Background(), 5*time.Second)
		cliErr := docker.DetectCLI(cliCtx)
		cliTimedOut := cliCtx.Err() != nil
		cliCancel()
		if cliErr != nil {
			if cliTimedOut {
				return dockerRecheckResultMsg{timedOut: true}
			}
			return dockerRecheckResultMsg{cliOK: false}
		}

		// Step 2: Ping daemon (10s timeout).
		pingCtx, pingCancel := context.WithTimeout(context.Background(), 10*time.Second)
		pingErr := docker.Ping(pingCtx)
		pingTimedOut := pingCtx.Err() != nil
		pingCancel()
		if pingErr != nil {
			if pingTimedOut {
				return dockerRecheckResultMsg{cliOK: true, timedOut: true}
			}
			return dockerRecheckResultMsg{cliOK: true, daemonOK: false}
		}

		// Step 3: Inspect managed container (10s timeout).
		inspCtx, inspCancel := context.WithTimeout(context.Background(), 10*time.Second)
		result, err := docker.Inspect(inspCtx, containerName)
		inspCancel()
		if err != nil {
			// Inspect failed even though the CLI and daemon are reachable —
			// treat as managed so the menu's own status refresh sorts it out.
			return dockerRecheckResultMsg{cliOK: true, daemonOK: true, managed: true}
		}
		if !result.Exists {
			return dockerRecheckResultMsg{cliOK: true, daemonOK: true, managed: false}
		}

		return dockerRecheckResultMsg{
			cliOK:       true,
			daemonOK:    true,
			managed:     true,
			dockerState: result.DockerState,
		}
	}
}
