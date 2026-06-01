package tui

import (
	"regexp"
	"testing"

	"buddynet.dev/installer/internal/domain"
	"github.com/charmbracelet/lipgloss"
	"github.com/muesli/termenv"
	"pgregory.net/rapid"
)

// ansiEscapeRe matches any ANSI escape sequence (color/style codes).
var ansiEscapeRe = regexp.MustCompile(`\x1b\[[0-9;]*m`)

// stripANSI removes all ANSI color/style escape sequences from s.
func stripANSI(s string) string {
	return ansiEscapeRe.ReplaceAllString(s, "")
}

// containsANSI returns true if s contains any ANSI escape sequences.
func containsANSI(s string) bool {
	return ansiEscapeRe.MatchString(s)
}

// genContainerStatus generates an arbitrary ContainerStatus value.
func genContainerStatus(t *rapid.T) domain.ContainerStatus {
	return domain.ContainerStatus(rapid.IntRange(0, 3).Draw(t, "containerStatus"))
}

// genBorderContent generates arbitrary string content for border rendering.
func genBorderContent(t *rapid.T) string {
	return rapid.OneOf(
		rapid.Just(""),
		rapid.Just("hello"),
		rapid.Just("multi\nline\ncontent"),
		rapid.StringMatching(`[a-zA-Z0-9 ]{1,60}`),
	).Draw(t, "borderContent")
}

// genBorderWidth generates a border width value.
func genBorderWidth(t *rapid.T) int {
	return rapid.IntRange(4, 120).Draw(t, "borderWidth")
}

// newNoColorTheme creates a Theme configured for NO_COLOR mode (Ascii profile).
func newNoColorTheme() Theme {
	return Theme{
		Profile:      termenv.Ascii,
		Banner:       lipgloss.NewStyle().Bold(true),
		Border:       lipgloss.NewStyle(),
		Title:        lipgloss.NewStyle().Bold(true),
		SelectedItem: lipgloss.NewStyle().Bold(true),
		Item:         lipgloss.NewStyle(),
		Error:        lipgloss.NewStyle().Bold(true),
		KeyHint:      lipgloss.NewStyle(),
	}
}

// newColoredTheme creates a Theme configured with ANSI256 color profile.
func newColoredTheme() Theme {
	return Theme{
		Profile:      termenv.ANSI256,
		Banner:       lipgloss.NewStyle().Foreground(colorBanner).Bold(true),
		Border:       lipgloss.NewStyle().Foreground(colorBorder),
		Title:        lipgloss.NewStyle().Foreground(colorWhite).Bold(true),
		SelectedItem: lipgloss.NewStyle().Foreground(colorAccent).Bold(true),
		Item:         lipgloss.NewStyle().Foreground(colorWhite),
		Error:        lipgloss.NewStyle().Foreground(colorStopped).Bold(true),
		KeyHint:      lipgloss.NewStyle().Foreground(colorDim),
	}
}

