package domain

import (
	"context"
	"errors"
	"net"
	"os"
	"strings"
)

// FriendlyError represents a user-facing error with plain-language messaging.
// The Summary and Suggestions are shown by default; Detail is hidden behind
// a reveal-on-demand toggle.
type FriendlyError struct {
	Summary     string
	Suggestions []string
	Detail      string
	Recoverable bool
}

// ToFriendlyError maps a raw error into a FriendlyError with a plain-language
// summary, at least one suggested next step, and the raw error text in Detail.
func ToFriendlyError(err error) FriendlyError {
	detail := err.Error()

	if errors.Is(err, context.DeadlineExceeded) || errors.Is(err, context.Canceled) {
		return FriendlyError{
			Summary:     "The operation timed out before it could complete.",
			Suggestions: []string{"Check that Docker is running and responsive.", "Verify your network connection and try again."},
			Detail:      detail,
			Recoverable: true,
		}
	}

	if isConnectionRefused(err) {
		return FriendlyError{
			Summary:     "Could not connect to the service.",
			Suggestions: []string{"Check that Docker is running on this machine.", "Verify the service is listening on the expected port."},
			Detail:      detail,
			Recoverable: true,
		}
	}

	var netErr net.Error
	if errors.As(err, &netErr) {
		if netErr.Timeout() {
			return FriendlyError{
				Summary:     "The operation timed out.",
				Suggestions: []string{"Check that Docker is running and responsive.", "Ensure Docker Hub is reachable from this machine."},
				Detail:      detail,
				Recoverable: true,
			}
		}
		return FriendlyError{
			Summary:     "Could not connect to the service.",
			Suggestions: []string{"Check your network connection and try again.", "Verify that Docker is running on this machine."},
			Detail:      detail,
			Recoverable: true,
		}
	}

	if errors.Is(err, os.ErrPermission) {
		return FriendlyError{
			Summary:     "Permission denied.",
			Suggestions: []string{"Check that your user is in the docker group, or run with sudo.", "Verify file permissions for the target path."},
			Detail:      detail,
			Recoverable: false,
		}
	}

	if errors.Is(err, os.ErrNotExist) {
		return FriendlyError{
			Summary:     "File not found.",
			Suggestions: []string{"Check that the path is correct and the file exists.", "Re-run the installer to recreate missing files."},
			Detail:      detail,
			Recoverable: true,
		}
	}

	lower := strings.ToLower(detail)
	if strings.Contains(lower, "connection refused") {
		return FriendlyError{
			Summary:     "Could not connect to the service.",
			Suggestions: []string{"Check that Docker is running on this machine.", "Verify the service is listening on the expected port."},
			Detail:      detail,
			Recoverable: true,
		}
	}

	return FriendlyError{
		Summary:     "An unexpected error occurred.",
		Suggestions: []string{"Try the operation again.", "If the problem persists, check the detailed error output."},
		Detail:      detail,
		Recoverable: true,
	}
}

func isConnectionRefused(err error) bool {
	var opErr *net.OpError
	if errors.As(err, &opErr) {
		return strings.Contains(strings.ToLower(opErr.Error()), "connection refused")
	}
	return false
}
