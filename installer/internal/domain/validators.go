package domain

// AllowedRestartPolicies is the set of valid Docker restart-policy values.
var AllowedRestartPolicies = []string{"no", "on-failure", "always", "unless-stopped"}

// ValidatePort returns true iff p is in the range [1, 65535].
func ValidatePort(p int) bool {
	return p >= 1 && p <= 65535
}

// ValidateStaleness returns true iff ms is in the range [1, 86400000].
func ValidateStaleness(ms int) bool {
	return ms >= 1 && ms <= 86400000
}

// ValidateRestartPolicy returns true iff s is one of the allowed restart policies.
func ValidateRestartPolicy(s string) bool {
	for _, p := range AllowedRestartPolicies {
		if s == p {
			return true
		}
	}
	return false
}

// ValidateVolumeMapping returns true iff both host path and container path are non-empty.
func ValidateVolumeMapping(v VolumeMapping) bool {
	return v.HostPath != "" && v.ContainerPath != ""
}

// ValidateEnvVar returns true iff both name and value are non-empty.
func ValidateEnvVar(e EnvVar) bool {
	return e.Name != "" && e.Value != ""
}
