package driver

import (
	"context"
	"os/exec"
	"testing"

	"buddynet.dev/installer/internal/domain"
)

func TestParseUFWStatus_Inactive(t *testing.T) {
	output := "Status: inactive\n"
	got := ParseUFWStatus(output, 1881)
	if got.IsBlocking {
		t.Error("expected not blocking when UFW is inactive")
	}
}

func TestParseUFWStatus_ActiveNoRules(t *testing.T) {
	output := `Status: active

To                         Action      From
--                         ------      ----
`
	got := ParseUFWStatus(output, 1881)
	if !got.IsBlocking {
		t.Fatal("expected blocking when UFW is active with no rules")
	}
	if got.FirewallName != "UFW" {
		t.Errorf("expected FirewallName=UFW, got %q", got.FirewallName)
	}
	if got.OpenCommand != "sudo ufw allow 1881/tcp" {
		t.Errorf("unexpected OpenCommand: %q", got.OpenCommand)
	}
}

func TestParseUFWStatus_ActiveWithPortAllowed(t *testing.T) {
	output := `Status: active

To                         Action      From
--                         ------      ----
22/tcp                     ALLOW       Anywhere
1881/tcp                   ALLOW       Anywhere
`
	got := ParseUFWStatus(output, 1881)
	if got.IsBlocking {
		t.Error("expected not blocking when port is explicitly allowed")
	}
}

func TestParseUFWStatus_ActiveWithDifferentPortAllowed(t *testing.T) {
	output := `Status: active

To                         Action      From
--                         ------      ----
22/tcp                     ALLOW       Anywhere
8080/tcp                   ALLOW       Anywhere
`
	got := ParseUFWStatus(output, 1881)
	if !got.IsBlocking {
		t.Error("expected blocking when only other ports are allowed")
	}
}

func TestParseUFWStatus_ActivePortWithoutProtocol(t *testing.T) {
	output := `Status: active

To                         Action      From
--                         ------      ----
1881                       ALLOW       Anywhere
`
	got := ParseUFWStatus(output, 1881)
	if got.IsBlocking {
		t.Error("expected not blocking when port is allowed without protocol suffix")
	}
}

func TestParseUFWStatus_EmptyOutput(t *testing.T) {
	got := ParseUFWStatus("", 1881)
	if got.IsBlocking {
		t.Error("expected not blocking on empty output")
	}
}

func TestParsePFStatus_Enabled(t *testing.T) {
	output := `No ALTQ support in kernel
ALTQ related functions disabled
Status: Enabled for 0 days 03:22:15           Debug: Urgent

Interface Stats for en0            IPv4             IPv6
`
	got := ParsePFStatus(output, 1881)
	if !got.IsBlocking {
		t.Fatal("expected blocking when pf is enabled")
	}
	if got.FirewallName != "pf" {
		t.Errorf("expected FirewallName=pf, got %q", got.FirewallName)
	}
	if got.OpenCommand == "" {
		t.Error("expected non-empty OpenCommand")
	}
}

func TestParsePFStatus_Disabled(t *testing.T) {
	output := `No ALTQ support in kernel
ALTQ related functions disabled
Status: Disabled                              Debug: Urgent
`
	got := ParsePFStatus(output, 1881)
	if got.IsBlocking {
		t.Error("expected not blocking when pf is disabled")
	}
}

func TestParsePFStatus_EmptyOutput(t *testing.T) {
	got := ParsePFStatus("", 1881)
	if got.IsBlocking {
		t.Error("expected not blocking on empty output")
	}
}

func TestHostFirewallChecker_LinuxUFWNotInstalled(t *testing.T) {
	checker := &HostFirewallChecker{
		os: "linux",
		run: func(ctx context.Context, name string, args ...string) ([]byte, error) {
			return nil, &exec.Error{Name: "ufw", Err: exec.ErrNotFound}
		},
	}
	got, err := checker.Check(context.Background(), 1881)
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if got.IsBlocking {
		t.Error("expected not blocking when ufw is not installed")
	}
}

func TestHostFirewallChecker_LinuxUFWActive(t *testing.T) {
	checker := &HostFirewallChecker{
		os: "linux",
		run: func(ctx context.Context, name string, args ...string) ([]byte, error) {
			return []byte("Status: active\n\nTo                         Action      From\n--                         ------      ----\n"), nil
		},
	}
	got, err := checker.Check(context.Background(), 1881)
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if !got.IsBlocking {
		t.Error("expected blocking when UFW is active with no rules")
	}
}

func TestHostFirewallChecker_DarwinPFEnabled(t *testing.T) {
	checker := &HostFirewallChecker{
		os: "darwin",
		run: func(ctx context.Context, name string, args ...string) ([]byte, error) {
			return []byte("Status: Enabled for 0 days 01:00:00\n"), nil
		},
	}
	got, err := checker.Check(context.Background(), 1881)
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if !got.IsBlocking {
		t.Error("expected blocking when pf is enabled")
	}
}

func TestHostFirewallChecker_UnsupportedOS(t *testing.T) {
	checker := &HostFirewallChecker{
		os: "windows",
		run: func(ctx context.Context, name string, args ...string) ([]byte, error) {
			return nil, nil
		},
	}
	got, err := checker.Check(context.Background(), 1881)
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if got != (domain.FirewallStatus{}) {
		t.Errorf("expected zero FirewallStatus for unsupported OS, got %+v", got)
	}
}
