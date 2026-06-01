package tui

import "strings"

// Decorative ASCII elements for the aquatic/frutiger aero theme.
// These are tasteful and sparse, conveying the aesthetic without cluttering the UI.

// Fish is a small ASCII fish motif for footer areas.
const Fish = "><>"

// WaveUnit is the repeating unit of the wave separator.
const WaveUnit = "~^"

// BubbleFrames contains spinner frames using bubble/dot characters
// for aquatic-feeling loading states. Cycle through these sequentially.
var BubbleFrames = []string{"o", "O", "0", "O"}

// WaveSeparator returns a wave-like separator string sized to approximately
// the given width. The pattern repeats "~^" and may end with a trailing "~"
// to fill odd widths.
func WaveSeparator(width int) string {
	if width <= 0 {
		return ""
	}

	var b strings.Builder
	b.Grow(width)

	unitLen := len(WaveUnit)
	full := width / unitLen
	remainder := width % unitLen

	for i := 0; i < full; i++ {
		b.WriteString(WaveUnit)
	}
	if remainder > 0 {
		b.WriteString(WaveUnit[:remainder])
	}

	return b.String()
}

// FishFooter returns a small fish decoration suitable for footer areas.
func FishFooter() string {
	return Fish
}
