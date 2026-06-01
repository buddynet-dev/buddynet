package domain_test

import (
	"testing"

	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/gen"
	"pgregory.net/rapid"
)

// Feature: registry-installer, Property 9: Container-state mapping is total and correct
// Validates: Requirements 9.1, 8.6, 9.6, 12.7
func TestMapContainerState_TotalAndCorrectProperty(t *testing.T) {
	rapid.Check(t, func(t *rapid.T) {
		dockerState := gen.GenDockerState(t)
		managedExists := rapid.Bool().Draw(t, "managedExists")

		status := domain.MapContainerState(dockerState, managedExists)

		// Exactly one status is returned (the type system guarantees a single value,
		// but we verify it is one of the three documented values).
		switch status {
		case domain.StatusRunning, domain.StatusStopped, domain.StatusNotInstalled:
			// valid
		default:
			t.Fatalf("MapContainerState(%q, %v) returned undocumented status %d", dockerState, managedExists, status)
		}

		// No managed container → not installed
		if !managedExists {
			if status != domain.StatusNotInstalled {
				t.Fatalf("MapContainerState(%q, false) = %d, want StatusNotInstalled", dockerState, status)
			}
			return
		}

		// Managed container exists and running → running
		if dockerState == "running" {
			if status != domain.StatusRunning {
				t.Fatalf("MapContainerState(%q, true) = %d, want StatusRunning", dockerState, status)
			}
			return
		}

		// Managed container exists in any other state → stopped
		if status != domain.StatusStopped {
			t.Fatalf("MapContainerState(%q, true) = %d, want StatusStopped", dockerState, status)
		}
	})
}
