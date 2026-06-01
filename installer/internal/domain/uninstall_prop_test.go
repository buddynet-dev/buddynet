package domain_test

import (
	"testing"

	"buddynet.dev/installer/internal/domain"
	"pgregory.net/rapid"
)

// Feature: registry-installer, Property 22: Uninstall summary enumerates exactly the acted-on items
// **Validates: Requirements 12.5**

func TestBuildUninstallSummary_EnumeratesActedOnItems_Property(t *testing.T) {
	rapid.Check(t, func(t *rapid.T) {
		removeImage := rapid.Bool().Draw(t, "removeImage")
		deleteData := rapid.Bool().Draw(t, "deletePersistedData")

		opts := domain.UninstallOptions{
			RemoveImage:         removeImage,
			DeletePersistedData: deleteData,
		}

		summary := domain.BuildUninstallSummary(opts)

		// Container is always removed
		if !summary.ContainerRemoved {
			t.Fatal("ContainerRemoved must always be true")
		}

		// Image removed iff image-removal was chosen
		if summary.ImageRemoved != removeImage {
			t.Fatalf("ImageRemoved = %v, want %v (RemoveImage = %v)",
				summary.ImageRemoved, removeImage, removeImage)
		}

		// Persisted data deleted iff data-deletion was chosen
		if summary.PersistedDataDeleted != deleteData {
			t.Fatalf("PersistedDataDeleted = %v, want %v (DeletePersistedData = %v)",
				summary.PersistedDataDeleted, deleteData, deleteData)
		}
	})
}
