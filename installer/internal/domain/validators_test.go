package domain_test

import (
	"testing"

	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/gen"
	"pgregory.net/rapid"
)

// Feature: registry-installer, Property 6: Volume-mapping validation
// **Validates: Requirements 5.6**
func TestValidateVolumeMapping_Property(t *testing.T) {
	rapid.Check(t, func(t *rapid.T) {
		vm := gen.GenVolumeMapping(t)

		got := domain.ValidateVolumeMapping(vm)
		want := vm.HostPath != "" && vm.ContainerPath != ""

		if got != want {
			t.Fatalf("ValidateVolumeMapping({HostPath: %q, ContainerPath: %q}) = %v, want %v",
				vm.HostPath, vm.ContainerPath, got, want)
		}
	})
}
