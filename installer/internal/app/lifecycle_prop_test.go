package app

import (
	"testing"

	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	tea "github.com/charmbracelet/bubbletea"
	"pgregory.net/rapid"
)

// Feature: registry-installer, Property 10: Lifecycle idempotence
// **Validates: Requirements 8.7, 8.8**
func TestProperty10_LifecycleIdempotence(t *testing.T) {
	t.Run("Start on already-running leaves running with no error", func(t *testing.T) {
		rapid.Check(t, func(rt *rapid.T) {
			// Generate an arbitrary image reference and host port for the running container.
			imageRef := rapid.OneOf(
				rapid.Just("sfirat/registry:latest"),
				rapid.Just("sfirat/registry:v1.0.0"),
				rapid.Just("sfirat/registry:v2.3.1-rc1"),
				rapid.StringMatching(`sfirat/registry:[a-zA-Z0-9._\-]{1,20}`),
			).Draw(rt, "imageRef")
			hostPort := rapid.IntRange(1, 65535).Draw(rt, "hostPort")

			fake := driver.NewFakeDockerClient()
			fake.State = driver.ContainerStateRunning

			// Inspect returns a running container with the generated attributes.
			fake.EnqueueInspect(domain.InspectResult{
				Exists:      true,
				DockerState: "running",
				ImageRef:    imageRef,
				HostPort:    hostPort,
			}, nil)

			cmd := StartCmd(fake)
			msg := cmd()

			done, ok := msg.(LifecycleDoneMsg)
			if !ok {
				rt.Fatalf("expected LifecycleDoneMsg, got %T", msg)
			}

			// Start on already-running must leave it running.
			if done.Status != domain.StatusRunning {
				rt.Fatalf("status: got %d, want %d (StatusRunning)", done.Status, domain.StatusRunning)
			}

			// Start on already-running must not produce an error.
			if done.Err != nil {
				rt.Fatalf("expected no error, got: %s", done.Err.Summary)
			}

			// The fake's internal state must remain running.
			if fake.State != driver.ContainerStateRunning {
				rt.Fatalf("fake state: got %d, want %d (ContainerStateRunning)", fake.State, driver.ContainerStateRunning)
			}

			// Start should NOT have been called on the docker client (only Inspect).
			calls := fake.Calls()
			for _, c := range calls {
				if c == "Start(buddynet-registry)" {
					rt.Fatal("Start should not be called on an already-running container")
				}
			}
		})
	})

	t.Run("Stop on already-stopped leaves stopped with no error", func(t *testing.T) {
		rapid.Check(t, func(rt *rapid.T) {
			// Generate an arbitrary docker state that maps to "stopped".
			stoppedState := rapid.SampledFrom([]string{
				"created", "paused", "restarting", "exited", "dead",
			}).Draw(rt, "stoppedState")
			imageRef := rapid.OneOf(
				rapid.Just("sfirat/registry:latest"),
				rapid.Just("sfirat/registry:v1.0.0"),
				rapid.Just("sfirat/registry:v2.3.1-rc1"),
				rapid.StringMatching(`sfirat/registry:[a-zA-Z0-9._\-]{1,20}`),
			).Draw(rt, "imageRef")
			hostPort := rapid.IntRange(1, 65535).Draw(rt, "hostPort")

			fake := driver.NewFakeDockerClient()
			fake.State = driver.ContainerStateStopped

			// Inspect returns a stopped container with the generated docker state.
			fake.EnqueueInspect(domain.InspectResult{
				Exists:      true,
				DockerState: stoppedState,
				ImageRef:    imageRef,
				HostPort:    hostPort,
			}, nil)

			cmd := StopCmd(fake)
			msg := cmd()

			done, ok := msg.(LifecycleDoneMsg)
			if !ok {
				rt.Fatalf("expected LifecycleDoneMsg, got %T", msg)
			}

			// Stop on already-stopped must leave it stopped.
			if done.Status != domain.StatusStopped {
				rt.Fatalf("status: got %d, want %d (StatusStopped)", done.Status, domain.StatusStopped)
			}

			// Stop on already-stopped must not produce an error.
			if done.Err != nil {
				rt.Fatalf("expected no error, got: %s", done.Err.Summary)
			}

			// The fake's internal state must remain stopped.
			if fake.State != driver.ContainerStateStopped {
				rt.Fatalf("fake state: got %d, want %d (ContainerStateStopped)", fake.State, driver.ContainerStateStopped)
			}

			// Stop should NOT have been called on the docker client (only Inspect).
			calls := fake.Calls()
			for _, c := range calls {
				if c == "Stop(buddynet-registry)" {
					rt.Fatal("Stop should not be called on an already-stopped container")
				}
			}
		})
	})
}

// Ensure the test uses tea.Cmd type (compile-time check).
var _ tea.Cmd = StartCmd(nil)
var _ tea.Cmd = StopCmd(nil)
