package tui

import (
	"fmt"
	"strings"
	"testing"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"pgregory.net/rapid"
)

// Feature: registry-installer, Property 8: Submit gate reflects field validity
// **Validates: Requirements 5.7**
func TestProperty8_SubmitGateReflectsFieldValidity(t *testing.T) {
	rapid.Check(t, func(t *rapid.T) {
		// Generate random field values: some valid, some invalid.
		port := rapid.OneOf(
			rapid.SampledFrom([]int{0, 1, 2, 1881, 65535, 65536, -1, 100000}),
			rapid.IntRange(-100, 100000),
		).Draw(t, "port")

		staleness := rapid.OneOf(
			rapid.SampledFrom([]int{0, 1, 2, 1500, 86400000, 86400001, -1}),
			rapid.IntRange(-100, 86500000),
		).Draw(t, "staleness")

		imageTag := rapid.OneOf(
			rapid.Just("latest"),
			rapid.Just(""),
			rapid.Just("v1.0.0"),
			rapid.Just("  "),
			rapid.Just("\t"),
			rapid.StringMatching(`[a-zA-Z0-9._\-]{0,20}`),
		).Draw(t, "imageTag")

		restartPolicy := rapid.OneOf(
			rapid.SampledFrom(domain.AllowedRestartPolicies),
			rapid.Just(""),
			rapid.Just("invalid"),
			rapid.Just("ALWAYS"),
			rapid.Just(" "),
		).Draw(t, "restartPolicy")

		// Generate volume mappings: mix of valid and invalid.
		numVolumes := rapid.IntRange(0, 5).Draw(t, "numVolumes")
		volumes := make([]domain.VolumeMapping, numVolumes)
		for i := range volumes {
			host := rapid.OneOf(
				rapid.Just(""),
				rapid.Just("/data"),
				rapid.Just("/tmp/vol"),
				rapid.StringMatching(`[a-zA-Z0-9/._\-]{0,30}`),
			).Draw(t, fmt.Sprintf("volHost%d", i))
			container := rapid.OneOf(
				rapid.Just(""),
				rapid.Just("/app/data"),
				rapid.Just("/var/lib"),
				rapid.StringMatching(`[a-zA-Z0-9/._\-]{0,30}`),
			).Draw(t, fmt.Sprintf("volContainer%d", i))
			volumes[i] = domain.VolumeMapping{HostPath: host, ContainerPath: container}
		}

		// Generate env vars: mix of valid and invalid.
		numEnvVars := rapid.IntRange(0, 5).Draw(t, "numEnvVars")
		envVars := make([]domain.EnvVar, numEnvVars)
		for i := range envVars {
			name := rapid.OneOf(
				rapid.Just(""),
				rapid.Just("MY_VAR"),
				rapid.Just("JAVA_OPTS"),
				rapid.StringMatching(`[a-zA-Z0-9_]{0,20}`),
			).Draw(t, fmt.Sprintf("envName%d", i))
			value := rapid.OneOf(
				rapid.Just(""),
				rapid.Just("some-value"),
				rapid.Just("123"),
				rapid.StringMatching(`[a-zA-Z0-9_.\-]{0,20}`),
			).Draw(t, fmt.Sprintf("envValue%d", i))
			envVars[i] = domain.EnvVar{Name: name, Value: value}
		}

		// Build the form model with these values.
		state := &app.AppState{
			Config: domain.DefaultConfig(),
		}
		theme := newNoColorTheme()
		m := NewAdvancedSettingsModel(state, theme, 80, 24)

		// Set the field values directly.
		portStr := fmt.Sprintf("%d", port)
		stalenessStr := fmt.Sprintf("%d", staleness)
		volumeStr := serializeVolumes(volumes)
		envVarStr := serializeEnvVars(envVars)

		m.inputs[fieldHostPort].SetValue(portStr)
		m.inputs[fieldStaleness].SetValue(stalenessStr)
		m.inputs[fieldImageTag].SetValue(imageTag)
		m.inputs[fieldVolumes].SetValue(volumeStr)
		m.inputs[fieldEnvVars].SetValue(envVarStr)
		m.inputs[fieldRestartPolicy].SetValue(restartPolicy)

		// Compute expected validity: the form is submittable iff every field passes.
		portValid := domain.ValidatePort(port)
		stalenessValid := domain.ValidateStaleness(staleness)
		imageTagValid := strings.TrimSpace(imageTag) != ""
		restartPolicyValid := domain.ValidateRestartPolicy(strings.TrimSpace(restartPolicy))

		volumesValid := true
		// Empty volume string means no volumes, which is valid.
		if strings.TrimSpace(volumeStr) != "" {
			parsedVols := parseVolumes(volumeStr)
			for _, v := range parsedVols {
				if !domain.ValidateVolumeMapping(v) {
					volumesValid = false
					break
				}
			}
		}

		envVarsValid := true
		// Empty env var string means no env vars, which is valid.
		if strings.TrimSpace(envVarStr) != "" {
			parsedEnvs := parseEnvVars(envVarStr)
			for _, e := range parsedEnvs {
				if !domain.ValidateEnvVar(e) {
					envVarsValid = false
					break
				}
			}
		}

		expectedSubmittable := portValid && stalenessValid && imageTagValid &&
			restartPolicyValid && volumesValid && envVarsValid

		got := m.AllValid()

		if got != expectedSubmittable {
			t.Fatalf("AllValid() = %v, want %v\n"+
				"  port=%d (valid=%v), staleness=%d (valid=%v),\n"+
				"  imageTag=%q (valid=%v), restartPolicy=%q (valid=%v),\n"+
				"  volumes=%q (valid=%v), envVars=%q (valid=%v)",
				got, expectedSubmittable,
				port, portValid, staleness, stalenessValid,
				imageTag, imageTagValid, restartPolicy, restartPolicyValid,
				volumeStr, volumesValid, envVarStr, envVarsValid)
		}
	})
}