// Feature: registry-installer, Property 16: No-color rendering parity
// **Validates: Requirements 15.1**
func TestProperty16_NoColorRenderingParity(t *testing.T) {
	rapid.Check(t, func(t *rapid.T) {
		status := genContainerStatus(t)
		selected := rapid.Bool().Draw(t, "selected")
		content := genBorderContent(t)
		width := genBorderWidth(t)

		noColorTheme := newNoColorTheme()
		colorTheme := newColoredTheme()

		// StatusIndicator: NO_COLOR output has no ANSI escapes and matches color-stripped colored output.
		noColorStatus := noColorTheme.StatusIndicator(status)
		colorStatus := colorTheme.StatusIndicator(status)

		if containsANSI(noColorStatus) {
			t.Fatalf("NO_COLOR StatusIndicator(%d) contains ANSI escapes: %q", status, noColorStatus)
		}
		if noColorStatus != stripANSI(colorStatus) {
			t.Fatalf("NO_COLOR StatusIndicator(%d) = %q, color-stripped = %q; visible text differs",
				status, noColorStatus, stripANSI(colorStatus))
		}

		// SelectionPrefix: NO_COLOR output has no ANSI escapes and matches color-stripped colored output.
		noColorPrefix := noColorTheme.SelectionPrefix(selected)
		colorPrefix := colorTheme.SelectionPrefix(selected)

		if containsANSI(noColorPrefix) {
			t.Fatalf("NO_COLOR SelectionPrefix(%v) contains ANSI escapes: %q", selected, noColorPrefix)
		}
		if noColorPrefix != stripANSI(colorPrefix) {
			t.Fatalf("NO_COLOR SelectionPrefix(%v) = %q, color-stripped = %q; visible text differs",
				selected, noColorPrefix, stripANSI(colorPrefix))
		}

		// RenderBanner: NO_COLOR output has no ANSI escapes and matches color-stripped colored output.
		noColorBanner := noColorTheme.RenderBanner()
		colorBanner := colorTheme.RenderBanner()

		if containsANSI(noColorBanner) {
			t.Fatalf("NO_COLOR RenderBanner contains ANSI escapes: %q", noColorBanner)
		}
		if noColorBanner != stripANSI(colorBanner) {
			t.Fatalf("NO_COLOR RenderBanner visible text differs from color-stripped colored rendering")
		}

		// RenderBorder: NO_COLOR output has no ANSI escapes and matches color-stripped colored output.
		noColorBorder := noColorTheme.RenderBorder(content, width)
		colorBorder := colorTheme.RenderBorder(content, width)

		if containsANSI(noColorBorder) {
			t.Fatalf("NO_COLOR RenderBorder(%q, %d) contains ANSI escapes: %q", content, width, noColorBorder)
		}
		if noColorBorder != stripANSI(colorBorder) {
			t.Fatalf("NO_COLOR RenderBorder(%q, %d) visible text differs from color-stripped colored rendering:\nNO_COLOR: %q\nStripped: %q",
				content, width, noColorBorder, stripANSI(colorBorder))
		}
	})
}

// Feature: registry-installer, Property 17: Color-independent selection and status indicators
// **Validates: Requirements 15.5**
func TestProperty17_ColorIndependentIndicators(t *testing.T) {
	// Sub-property A: SelectionPrefix differs by symbol after stripping ANSI.
	// The "▸" symbol is present in selected and absent in unselected.
	t.Run("SelectionPrefixDiffersBySymbol", func(t *testing.T) {
		rapid.Check(t, func(t *rapid.T) {
			theme := newColoredTheme()

			selectedText := stripANSI(theme.SelectionPrefix(true))
			unselectedText := stripANSI(theme.SelectionPrefix(false))

			if selectedText == unselectedText {
				t.Fatalf("color-stripped SelectionPrefix(true) = %q equals SelectionPrefix(false) = %q; must differ by symbol",
					selectedText, unselectedText)
			}

			if !containsRune(selectedText, '▸') {
				t.Fatalf("color-stripped SelectionPrefix(true) = %q does not contain '▸'", selectedText)
			}
			if containsRune(unselectedText, '▸') {
				t.Fatalf("color-stripped SelectionPrefix(false) = %q should not contain '▸'", unselectedText)
			}
		})
	})

	// Sub-property B: StatusIndicator text is unique per status after stripping ANSI.
	t.Run("StatusIndicatorUniquePerStatus", func(t *testing.T) {
		rapid.Check(t, func(t *rapid.T) {
			// Draw two distinct statuses
			s1 := genContainerStatus(t)
			s2 := genContainerStatus(t)
			if s1 == s2 {
				// Skip when both are the same; we only care about distinct pairs
				return
			}

			theme := newColoredTheme()

			text1 := stripANSI(theme.StatusIndicator(s1))
			text2 := stripANSI(theme.StatusIndicator(s2))

			if text1 == text2 {
				t.Fatalf("color-stripped StatusIndicator(%d) = %q equals StatusIndicator(%d) = %q; must differ in text",
					s1, text1, s2, text2)
			}
		})
	})
}

// containsRune checks if s contains the rune r.
func containsRune(s string, r rune) bool {
	for _, c := range s {
		if c == r {
			return true
		}
	}
	return false
}
