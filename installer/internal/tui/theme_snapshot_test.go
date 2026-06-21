package tui

import (
	"flag"
	"os"
	"path/filepath"
	"testing"

	"github.com/muesli/termenv"
)

var update = flag.Bool("update", false, "update golden files")

// goldenFile reads the expected content from a golden file in testdata/.
// If the file does not exist or -update is set, it writes actual as the new golden
// and returns actual (so the comparison always passes on first run or update).
func goldenFile(t *testing.T, name string, actual string) string {
	t.Helper()

	golden := filepath.Join("testdata", name+".golden")

	if *update || !fileExists(golden) {
		dir := filepath.Dir(golden)
		if err := os.MkdirAll(dir, 0o755); err != nil {
			t.Fatalf("failed to create testdata dir: %v", err)
		}
		if err := os.WriteFile(golden, []byte(actual), 0o644); err != nil {
			t.Fatalf("failed to write golden file %s: %v", golden, err)
		}
		return actual
	}

	expected, err := os.ReadFile(golden)
	if err != nil {
		t.Fatalf("failed to read golden file %s: %v", golden, err)
	}
	return string(expected)
}

func fileExists(path string) bool {
	_, err := os.Stat(path)
	return err == nil
}

func TestSnapshot_RenderBanner_StandardTier(t *testing.T) {
	// Standard tier: width >= 80. Banner does not take a width parameter,
	// but we document the tier context for clarity.
	theme := Theme{Profile: termenv.Ascii}
	actual := theme.RenderBanner()

	expected := goldenFile(t, "banner_standard", actual)
	if actual != expected {
		t.Errorf("RenderBanner (Standard tier) does not match golden file.\nGot:\n%s\nWant:\n%s", actual, expected)
	}
}

func TestSnapshot_RenderBanner_ReducedTier(t *testing.T) {
	// Reduced tier: width 40-79. Banner output is the same (no width param),
	// but we snapshot it under the reduced tier label for documentation.
	theme := Theme{Profile: termenv.Ascii}
	actual := theme.RenderBanner()

	expected := goldenFile(t, "banner_reduced", actual)
	if actual != expected {
		t.Errorf("RenderBanner (Reduced tier) does not match golden file.\nGot:\n%s\nWant:\n%s", actual, expected)
	}
}

func TestSnapshot_RenderBorder_StandardTier(t *testing.T) {
	// Standard tier: width 80
	theme := Theme{Profile: termenv.Ascii}
	content := "BuddyNet Registry Installer\nStatus: [running]"
	actual := theme.RenderBorder(content, 80)

	expected := goldenFile(t, "border_standard_w80", actual)
	if actual != expected {
		t.Errorf("RenderBorder (Standard tier, width=80) does not match golden file.\nGot:\n%s\nWant:\n%s", actual, expected)
	}
}

func TestSnapshot_RenderBorder_ReducedTier(t *testing.T) {
	// Reduced tier: width 60
	theme := Theme{Profile: termenv.Ascii}
	content := "BuddyNet Registry Installer\nStatus: [running]"
	actual := theme.RenderBorder(content, 60)

	expected := goldenFile(t, "border_reduced_w60", actual)
	if actual != expected {
		t.Errorf("RenderBorder (Reduced tier, width=60) does not match golden file.\nGot:\n%s\nWant:\n%s", actual, expected)
	}
}
