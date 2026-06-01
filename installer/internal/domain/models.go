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
