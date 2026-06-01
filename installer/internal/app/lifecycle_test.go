package app

import (
	"errors"
	"testing"

	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	tea "github.com/charmbracelet/bubbletea"
)

func runCmd(cmd tea.Cmd) tea.Msg {
	return cmd()
}

func TestStartCmd_AlreadyRunning_NoError(t *testing.T) {
	fake := driver.NewFakeDockerClient()
	fake.EnqueueInspect(domain.InspectResult{
		Exists:      true,
		DockerState: "running",
	}, nil)

	msg := runCmd(StartCmd(fake))
	done, ok := msg.(LifecycleDoneMsg)
	if !ok {
		t.Fatalf("expected LifecycleDoneMsg, got %T", msg)
	}

	if done.Action != ActionStart {
		t.Errorf("action: got %d, want %d", done.Action, ActionStart)
	}
	if done.Status != domain.StatusRunning {
		t.Errorf("status: got %d, want %d", done.Status, domain.StatusRunning)
	}
	if done.Err != nil {
		t.Errorf("expected no error, got %v", done.Err)
	}

	calls := fake.Calls()
	if len(calls) != 1 || calls[0] != "Inspect(buddynet-registry)" {
		t.Errorf("expected only Inspect call, got %v", calls)
	}
}

func TestStartCmd_Stopped_StartsSuccessfully(t *testing.T) {
	fake := driver.NewFakeDockerClient()
	// First inspect: container is stopped.
	fake.EnqueueInspect(domain.InspectResult{
		Exists:      true,
		DockerState: "exited",
	}, nil)
	// After start, inspect shows running.
	fake.EnqueueInspect(domain.InspectResult{
		Exists:      true,
		DockerState: "running",
	}, nil)

	msg := runCmd(StartCmd(fake))
	done := msg.(LifecycleDoneMsg)

	if done.Status != domain.StatusRunning {
		t.Errorf("status: got %d, want %d", done.Status, domain.StatusRunning)
	}
	if done.Err != nil {
		t.Errorf("expected no error, got %v", done.Err)
	}

	calls := fake.Calls()
	expected := []string{"Inspect(buddynet-registry)", "Start(buddynet-registry)", "Inspect(buddynet-registry)"}
	if len(calls) != len(expected) {
		t.Fatalf("calls: got %v, want %v", calls, expected)
	}
	for i, c := range calls {
		if c != expected[i] {
			t.Errorf("call[%d]: got %q, want %q", i, c, expected[i])
		}
	}
}

func TestStartCmd_Failure_ReturnsFriendlyError(t *testing.T) {
	fake := driver.NewFakeDockerClient()
	fake.EnqueueInspect(domain.InspectResult{
		Exists:      true,
		DockerState: "exited",
	}, nil)
	fake.EnqueueStart(errors.New("container engine failure"))
	// Inspect after failure shows still stopped.
	fake.EnqueueInspect(domain.InspectResult{
		Exists:      true,
		DockerState: "exited",
	}, nil)

	msg := runCmd(StartCmd(fake))
	done := msg.(LifecycleDoneMsg)

	if done.Err == nil {
		t.Fatal("expected an error, got nil")
	}
	if done.Status != domain.StatusStopped {
		t.Errorf("status: got %d, want %d", done.Status, domain.StatusStopped)
	}
	if done.Err.Summary == "" {
		t.Error("expected non-empty error summary")
	}
}

func TestStopCmd_AlreadyStopped_NoError(t *testing.T) {
	fake := driver.NewFakeDockerClient()
	fake.EnqueueInspect(domain.InspectResult{
		Exists:      true,
		DockerState: "exited",
	}, nil)

	msg := runCmd(StopCmd(fake))
	done := msg.(LifecycleDoneMsg)

	if done.Action != ActionStop {
		t.Errorf("action: got %d, want %d", done.Action, ActionStop)
	}
	if done.Status != domain.StatusStopped {
		t.Errorf("status: got %d, want %d", done.Status, domain.StatusStopped)
	}
	if done.Err != nil {
		t.Errorf("expected no error, got %v", done.Err)
	}

	calls := fake.Calls()
	if len(calls) != 1 || calls[0] != "Inspect(buddynet-registry)" {
		t.Errorf("expected only Inspect call, got %v", calls)
	}
}

