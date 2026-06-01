package gen

import (
	"strings"

	"buddynet.dev/installer/internal/domain"
	"pgregory.net/rapid"
)

// GenRegistryConfig generates arbitrary RegistryConfig values including edge cases
// for ports, staleness thresholds, image tags, volume mappings, and env vars.
func GenRegistryConfig(t *rapid.T) domain.RegistryConfig {
	port := GenBoundaryPort(t)
	staleness := GenBoundaryStaleness(t)
	tag := GenImageTag(t)
	policy := rapid.SampledFrom(append(
		domain.AllowedRestartPolicies,
		"invalid-policy", "", " ",
	)).Draw(t, "restartPolicy")

	numVolumes := rapid.IntRange(0, 10).Draw(t, "numVolumes")
	volumes := make([]domain.VolumeMapping, numVolumes)
	for i := range volumes {
		volumes[i] = GenVolumeMapping(t)
	}

	numEnvVars := rapid.IntRange(0, 10).Draw(t, "numEnvVars")
	envVars := make([]domain.EnvVar, numEnvVars)
	for i := range envVars {
		envVars[i] = GenEnvVar(t)
	}

	imageRef := rapid.OneOf(
		rapid.Just(""),
		rapid.Just("sfirat/registry:latest"),
		rapid.Just("sfirat/registry:v1.0.0"),
		GenArbitraryString(),
	).Draw(t, "imageReference")

	registryAddr := rapid.OneOf(
		rapid.Just(""),
		rapid.Just("192.168.1.50"),
		rapid.Just("10.0.0.1"),
		rapid.Just("registry.myserver.com"),
		rapid.Just("my-host.local"),
		GenArbitraryString(),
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

// GenVolumeMapping generates arbitrary VolumeMapping values including empty strings,
// whitespace-only strings, and non-ASCII paths.
func GenVolumeMapping(t *rapid.T) domain.VolumeMapping {
	host := GenPathString(t, "hostPath")
	container := GenPathString(t, "containerPath")
	return domain.VolumeMapping{
		HostPath:      host,
		ContainerPath: container,
	}
}

// GenEnvVar generates arbitrary EnvVar values including empty names and values.
func GenEnvVar(t *rapid.T) domain.EnvVar {
	name := GenEnvString(t, "envName")
	value := GenEnvString(t, "envValue")
	return domain.EnvVar{
		Name:  name,
		Value: value,
	}
}

// GenDockerState generates Docker container state strings including all valid states
// and random invalid strings.
func GenDockerState(t *rapid.T) string {
	return rapid.OneOf(
		rapid.SampledFrom([]string{
			"created", "running", "paused", "restarting", "exited", "dead",
		}),
		rapid.Just(""),
		rapid.Just("unknown"),
		GenArbitraryString(),
	).Draw(t, "dockerState")
}

// GenPlatform generates PlatformInfo values with a mix of valid OS/arch combinations
// and invalid ones.
func GenPlatform(t *rapid.T) domain.PlatformInfo {
	os := rapid.OneOf(
		rapid.SampledFrom([]string{"darwin", "linux"}),
		rapid.Just(""),
		rapid.Just("freebsd"),
		rapid.Just("plan9"),
		GenArbitraryString(),
	).Draw(t, "os")

	arch := rapid.OneOf(
		rapid.SampledFrom([]string{"amd64", "arm64"}),
		rapid.Just(""),
		rapid.Just("386"),
		rapid.Just("mips"),
		GenArbitraryString(),
	).Draw(t, "arch")

	return domain.PlatformInfo{
		OS:   os,
		Arch: arch,
	}
}

// GenDimensions generates terminal width and height values including boundary cases
// for layout tier transitions.
func GenDimensions(t *rapid.T) (int, int) {
	width := rapid.OneOf(
		rapid.SampledFrom([]int{0, 39, 40, 79, 80, 200}),
		rapid.IntRange(0, 300),
	).Draw(t, "width")

	height := rapid.OneOf(
		rapid.SampledFrom([]int{0, 23, 24, 100}),
		rapid.IntRange(0, 200),
	).Draw(t, "height")

	return width, height
}

// GenLogBuffer generates log line slices ranging from empty to large (>1000 lines).
func GenLogBuffer(t *rapid.T) []string {
	size := rapid.OneOf(
		rapid.Just(0),
		rapid.Just(1),
		rapid.Just(999),
		rapid.Just(1000),
		rapid.Just(1001),
		rapid.Just(1500),
		rapid.IntRange(0, 2000),
	).Draw(t, "logBufferSize")

	lines := make([]string, size)
	for i := range lines {
		lines[i] = rapid.OneOf(
			rapid.Just(""),
			rapid.Just("INFO: server started"),
			rapid.StringMatching(`[a-zA-Z0-9 :.\-]{1,120}`),
		).Draw(t, "logLine")
	}
	return lines
}

// GenImageTag generates image tag strings including "latest", empty, and special characters.
func GenImageTag(t *rapid.T) string {
	return rapid.OneOf(
		rapid.Just("latest"),
		rapid.Just(""),
		rapid.Just("v1.0.0"),
		rapid.Just("v2.3.1-rc1"),
		rapid.Just("sha-abc123"),
		rapid.Just("my/nested:tag"),
		rapid.Just("tag with spaces"),
		rapid.Just("日本語タグ"),
		GenArbitraryString(),
	).Draw(t, "imageTag")
}

// GenBoundaryPort generates port integers including boundary values around the valid range [1, 65535].
func GenBoundaryPort(t *rapid.T) int {
	return rapid.OneOf(
		rapid.SampledFrom([]int{0, 1, 2, 1881, 65534, 65535, 65536, -1, 100000}),
		rapid.IntRange(-100, 100000),
	).Draw(t, "port")
}

// GenBoundaryStaleness generates staleness threshold integers including boundary values
// around the valid range [1, 86400000].
func GenBoundaryStaleness(t *rapid.T) int {
	return rapid.OneOf(
		rapid.SampledFrom([]int{0, 1, 2, 1500, 86399999, 86400000, 86400001, -1}),
		rapid.IntRange(-100, 86500000),
	).Draw(t, "staleness")
}

// GenArbitraryString generates strings with edge cases: empty, whitespace, non-ASCII,
// and typical alphanumeric content.
func GenArbitraryString() *rapid.Generator[string] {
	return rapid.OneOf(
		rapid.Just(""),
		rapid.Just(" "),
		rapid.Just("\t"),
		rapid.Just("  \t\n  "),
		rapid.Just("日本語"),
		rapid.Just("émojis 🎉🚀"),
		rapid.Just("path/with spaces/and-dashes"),
		rapid.Just("/normal/path"),
		rapid.Just("C:\\Windows\\System32"),
		rapid.StringMatching(`[a-zA-Z0-9/_.\-]{0,50}`),
	)
}

// GenPathString generates path-like strings including empty, whitespace, and non-ASCII.
func GenPathString(t *rapid.T, label string) string {
	return rapid.OneOf(
		rapid.Just(""),
		rapid.Just(" "),
		rapid.Just("\t\n"),
		rapid.Just("/data/registry"),
		rapid.Just("/tmp/vol"),
		rapid.Just("C:\\Users\\data"),
		rapid.Just("./relative/path"),
		rapid.Just("日本語パス"),
		rapid.Just(strings.Repeat("a", 255)),
		GenArbitraryString(),
	).Draw(t, label)
}

// GenEnvString generates environment variable name/value strings including empty and edge cases.
func GenEnvString(t *rapid.T, label string) string {
	return rapid.OneOf(
		rapid.Just(""),
		rapid.Just(" "),
		rapid.Just("NORMAL_VAR"),
		rapid.Just("value-with-dashes"),
		rapid.Just("value=with=equals"),
		rapid.Just("日本語"),
		rapid.Just(strings.Repeat("x", 1000)),
		GenArbitraryString(),
	).Draw(t, label)
}
