package driver

import (
	"bufio"
	"context"
	"encoding/json"
	"fmt"
	"io"
	"os/exec"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"

	"buddynet.dev/installer/internal/domain"
)

const (
	containerName = "buddynet-registry"
	managedLabel  = "buddynet.managed=true"
)

// CLIDockerClient implements DockerClient by shelling out to the docker CLI.
type CLIDockerClient struct{}

func NewCLIDockerClient() *CLIDockerClient {
	return &CLIDockerClient{}
}

func (c *CLIDockerClient) DetectCLI(ctx context.Context) error {
	ctx, cancel := context.WithTimeout(ctx, 2*time.Second)
	defer cancel()
	// Use "docker --version" (client-only) rather than "docker version",
	// which also queries the daemon and can hang when the daemon is slow or
	// unreachable, falsely reporting the CLI as missing.
	return runCmd(ctx, "docker", "--version")
}

func (c *CLIDockerClient) Ping(ctx context.Context) error {
	ctx, cancel := context.WithTimeout(ctx, 10*time.Second)
	defer cancel()
	return runCmd(ctx, "docker", "info")
}

func (c *CLIDockerClient) Pull(ctx context.Context, imageRef string) (<-chan domain.PullProgress, error) {
	cmd := exec.CommandContext(ctx, "docker", "pull", imageRef)
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		return nil, fmt.Errorf("stdout pipe: %w", err)
	}
	cmd.Stderr = cmd.Stdout

	if err := cmd.Start(); err != nil {
		return nil, fmt.Errorf("start docker pull: %w", err)
	}

	ch := make(chan domain.PullProgress, 16)

	go streamPullProgress(ctx, cmd, stdout, ch)

	return ch, nil
}

func (c *CLIDockerClient) CreateAndStart(ctx context.Context, spec domain.ContainerSpec) error {
	// Host networking: the registry is a discovery service that every LAN node
	// must reach directly, and bridge-NAT port forwarding is unreliable behind
	// host firewalls (packets to the bridge IP get dropped, so docker-proxy
	// accepts the connection then resets it). Host networking binds the
	// registry straight to the host interface on the configured port (passed
	// via SERVER_PORT in the spec env), bypassing NAT entirely.
	args := []string{
		"run", "-d",
		"--name", spec.Name,
		"--label", managedLabel,
		"--restart", spec.RestartPolicy,
		"--network", "host",
	}

	for k, v := range spec.Env {
		args = append(args, "-e", fmt.Sprintf("%s=%s", k, v))
	}

	for _, vol := range spec.Volumes {
		args = append(args, "-v", fmt.Sprintf("%s:%s", vol.HostPath, vol.ContainerPath))
	}

	for k, v := range spec.Labels {
		args = append(args, "--label", fmt.Sprintf("%s=%s", k, v))
	}

	args = append(args, spec.ImageRef)

	return runCmd(ctx, "docker", args...)
}

func (c *CLIDockerClient) Start(ctx context.Context, name string) error {
	return runCmd(ctx, "docker", "start", name)
}

func (c *CLIDockerClient) Stop(ctx context.Context, name string) error {
	return runCmd(ctx, "docker", "stop", name)
}

func (c *CLIDockerClient) Restart(ctx context.Context, name string) error {
	return runCmd(ctx, "docker", "restart", name)
}

func (c *CLIDockerClient) Inspect(ctx context.Context, name string) (domain.InspectResult, error) {
	cmd := exec.CommandContext(ctx, "docker", "inspect", "--format", "json", name)
	out, err := cmd.CombinedOutput()
	if err != nil {
		output := strings.TrimSpace(string(out))
		if isNotFoundError(output) {
			return domain.InspectResult{Exists: false}, nil
		}
		return domain.InspectResult{}, fmt.Errorf("docker inspect: %s", output)
	}

	return parseInspectJSON(out)
}

