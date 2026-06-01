package driver_test

import (
	"fmt"
	"reflect"
	"testing"

	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/driver"
	"pgregory.net/rapid"
)

// Feature: registry-installer, Property 1: Configuration persistence round-trip
// **Validates: Requirements 13.3, 13.5**
func TestConfigRoundTrip_Property(t *testing.T) {
	rapid.Check(t, func(rt *rapid.T) {
		cfg := genValidRegistryConfig(rt)

		tmpDir := t.TempDir()
		store := driver.NewTOMLConfigStore(tmpDir)

		if err := store.Save(cfg); err != nil {
			rt.Fatalf("Save failed: %v", err)
		}

		loaded, err := store.Load()
		if err != nil {
			rt.Fatalf("Load failed: %v", err)
		}

		if !reflect.DeepEqual(cfg, loaded) {
			rt.Fatalf("round-trip mismatch:\n  saved:  %+v\n  loaded: %+v", cfg, loaded)
		}
	})
}

// genValidRegistryConfig generates a RegistryConfig that is valid for persistence:
// port in [1,65535], staleness in [1,86400000], non-empty image tag,
// valid restart policy, arbitrary volume/env lists with non-empty fields,
// and an arbitrary image reference including special characters.
func genValidRegistryConfig(t *rapid.T) domain.RegistryConfig {
	port := rapid.IntRange(1, 65535).Draw(t, "port")
	staleness := rapid.IntRange(1, 86400000).Draw(t, "staleness")

	tag := rapid.OneOf(
		rapid.Just("latest"),
		rapid.Just("v1.0.0"),
		rapid.Just("v2.3.1-rc1"),
		rapid.Just("sha-abc123"),
		rapid.StringMatching(`[a-zA-Z0-9._\-]{1,30}`),
	).Draw(t, "imageTag")

	policy := rapid.SampledFrom(domain.AllowedRestartPolicies).Draw(t, "restartPolicy")

	numVolumes := rapid.IntRange(0, 5).Draw(t, "numVolumes")
	volumes := make([]domain.VolumeMapping, numVolumes)
	for i := range volumes {
		volumes[i] = genNonEmptyVolumeMapping(t, i)
	}

	numEnvVars := rapid.IntRange(0, 5).Draw(t, "numEnvVars")
	envVars := make([]domain.EnvVar, numEnvVars)
	for i := range envVars {
		envVars[i] = genNonEmptyEnvVar(t, i)
	}

	imageRef := rapid.OneOf(
		rapid.Just(""),
		rapid.Just("sfirat/registry:latest"),
		rapid.Just("sfirat/registry:v1.0.0"),
		rapid.Just("my-repo/image:tag-with-special_chars.1"),
		rapid.Just("registry.example.com:5000/org/image:sha256-abcdef"),
		rapid.Just("image/with spaces:and=equals"),
		rapid.Just("日本語/リポ:タグ"),
		rapid.StringMatching(`[a-zA-Z0-9/:.@_\-]{0,60}`),
	).Draw(t, "imageReference")

	registryAddr := rapid.OneOf(
		rapid.Just(""),
		rapid.Just("192.168.1.50"),
		rapid.Just("10.0.0.1"),
		rapid.Just("registry.myserver.com"),
		rapid.Just("my-host.local"),
		rapid.StringMatching(`[a-zA-Z0-9.\-]{0,40}`),
	).Draw(t, "registryAddress")

	return domain.RegistryConfig{
		HostPort:        port,
		StalenessMs:     staleness,
		ImageTag:        tag,
		VolumeMappings:  volumes,
		EnvVars:         envVars,
		RestartPolicy:   policy,
		ImageReference:  imageRef,
		RegistryAddress: registryAddr,
	}
}

func genNonEmptyVolumeMapping(t *rapid.T, idx int) domain.VolumeMapping {
	host := rapid.OneOf(
		rapid.Just("/data/registry"),
		rapid.Just("/tmp/vol"),
		rapid.Just("/home/user/data"),
		rapid.Just("C:\\Users\\data"),
		rapid.StringMatching(`/[a-zA-Z0-9/_.\-]{1,40}`),
	).Draw(t, fmt.Sprintf("hostPath_%d", idx))

	container := rapid.OneOf(
		rapid.Just("/app/data"),
		rapid.Just("/var/lib/registry"),
		rapid.Just("/opt/storage"),
		rapid.StringMatching(`/[a-zA-Z0-9/_.\-]{1,40}`),
	).Draw(t, fmt.Sprintf("containerPath_%d", idx))

	return domain.VolumeMapping{
		HostPath:      host,
		ContainerPath: container,
	}
}

func genNonEmptyEnvVar(t *rapid.T, idx int) domain.EnvVar {
	name := rapid.OneOf(
		rapid.Just("MY_VAR"),
		rapid.Just("REGISTRY_PORT"),
		rapid.Just("DEBUG"),
		rapid.StringMatching(`[A-Z][A-Z0-9_]{0,20}`),
	).Draw(t, fmt.Sprintf("envName_%d", idx))

	value := rapid.OneOf(
		rapid.Just("true"),
		rapid.Just("1881"),
		rapid.Just("some-value"),
		rapid.Just("value with spaces"),
		rapid.Just("value=with=equals"),
		rapid.Just("special: 日本語 émojis"),
		rapid.StringMatching(`[a-zA-Z0-9 _.\-]{1,30}`),
	).Draw(t, fmt.Sprintf("envValue_%d", idx))

	return domain.EnvVar{
		Name:  name,
		Value: value,
	}
}
