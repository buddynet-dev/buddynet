package domain

import "strconv"

const (
	managedContainerName = "buddynet-registry"
	containerPort        = 1881
	stalenessEnvKey      = "registry.staleness-threshold-ms"
	managedLabelKey      = "buddynet.managed"
	managedLabelValue    = "true"
)

// BuildContainerSpec assembles a ContainerSpec from the given RegistryConfig.
// Invalid env vars (those failing ValidateEnvVar) are silently filtered out.
func BuildContainerSpec(cfg RegistryConfig) ContainerSpec {
	env := map[string]string{
		stalenessEnvKey: strconv.Itoa(cfg.StalenessMs),
	}
	for _, e := range cfg.EnvVars {
		if ValidateEnvVar(e) {
			env[e.Name] = e.Value
		}
	}

	return ContainerSpec{
		Name:          managedContainerName,
		ImageRef:      AssembleImageReference(cfg.ImageTag),
		HostPort:      cfg.HostPort,
		ContainerPort: containerPort,
		Env:           env,
		Volumes:       cfg.VolumeMappings,
		RestartPolicy: cfg.RestartPolicy,
		Labels: map[string]string{
			managedLabelKey: managedLabelValue,
		},
	}
}

// BuildUpdateSpec constructs a ContainerSpec for an update operation.
// It preserves the config's volume mappings, env vars, host port, and staleness
// threshold while applying the resolved image tag.
func BuildUpdateSpec(cfg RegistryConfig, resolvedTag string) ContainerSpec {
	spec := BuildContainerSpec(cfg)
	spec.ImageRef = AssembleImageReference(resolvedTag)
	return spec
}
