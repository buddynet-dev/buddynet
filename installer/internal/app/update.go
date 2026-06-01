package app

import (
	"context"
	"time"

	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	tea "github.com/charmbracelet/bubbletea"
)

const updateTimeout = 60 * time.Second

// UpdateDoneMsg is emitted when the update operation completes.
type UpdateDoneMsg struct {
	OldImageRef string
	NewImageRef string
	Err         *domain.FriendlyError
	// RollbackRef is set when the new container failed to start and the user
	// should be offered to recreate from the previously recorded image reference.
	RollbackRef string
}

// UpdateCmd returns a tea.Cmd that performs the full update sequence:
// 1. Pull the new image
// 2. Record the previous image reference (via Inspect)
// 3. Remove the existing container
// 4. Create and start a new container from the pulled image
//
// If the new container fails to start after the old one has been removed,
// the message carries RollbackRef so the UI can offer recreation.
func UpdateCmd(docker driver.DockerClient, cfg domain.RegistryConfig, resolvedTag string) tea.Cmd {
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), updateTimeout)
		defer cancel()

		newImageRef := domain.AssembleImageReference(resolvedTag)

		// Step 1: Pull the new image.
		ch, err := docker.Pull(ctx, newImageRef)
		if err != nil {
			friendly := domain.ToFriendlyError(err)
			return UpdateDoneMsg{Err: &friendly}
		}
		// Drain pull progress channel.
		var lastProgress domain.PullProgress
		for p := range ch {
			lastProgress = p
		}
		if lastProgress.Err != nil {
			friendly := domain.ToFriendlyError(lastProgress.Err)
			return UpdateDoneMsg{Err: &friendly}
		}

		// Step 2: Record the previous image reference.
		inspectResult, err := docker.Inspect(ctx, containerName)
		if err != nil {
			friendly := domain.ToFriendlyError(err)
			return UpdateDoneMsg{Err: &friendly}
		}
		oldImageRef := inspectResult.ImageRef

		// Step 3: Remove the existing container.
		if err := docker.RemoveContainer(ctx, containerName); err != nil {
			friendly := domain.ToFriendlyError(err)
			return UpdateDoneMsg{OldImageRef: oldImageRef, Err: &friendly}
		}

		// Step 4: Create and start the new container.
		spec := domain.BuildUpdateSpec(cfg, resolvedTag)
		if err := docker.CreateAndStart(ctx, spec); err != nil {
			friendly := domain.FriendlyError{
				Summary:     "The updated Registry container failed to start.",
				Suggestions: []string{"Recreate from the previous image.", "Check Docker logs for details."},
				Detail:      err.Error(),
				Recoverable: true,
			}
			return UpdateDoneMsg{
				OldImageRef: oldImageRef,
				NewImageRef: newImageRef,
				Err:         &friendly,
				RollbackRef: oldImageRef,
			}
		}

		return UpdateDoneMsg{
			OldImageRef: oldImageRef,
			NewImageRef: newImageRef,
		}
	}
}

// RollbackCmd returns a tea.Cmd that recreates the container from a previously
// recorded image reference after a failed update.
func RollbackCmd(docker driver.DockerClient, cfg domain.RegistryConfig, rollbackRef string) tea.Cmd {
	return func() tea.Msg {
		ctx, cancel := context.WithTimeout(context.Background(), updateTimeout)
		defer cancel()

		// Parse the tag from the rollback reference (format: "sfirat/registry:<tag>").
		tag := rollbackRef[len("sfirat/registry:"):]
		spec := domain.BuildUpdateSpec(cfg, tag)
		if err := docker.CreateAndStart(ctx, spec); err != nil {
			friendly := domain.ToFriendlyError(err)
			return UpdateDoneMsg{Err: &friendly}
		}

		return UpdateDoneMsg{
			NewImageRef: rollbackRef,
		}
	}
}
