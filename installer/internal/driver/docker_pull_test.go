package driver

import (
	"context"
	"io"
	"os/exec"
	"testing"
	"time"

	"buddynet.dev/installer/internal/domain"
)

func TestParsePullLine_IndeterminatePhase(t *testing.T) {
	layers := make(map[string]*layerProgress)

	lines := []string{
		"abc123: Pulling fs layer",
		"def456: Waiting",
		"aaa111: Verifying Checksum",
	}
	for _, line := range lines {
		parsePullLine(line, layers)
	}

	ev := computePullEvent(layers, "abc123: Pulling fs layer")
	if !ev.Indeterminate {
		t.Errorf("expected Indeterminate=true when no layer has size info, got false")
	}
	if ev.Fraction != 0 {
		t.Errorf("expected Fraction=0 for indeterminate, got %f", ev.Fraction)
	}
}

func TestParsePullLine_EmptyLayers(t *testing.T) {
	layers := make(map[string]*layerProgress)

	ev := computePullEvent(layers, "")
	if !ev.Indeterminate {
		t.Errorf("expected Indeterminate=true with no layers, got false")
	}
}

func TestParsePullLine_ProgressAggregation(t *testing.T) {
	layers := make(map[string]*layerProgress)

	parsePullLine("abc123: Downloading 1MB/5MB", layers)
	parsePullLine("def456: Downloading 2MB/10MB", layers)

	ev := computePullEvent(layers, "def456: Downloading 2MB/10MB")

	// Expected: (1MB + 2MB) / (5MB + 10MB) = 3/15 = 0.2
	expectedFraction := 0.2
	tolerance := 0.01
	if ev.Fraction < expectedFraction-tolerance || ev.Fraction > expectedFraction+tolerance {
		t.Errorf("expected fraction ~%f, got %f", expectedFraction, ev.Fraction)
	}
	if ev.Indeterminate {
		t.Errorf("expected Indeterminate=false when layers have size info")
	}
}

func TestParsePullLine_PullComplete(t *testing.T) {
	layers := make(map[string]*layerProgress)

	// First give the layer a known total.
	parsePullLine("abc123: Downloading 3MB/5MB", layers)
	// Then mark it complete.
	parsePullLine("abc123: Pull complete", layers)

	lp := layers["abc123"]
	if lp.current != lp.total {
		t.Errorf("expected current == total after Pull complete, got current=%d total=%d", lp.current, lp.total)
	}

	ev := computePullEvent(layers, "abc123: Pull complete")
	if ev.Fraction != 1.0 {
		t.Errorf("expected fraction=1.0 after single layer Pull complete, got %f", ev.Fraction)
	}
}

func TestParsePullLine_PullCompleteNoTotal(t *testing.T) {
	layers := make(map[string]*layerProgress)

	// Pull complete without prior size info should set total=1, current=1.
	parsePullLine("abc123: Pull complete", layers)

	lp := layers["abc123"]
	if lp.total != 1 || lp.current != 1 {
		t.Errorf("expected total=1, current=1 for Pull complete with no prior size, got total=%d current=%d", lp.total, lp.current)
	}
}

func TestParsePullLine_AlreadyExists(t *testing.T) {
	layers := make(map[string]*layerProgress)

	parsePullLine("abc123: Already exists", layers)

	lp := layers["abc123"]
	if lp.current != lp.total {
		t.Errorf("expected current == total after Already exists, got current=%d total=%d", lp.current, lp.total)
	}
	if lp.total == 0 {
		t.Errorf("expected non-zero total after Already exists")
	}
}

func TestParsePullLine_MixedLayers(t *testing.T) {
	layers := make(map[string]*layerProgress)

	parsePullLine("aaa111: Already exists", layers)
	parsePullLine("bbb222: Downloading 2MB/4MB", layers)
	parsePullLine("ccc333: Pull complete", layers)

	ev := computePullEvent(layers, "bbb222: Downloading 2MB/4MB")

	// aaa111: current=1, total=1 (Already exists, no prior size)
	// bbb222: current=2MB, total=4MB
	// ccc333: current=1, total=1 (Pull complete, no prior size)
	// fraction = (1 + 2MB + 1) / (1 + 4MB + 1)
	// Since 2MB = 2*1024*1024 = 2097152, 4MB = 4*1024*1024 = 4194304
	// fraction = (1 + 2097152 + 1) / (1 + 4194304 + 1) ≈ 0.5
	if ev.Fraction < 0.49 || ev.Fraction > 0.51 {
		t.Errorf("expected fraction ~0.5 for mixed layers, got %f", ev.Fraction)
	}
	if ev.Indeterminate {
		t.Errorf("expected Indeterminate=false for mixed layers with known totals")
	}
}