func (c *CLIDockerClient) Logs(ctx context.Context, name string, opts domain.LogOptions) (<-chan string, error) {
	args := []string{"logs", "--tail", strconv.Itoa(opts.Tail)}
	if opts.Follow {
		args = append(args, "--follow")
	}
	args = append(args, name)

	cmd := exec.CommandContext(ctx, "docker", args...)
	stdout, err := cmd.StdoutPipe()
	if err != nil {
		return nil, fmt.Errorf("stdout pipe: %w", err)
	}
	cmd.Stderr = cmd.Stdout

	if err := cmd.Start(); err != nil {
		return nil, fmt.Errorf("start docker logs: %w", err)
	}

	ch := make(chan string, 64)

	go func() {
		defer close(ch)
		scanner := bufio.NewScanner(stdout)
		for scanner.Scan() {
			select {
			case ch <- scanner.Text():
			case <-ctx.Done():
				return
			}
		}
		_ = cmd.Wait()
	}()

	return ch, nil
}

func (c *CLIDockerClient) RemoveContainer(ctx context.Context, name string) error {
	return runCmd(ctx, "docker", "rm", "-f", name)
}

func (c *CLIDockerClient) RemoveImage(ctx context.Context, imageRef string) error {
	return runCmd(ctx, "docker", "rmi", imageRef)
}

// runCmd executes a docker command and returns an error if it fails.
func runCmd(ctx context.Context, name string, args ...string) error {
	cmd := exec.CommandContext(ctx, name, args...)
	out, err := cmd.CombinedOutput()
	if err != nil {
		return fmt.Errorf("%s %s: %s", name, strings.Join(args, " "), strings.TrimSpace(string(out)))
	}
	return nil
}

// isNotFoundError reports whether output from `docker inspect` indicates the
// named object doesn't exist. Docker's wording varies by CLI version/casing,
// e.g. "Error: No such object: <name>" (older CLI) vs.
// "error: no such object: <name>" (Docker 29+).
func isNotFoundError(output string) bool {
	lower := strings.ToLower(output)
	return strings.Contains(lower, "no such object") || strings.Contains(lower, "no such container")
}

// dockerInspectEntry represents the relevant fields from docker inspect JSON output.
type dockerInspectEntry struct {
	State struct {
		Status string `json:"Status"`
	} `json:"State"`
	Config struct {
		Image string `json:"Image"`
	} `json:"Config"`
	NetworkSettings struct {
		Ports map[string][]struct {
			HostPort string `json:"HostPort"`
		} `json:"Ports"`
	} `json:"NetworkSettings"`
}

// parseInspectJSON parses the JSON output from docker inspect --format json.
func parseInspectJSON(data []byte) (domain.InspectResult, error) {
	var entries []dockerInspectEntry
	if err := json.Unmarshal(data, &entries); err != nil {
		return domain.InspectResult{}, fmt.Errorf("parse inspect json: %w", err)
	}
	if len(entries) == 0 {
		return domain.InspectResult{Exists: false}, nil
	}

	entry := entries[0]
	result := domain.InspectResult{
		Exists:      true,
		DockerState: entry.State.Status,
		ImageRef:    entry.Config.Image,
	}

	for _, bindings := range entry.NetworkSettings.Ports {
		if len(bindings) > 0 && bindings[0].HostPort != "" {
			if p, err := strconv.Atoi(bindings[0].HostPort); err == nil {
				result.HostPort = p
				break
			}
		}
	}

	return result, nil
}

// layerProgress tracks download progress for a single Docker image layer.
type layerProgress struct {
	current int64
	total   int64
}

// progressLineRegex matches Docker pull progress lines like:
// "abc123: Downloading [==>   ] 1.234MB/5.678MB"
// "abc123: Pull complete"
var progressLineRegex = regexp.MustCompile(`^([a-f0-9]+):\s+(.+)`)

// sizeRegex matches size expressions like "1.234MB/5.678MB" or "1234B/5678B"
var sizeRegex = regexp.MustCompile(`([\d.]+)\s*([kKMGT]?i?[Bb]?)/([\d.]+)\s*([kKMGT]?i?[Bb]?)`)

