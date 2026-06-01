package tui

import (
	"strings"
	"testing"
)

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
