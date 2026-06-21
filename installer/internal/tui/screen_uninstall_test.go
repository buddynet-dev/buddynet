package tui

import (
	"os"
	"path/filepath"
	"testing"
)

func TestRemoveBinaryAt_RemovesFile(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "buddynet")
	if err := os.WriteFile(path, []byte("fake binary"), 0755); err != nil {
		t.Fatalf("setup: %v", err)
	}

	if err := removeBinaryAt(path); err != nil {
		t.Fatalf("removeBinaryAt: %v", err)
	}
	if _, err := os.Stat(path); !os.IsNotExist(err) {
		t.Fatalf("expected file to be removed, stat err = %v", err)
	}
}

func TestRemoveBinaryAt_ResolvesSymlink(t *testing.T) {
	dir := t.TempDir()
	real := filepath.Join(dir, "buddynet-real")
	link := filepath.Join(dir, "buddynet")
	if err := os.WriteFile(real, []byte("fake binary"), 0755); err != nil {
		t.Fatalf("setup: %v", err)
	}
	if err := os.Symlink(real, link); err != nil {
		t.Fatalf("setup symlink: %v", err)
	}

	if err := removeBinaryAt(link); err != nil {
		t.Fatalf("removeBinaryAt: %v", err)
	}
	if _, err := os.Stat(real); !os.IsNotExist(err) {
		t.Fatalf("expected the symlink target to be removed, stat err = %v", err)
	}
}

func TestRemoveBinaryAt_AlreadyGoneIsNotAnError(t *testing.T) {
	dir := t.TempDir()
	path := filepath.Join(dir, "does-not-exist")

	if err := removeBinaryAt(path); err != nil {
		t.Fatalf("expected nil error for a missing path, got %v", err)
	}
}
