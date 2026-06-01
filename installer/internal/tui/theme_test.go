package tui

import (
	"strings"
	"testing"

	"buddynet.dev/installer/internal/domain"
	"github.com/muesli/termenv"
)

func TestNewTheme_NoColor(t *testing.T) {
	t.Setenv("NO_COLOR", "")
	theme := NewTheme()
	if theme.Profile != termenv.Ascii {
		t.Errorf("expected Ascii profile when NO_COLOR is set, got %v", theme.Profile)
	}
}

func TestSelectionPrefix_Selected(t *testing.T) {
	theme := Theme{}
	got := theme.SelectionPrefix(true)
	if got != "▸ " {
		t.Errorf("expected '▸ ', got %q", got)
	}
}

func TestSelectionPrefix_Unselected(t *testing.T) {
	theme := Theme{}
	got := theme.SelectionPrefix(false)
	if got != "  " {
		t.Errorf("expected '  ', got %q", got)
	}
}

func TestStatusIndicator_AllStatuses(t *testing.T) {
	// Use Ascii profile so we get plain text without ANSI escapes
	theme := Theme{Profile: termenv.Ascii}

	tests := []struct {
		status domain.ContainerStatus
		want   string
	}{
		{domain.StatusRunning, "[running]"},
		{domain.StatusStopped, "[stopped]"},
		{domain.StatusNotInstalled, "[not installed]"},
		{domain.StatusUnavailable, "[unavailable]"},
	}

	for _, tt := range tests {
		got := theme.StatusIndicator(tt.status)
		if got != tt.want {
			t.Errorf("StatusIndicator(%d) = %q, want %q", tt.status, got, tt.want)
		}
	}
}

func TestStatusIndicator_DistinctLabels(t *testing.T) {
	theme := Theme{Profile: termenv.Ascii}
	statuses := []domain.ContainerStatus{
		domain.StatusRunning,
		domain.StatusStopped,
		domain.StatusNotInstalled,
		domain.StatusUnavailable,
	}

	seen := make(map[string]bool)
	for _, s := range statuses {
		label := theme.StatusIndicator(s)
		if seen[label] {
			t.Errorf("duplicate status indicator label: %q", label)
		}
		seen[label] = true
	}
}

func TestRenderBanner_NotEmpty(t *testing.T) {
	theme := Theme{Profile: termenv.Ascii}
	got := theme.RenderBanner()
	if got == "" {
		t.Error("expected non-empty banner")
	}
	// The banner is an ASCII-art block wordmark with a descriptive subtitle.
	if !strings.Contains(got, "█") {
		t.Error("expected banner to contain block wordmark art")
	}
	if !strings.Contains(got, "Registry Installer") {
		t.Error("expected banner to contain the subtitle")
	}
}

func TestRenderBorder_SharpCorners(t *testing.T) {
	theme := Theme{Profile: termenv.Ascii}
	got := theme.RenderBorder("hello", 20)

	if !strings.Contains(got, "┌") {
		t.Error("expected top-left corner ┌")
	}
	if !strings.Contains(got, "┐") {
		t.Error("expected top-right corner ┐")
	}
	if !strings.Contains(got, "└") {
		t.Error("expected bottom-left corner └")
	}
	if !strings.Contains(got, "┘") {
		t.Error("expected bottom-right corner ┘")
	}
	if !strings.Contains(got, "─") {
		t.Error("expected horizontal border ─")
	}
	if !strings.Contains(got, "│") {
		t.Error("expected vertical border │")
	}

	// Must NOT contain rounded corners
	for _, ch := range []string{"╭", "╮", "╰", "╯"} {
		if strings.Contains(got, ch) {
			t.Errorf("border must not contain rounded corner %q", ch)
		}
	}
}

func TestRenderBorder_ContainsContent(t *testing.T) {
	theme := Theme{Profile: termenv.Ascii}
	got := theme.RenderBorder("test content", 30)
	if !strings.Contains(got, "test content") {
		t.Error("expected border to contain the content text")
	}
}

func TestRenderBorder_MinWidth(t *testing.T) {
	theme := Theme{Profile: termenv.Ascii}
	// Should not panic with very small width
	got := theme.RenderBorder("x", 2)
	if got == "" {
		t.Error("expected non-empty output even with small width")
	}
}

// --- Decoration tests (formerly in decorations_test.go) ---

func TestWaveSeparator_ApproximateWidth(t *testing.T) {
	tests := []struct {
		name  string
		width int
	}{
		{"small", 5},
		{"medium", 20},
		{"large", 80},
		{"odd", 11},
		{"even", 40},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			result := WaveSeparator(tc.width)
			if len(result) != tc.width {
				t.Errorf("WaveSeparator(%d) produced length %d, want %d", tc.width, len(result), tc.width)
			}
		})
	}
}

func TestWaveSeparator_ZeroAndNegative(t *testing.T) {
	if got := WaveSeparator(0); got != "" {
		t.Errorf("WaveSeparator(0) = %q, want empty", got)
	}
	if got := WaveSeparator(-5); got != "" {
		t.Errorf("WaveSeparator(-5) = %q, want empty", got)
	}
}

func TestWaveSeparator_ContainsWavePattern(t *testing.T) {
	result := WaveSeparator(20)
	if !strings.Contains(result, "~") {
		t.Error("WaveSeparator should contain '~' characters")
	}
	if !strings.Contains(result, "^") {
		t.Error("WaveSeparator should contain '^' characters")
	}
}

func TestFishFooter_NonEmpty(t *testing.T) {
	result := FishFooter()
	if result == "" {
		t.Error("FishFooter() should return non-empty string")
	}
}

func TestFishFooter_ContainsFishMotif(t *testing.T) {
	result := FishFooter()
	if !strings.Contains(result, "><>") {
		t.Errorf("FishFooter() = %q, should contain the fish motif '><>'", result)
	}
}

func TestBubbleFrames_NonEmpty(t *testing.T) {
	if len(BubbleFrames) == 0 {
		t.Fatal("BubbleFrames should have at least one frame")
	}
	for i, frame := range BubbleFrames {
		if frame == "" {
			t.Errorf("BubbleFrames[%d] is empty", i)
		}
	}
}

func TestBubbleFrames_Cycle(t *testing.T) {
	// Verify frames cycle correctly by indexing with modulo.
	n := len(BubbleFrames)
	for i := 0; i < n*3; i++ {
		frame := BubbleFrames[i%n]
		if frame == "" {
			t.Errorf("BubbleFrames[%d %% %d] is empty at iteration %d", i, n, i)
		}
	}
}
