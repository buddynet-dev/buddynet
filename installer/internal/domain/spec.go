package domain

import "strconv"

const (
	imageRepository      = "sfirat/registry"
	managedContainerName = "buddynet-registry"
	containerPort        = 1881
	stalenessEnvKey      = "registry.staleness-threshold-ms"
	serverPortEnvKey     = "SERVER_PORT"
	managedLabelKey      = "buddynet.managed"
	managedLabelValue    = "true"
)

// AssembleImageReference returns the full Docker image reference for the given tag.
func AssembleImageReference(tag string) string {
	return imageRepository + ":" + tag
}

// ResolveTag returns userTag when non-empty, otherwise falls back to configTag.
func ResolveTag(userTag, configTag string) string {
	if userTag != "" {
		return userTag
	}
	return configTag
}

// BuildContainerSpec assembles a ContainerSpec from the given RegistryConfig.
// Invalid env vars (those failing ValidateEnvVar) are silently filtered out.
//
// The container always listens on the fixed internal containerPort; the
// Docker driver publishes it to the host's HostPort via -p (see
// driver.CreateAndStart). This works identically on Linux and on Docker
// Desktop's Mac/Windows VM, unlike host networking.
func BuildContainerSpec(cfg RegistryConfig) ContainerSpec {
	env := map[string]string{
		stalenessEnvKey:  strconv.Itoa(cfg.StalenessMs),
		serverPortEnvKey: strconv.Itoa(containerPort),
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
