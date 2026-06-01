package app

import (
	"errors"
	"testing"

	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	tea "github.com/charmbracelet/bubbletea"
)

func runCmd(cmd tea.Cmd) tea.Msg { return cmd() }
func run(cmd tea.Cmd) tea.Msg  { return cmd() }

func TestStartCmd(t *testing.T) {
	tests := []struct {
		name       string
		setup      func(*driver.FakeDockerClient)
		wantStatus domain.ContainerStatus
		wantErr    bool
		wantCalls  []string
	}{
		{
			name: "already running - idempotent",
			setup: func(f *driver.FakeDockerClient) {
				f.EnqueueInspect(domain.InspectResult{Exists: true, DockerState: "running"}, nil)
			},
			wantStatus: domain.StatusRunning,
			wantCalls:  []string{"Inspect(buddynet-registry)"},
		},
		{
			name: "stopped - starts successfully",
			setup: func(f *driver.FakeDockerClient) {
				f.EnqueueInspect(domain.InspectResult{Exists: true, DockerState: "exited"}, nil)
				f.EnqueueInspect(domain.InspectResult{Exists: true, DockerState: "running"}, nil)
			},
			wantStatus: domain.StatusRunning,
			wantCalls:  []string{"Inspect(buddynet-registry)", "Start(buddynet-registry)", "Inspect(buddynet-registry)"},
		},
		{
			name: "start fails - returns error",
			setup: func(f *driver.FakeDockerClient) {
				f.EnqueueInspect(domain.InspectResult{Exists: true, DockerState: "exited"}, nil)
				f.EnqueueStart(errors.New("engine failure"))
				f.EnqueueInspect(domain.InspectResult{Exists: true, DockerState: "exited"}, nil)
			},
			wantStatus: domain.StatusStopped,
			wantErr:    true,
		},
		{
			name: "inspect fails - returns unavailable",
			setup: func(f *driver.FakeDockerClient) {
				f.EnqueueInspect(domain.InspectResult{}, errors.New("inspect failed"))
			},
			wantStatus: domain.StatusUnavailable,
			wantErr:    true,
		},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			fake := driver.NewFakeDockerClient()
			tt.setup(fake)

			done := run(StartCmd(fake)).(LifecycleDoneMsg)

			if done.Action != ActionStart {
				t.Fatalf("action: got %d, want Start", done.Action)
			}
			if done.Status != tt.wantStatus {
				t.Fatalf("status: got %d, want %d", done.Status, tt.wantStatus)
			}
			if (done.Err != nil) != tt.wantErr {
				t.Fatalf("err: got %v, wantErr=%v", done.Err, tt.wantErr)
			}
			if tt.wantCalls != nil {
				calls := fake.Calls()
				if len(calls) != len(tt.wantCalls) {
					t.Fatalf("calls: got %v, want %v", calls, tt.wantCalls)
				}
				for i, c := range calls {
					if c != tt.wantCalls[i] {
						t.Fatalf("call[%d]: got %q, want %q", i, c, tt.wantCalls[i])
					}
				}
			}
		})
	}
}

func TestStopCmd(t *testing.T) {
	tests := []struct {
		name       string
		setup      func(*driver.FakeDockerClient)
		wantStatus domain.ContainerStatus
		wantErr    bool
	}{
		{
			name: "already stopped - idempotent",
			setup: func(f *driver.FakeDockerClient) {
				f.EnqueueInspect(domain.InspectResult{Exists: true, DockerState: "exited"}, nil)
			},
			wantStatus: domain.StatusStopped,
		},
		{
			name: "running - stops successfully",
			setup: func(f *driver.FakeDockerClient) {
				f.EnqueueInspect(domain.InspectResult{Exists: true, DockerState: "running"}, nil)
				f.EnqueueInspect(domain.InspectResult{Exists: true, DockerState: "exited"}, nil)
			},
			wantStatus: domain.StatusStopped,
		},
		{
			name: "stop fails",
			setup: func(f *driver.FakeDockerClient) {
				f.EnqueueInspect(domain.InspectResult{Exists: true, DockerState: "running"}, nil)
				f.EnqueueStop(errors.New("stop failed"))
				f.EnqueueInspect(domain.InspectResult{Exists: true, DockerState: "running"}, nil)
			},
			wantStatus: domain.StatusRunning,
			wantErr:    true,
		},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			fake := driver.NewFakeDockerClient()
			tt.setup(fake)

			done := run(StopCmd(fake)).(LifecycleDoneMsg)

			if done.Action != ActionStop {
				t.Fatalf("action: got %d, want Stop", done.Action)
			}
			if done.Status != tt.wantStatus {
				t.Fatalf("status: got %d, want %d", done.Status, tt.wantStatus)
			}
			if (done.Err != nil) != tt.wantErr {
				t.Fatalf("err: got %v, wantErr=%v", done.Err, tt.wantErr)
			}
		})
	}
}

func TestRestartCmd(t *testing.T) {
	tests := []struct {
		name       string
		setup      func(*driver.FakeDockerClient)
		wantStatus domain.ContainerStatus
		wantErr    bool
	}{
		{
			name: "success",
			setup: func(f *driver.FakeDockerClient) {
				f.EnqueueInspect(domain.InspectResult{Exists: true, DockerState: "running"}, nil)
			},
			wantStatus: domain.StatusRunning,
		},
		{
			name: "stop fails - start not called",
			setup: func(f *driver.FakeDockerClient) {
				f.EnqueueStop(errors.New("stop failed"))
				f.EnqueueInspect(domain.InspectResult{Exists: true, DockerState: "running"}, nil)
			},
			wantStatus: domain.StatusRunning,
			wantErr:    true,
		},
		{
			name: "start fails after stop",
			setup: func(f *driver.FakeDockerClient) {
				f.EnqueueStart(errors.New("start failed"))
				f.EnqueueInspect(domain.InspectResult{Exists: true, DockerState: "exited"}, nil)
			},
			wantStatus: domain.StatusStopped,
			wantErr:    true,
		},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			fake := driver.NewFakeDockerClient()
			tt.setup(fake)

			done := run(RestartCmd(fake)).(LifecycleDoneMsg)

			if done.Action != ActionRestart {
				t.Fatalf("action: got %d, want Restart", done.Action)
			}
			if done.Status != tt.wantStatus {
				t.Fatalf("status: got %d, want %d", done.Status, tt.wantStatus)
			}
			if (done.Err != nil) != tt.wantErr {
				t.Fatalf("err: got %v, wantErr=%v", done.Err, tt.wantErr)
			}
		})
	}
}
