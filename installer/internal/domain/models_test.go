package domain_test

import (
	"testing"

	"buddynet.dev/installer/internal/domain"
)

func TestDefaultConfig(t *testing.T) {
	cfg := domain.DefaultConfig()

	if cfg.HostPort != 1881 {
		t.Errorf("HostPort: got %d, want 1881", cfg.HostPort)
	}
	if cfg.StalenessMs != 1500 {
		t.Errorf("StalenessMs: got %d, want 1500", cfg.StalenessMs)
	}
	if cfg.ImageTag != "latest" {
		t.Errorf("ImageTag: got %q, want %q", cfg.ImageTag, "latest")
	}
	if cfg.RestartPolicy != "unless-stopped" {
		t.Errorf("RestartPolicy: got %q, want %q", cfg.RestartPolicy, "unless-stopped")
	}
	if cfg.VolumeMappings == nil {
		t.Fatal("VolumeMappings: got nil, want empty slice")
	}
	if len(cfg.VolumeMappings) != 0 {
		t.Errorf("VolumeMappings: got len %d, want 0", len(cfg.VolumeMappings))
	}
	if cfg.EnvVars == nil {
		t.Fatal("EnvVars: got nil, want empty slice")
	}
	if len(cfg.EnvVars) != 0 {
		t.Errorf("EnvVars: got len %d, want 0", len(cfg.EnvVars))
	}
	if cfg.ImageReference != "" {
		t.Errorf("ImageReference: got %q, want empty string", cfg.ImageReference)
	}
}
