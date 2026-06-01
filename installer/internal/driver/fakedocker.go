package driver

import (
	"context"
	"fmt"
	"sync"
	"time"

	"buddynet.dev/installer/internal/domain"
)

// ContainerState tracks the internal lifecycle state of a fake container.
type ContainerState int

const (
	ContainerStateNone    ContainerState = iota
	ContainerStateCreated
	ContainerStateRunning
	ContainerStateStopped
)

// CallResult holds a scripted response for a single method invocation.
type CallResult struct {
	InspectResult domain.InspectResult
	Err           error
}

// Compile-time interface satisfaction check.
var _ DockerClient = (*FakeDockerClient)(nil)

// FakeDockerClient is a scriptable, in-memory DockerClient for deterministic testing.
// It records all method calls in order, supports per-call or default responses,
// canned pull/log streams, and internal container state tracking.
// Safe for concurrent use.
type FakeDockerClient struct {
	mu sync.Mutex

	calls []string

	// Per-method scripted responses, consumed in order (FIFO).
	detectCLIResults    []CallResult
	pingResults         []CallResult
	pullResults         []CallResult
	createAndStartResults []CallResult
	startResults        []CallResult
	stopResults         []CallResult
	restartResults      []CallResult
	inspectResults      []CallResult
	logsResults         []CallResult
	removeContainerResults []CallResult
	removeImageResults  []CallResult

	// Simulated delays for methods. When non-zero, the method sleeps for
	// this duration (or until the context expires) before returning.
	DetectCLIDelay time.Duration
	PingDelay      time.Duration

	// Default responses used when the per-call queue is exhausted.
	DefaultDetectCLIErr    error
	DefaultPingErr         error
	DefaultPullErr         error
	DefaultCreateAndStartErr error
	DefaultStartErr        error
	DefaultStopErr         error
	DefaultRestartErr      error
	DefaultInspectResult   domain.InspectResult
	DefaultInspectErr      error
	DefaultLogsErr         error
	DefaultRemoveContainerErr error
	DefaultRemoveImageErr  error

	// Canned pull progress events sent when Pull is called.
	PullEvents []domain.PullProgress

	// Canned log lines sent when Logs is called.
	LogLines []string

	// Internal container state for realistic behavior.
	State ContainerState
}

// NewFakeDockerClient returns a FakeDockerClient with no scripted responses.
func NewFakeDockerClient() *FakeDockerClient {
	return &FakeDockerClient{}
}

// Calls returns a copy of the recorded call log.
func (f *FakeDockerClient) Calls() []string {
	f.mu.Lock()
	defer f.mu.Unlock()
	out := make([]string, len(f.calls))
	copy(out, f.calls)
	return out
}

// Reset clears all recorded calls, scripted responses, and internal state.
func (f *FakeDockerClient) Reset() {
	f.mu.Lock()
	defer f.mu.Unlock()

	f.calls = nil
	f.detectCLIResults = nil
	f.pingResults = nil
	f.pullResults = nil
	f.createAndStartResults = nil
	f.startResults = nil
	f.stopResults = nil
	f.restartResults = nil
	f.inspectResults = nil
	f.logsResults = nil
	f.removeContainerResults = nil
	f.removeImageResults = nil
	f.PullEvents = nil
	f.LogLines = nil
	f.State = ContainerStateNone

	f.DefaultDetectCLIErr = nil
	f.DefaultPingErr = nil
	f.DefaultPullErr = nil
	f.DefaultCreateAndStartErr = nil
	f.DefaultStartErr = nil
	f.DefaultStopErr = nil
	f.DefaultRestartErr = nil
	f.DefaultInspectResult = domain.InspectResult{}
	f.DefaultInspectErr = nil
	f.DefaultLogsErr = nil
	f.DefaultRemoveContainerErr = nil
	f.DefaultRemoveImageErr = nil
	f.DetectCLIDelay = 0
	f.PingDelay = 0
}

// EnqueueDetectCLI adds a scripted response for DetectCLI.
func (f *FakeDockerClient) EnqueueDetectCLI(err error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.detectCLIResults = append(f.detectCLIResults, CallResult{Err: err})
}

