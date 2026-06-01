package domain_test

import (
	"context"
	"errors"
	"fmt"
	"net"
	"os"
	"strings"
	"testing"

	"buddynet.dev/installer/internal/domain"
	"pgregory.net/rapid"
)

// Feature: registry-installer, Property 20: Friendly-error mapping hides raw detail
// **Validates: Requirements 16.1, 16.2**

func TestToFriendlyError_HidesRawDetail_Property(t *testing.T) {
	rapid.Check(t, func(t *rapid.T) {
		err := genError(t)

		friendly := domain.ToFriendlyError(err)

		if friendly.Summary == "" {
			t.Fatalf("ToFriendlyError(%v): Summary is empty", err)
		}

		if len(friendly.Suggestions) < 1 {
			t.Fatalf("ToFriendlyError(%v): Suggestions is empty, want >= 1", err)
		}

		// Build the "default view" text: Summary + all Suggestions joined
		defaultView := friendly.Summary
		for _, s := range friendly.Suggestions {
			defaultView += " " + s
		}

		// The Detail field (raw technical text) must not appear in the default view
		detail := friendly.Detail
		if detail != "" && strings.Contains(defaultView, detail) {
			t.Fatalf("ToFriendlyError(%v): default view contains raw detail\n  detail: %q\n  defaultView: %q",
				err, detail, defaultView)
		}
	})
}

// genError generates a variety of error types that exercise different branches
// of ToFriendlyError: context errors, net errors, os errors, connection refused,
// and arbitrary error strings.
func genError(t *rapid.T) error {
	return rapid.OneOf(
		rapid.Just[error](context.DeadlineExceeded),
		rapid.Just[error](context.Canceled),
		rapid.Just[error](os.ErrPermission),
		rapid.Just[error](os.ErrNotExist),
		rapid.Just[error](&net.OpError{
			Op:  "dial",
			Net: "tcp",
			Addr: &net.TCPAddr{
				IP:   net.IPv4(127, 0, 0, 1),
				Port: 2375,
			},
			Err: errors.New("connection refused"),
		}),
		rapid.Just[error](&net.OpError{
			Op:  "read",
			Net: "tcp",
			Addr: &net.TCPAddr{
				IP:   net.IPv4(10, 0, 0, 1),
				Port: 443,
			},
			Err: &timeoutError{msg: "i/o timeout"},
		}),
		rapid.Just[error](&net.OpError{
			Op:  "write",
			Net: "tcp",
			Addr: &net.TCPAddr{
				IP:   net.IPv4(192, 168, 1, 1),
				Port: 8080,
			},
			Err: errors.New("network is unreachable"),
		}),
		rapid.Just[error](fmt.Errorf("connection refused: dial tcp 127.0.0.1:2375")),
		rapid.Map(rapid.StringMatching(`[a-zA-Z0-9 :./\-_]{5,80}`), func(s string) error {
			return errors.New(s)
		}),
		rapid.Map(rapid.StringMatching(`[a-zA-Z0-9]{1,40}`), func(s string) error {
			return fmt.Errorf("docker: %s: unexpected response", s)
		}),
		rapid.Map(rapid.StringMatching(`[a-zA-Z0-9 ]{3,50}`), func(s string) error {
			return fmt.Errorf("failed to pull image: %s", s)
		}),
	).Draw(t, "error")
}

// timeoutError implements net.Error with Timeout() returning true.
type timeoutError struct {
	msg string
}

func (e *timeoutError) Error() string   { return e.msg }
func (e *timeoutError) Timeout() bool   { return true }
func (e *timeoutError) Temporary() bool { return false }
