package driver

import (
	"context"
	"io"
	"os/exec"
	"strings"
	"testing"
	"time"

	"buddynet.dev/installer/internal/domain"
)

// cannedPullOutput simulates realistic combined stdout/stderr from docker pull,
// including the initial indeterminate phase, layer progress, and completion.
const cannedPullOutput = `Using default tag: latest
latest: Pulling from sfirat/registry
a1b2c3d4e5f6: Pulling fs layer
b2c3d4e5f6a7: Pulling fs layer
c3d4e5f6a7b8: Pulling fs layer
d4e5f6a7b8c9: Waiting
a1b2c3d4e5f6: Downloading [>                                                  ]  512KB/10MB
b2c3d4e5f6a7: Downloading [=>                                                 ]  1MB/20MB
c3d4e5f6a7b8: Downloading [>                                                  ]  256KB/5MB
a1b2c3d4e5f6: Downloading [=========>                                         ]  5MB/10MB
b2c3d4e5f6a7: Downloading [=====>                                             ]  5MB/20MB
c3d4e5f6a7b8: Downloading [=========>                                         ]  2.5MB/5MB
d4e5f6a7b8c9: Already exists
a1b2c3d4e5f6: Downloading [===========================================>       ]  9MB/10MB
b2c3d4e5f6a7: Downloading [========================>                          ]  10MB/20MB
c3d4e5f6a7b8: Pull complete
a1b2c3d4e5f6: Pull complete
b2c3d4e5f6a7: Downloading [============================================>      ]  18MB/20MB
b2c3d4e5f6a7: Pull complete
Digest: sha256:abcdef1234567890
Status: Downloaded newer image for sfirat/registry:latest
`

func TestPullProgressIntegration_AggregatedFractions(t *testing.T) {
	// Feed canned output line by line and tick after each batch to collect events.
	// This tests that the parser correctly aggregates fractions across layers.
	pr, pw := io.Pipe()

	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()

	cmd := exec.CommandContext(ctx, "true")
	_ = cmd.Start()

	ch := make(chan domain.PullProgress, 64)
	fakeTick := make(chan time.Time, 32)

	go streamPullProgressWithTick(ctx, cmd, pr, ch, fakeTick)

	// Write the indeterminate phase lines (no size info yet).
	indeterminateLines := []string{
		"Using default tag: latest",
		"latest: Pulling from sfirat/registry",
		"a1b2c3d4e5f6: Pulling fs layer",
		"b2c3d4e5f6a7: Pulling fs layer",
		"c3d4e5f6a7b8: Pulling fs layer",
		"d4e5f6a7b8c9: Waiting",
	}
	for _, line := range indeterminateLines {
		_, _ = pw.Write([]byte(line + "\n"))
	}
	// Give the scanner goroutine time to process.
	time.Sleep(20 * time.Millisecond)

	// Tick to get the first event (should be indeterminate).
	fakeTick <- time.Now()
	ev := readEvent(t, ch, 2*time.Second)
	if !ev.Indeterminate {
		t.Fatalf("expected indeterminate phase when no layer has size info, got Indeterminate=%v, Fraction=%f", ev.Indeterminate, ev.Fraction)
	}

	// Write first batch of progress lines with size info.
	firstProgressLines := []string{
		"a1b2c3d4e5f6: Downloading [>                                                  ]  512KB/10MB",
		"b2c3d4e5f6a7: Downloading [=>                                                 ]  1MB/20MB",
		"c3d4e5f6a7b8: Downloading [>                                                  ]  256KB/5MB",
	}
	for _, line := range firstProgressLines {
		_, _ = pw.Write([]byte(line + "\n"))
	}
	time.Sleep(20 * time.Millisecond)

	// Tick to get the second event (should have a fraction).
	fakeTick <- time.Now()
	ev = readEvent(t, ch, 2*time.Second)
	if ev.Indeterminate {
		t.Fatalf("expected determinate progress after size info, got Indeterminate=true")
	}
	// Layers: a1=512KB/10MB, b2=1MB/20MB, c3=256KB/5MB, d4=0/0 (Waiting, no size)
	// Only layers with totals contribute: a1, b2, c3
	// fraction = (512*1024 + 1*1024*1024 + 256*1024) / (10*1024*1024 + 20*1024*1024 + 5*1024*1024)
	// = (524288 + 1048576 + 262144) / (10485760 + 20971520 + 5242880)
	// = 1835008 / 36700160 ≈ 0.05
	if ev.Fraction < 0.03 || ev.Fraction > 0.08 {
		t.Errorf("expected fraction ~0.05 for initial progress, got %f", ev.Fraction)
	}

	// Write more progress: layers advance significantly.
	midProgressLines := []string{
		"a1b2c3d4e5f6: Downloading [=========>                                         ]  5MB/10MB",
		"b2c3d4e5f6a7: Downloading [=====>                                             ]  5MB/20MB",
		"c3d4e5f6a7b8: Downloading [=========>                                         ]  2.5MB/5MB",
		"d4e5f6a7b8c9: Already exists",
	}
	for _, line := range midProgressLines {
		_, _ = pw.Write([]byte(line + "\n"))
	}
	time.Sleep(20 * time.Millisecond)

	fakeTick <- time.Now()
	ev = readEvent(t, ch, 2*time.Second)
	if ev.Indeterminate {
		t.Fatalf("expected determinate progress at mid-point")
	}
	// Layers: a1=5MB/10MB, b2=5MB/20MB, c3=2.5MB/5MB, d4=1/1 (Already exists)
	// fraction = (5*1024*1024 + 5*1024*1024 + 2.5*1024*1024 + 1) / (10*1024*1024 + 20*1024*1024 + 5*1024*1024 + 1)
	// ≈ 12.5MB / 35MB ≈ 0.357
	if ev.Fraction < 0.30 || ev.Fraction > 0.42 {
		t.Errorf("expected fraction ~0.36 at mid-point, got %f", ev.Fraction)
	}

	// Write completion lines.
	completionLines := []string{
		"a1b2c3d4e5f6: Pull complete",
		"b2c3d4e5f6a7: Pull complete",
		"c3d4e5f6a7b8: Pull complete",
	}
	for _, line := range completionLines {
		_, _ = pw.Write([]byte(line + "\n"))
	}
	time.Sleep(20 * time.Millisecond)

	fakeTick <- time.Now()
	ev = readEvent(t, ch, 2*time.Second)
	// All layers complete: fraction should be 1.0.
	if ev.Fraction < 0.99 {
		t.Errorf("expected fraction ~1.0 after all layers complete, got %f", ev.Fraction)
	}

	// Close the pipe to trigger the done event.
	pw.Close()
	ev = readEvent(t, ch, 2*time.Second)
	if !ev.Done {
		t.Errorf("expected final Done event after pipe close")
	}
	if ev.Fraction != 1.0 {
		t.Errorf("expected final fraction=1.0, got %f", ev.Fraction)
	}
}

