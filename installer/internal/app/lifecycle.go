package app

import (
	"context"
	"time"

	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	tea "github.com/charmbracelet/bubbletea"
)

const (
	lifecycleTimeout = 30 * time.Second
	containerName    = "buddynet-registry"
)

// LifecycleAction identifies which lifecycle operation was performed.
type LifecycleAction int

const (
	ActionStart LifecycleAction = iota
	ActionStop
	ActionRestart
)

// LifecycleDoneMsg is emitted when a lifecycle action completes (success or failure).
type LifecycleDoneMsg struct {
	Action LifecycleAction
	Status domain.ContainerStatus
	Err    *domain.FriendlyError
}

// StartCmd returns a tea.Cmd that starts the managed container.
// If the container is already running, it leaves it running and reports success.
func StartCmd(docker driver.DockerClient) tea.Cmd {
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), lifecycleTimeout)
		defer cancel()

		status, err := inspectCurrentState(ctx, docker)
		if err != nil {
			friendly := domain.ToFriendlyError(err)
			return LifecycleDoneMsg{Action: ActionStart, Status: status, Err: &friendly}
		}

		if status == domain.StatusRunning {
			return LifecycleDoneMsg{Action: ActionStart, Status: domain.StatusRunning}
		}

		if err := docker.Start(ctx, containerName); err != nil {
			friendly := timeoutOrFriendly(ctx, err, "start")
			resultStatus := inspectOrFallback(ctx, docker, domain.StatusStopped)
			return LifecycleDoneMsg{Action: ActionStart, Status: resultStatus, Err: &friendly}
		}

		resultStatus := inspectOrFallback(ctx, docker, domain.StatusRunning)
		return LifecycleDoneMsg{Action: ActionStart, Status: resultStatus}
	}
}

// StopCmd returns a tea.Cmd that stops the managed container.
// If the container is already stopped, it leaves it stopped and reports success.
func StopCmd(docker driver.DockerClient) tea.Cmd {
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), lifecycleTimeout)
		defer cancel()

		status, err := inspectCurrentState(ctx, docker)
		if err != nil {
			friendly := domain.ToFriendlyError(err)
			return LifecycleDoneMsg{Action: ActionStop, Status: status, Err: &friendly}
		}

		if status == domain.StatusStopped {
			return LifecycleDoneMsg{Action: ActionStop, Status: domain.StatusStopped}
		}

		if err := docker.Stop(ctx, containerName); err != nil {
			friendly := timeoutOrFriendly(ctx, err, "stop")
			resultStatus := inspectOrFallback(ctx, docker, domain.StatusRunning)
			return LifecycleDoneMsg{Action: ActionStop, Status: resultStatus, Err: &friendly}
		}

		resultStatus := inspectOrFallback(ctx, docker, domain.StatusStopped)
		return LifecycleDoneMsg{Action: ActionStop, Status: resultStatus}
	}
}

// RestartCmd returns a tea.Cmd that stops then starts the managed container.
func RestartCmd(docker driver.DockerClient) tea.Cmd {
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), lifecycleTimeout)
		defer cancel()

		if err := docker.Stop(ctx, containerName); err != nil {
			friendly := timeoutOrFriendly(ctx, err, "stop (during restart)")
			resultStatus := inspectOrFallback(ctx, docker, domain.StatusRunning)
			return LifecycleDoneMsg{Action: ActionRestart, Status: resultStatus, Err: &friendly}
		}

		if err := docker.Start(ctx, containerName); err != nil {
			friendly := timeoutOrFriendly(ctx, err, "start (during restart)")
			resultStatus := inspectOrFallback(ctx, docker, domain.StatusStopped)
			return LifecycleDoneMsg{Action: ActionRestart, Status: resultStatus, Err: &friendly}
		}

		resultStatus := inspectOrFallback(ctx, docker, domain.StatusRunning)
		return LifecycleDoneMsg{Action: ActionRestart, Status: resultStatus}
	}
}

// inspectCurrentState queries Docker for the current container state and maps
// it to a ContainerStatus.
func inspectCurrentState(ctx context.Context, docker driver.DockerClient) (domain.ContainerStatus, error) {
	result, err := docker.Inspect(ctx, containerName)
	if err != nil {
		return domain.StatusUnavailable, err
	}
	return domain.MapContainerState(result.DockerState, result.Exists), nil
}

// inspectOrFallback attempts to inspect the container for its current state.
// If the inspect fails, it returns the provided fallback status.
func inspectOrFallback(ctx context.Context, docker driver.DockerClient, fallback domain.ContainerStatus) domain.ContainerStatus {
	result, err := docker.Inspect(ctx, containerName)
	if err != nil {
		return fallback
	}
	return domain.MapContainerState(result.DockerState, result.Exists)
}

// timeoutOrFriendly produces a FriendlyError, using a timeout-specific message
// when the context deadline was exceeded.
func timeoutOrFriendly(ctx context.Context, err error, action string) domain.FriendlyError {
	if ctx.Err() != nil {
		return domain.FriendlyError{
			Summary:     "The " + action + " operation did not complete within 30 seconds.",
			Suggestions: []string{"Check that Docker is running and responsive.", "Try the operation again."},
			Detail:      err.Error(),
			Recoverable: true,
		}
	}
	return domain.ToFriendlyError(err)
}