func streamPullProgress(ctx context.Context, cmd *exec.Cmd, reader io.Reader, ch chan<- domain.PullProgress) {
	ticker := time.NewTicker(1 * time.Second)
	defer ticker.Stop()
	streamPullProgressWithTick(ctx, cmd, reader, ch, ticker.C)
}

func streamPullProgressWithTick(ctx context.Context, cmd *exec.Cmd, reader io.Reader, ch chan<- domain.PullProgress, tick <-chan time.Time) {
	defer close(ch)

	var mu sync.Mutex
	layers := make(map[string]*layerProgress)
	lastStatus := ""

	done := make(chan error, 1)

	go func() {
		scanner := bufio.NewScanner(reader)
		scanner.Split(splitOnNewlineOrCR)
		for scanner.Scan() {
			line := strings.TrimSpace(scanner.Text())
			if line == "" {
				continue
			}

			mu.Lock()
			parsePullLine(line, layers)
			lastStatus = line
			mu.Unlock()
		}
		done <- cmd.Wait()
	}()

	for {
		select {
		case <-ctx.Done():
			return
		case <-tick:
			mu.Lock()
			ev := computePullEvent(layers, lastStatus)
			mu.Unlock()
			select {
			case ch <- ev:
			case <-ctx.Done():
				return
			}
		case cmdErr := <-done:
			mu.Lock()
			final := domain.PullProgress{
				Status:   lastStatus,
				Fraction: 1.0,
				Done:     true,
				Err:      cmdErr,
			}
			mu.Unlock()
			select {
			case ch <- final:
			case <-ctx.Done():
			}
			return
		}
	}
}

func parsePullLine(line string, layers map[string]*layerProgress) {
	match := progressLineRegex.FindStringSubmatch(line)
	if match == nil {
		return
	}

	layerID := match[1]
	rest := match[2]

	lp, exists := layers[layerID]
	if !exists {
		lp = &layerProgress{}
		layers[layerID] = lp
	}

	if strings.Contains(rest, "Pull complete") || strings.Contains(rest, "Already exists") {
		lp.current = lp.total
		if lp.total == 0 {
			lp.total = 1
			lp.current = 1
		}
		return
	}

	sizeMatch := sizeRegex.FindStringSubmatch(rest)
	if sizeMatch != nil {
		current := parseSize(sizeMatch[1], sizeMatch[2])
		total := parseSize(sizeMatch[3], sizeMatch[4])
		lp.current = current
		lp.total = total
	}
}

func computePullEvent(layers map[string]*layerProgress, status string) domain.PullProgress {
	if len(layers) == 0 {
		return domain.PullProgress{
			Status:        status,
			Indeterminate: true,
		}
	}

	var totalSum, currentSum int64
	for _, lp := range layers {
		totalSum += lp.total
		currentSum += lp.current
	}

	if totalSum == 0 {
		return domain.PullProgress{
			Status:        status,
			Indeterminate: true,
		}
	}

	fraction := float64(currentSum) / float64(totalSum)
	if fraction > 1.0 {
		fraction = 1.0
	}

	return domain.PullProgress{
		Status:   status,
		Fraction: fraction,
	}
}

func parseSize(numStr, unit string) int64 {
	val, err := strconv.ParseFloat(numStr, 64)
	if err != nil {
		return 0
	}

	unit = strings.ToUpper(strings.TrimSuffix(unit, "B"))
	unit = strings.TrimSuffix(unit, "I")

	switch unit {
	case "K":
		val *= 1024
	case "M":
		val *= 1024 * 1024
	case "G":
		val *= 1024 * 1024 * 1024
	case "T":
		val *= 1024 * 1024 * 1024 * 1024
	}

	return int64(val)
}

// splitOnNewlineOrCR is a bufio.SplitFunc that splits on \n or \r.
func splitOnNewlineOrCR(data []byte, atEOF bool) (advance int, token []byte, err error) {
	if atEOF && len(data) == 0 {
		return 0, nil, nil
	}

	for i, b := range data {
		if b == '\n' || b == '\r' {
			return i + 1, data[:i], nil
		}
	}

	if atEOF {
		return len(data), data, nil
	}

	return 0, nil, nil
}