func TestParsePullLine_IgnoresNonMatchingLines(t *testing.T) {
	layers := make(map[string]*layerProgress)

	parsePullLine("Using default tag: latest", layers)
	parsePullLine("latest: Pulling from sfirat/registry", layers)
	parsePullLine("", layers)

	if len(layers) != 0 {
		t.Errorf("expected no layers from non-matching lines, got %d", len(layers))
	}
}

func TestStreamPullProgress_TickerCadence(t *testing.T) {
	// Use a pipe to simulate docker pull output. Write lines slowly and verify
	// that events arrive at least once per second due to the ticker.
	pr, pw := io.Pipe()

	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()

	// Create a no-op command that we can pass to streamPullProgress.
	// We use "true" which exits immediately, but we control the reader via the pipe.
	cmd := exec.CommandContext(ctx, "true")
	_ = cmd.Start()

	ch := make(chan domain.PullProgress, 64)

	go streamPullProgress(ctx, cmd, pr, ch)

	// Write an initial line to establish a layer with progress.
	_, _ = pw.Write([]byte("abc123: Downloading 1MB/10MB\n"))

	// Collect events for ~2.5 seconds without writing more data.
	// The ticker should fire at least twice in that window.
	var events []domain.PullProgress
	deadline := time.After(2600 * time.Millisecond)

	collecting := true
	for collecting {
		select {
		case ev, ok := <-ch:
			if !ok {
				collecting = false
			} else {
				events = append(events, ev)
			}
		case <-deadline:
			collecting = false
		}
	}

	// Close the writer to let the scanner finish.
	pw.Close()

	// Drain remaining events.
	for ev := range ch {
		events = append(events, ev)
	}

	// We expect at least 2 ticker-driven events in 2.5 seconds (ticker fires every 1s).
	// The final "done" event may also be present.
	tickerEvents := 0
	for _, ev := range events {
		if !ev.Done {
			tickerEvents++
		}
	}

	if tickerEvents < 2 {
		t.Errorf("expected at least 2 ticker-driven events in 2.5s, got %d (total events: %d)", tickerEvents, len(events))
	}

	// Verify the events carry the correct fraction from the initial line.
	for _, ev := range events {
		if !ev.Done && !ev.Indeterminate && ev.Fraction > 0 {
			// fraction should be ~0.1 (1MB/10MB)
			if ev.Fraction < 0.05 || ev.Fraction > 0.15 {
				t.Errorf("expected fraction ~0.1, got %f", ev.Fraction)
			}
			break
		}
	}
}

func TestStreamPullProgress_FinalEventOnCompletion(t *testing.T) {
	pr, pw := io.Pipe()

	ctx, cancel := context.WithTimeout(context.Background(), 5*time.Second)
	defer cancel()

	cmd := exec.CommandContext(ctx, "true")
	_ = cmd.Start()

	ch := make(chan domain.PullProgress, 64)

	go streamPullProgress(ctx, cmd, pr, ch)

	// Write progress lines and then close to simulate pull completion.
	_, _ = pw.Write([]byte("abc123: Downloading 5MB/10MB\n"))
	_, _ = pw.Write([]byte("abc123: Pull complete\n"))
	pw.Close()

	var events []domain.PullProgress
	timeout := time.After(3 * time.Second)
	for {
		select {
		case ev, ok := <-ch:
			if !ok {
				goto done
			}
			events = append(events, ev)
		case <-timeout:
			t.Fatal("timed out waiting for channel close")
		}
	}
done:

	if len(events) == 0 {
		t.Fatal("expected at least one event")
	}

	last := events[len(events)-1]
	if !last.Done {
		t.Errorf("expected final event to have Done=true")
	}
	if last.Fraction != 1.0 {
		t.Errorf("expected final event fraction=1.0, got %f", last.Fraction)
	}
}
