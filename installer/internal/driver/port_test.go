package driver

import (
	"context"
	"net"
	"testing"
)

func TestTCPPortChecker_FreePort(t *testing.T) {
	// Grab a free port by binding to :0, then release it.
	ln, err := net.Listen("tcp", ":0")
	if err != nil {
		t.Fatalf("failed to find a free port: %v", err)
	}
	port := ln.Addr().(*net.TCPAddr).Port
	ln.Close()

	checker := TCPPortChecker{}
	bindable, err := checker.Check(context.Background(), port)
	if err != nil {
		t.Fatalf("Check returned unexpected error: %v", err)
	}
	if !bindable {
		t.Errorf("expected free port %d to be bindable, got false", port)
	}
}

func TestTCPPortChecker_OccupiedPort(t *testing.T) {
	// Hold a listener open so the port is occupied.
	ln, err := net.Listen("tcp", ":0")
	if err != nil {
		t.Fatalf("failed to open listener: %v", err)
	}
	defer ln.Close()

	port := ln.Addr().(*net.TCPAddr).Port

	checker := TCPPortChecker{}
	bindable, err := checker.Check(context.Background(), port)
	if err != nil {
		t.Fatalf("Check returned unexpected error: %v", err)
	}
	if bindable {
		t.Errorf("expected occupied port %d to be not bindable, got true", port)
	}
}
