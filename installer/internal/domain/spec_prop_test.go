package domain_test

import (
	"testing"

	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/gen"
	"pgregory.net/rapid"
)

// Feature: registry-installer, Property 7: Environment-variable validation and exclusion
// **Validates: Requirements 17.6**

func TestValidateEnvVar_Property(t *testing.T) {
	rapid.Check(t, func(t *rapid.T) {
		e := gen.GenEnvVar(t)

		got := domain.ValidateEnvVar(e)
		want := e.Name != "" && e.Value != ""

		if got != want {
			t.Fatalf("ValidateEnvVar({Name:%q, Value:%q}) = %v, want %v", e.Name, e.Value, got, want)
		}
	})
}

func TestBuildContainerSpec_ExcludesInvalidEnvVars_Property(t *testing.T) {
	rapid.Check(t, func(t *rapid.T) {
		cfg := gen.GenRegistryConfig(t)

		spec := domain.BuildContainerSpec(cfg)

		// Collect the set of names that have at least one valid env var
		validNames := make(map[string]bool)
		for _, e := range cfg.EnvVars {
			if domain.ValidateEnvVar(e) {
				validNames[e.Name] = true
			}
		}

		// Every key in spec.Env (other than the keys injected by BuildContainerSpec
		// itself: the staleness threshold and the server port) must come from a
		// valid env var.
		for key := range spec.Env {
			if key == "registry.staleness-threshold-ms" || key == "SERVER_PORT" {
				continue
			}
			if !validNames[key] {
				t.Fatalf("BuildContainerSpec.Env contains key %q which has no valid env var source", key)
			}
		}
	})
}
