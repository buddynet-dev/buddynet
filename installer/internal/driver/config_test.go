package driver

import (
	"errors"
	"os"
	"path/filepath"
	"reflect"
	"runtime"
	"testing"

	"buddynet.dev/installer/internal/domain"
)

func newTestStore(t *testing.T) *TOMLConfigStore {
	t.Helper()
	return &TOMLConfigStore{baseDir: t.TempDir()}
}

func TestLoad_MissingFile_ReturnsDefaultsAndErrNotFound(t *testing.T) {
	store := newTestStore(t)

	cfg, err := store.Load()
	if err == nil {
		t.Fatal("expected error, got nil")
	}
	if !errors.Is(err, ErrNotFound) {
		t.Fatalf("expected ErrNotFound, got: %v", err)
	}
	if !reflect.DeepEqual(cfg, domain.DefaultConfig()) {
		t.Fatalf("expected DefaultConfig, got: %+v", cfg)
	}
}

func TestLoad_UnparseableFile_ReturnsDefaultsAndErrParse(t *testing.T) {
	store := newTestStore(t)

	path, err := store.Path()
	if err != nil {
		t.Fatalf("Path() error: %v", err)
	}
	if err := os.MkdirAll(filepath.Dir(path), 0700); err != nil {
		t.Fatalf("mkdir error: %v", err)
	}

	garbage := []byte("not valid [[[ toml $$$ content")
	if err := os.WriteFile(path, garbage, 0600); err != nil {
		t.Fatalf("write garbage error: %v", err)
	}

	cfg, err := store.Load()
	if err == nil {
		t.Fatal("expected error, got nil")
	}
	if !errors.Is(err, ErrParse) {
		t.Fatalf("expected ErrParse, got: %v", err)
	}
	if !reflect.DeepEqual(cfg, domain.DefaultConfig()) {
		t.Fatalf("expected DefaultConfig, got: %+v", cfg)
	}

	// Verify the original garbage file is NOT overwritten.
	data, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("re-read error: %v", err)
	}
	if string(data) != string(garbage) {
		t.Fatalf("original file was modified: got %q", string(data))
	}
}

func TestSave_WriteFailure_LeavesExistingFileUnchanged(t *testing.T) {
	if os.Geteuid() == 0 {
		t.Skip("root bypasses directory permission checks, so a read-only dir can't induce a write failure")
	}

	store := newTestStore(t)

	// First, save a valid config so a file exists.
	original := domain.DefaultConfig()
	original.HostPort = 9999
	if err := store.Save(original); err != nil {
		t.Fatalf("initial Save error: %v", err)
	}

	path, err := store.Path()
	if err != nil {
		t.Fatalf("Path() error: %v", err)
	}

	// Read the file content before the failing write.
	before, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("read before error: %v", err)
	}

	// Make the config directory read-only so the temp file creation fails.
	dir := filepath.Dir(path)
	if err := os.Chmod(dir, 0500); err != nil {
		t.Fatalf("chmod error: %v", err)
	}
	t.Cleanup(func() {
		_ = os.Chmod(dir, 0700)
	})

	// Attempt to save a different config; this should fail.
	modified := domain.DefaultConfig()
	modified.HostPort = 1234
	err = store.Save(modified)
	if err == nil {
		t.Fatal("expected Save to fail on read-only dir, got nil")
	}

	// Restore permissions to read the file.
	if err := os.Chmod(dir, 0700); err != nil {
		t.Fatalf("restore chmod error: %v", err)
	}

	// Verify the original file is unchanged.
	after, err := os.ReadFile(path)
	if err != nil {
		t.Fatalf("read after error: %v", err)
	}
	if string(after) != string(before) {
		t.Fatalf("file was modified despite write failure:\nbefore: %q\nafter:  %q", string(before), string(after))
	}
}

func TestSave_CreatesFileWith0600Permissions(t *testing.T) {
	if runtime.GOOS == "windows" {
		t.Skip("POSIX file permissions not applicable on Windows")
	}

	store := newTestStore(t)

	cfg := domain.DefaultConfig()
	if err := store.Save(cfg); err != nil {
		t.Fatalf("Save error: %v", err)
	}

	path, err := store.Path()
	if err != nil {
		t.Fatalf("Path() error: %v", err)
	}

	info, err := os.Stat(path)
	if err != nil {
		t.Fatalf("Stat error: %v", err)
	}

	perm := info.Mode().Perm()
	if perm != 0600 {
		t.Fatalf("expected permissions 0600, got %04o", perm)
	}
}
