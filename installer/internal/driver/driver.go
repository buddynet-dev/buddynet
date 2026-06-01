package driver

import (
	"context"
	"errors"

	"buddynet.dev/installer/internal/domain"
)

// Sentinel errors returned by ConfigStore.
var (
	ErrNotFound = errors.New("config file not found")
	ErrParse    = errors.New("config file parse error")
)

// DockerClient abstracts all interactions with the Docker CLI.
type DockerClient interface {
	// DetectCLI returns nil if the docker CLI is invocable within the deadline.
	DetectCLI(ctx context.Context) error
	// Ping returns nil if the daemon is reachable within the deadline.
	Ping(ctx context.Context) error
	// Pull streams progress events; the channel closes when the pull ends.
	Pull(ctx context.Context, imageRef string) (<-chan domain.PullProgress, error)
	// CreateAndStart creates the managed container from spec and starts it.
	CreateAndStart(ctx context.Context, spec domain.ContainerSpec) error
	Start(ctx context.Context, name string) error
	Stop(ctx context.Context, name string) error
	Restart(ctx context.Context, name string) error
	// Inspect returns the container state and created-from image reference.
	Inspect(ctx context.Context, name string) (domain.InspectResult, error)
	// Logs returns recent lines and, when follow is true, streams new lines.
	Logs(ctx context.Context, name string, opts domain.LogOptions) (<-chan string, error)
	RemoveContainer(ctx context.Context, name string) error
	RemoveImage(ctx context.Context, imageRef string) error
}

// ConfigStore abstracts reading and writing the per-user configuration file.
type ConfigStore interface {
	// Path returns the resolved per-user config file path for the host OS.
	Path() (string, error)
	// Load reads and parses the config file. Returns (defaults, ErrNotFound)
	// when absent and (defaults, ErrParse) when present but unparseable.
	Load() (domain.RegistryConfig, error)
	// Save writes the config atomically with 0600 permissions on POSIX.
	Save(cfg domain.RegistryConfig) error
}

// PortChecker abstracts host-level TCP port bindability checks.
type PortChecker interface {
	Check(ctx context.Context, port int) (bindable bool, err error)
}

// FirewallChecker detects whether a host firewall is active and likely
// blocking a given port. Implementations are platform-specific.
type FirewallChecker interface {
	Check(ctx context.Context, port int) (domain.FirewallStatus, error)
}
