package driver

import (
	"context"
	"fmt"
	"os/exec"
	"runtime"
	"strings"

	"buddynet.dev/installer/internal/domain"
)

// CommandRunner abstracts shell command execution for testability.
type CommandRunner func(ctx context.Context, name string, args ...string) ([]byte, error)

// defaultCommandRunner executes a command using os/exec.
func defaultCommandRunner(ctx context.Context, name string, args ...string) ([]byte, error) {
	return exec.CommandContext(ctx, name, args...).CombinedOutput()
}

// HostFirewallChecker detects active firewalls on Linux (UFW) and macOS (pf).
type HostFirewallChecker struct {
	os  string
	run CommandRunner
}

var _ FirewallChecker = &HostFirewallChecker{}

// NewHostFirewallChecker creates a firewall checker for the current platform.
func NewHostFirewallChecker() *HostFirewallChecker {
	return &HostFirewallChecker{
		os:  runtime.GOOS,
		run: defaultCommandRunner,
	}
}

// Check determines whether a firewall is active and likely blocking the port.
func (h *HostFirewallChecker) Check(ctx context.Context, port int) (domain.FirewallStatus, error) {
	switch h.os {
	case "linux":
		return h.checkUFW(ctx, port)
	case "darwin":
		return h.checkPF(ctx, port)
	default:
		return domain.FirewallStatus{}, nil
	}
}

// checkUFW checks whether UFW is active and has no rule allowing the port.
func (h *HostFirewallChecker) checkUFW(ctx context.Context, port int) (domain.FirewallStatus, error) {
	output, err := h.run(ctx, "ufw", "status")
	if err != nil {
		// UFW not installed or not accessible — not blocking.
		return domain.FirewallStatus{}, nil
	}
	return ParseUFWStatus(string(output), port), nil
}

// checkPF checks whether macOS pf firewall is enabled.
func (h *HostFirewallChecker) checkPF(ctx context.Context, port int) (domain.FirewallStatus, error) {
	output, err := h.run(ctx, "pfctl", "-s", "info")
	if err != nil {
		// pf not accessible — not blocking.
		return domain.FirewallStatus{}, nil
	}
	return ParsePFStatus(string(output), port), nil
}

// ParseUFWStatus parses the output of `ufw status` and determines whether
// the firewall is active and blocking the given port.
func ParseUFWStatus(output string, port int) domain.FirewallStatus {
	lines := strings.Split(output, "\n")
	if len(lines) == 0 {
		return domain.FirewallStatus{}
	}

	// Check if UFW is active. The first line is "Status: active" or "Status: inactive".
	statusLine := strings.ToLower(strings.TrimSpace(lines[0]))
	if !strings.Contains(statusLine, "status:") {
		return domain.FirewallStatus{}
	}
	// "inactive" contains "active", so check for "inactive" first.
	if strings.Contains(statusLine, "inactive") {
		return domain.FirewallStatus{}
	}
	if !strings.Contains(statusLine, "active") {
		return domain.FirewallStatus{}
	}

	// Check if there's a rule allowing the port.
	portStr := fmt.Sprintf("%d", port)
	for _, line := range lines[1:] {
		trimmed := strings.TrimSpace(line)
		if trimmed == "" {
			continue
		}
		// UFW rules look like: "1881/tcp  ALLOW  Anywhere"
		// or "1881  ALLOW  Anywhere"
		if strings.Contains(strings.ToUpper(trimmed), "ALLOW") &&
			(strings.HasPrefix(trimmed, portStr+"/") || strings.HasPrefix(trimmed, portStr+" ")) {
			// Port is explicitly allowed — not blocking.
			return domain.FirewallStatus{}
		}
	}

	// UFW is active with no rule allowing the port.
	return domain.FirewallStatus{
		IsBlocking:   true,
		FirewallName: "UFW",
		OpenCommand:  fmt.Sprintf("sudo ufw allow %d/tcp", port),
	}
}

// ParsePFStatus parses the output of `pfctl -s info` and determines whether
// pf is enabled. On macOS, pf being enabled is enough to warn since the
// default ruleset may block incoming connections.
func ParsePFStatus(output string, port int) domain.FirewallStatus {
	// Look for "Status: Enabled" in the pfctl output.
	for _, line := range strings.Split(output, "\n") {
		trimmed := strings.TrimSpace(line)
		if strings.HasPrefix(strings.ToLower(trimmed), "status:") {
			if strings.Contains(strings.ToLower(trimmed), "enabled") {
				return domain.FirewallStatus{
					IsBlocking:   true,
					FirewallName: "pf",
					OpenCommand:  fmt.Sprintf("echo \"pass in proto tcp from any to any port %d\" | sudo pfctl -ef -", port),
				}
			}
			return domain.FirewallStatus{}
		}
	}
	return domain.FirewallStatus{}
}