func TestPullProgressIntegration_IndeterminatePhase(t *testing.T) {
	// Verify that the indeterminate phase persists until at least one layer
	// reports a total, even across multiple ticks.
	pr, pw := io.Pipe()

	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()

	cmd := exec.CommandContext(ctx, "true")
	_ = cmd.Start()

	ch := make(chan domain.PullProgress, 64)
	fakeTick := make(chan time.Time, 32)

	go streamPullProgressWithTick(ctx, cmd, pr, ch, fakeTick)

	// Write lines that never include size info.
	noSizeLines := []string{
		"Using default tag: latest",
		"latest: Pulling from sfirat/registry",
		"aaa111: Pulling fs layer",
		"bbb222: Waiting",
		"ccc333: Verifying Checksum",
	}
	for _, line := range noSizeLines {
		_, _ = pw.Write([]byte(line + "\n"))
	}
	time.Sleep(20 * time.Millisecond)

	// Tick multiple times: all events should be indeterminate.
	for i := 0; i < 3; i++ {
		fakeTick <- time.Now()
		ev := readEvent(t, ch, 2*time.Second)
		if !ev.Indeterminate {
			t.Fatalf("tick %d: expected Indeterminate=true, got false (Fraction=%f)", i, ev.Fraction)
		}
	}

	// Now write a line with size info.
	_, _ = pw.Write([]byte("aaa111: Downloading 1MB/5MB\n"))
	time.Sleep(20 * time.Millisecond)

	fakeTick <- time.Now()
	ev := readEvent(t, ch, 2*time.Second)
	if ev.Indeterminate {
		t.Fatalf("expected Indeterminate=false after size info, got true")
	}
	if ev.Fraction <= 0 {
		t.Errorf("expected positive fraction after size info, got %f", ev.Fraction)
	}

	pw.Close()
	// Drain remaining events.
	for range ch {
	}
}