// EnqueuePing adds a scripted response for Ping.
func (f *FakeDockerClient) EnqueuePing(err error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.pingResults = append(f.pingResults, CallResult{Err: err})
}

// EnqueuePull adds a scripted response for Pull.
func (f *FakeDockerClient) EnqueuePull(err error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.pullResults = append(f.pullResults, CallResult{Err: err})
}

// EnqueueCreateAndStart adds a scripted response for CreateAndStart.
func (f *FakeDockerClient) EnqueueCreateAndStart(err error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.createAndStartResults = append(f.createAndStartResults, CallResult{Err: err})
}

// EnqueueStart adds a scripted response for Start.
func (f *FakeDockerClient) EnqueueStart(err error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.startResults = append(f.startResults, CallResult{Err: err})
}

// EnqueueStop adds a scripted response for Stop.
func (f *FakeDockerClient) EnqueueStop(err error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.stopResults = append(f.stopResults, CallResult{Err: err})
}

// EnqueueRestart adds a scripted response for Restart.
func (f *FakeDockerClient) EnqueueRestart(err error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.restartResults = append(f.restartResults, CallResult{Err: err})
}

// EnqueueInspect adds a scripted response for Inspect.
func (f *FakeDockerClient) EnqueueInspect(result domain.InspectResult, err error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.inspectResults = append(f.inspectResults, CallResult{InspectResult: result, Err: err})
}

// EnqueueLogs adds a scripted response for Logs.
func (f *FakeDockerClient) EnqueueLogs(err error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.logsResults = append(f.logsResults, CallResult{Err: err})
}

// EnqueueRemoveContainer adds a scripted response for RemoveContainer.
func (f *FakeDockerClient) EnqueueRemoveContainer(err error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.removeContainerResults = append(f.removeContainerResults, CallResult{Err: err})
}

// EnqueueRemoveImage adds a scripted response for RemoveImage.
func (f *FakeDockerClient) EnqueueRemoveImage(err error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.removeImageResults = append(f.removeImageResults, CallResult{Err: err})
}

func (f *FakeDockerClient) record(method string) {
	f.calls = append(f.calls, method)
}

func (f *FakeDockerClient) DetectCLI(ctx context.Context) error {
	f.mu.Lock()
	delay := f.DetectCLIDelay
	f.mu.Unlock()

	if delay > 0 {
		select {
		case <-time.After(delay):
		case <-ctx.Done():
			f.mu.Lock()
			f.record("DetectCLI")
			f.mu.Unlock()
			return ctx.Err()
		}
	}

	f.mu.Lock()
	defer f.mu.Unlock()
	f.record("DetectCLI")

	if len(f.detectCLIResults) > 0 {
		r := f.detectCLIResults[0]
		f.detectCLIResults = f.detectCLIResults[1:]
		return r.Err
	}
	return f.DefaultDetectCLIErr
}

func (f *FakeDockerClient) Ping(ctx context.Context) error {
	f.mu.Lock()
	delay := f.PingDelay
	f.mu.Unlock()

	if delay > 0 {
		select {
		case <-time.After(delay):
		case <-ctx.Done():
			f.mu.Lock()
			f.record("Ping")
			f.mu.Unlock()
			return ctx.Err()
		}
	}

	f.mu.Lock()
	defer f.mu.Unlock()
	f.record("Ping")

	if len(f.pingResults) > 0 {
		r := f.pingResults[0]
		f.pingResults = f.pingResults[1:]
		return r.Err
	}
	return f.DefaultPingErr
}

func (f *FakeDockerClient) Pull(_ context.Context, imageRef string) (<-chan domain.PullProgress, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.record(fmt.Sprintf("Pull(%s)", imageRef))

	var pullErr error
	if len(f.pullResults) > 0 {
		r := f.pullResults[0]
		f.pullResults = f.pullResults[1:]
		pullErr = r.Err
	} else {
		pullErr = f.DefaultPullErr
	}

	if pullErr != nil {
		return nil, pullErr
	}

	events := make([]domain.PullProgress, len(f.PullEvents))
	copy(events, f.PullEvents)

	ch := make(chan domain.PullProgress, len(events)+1)
	go func() {
		defer close(ch)
		for _, ev := range events {
			ch <- ev
		}
	}()

	return ch, nil
}

