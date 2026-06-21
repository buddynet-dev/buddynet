package driver

import (
	"errors"
	"fmt"
	"os"
	"path/filepath"

	"github.com/BurntSushi/toml"

	"buddynet.dev/installer/internal/domain"
)

// TOMLConfigStore implements ConfigStore by reading and writing a TOML file
// at the per-user config directory.
type TOMLConfigStore struct {
	// baseDir overrides os.UserConfigDir() when non-empty. Used for testing.
	baseDir string
}

// NewTOMLConfigStore creates a TOMLConfigStore that resolves paths relative to
// the given base directory. Pass an empty string to use os.UserConfigDir().
func NewTOMLConfigStore(baseDir string) *TOMLConfigStore {
	return &TOMLConfigStore{baseDir: baseDir}
}

var _ ConfigStore = (*TOMLConfigStore)(nil)

func (s *TOMLConfigStore) Path() (string, error) {
	var dir string
	if s.baseDir != "" {
		dir = s.baseDir
	} else {
		var err error
		dir, err = os.UserConfigDir()
		if err != nil {
			return "", fmt.Errorf("resolve config dir: %w", err)
		}
	}
	return filepath.Join(dir, "buddynet-installer", "config.toml"), nil
}

func (s *TOMLConfigStore) Load() (domain.RegistryConfig, error) {
	path, err := s.Path()
	if err != nil {
		return domain.DefaultConfig(), fmt.Errorf("%w: %w", ErrNotFound, err)
	}

	data, err := os.ReadFile(path)
	if err != nil {
		if errors.Is(err, os.ErrNotExist) {
			return domain.DefaultConfig(), ErrNotFound
		}
		return domain.DefaultConfig(), fmt.Errorf("%w: %w", ErrNotFound, err)
	}

	cfg := domain.DefaultConfig()
	if err := toml.Unmarshal(data, &cfg); err != nil {
		return domain.DefaultConfig(), fmt.Errorf("%w: %w", ErrParse, err)
	}

	return cfg, nil
}

func (s *TOMLConfigStore) Save(cfg domain.RegistryConfig) error {
	path, err := s.Path()
	if err != nil {
		return fmt.Errorf("resolve config path: %w", err)
	}

	dir := filepath.Dir(path)
	if err := os.MkdirAll(dir, 0700); err != nil {
		return fmt.Errorf("create config dir: %w", err)
	}

	tmp, err := os.CreateTemp(dir, "config-*.toml.tmp")
	if err != nil {
		return fmt.Errorf("create temp file: %w", err)
	}
	tmpName := tmp.Name()

	defer func() {
		// Clean up temp file on any failure path.
		_ = os.Remove(tmpName)
	}()

	if err := tmp.Chmod(0600); err != nil {
		_ = tmp.Close()
		return fmt.Errorf("set file permissions: %w", err)
	}

	enc := toml.NewEncoder(tmp)
	if err := enc.Encode(cfg); err != nil {
		_ = tmp.Close()
		return fmt.Errorf("encode config: %w", err)
	}

	if err := tmp.Close(); err != nil {
		return fmt.Errorf("close temp file: %w", err)
	}

	if err := os.Rename(tmpName, path); err != nil {
		return fmt.Errorf("atomic rename: %w", err)
	}

	return nil
}
