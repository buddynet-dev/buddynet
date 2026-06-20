package app

import (
	"context"
	"time"

	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	tea "github.com/charmbracelet/bubbletea"
)

const uninstallTimeout = 60 * time.Second

// UninstallOptions controls which resources are removed during uninstall.
type UninstallOptions struct {
	RemoveImage bool
	ImageRef    string
}

// UninstallDoneMsg is emitted when the uninstall operation completes.
type UninstallDoneMsg struct {
	ContainerRemoved bool
	ImageRemoved     bool
	ImageRemoveErr   *domain.FriendlyError
	Err              *domain.FriendlyError
}

// UninstallCmd returns a tea.Cmd that performs the uninstall sequence:
// stop (if running) → remove container → optionally remove image.
// Container removal proceeds even if image removal fails (R12.8).
func UninstallCmd(docker driver.DockerClient, opts UninstallOptions) tea.Cmd {
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), uninstallTimeout)
		defer cancel()

		// Stop the container. "docker stop" on an already-stopped container
		// is a no-op (returns success), so no special-casing is needed here.
		if err := docker.Stop(ctx, containerName); err != nil {
			// If stop fails, report the error and abort.
			friendly := timeoutOrFriendly(ctx, err, "stop (during uninstall)")
			return UninstallDoneMsg{Err: &friendly}
		}

		// Remove the container.
		if err := docker.RemoveContainer(ctx, containerName); err != nil {
			friendly := timeoutOrFriendly(ctx, err, "remove container (during uninstall)")
			return UninstallDoneMsg{Err: &friendly}
		}

		result := UninstallDoneMsg{ContainerRemoved: true}

		// Optionally remove the image. Failure does not abort the uninstall (R12.8).
		if opts.RemoveImage && opts.ImageRef != "" {
			if err := docker.RemoveImage(ctx, opts.ImageRef); err != nil {
				friendly := timeoutOrFriendly(ctx, err, "remove image (during uninstall)")
				result.ImageRemoveErr = &friendly
			} else {
				result.ImageRemoved = true
			}
		}

		return result
	}
}