func TestStopCmd_Running_StopsSuccessfully(t *testing.T) {
	fake := driver.NewFakeDockerClient()
	fake.EnqueueInspect(domain.InspectResult{
		Exists:      true,
		DockerState: "running",
	}, nil)
	fake.EnqueueInspect(domain.InspectResult{
		Exists:      true,
		DockerState: "exited",
	}, nil)

	msg := runCmd(StopCmd(fake))
	done := msg.(LifecycleDoneMsg)

	if done.Status != domain.StatusStopped {
		t.Errorf("status: got %d, want %d", done.Status, domain.StatusStopped)
	}
	if done.Err != nil {
		t.Errorf("expected no error, got %v", done.Err)
	}
}

func TestStopCmd_Failure_ReturnsFriendlyError(t *testing.T) {
	fake := driver.NewFakeDockerClient()
	fake.EnqueueInspect(domain.InspectResult{
		Exists:      true,
		DockerState: "running",
	}, nil)
	fake.EnqueueStop(errors.New("stop failed"))
	fake.EnqueueInspect(domain.InspectResult{
		Exists:      true,
		DockerState: "running",
	}, nil)

	msg := runCmd(StopCmd(fake))
	done := msg.(LifecycleDoneMsg)

	if done.Err == nil {
		t.Fatal("expected an error, got nil")
	}
	if done.Status != domain.StatusRunning {
		t.Errorf("status: got %d, want %d", done.Status, domain.StatusRunning)
	}
}

func TestRestartCmd_Success_StopsThenStarts(t *testing.T) {
	fake := driver.NewFakeDockerClient()
	// After restart, inspect shows running.
	fake.EnqueueInspect(domain.InspectResult{
		Exists:      true,
		DockerState: "running",
	}, nil)

	msg := runCmd(RestartCmd(fake))
	done := msg.(LifecycleDoneMsg)

	if done.Action != ActionRestart {
		t.Errorf("action: got %d, want %d", done.Action, ActionRestart)
	}
	if done.Status != domain.StatusRunning {
		t.Errorf("status: got %d, want %d", done.Status, domain.StatusRunning)
	}
	if done.Err != nil {
		t.Errorf("expected no error, got %v", done.Err)
	}

	calls := fake.Calls()
	if len(calls) < 2 {
		t.Fatalf("expected at least Stop and Start calls, got %v", calls)
	}
	if calls[0] != "Stop(buddynet-registry)" {
		t.Errorf("first call: got %q, want Stop(buddynet-registry)", calls[0])
	}
	if calls[1] != "Start(buddynet-registry)" {
		t.Errorf("second call: got %q, want Start(buddynet-registry)", calls[1])
	}
}

func TestRestartCmd_StopFails_ReportsError(t *testing.T) {
	fake := driver.NewFakeDockerClient()
	fake.EnqueueStop(errors.New("stop failed"))
	fake.EnqueueInspect(domain.InspectResult{
		Exists:      true,
		DockerState: "running",
	}, nil)

	msg := runCmd(RestartCmd(fake))
	done := msg.(LifecycleDoneMsg)

	if done.Err == nil {
		t.Fatal("expected an error, got nil")
	}
	if done.Action != ActionRestart {
		t.Errorf("action: got %d, want %d", done.Action, ActionRestart)
	}

	// Start should not have been called.
	calls := fake.Calls()
	for _, c := range calls {
		if c == "Start(buddynet-registry)" {
			t.Error("Start should not be called when Stop fails during restart")
		}
	}
}

func TestRestartCmd_StartFails_ReportsError(t *testing.T) {
	fake := driver.NewFakeDockerClient()
	fake.EnqueueStart(errors.New("start failed"))
	fake.EnqueueInspect(domain.InspectResult{
		Exists:      true,
		DockerState: "exited",
	}, nil)

	msg := runCmd(RestartCmd(fake))
	done := msg.(LifecycleDoneMsg)

	if done.Err == nil {
		t.Fatal("expected an error, got nil")
	}
	if done.Status != domain.StatusStopped {
		t.Errorf("status: got %d, want %d", done.Status, domain.StatusStopped)
	}
}

func TestStartCmd_InspectFails_ReportsError(t *testing.T) {
	fake := driver.NewFakeDockerClient()
	fake.EnqueueInspect(domain.InspectResult{}, errors.New("inspect failed"))

	msg := runCmd(StartCmd(fake))
	done := msg.(LifecycleDoneMsg)

	if done.Err == nil {
		t.Fatal("expected an error, got nil")
	}
	if done.Status != domain.StatusUnavailable {
		t.Errorf("status: got %d, want %d", done.Status, domain.StatusUnavailable)
	}
}
