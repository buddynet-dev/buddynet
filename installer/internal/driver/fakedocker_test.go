package driver

import (
	"context"
	"errors"
	"sync"
	"testing"

	"buddynet.dev/installer/internal/domain"
)

func TestFakeDockerClient_RecordsCallOrder(t *testing.T) {
	fake := NewFakeDockerClient()
	ctx := context.Background()

	_ = fake.DetectCLI(ctx)
	_ = fake.Ping(ctx)
	_, _ = fake.Pull(ctx, "sfirat/registry:latest")
	_ = fake.Start(ctx, "buddynet-registry")
	_ = fake.Stop(ctx, "buddynet-registry")

	calls := fake.Calls()
	expected := []string{
		"DetectCLI",
		"Ping",
		"Pull(sfirat/registry:latest)",
		"Start(buddynet-registry)",
		"Stop(buddynet-registry)",
	}

	if len(calls) != len(expected) {
		t.Fatalf("got %d calls, want %d", len(calls), len(expected))
	}
	for i, c := range calls {
		if c != expected[i] {
			t.Errorf("call[%d] = %q, want %q", i, c, expected[i])
		}
	}
}

func TestFakeDockerClient_ScriptedResponses(t *testing.T) {
	fake := NewFakeDockerClient()
	ctx := context.Background()

	errFirst := errors.New("first")
	errSecond := errors.New("second")

	fake.EnqueueDetectCLI(errFirst)
	fake.EnqueueDetectCLI(errSecond)

	if err := fake.DetectCLI(ctx); err != errFirst {
		t.Errorf("first call: got %v, want %v", err, errFirst)
	}
	if err := fake.DetectCLI(ctx); err != errSecond {
		t.Errorf("second call: got %v, want %v", err, errSecond)
	}
	// Third call falls through to default (nil).
	if err := fake.DetectCLI(ctx); err != nil {
		t.Errorf("third call: got %v, want nil", err)
	}
}

func TestFakeDockerClient_DefaultError(t *testing.T) {
	fake := NewFakeDockerClient()
	ctx := context.Background()

	defaultErr := errors.New("default ping error")
	fake.DefaultPingErr = defaultErr

	if err := fake.Ping(ctx); err != defaultErr {
		t.Errorf("got %v, want %v", err, defaultErr)
	}
}

func TestFakeDockerClient_PullStreamsEvents(t *testing.T) {
	fake := NewFakeDockerClient()
	ctx := context.Background()

	fake.PullEvents = []domain.PullProgress{
		{Status: "Pulling layer 1", Fraction: 0.25, Indeterminate: false},
		{Status: "Pulling layer 2", Fraction: 0.75, Indeterminate: false},
		{Status: "Pull complete", Fraction: 1.0, Done: true},
	}

	ch, err := fake.Pull(ctx, "sfirat/registry:latest")
	if err != nil {
		t.Fatalf("Pull returned error: %v", err)
	}

	var received []domain.PullProgress
	for ev := range ch {
		received = append(received, ev)
	}

	if len(received) != 3 {
		t.Fatalf("got %d events, want 3", len(received))
	}
	if received[2].Fraction != 1.0 || !received[2].Done {
		t.Errorf("final event: fraction=%f, done=%t", received[2].Fraction, received[2].Done)
	}
}

func TestFakeDockerClient_LogsStreamsLines(t *testing.T) {
	fake := NewFakeDockerClient()
	ctx := context.Background()

	fake.LogLines = []string{"line1", "line2", "line3"}

	ch, err := fake.Logs(ctx, "buddynet-registry", domain.LogOptions{Tail: 100, Follow: false})
	if err != nil {
		t.Fatalf("Logs returned error: %v", err)
	}

	var received []string
	for line := range ch {
		received = append(received, line)
	}

	if len(received) != 3 {
		t.Fatalf("got %d lines, want 3", len(received))
	}
	if received[0] != "line1" || received[2] != "line3" {
		t.Errorf("unexpected lines: %v", received)
	}
}

func TestFakeDockerClient_ContainerStateTracking(t *testing.T) {
	fake := NewFakeDockerClient()
	ctx := context.Background()

	if fake.State != ContainerStateNone {
		t.Fatalf("initial state: got %d, want %d", fake.State, ContainerStateNone)
	}

	spec := domain.ContainerSpec{Name: "buddynet-registry"}
	_ = fake.CreateAndStart(ctx, spec)
	if fake.State != ContainerStateRunning {
		t.Errorf("after CreateAndStart: got %d, want %d", fake.State, ContainerStateRunning)
	}

	_ = fake.Stop(ctx, "buddynet-registry")
	if fake.State != ContainerStateStopped {
		t.Errorf("after Stop: got %d, want %d", fake.State, ContainerStateStopped)
	}

	_ = fake.Start(ctx, "buddynet-registry")
	if fake.State != ContainerStateRunning {
		t.Errorf("after Start: got %d, want %d", fake.State, ContainerStateRunning)
	}

	_ = fake.Restart(ctx, "buddynet-registry")
	if fake.State != ContainerStateRunning {
		t.Errorf("after Restart: got %d, want %d", fake.State, ContainerStateRunning)
	}

	_ = fake.RemoveContainer(ctx, "buddynet-registry")
	if fake.State != ContainerStateNone {
		t.Errorf("after RemoveContainer: got %d, want %d", fake.State, ContainerStateNone)
	}
}

func TestFakeDockerClient_StateNotChangedOnError(t *testing.T) {
	fake := NewFakeDockerClient()
	ctx := context.Background()

	fake.State = ContainerStateStopped
	fake.EnqueueStart(errors.New("start failed"))

	_ = fake.Start(ctx, "buddynet-registry")
	if fake.State != ContainerStateStopped {
		t.Errorf("state changed on error: got %d, want %d", fake.State, ContainerStateStopped)
	}
}

func TestFakeDockerClient_InspectScripted(t *testing.T) {
	fake := NewFakeDockerClient()
	ctx := context.Background()

	expected := domain.InspectResult{
		Exists:      true,
		DockerState: "running",
		ImageRef:    "sfirat/registry:latest",
		HostPort:    1881,
	}
	fake.EnqueueInspect(expected, nil)

	result, err := fake.Inspect(ctx, "buddynet-registry")
	if err != nil {
		t.Fatalf("Inspect returned error: %v", err)
	}
	if result != expected {
		t.Errorf("got %+v, want %+v", result, expected)
	}
}

func TestFakeDockerClient_Reset(t *testing.T) {
	fake := NewFakeDockerClient()
	ctx := context.Background()

	fake.EnqueueDetectCLI(errors.New("err"))
	_ = fake.DetectCLI(ctx)
	fake.State = ContainerStateRunning

	fake.Reset()

	if len(fake.Calls()) != 0 {
		t.Error("calls not cleared after Reset")
	}
	if fake.State != ContainerStateNone {
		t.Error("state not cleared after Reset")
	}
}

func TestFakeDockerClient_ConcurrentSafety(t *testing.T) {
	fake := NewFakeDockerClient()
	ctx := context.Background()

	var wg sync.WaitGroup
	for i := 0; i < 50; i++ {
		wg.Add(1)
		go func() {
			defer wg.Done()
			_ = fake.DetectCLI(ctx)
			_ = fake.Ping(ctx)
			fake.Calls()
		}()
	}
	wg.Wait()

	calls := fake.Calls()
	if len(calls) != 100 {
		t.Errorf("expected 100 calls from concurrent goroutines, got %d", len(calls))
	}
}
