package app

import (
	"errors"
	"testing"

	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
)

func inspectRunning() domain.InspectResult {
	return domain.InspectResult{Exists: true, DockerState: "running"}
}

// TestRestartLifecycleOrdering_StopThenStart asserts that RestartCmd executes
// Stop followed by Start in that exact order against the DockerClient.
// Validates: Requirements 8.4
func TestRestartLifecycleOrdering_StopThenStart(t *testing.T) {
	fake := driver.NewFakeDockerClient()

	msg := runCmd(RestartCmd(fake))
	done, ok := msg.(LifecycleDoneMsg)
	if !ok {
		t.Fatalf("expected LifecycleDoneMsg, got %T", msg)
	}
	if done.Err != nil {
		t.Fatalf("unexpected error: %s", done.Err.Summary)
	}

	calls := fake.Calls()
	if len(calls) < 2 {
		t.Fatalf("expected at least 2 calls (Stop, Start), got %d: %v", len(calls), calls)
	}

	// The first two calls must be Stop then Start, in that exact order.
	if calls[0] != "Stop(buddynet-registry)" {
		t.Errorf("call[0]: got %q, want %q", calls[0], "Stop(buddynet-registry)")
	}
	if calls[1] != "Start(buddynet-registry)" {
		t.Errorf("call[1]: got %q, want %q", calls[1], "Start(buddynet-registry)")
	}

	// Verify Stop appears before Start (no interleaving or reversal).
	stopIdx := -1
	startIdx := -1
	for i, c := range calls {
		if c == "Stop(buddynet-registry)" && stopIdx == -1 {
			stopIdx = i
		}
		if c == "Start(buddynet-registry)" && startIdx == -1 {
			startIdx = i
		}
	}
	if stopIdx == -1 {
		t.Fatal("Stop(buddynet-registry) not found in call log")
	}
	if startIdx == -1 {
		t.Fatal("Start(buddynet-registry) not found in call log")
	}
	if stopIdx >= startIdx {
		t.Errorf("Stop (index %d) must precede Start (index %d)", stopIdx, startIdx)
	}
}

// TestRestartLifecycleOrdering_StopFailure_StartNotCalled asserts that when
// Stop fails during a restart, Start is never called.
// Validates: Requirements 8.4
func TestRestartLifecycleOrdering_StopFailure_StartNotCalled(t *testing.T) {
	fake := driver.NewFakeDockerClient()
	fake.EnqueueStop(errors.New("stop timed out"))
	// Provide an inspect result for the fallback status query.
	fake.EnqueueInspect(inspectRunning(), nil)

	msg := runCmd(RestartCmd(fake))
	done, ok := msg.(LifecycleDoneMsg)
	if !ok {
		t.Fatalf("expected LifecycleDoneMsg, got %T", msg)
	}
	if done.Err == nil {
		t.Fatal("expected an error when Stop fails, got nil")
	}

	calls := fake.Calls()
	for _, c := range calls {
		if c == "Start(buddynet-registry)" {
			t.Error("Start must not be called when Stop fails during restart")
		}
	}
}

// TestRestartLifecycleOrdering_NoExtraneousCalls asserts that restart issues
// exactly Stop, Start, and a final Inspect (for status reporting) with no
// other Docker operations.
// Validates: Requirements 8.4
func TestRestartLifecycleOrdering_NoExtraneousCalls(t *testing.T) {
	fake := driver.NewFakeDockerClient()
	fake.EnqueueInspect(inspectRunning(), nil)

	msg := runCmd(RestartCmd(fake))
	done, ok := msg.(LifecycleDoneMsg)
	if !ok {
		t.Fatalf("expected LifecycleDoneMsg, got %T", msg)
	}
	if done.Err != nil {
		t.Fatalf("unexpected error: %s", done.Err.Summary)
	}

	calls := fake.Calls()
	// Expected sequence: Stop, Start, Inspect (status check after start).
	expected := []string{
		"Stop(buddynet-registry)",
		"Start(buddynet-registry)",
		"Inspect(buddynet-registry)",
	}
	if len(calls) != len(expected) {
		t.Fatalf("calls: got %v, want %v", calls, expected)
	}
	for i, c := range calls {
		if c != expected[i] {
			t.Errorf("call[%d]: got %q, want %q", i, c, expected[i])
		}
	}
}
