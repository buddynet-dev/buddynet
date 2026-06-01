package domain_test

import (
	"fmt"
	"strconv"
	"testing"

	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/gen"
	"pgregory.net/rapid"
)

// Feature: registry-installer, Property 13: Update preserves data-bearing configuration
// **Validates: Requirements 11.7**
func TestProperty13_UpdatePreservesDataBearingConfig(t *testing.T) {
	rapid.Check(t, func(t *rapid.T) {
		cfg := gen.GenRegistryConfig(t)
		resolvedTag := gen.GenImageTag(t)

		spec := domain.BuildUpdateSpec(cfg, resolvedTag)

		// 1. HostPort matches cfg.HostPort
		if spec.HostPort != cfg.HostPort {
			t.Fatalf("HostPort mismatch: spec=%d, cfg=%d", spec.HostPort, cfg.HostPort)
		}

		// 2. Staleness threshold env var matches cfg.StalenessMs
		expectedStaleness := strconv.Itoa(cfg.StalenessMs)
		actualStaleness, ok := spec.Env["registry.staleness-threshold-ms"]
		if !ok {
			t.Fatalf("staleness env var %q not found in spec.Env", "registry.staleness-threshold-ms")
		}
		if actualStaleness != expectedStaleness {
			t.Fatalf("staleness env var mismatch: spec=%q, expected=%q", actualStaleness, expectedStaleness)
		}

		// 3. Volume mappings match cfg.VolumeMappings
		if len(spec.Volumes) != len(cfg.VolumeMappings) {
			t.Fatalf("volume count mismatch: spec=%d, cfg=%d", len(spec.Volumes), len(cfg.VolumeMappings))
		}
		for i, v := range spec.Volumes {
			if v.HostPath != cfg.VolumeMappings[i].HostPath || v.ContainerPath != cfg.VolumeMappings[i].ContainerPath {
				t.Fatalf("volume[%d] mismatch: spec=%+v, cfg=%+v", i, v, cfg.VolumeMappings[i])
			}
		}

		// 4. All valid env vars from cfg.EnvVars appear in spec.Env
		// When duplicate names exist, the last valid entry wins (map semantics).
		expectedEnv := make(map[string]string)
		for _, e := range cfg.EnvVars {
			if domain.ValidateEnvVar(e) {
				expectedEnv[e.Name] = e.Value
			}
		}
		for name, expectedVal := range expectedEnv {
			val, exists := spec.Env[name]
			if !exists {
				t.Fatalf("valid env var %q not found in spec.Env", name)
			}
			if val != expectedVal {
				t.Fatalf("env var %q value mismatch: spec=%q, expected=%q", name, val, expectedVal)
			}
		}

		// 5. ImageRef uses the resolvedTag
		expectedImageRef := fmt.Sprintf("sfirat/registry:%s", resolvedTag)
		if spec.ImageRef != expectedImageRef {
			t.Fatalf("ImageRef mismatch: spec=%q, expected=%q", spec.ImageRef, expectedImageRef)
		}
	})
}