func (f *FakeDockerClient) CreateAndStart(_ context.Context, spec domain.ContainerSpec) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.record(fmt.Sprintf("CreateAndStart(%s)", spec.Name))

	var err error
	if len(f.createAndStartResults) > 0 {
		r := f.createAndStartResults[0]
		f.createAndStartResults = f.createAndStartResults[1:]
		err = r.Err
	} else {
		err = f.DefaultCreateAndStartErr
	}

	if err == nil {
		f.State = ContainerStateRunning
	}
	return err
}

func (f *FakeDockerClient) Start(_ context.Context, name string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.record(fmt.Sprintf("Start(%s)", name))

	var err error
	if len(f.startResults) > 0 {
		r := f.startResults[0]
		f.startResults = f.startResults[1:]
		err = r.Err
	} else {
		err = f.DefaultStartErr
	}

	if err == nil {
		f.State = ContainerStateRunning
	}
	return err
}

func (f *FakeDockerClient) Stop(_ context.Context, name string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.record(fmt.Sprintf("Stop(%s)", name))

	var err error
	if len(f.stopResults) > 0 {
		r := f.stopResults[0]
		f.stopResults = f.stopResults[1:]
		err = r.Err
	} else {
		err = f.DefaultStopErr
	}

	if err == nil {
		f.State = ContainerStateStopped
	}
	return err
}

func (f *FakeDockerClient) Restart(_ context.Context, name string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.record(fmt.Sprintf("Restart(%s)", name))

	var err error
	if len(f.restartResults) > 0 {
		r := f.restartResults[0]
		f.restartResults = f.restartResults[1:]
		err = r.Err
	} else {
		err = f.DefaultRestartErr
	}

	if err == nil {
		f.State = ContainerStateRunning
	}
	return err
}

func (f *FakeDockerClient) Inspect(_ context.Context, name string) (domain.InspectResult, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.record(fmt.Sprintf("Inspect(%s)", name))

	if len(f.inspectResults) > 0 {
		r := f.inspectResults[0]
		f.inspectResults = f.inspectResults[1:]
		return r.InspectResult, r.Err
	}
	return f.DefaultInspectResult, f.DefaultInspectErr
}

func (f *FakeDockerClient) Logs(_ context.Context, name string, opts domain.LogOptions) (<-chan string, error) {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.record(fmt.Sprintf("Logs(%s,tail=%d,follow=%t)", name, opts.Tail, opts.Follow))

	var logsErr error
	if len(f.logsResults) > 0 {
		r := f.logsResults[0]
		f.logsResults = f.logsResults[1:]
		logsErr = r.Err
	} else {
		logsErr = f.DefaultLogsErr
	}

	if logsErr != nil {
		return nil, logsErr
	}

	lines := make([]string, len(f.LogLines))
	copy(lines, f.LogLines)

	ch := make(chan string, len(lines)+1)
	go func() {
		defer close(ch)
		for _, line := range lines {
			ch <- line
		}
	}()

	return ch, nil
}

func (f *FakeDockerClient) RemoveContainer(_ context.Context, name string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.record(fmt.Sprintf("RemoveContainer(%s)", name))

	var err error
	if len(f.removeContainerResults) > 0 {
		r := f.removeContainerResults[0]
		f.removeContainerResults = f.removeContainerResults[1:]
		err = r.Err
	} else {
		err = f.DefaultRemoveContainerErr
	}

	if err == nil {
		f.State = ContainerStateNone
	}
	return err
}

func (f *FakeDockerClient) RemoveImage(_ context.Context, imageRef string) error {
	f.mu.Lock()
	defer f.mu.Unlock()
	f.record(fmt.Sprintf("RemoveImage(%s)", imageRef))

	if len(f.removeImageResults) > 0 {
		r := f.removeImageResults[0]
		f.removeImageResults = f.removeImageResults[1:]
		return r.Err
	}
	return f.DefaultRemoveImageErr
}