func TestPullProgressIntegration_CadenceOneEventPerTick(t *testing.T) {
	// Verify that each tick produces exactly one event, satisfying the
	// >=1-event-per-second cadence requirement (R6.1, R6.2).
	pr, pw := io.Pipe()

	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()

	cmd := exec.CommandContext(ctx, "true")
	_ = cmd.Start()

	ch := make(chan domain.PullProgress, 64)
	fakeTick := make(chan time.Time, 32)

	go streamPullProgressWithTick(ctx, cmd, pr, ch, fakeTick)

	// Write some initial progress.
	_, _ = pw.Write([]byte("abc123: Downloading 2MB/10MB\n"))
	time.Sleep(20 * time.Millisecond)

	// Send 5 ticks and verify we get exactly 5 events (one per tick).
	const tickCount = 5
	for i := 0; i < tickCount; i++ {
		fakeTick <- time.Now()
	}

	// Give time for all events to be produced.
	time.Sleep(50 * time.Millisecond)

	// Count events received (non-blocking drain).
	var events []domain.PullProgress
	drainDone := false
	for !drainDone {
		select {
		case ev, ok := <-ch:
			if !ok {
				drainDone = true
			} else {
				events = append(events, ev)
			}
		default:
			drainDone = true
		}
	}

	if len(events) != tickCount {
		t.Errorf("expected exactly %d events (one per tick), got %d", tickCount, len(events))
	}

	// All events should carry the same fraction since no new data was written.
	for i, ev := range events {
		if ev.Indeterminate {
			t.Errorf("event %d: expected determinate, got indeterminate", i)
		}
		// fraction = 2MB/10MB = 0.2
		if ev.Fraction < 0.15 || ev.Fraction > 0.25 {
			t.Errorf("event %d: expected fraction ~0.2, got %f", i, ev.Fraction)
		}
	}

	pw.Close()
	// Drain remaining.
	for range ch {
	}
}

func TestPullProgressIntegration_CRDelimitedOutput(t *testing.T) {
	// Docker often uses \r to overwrite progress lines in-place.
	// Verify the parser handles \r-delimited output correctly.
	pr, pw := io.Pipe()

	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()

	cmd := exec.CommandContext(ctx, "true")
	_ = cmd.Start()

	ch := make(chan domain.PullProgress, 64)
	fakeTick := make(chan time.Time, 32)

	go streamPullProgressWithTick(ctx, cmd, pr, ch, fakeTick)

	// Write \r-delimited progress (simulating Docker's in-place updates).
	crOutput := strings.Join([]string{
		"abc123: Downloading 1MB/10MB",
		"abc123: Downloading 3MB/10MB",
		"abc123: Downloading 7MB/10MB",
	}, "\r")
	_, _ = pw.Write([]byte(crOutput + "\n"))
	time.Sleep(20 * time.Millisecond)

	fakeTick <- time.Now()
	ev := readEvent(t, ch, 2*time.Second)

	// The last \r-delimited line should win: 7MB/10MB = 0.7
	if ev.Indeterminate {
		t.Fatalf("expected determinate progress, got indeterminate")
	}
	if ev.Fraction < 0.65 || ev.Fraction > 0.75 {
		t.Errorf("expected fraction ~0.7 from last CR-delimited line, got %f", ev.Fraction)
	}

	pw.Close()
	for range ch {
	}
}

func TestPullProgressIntegration_FullSessionEndToEnd(t *testing.T) {
	// Feed the full canned output and verify the progression from indeterminate
	// through increasing fractions to completion.
	pr, pw := io.Pipe()

	ctx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()

	cmd := exec.CommandContext(ctx, "true")
	_ = cmd.Start()

	ch := make(chan domain.PullProgress, 64)
	fakeTick := make(chan time.Time, 32)

	go streamPullProgressWithTick(ctx, cmd, pr, ch, fakeTick)

	lines := strings.Split(cannedPullOutput, "\n")
	for _, line := range lines {
		if line != "" {
			_, _ = pw.Write([]byte(line + "\n"))
		}
	}
	time.Sleep(30 * time.Millisecond)

	// Tick several times to collect the final state.
	fakeTick <- time.Now()
	ev := readEvent(t, ch, 2*time.Second)

	// After all lines are written (all layers Pull complete), fraction should be 1.0.
	if ev.Fraction < 0.99 {
		t.Errorf("expected fraction ~1.0 after full session, got %f", ev.Fraction)
	}

	// Close pipe to trigger done.
	pw.Close()
	finalEv := readEvent(t, ch, 2*time.Second)
	if !finalEv.Done {
		t.Errorf("expected Done=true on final event")
	}
	if finalEv.Err != nil {
		t.Errorf("expected no error on successful pull, got %v", finalEv.Err)
	}
}

// readEvent reads a single event from the channel with a timeout.
func readEvent(t *testing.T, ch <-chan domain.PullProgress, timeout time.Duration) domain.PullProgress {
	t.Helper()
	select {
	case ev, ok := <-ch:
		if !ok {
			t.Fatal("channel closed unexpectedly")
		}
		return ev
	case <-time.After(timeout):
		t.Fatal("timed out waiting for pull progress event")
		return domain.PullProgress{}
	}
}
