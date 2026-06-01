package domain

// RegistryConfig is the persisted, user-controllable configuration for the Registry.
type RegistryConfig struct {
	HostPort        int             `toml:"host_port"`
	StalenessMs     int             `toml:"staleness_threshold_ms"`
	ImageTag        string          `toml:"image_tag"`
	VolumeMappings  []VolumeMapping `toml:"volumes"`
	EnvVars         []EnvVar        `toml:"env"`
	RestartPolicy   string          `toml:"restart_policy"`
	ImageReference  string          `toml:"image_reference"`
	RegistryAddress string          `toml:"registry_address"`
}

// VolumeMapping represents a host-to-container volume bind mount.
type VolumeMapping struct {
	HostPath      string `toml:"host"`
	ContainerPath string `toml:"container"`
}

// EnvVar represents a named environment variable passed to the container.
type EnvVar struct {
	Name  string `toml:"name"`
	Value string `toml:"value"`
}

// ContainerStatus is the collapsed lifecycle state shown to the user.
type ContainerStatus int

const (
	StatusNotInstalled ContainerStatus = iota
	StatusStopped
	StatusRunning
	StatusUnavailable
)

// InspectResult holds the raw Docker inspect output for the managed container.
type InspectResult struct {
	Exists      bool
	DockerState string
	ImageRef    string
	HostPort    int
}

// ContainerSpec describes the full set of parameters needed to create and start
// the managed container.
type ContainerSpec struct {
	Name          string
	ImageRef      string
	HostPort      int
	ContainerPort int
	Env           map[string]string
	Volumes       []VolumeMapping
	RestartPolicy string
	Labels        map[string]string
}

// PullProgress represents a single progress event emitted during an image pull.
type PullProgress struct {
	Status        string
	Fraction      float64
	Indeterminate bool
	Done          bool
	Err           error
}

// LogOptions configures how container logs are retrieved.
type LogOptions struct {
	Tail   int
	Follow bool
}

// LayoutTier classifies the terminal dimensions into rendering tiers.
type LayoutTier int

const (
	LayoutStandard LayoutTier = iota
	LayoutReduced
	LayoutTooSmall
)

// PlatformInfo holds the detected host operating system and CPU architecture.
type PlatformInfo struct {
	OS   string
	Arch string
}

// DefaultConfig returns a RegistryConfig populated with the documented defaults.
func DefaultConfig() RegistryConfig {
	return RegistryConfig{
		HostPort:       1881,
		StalenessMs:    1500,
		ImageTag:       "latest",
		VolumeMappings: []VolumeMapping{},
		EnvVars:        []EnvVar{},
		RestartPolicy:  "unless-stopped",
	}
}

// FirewallStatus holds the result of a firewall detection check.
type FirewallStatus struct {
	// IsBlocking indicates a firewall is active and likely blocking the port.
	IsBlocking bool
	// FirewallName identifies the firewall (e.g. "UFW", "pf").
	FirewallName string
	// OpenCommand is the exact shell command to open the port.
	OpenCommand string
}

// MapContainerState collapses a raw Docker state string and the existence of a
// managed container into one of the documented ContainerStatus values.
func MapContainerState(dockerState string, managedExists bool) ContainerStatus {
	if !managedExists {
		return StatusNotInstalled
	}
	if dockerState == "running" {
		return StatusRunning
	}
	return StatusStopped
}

// SelectLayoutTier classifies terminal dimensions into a rendering tier.
//
// Standard: w >= 80 AND h >= 24
// Reduced:  40 <= w <= 79 AND h >= 24
// TooSmall: w < 40 OR h < 24
func SelectLayoutTier(w, h int) LayoutTier {
	if h < 24 || w < 40 {
		return LayoutTooSmall
	}
	if w >= 80 {
		return LayoutStandard
	}
	return LayoutReduced
}

// LogTail returns the last max lines from lines. If lines has fewer than max
// entries, all lines are returned. Returns an empty slice (not nil) when lines
// is empty or max is 0.
func LogTail(lines []string, max int) []string {
	if len(lines) == 0 || max <= 0 {
		return []string{}
	}
	if len(lines) <= max {
		result := make([]string, len(lines))
		copy(result, lines)
		return result
	}
	result := make([]string, max)
	copy(result, lines[len(lines)-max:])
	return result
}

// UninstallOptions captures the user's choices during the uninstall flow.
type UninstallOptions struct {
	RemoveImage         bool
	DeletePersistedData bool
}

// UninstallSummary enumerates the items that were acted on during uninstall.
type UninstallSummary struct {
	ContainerRemoved     bool
	ImageRemoved         bool
	PersistedDataDeleted bool
}

// BuildUninstallSummary constructs the completion summary for an uninstall operation.
// The container is always removed. The image is removed if and only if RemoveImage
// was chosen. Persisted data is deleted if and only if DeletePersistedData was chosen.
func BuildUninstallSummary(opts UninstallOptions) UninstallSummary {
	return UninstallSummary{
		ContainerRemoved:     true,
		ImageRemoved:         opts.RemoveImage,
		PersistedDataDeleted: opts.DeletePersistedData,
	}
}
