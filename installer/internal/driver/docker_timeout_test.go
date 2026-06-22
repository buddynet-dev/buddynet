package driver

import (
	"context"
	"errors"
	"testing"
	"time"
)

func TestCLIDockerClient_DetectCLI_ExpiredContext(t *testing.T) {
	client := NewCLIDockerClient()

	ctx, cancel := context.WithCancel(context.Background())
	cancel()

	err := client.DetectCLI(ctx)
	if err == nil {
		t.Fatal("DetectCLI with expired context: expected error, got nil")
	}
}

func TestCLIDockerClient_Ping_ExpiredContext(t *testing.T) {
	client := NewCLIDockerClient()

	ctx, cancel := context.WithCancel(context.Background())
	cancel()

	err := client.Ping(ctx)
	if err == nil {
		t.Fatal("Ping with expired context: expected error, got nil")
	}
}

func TestFakeDockerClient_DetectCLI_DeadlineElapse(t *testing.T) {
	fake := NewFakeDockerClient()
	fake.DetectCLIDelay = 500 * time.Millisecond

	ctx, cancel := context.WithTimeout(context.Background(), 50*time.Millisecond)
	defer cancel()

	start := time.Now()
	err := fake.DetectCLI(ctx)
	elapsed := time.Since(start)

	if err == nil {
		t.Fatal("DetectCLI: expected error when deadline elapses, got nil")
	}
	if !errors.Is(err, context.DeadlineExceeded) {
		t.Fatalf("DetectCLI: expected context.DeadlineExceeded, got %v", err)
	}
	if elapsed >= 500*time.Millisecond {
		t.Fatalf("DetectCLI: should have returned early due to deadline, took %v", elapsed)
	}
}

func TestFakeDockerClient_Ping_DeadlineElapse(t *testing.T) {
	fake := NewFakeDockerClient()
	fake.PingDelay = 500 * time.Millisecond

	ctx, cancel := context.WithTimeout(context.Background(), 50*time.Millisecond)
	defer cancel()

	start := time.Now()
	err := fake.Ping(ctx)
	elapsed := time.Since(start)

	if err == nil {
		t.Fatal("Ping: expected error when deadline elapses, got nil")
	}
	if !errors.Is(err, context.DeadlineExceeded) {
		t.Fatalf("Ping: expected context.DeadlineExceeded, got %v", err)
	}
	if elapsed >= 500*time.Millisecond {
		t.Fatalf("Ping: should have returned early due to deadline, took %v", elapsed)
	}
}

func TestFakeDockerClient_DetectCLI_SucceedsBeforeDeadline(t *testing.T) {
	fake := NewFakeDockerClient()
	fake.DetectCLIDelay = 10 * time.Millisecond

	ctx, cancel := context.WithTimeout(context.Background(), 500*time.Millisecond)
	defer cancel()

	err := fake.DetectCLI(ctx)
	if err != nil {
		t.Fatalf("DetectCLI: expected success when delay < deadline, got %v", err)
	}
}

func TestFakeDockerClient_Ping_SucceedsBeforeDeadline(t *testing.T) {
	fake := NewFakeDockerClient()
	fake.PingDelay = 10 * time.Millisecond

	ctx, cancel := context.WithTimeout(context.Background(), 500*time.Millisecond)
	defer cancel()

	err := fake.Ping(ctx)
	if err != nil {
		t.Fatalf("Ping: expected success when delay < deadline, got %v", err)
	}
}

func TestFakeDockerClient_DetectCLI_CancelledContext(t *testing.T) {
	fake := NewFakeDockerClient()
	fake.DetectCLIDelay = 500 * time.Millisecond

	ctx, cancel := context.WithCancel(context.Background())

	go func() {
		time.Sleep(50 * time.Millisecond)
		cancel()
	}()

	start := time.Now()
	err := fake.DetectCLI(ctx)
	elapsed := time.Since(start)

	if err == nil {
		t.Fatal("DetectCLI: expected error when context cancelled, got nil")
	}
	if !errors.Is(err, context.Canceled) {
		t.Fatalf("DetectCLI: expected context.Canceled, got %v", err)
	}
	if elapsed >= 500*time.Millisecond {
		t.Fatalf("DetectCLI: should have returned early due to cancellation, took %v", elapsed)
	}
}

func TestFakeDockerClient_Ping_CancelledContext(t *testing.T) {
	fake := NewFakeDockerClient()
	fake.PingDelay = 500 * time.Millisecond

	ctx, cancel := context.WithCancel(context.Background())

	go func() {
		time.Sleep(50 * time.Millisecond)
		cancel()
	}()

	start := time.Now()
	err := fake.Ping(ctx)
	elapsed := time.Since(start)

	if err == nil {
		t.Fatal("Ping: expected error when context cancelled, got nil")
	}
	if !errors.Is(err, context.Canceled) {
		t.Fatalf("Ping: expected context.Canceled, got %v", err)
	}
	if elapsed >= 500*time.Millisecond {
		t.Fatalf("Ping: should have returned early due to cancellation, took %v", elapsed)
	}
}
