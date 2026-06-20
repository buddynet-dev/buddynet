package tui

import (
	"fmt"
	"os"
	"strings"

	"buddynet.dev/installer/internal/domain"
	"github.com/charmbracelet/lipgloss"
	"github.com/muesli/termenv"
)

// Theme holds the Lipgloss styles and termenv profile for the entire TUI.
// When NO_COLOR is set or the terminal is limited, Profile is set to Ascii
// so that all styles emit text and structural markers but no color escapes.
type Theme struct {
	Profile      termenv.Profile
	Banner       lipgloss.Style
	Border       lipgloss.Style
	Title        lipgloss.Style
	SelectedItem lipgloss.Style
	Item         lipgloss.Style
	Error        lipgloss.Style
	KeyHint      lipgloss.Style
}

// Frutiger aero palette: soft blues, teals, translucent whites, warm accents.
// The feel is frosted glass over an aquarium — cool and luminous with warm interactive highlights.
var (
	colorRunning      = lipgloss.Color("80")  // state: running — aqua/teal
	colorStopped      = lipgloss.Color("210") // state: stopped — soft coral
	colorNotInstalled = lipgloss.Color("245") // state: not installed — muted grey
	colorUnavailable  = lipgloss.Color("137") // state: unavailable — amber
	colorAccent       = lipgloss.Color("209") // interactive accent — warm coral
	colorBanner       = lipgloss.Color("74")  // banner/branding — soft blue
	colorDim          = lipgloss.Color("60")  // secondary/muted — frosted teal-grey
	colorWhite        = lipgloss.Color("195") // primary text — translucent icy white
	colorBorder       = lipgloss.Color("67")  // borders — soft steel blue
)

// NewTheme creates a Theme configured for the current terminal environment.
// It honors the NO_COLOR environment variable by selecting the Ascii termenv
// profile, which strips all color escape sequences while preserving layout.
func NewTheme() Theme {
	profile := detectProfile()

	t := Theme{
		Profile: profile,
	}

	if profile == termenv.Ascii {
		// No-color mode: plain styles with no color attributes.
		t.Banner = lipgloss.NewStyle().Bold(true)
		t.Border = lipgloss.NewStyle()
		t.Title = lipgloss.NewStyle().Bold(true)
		t.SelectedItem = lipgloss.NewStyle().Bold(true)
		t.Item = lipgloss.NewStyle()
		t.Error = lipgloss.NewStyle().Bold(true)
		t.KeyHint = lipgloss.NewStyle()
	} else {
		t.Banner = lipgloss.NewStyle().Foreground(colorBanner).Bold(true)
		t.Border = lipgloss.NewStyle().Foreground(colorBorder)
		t.Title = lipgloss.NewStyle().Foreground(colorWhite).Bold(true)
		t.SelectedItem = lipgloss.NewStyle().Foreground(colorAccent).Bold(true)
		t.Item = lipgloss.NewStyle().Foreground(colorWhite)
		t.Error = lipgloss.NewStyle().Foreground(colorStopped).Bold(true)
		t.KeyHint = lipgloss.NewStyle().Foreground(colorDim)
	}

	return t
}

// detectProfile returns Ascii when NO_COLOR is set (any value including empty),
// otherwise returns the terminal's native color profile.
func detectProfile() termenv.Profile {
	if _, ok := os.LookupEnv("NO_COLOR"); ok {
		return termenv.Ascii
	}
	return termenv.ColorProfile()
}

// StatusIndicator returns a text+symbol indicator for the given container status.
// The indicator always carries a text label in addition to color so that status
// is distinguishable when color is disabled.
func (t Theme) StatusIndicator(status domain.ContainerStatus) string {
	switch status {
	case domain.StatusRunning:
		label := "[running]"
		if t.Profile == termenv.Ascii {
			return label
		}
		return lipgloss.NewStyle().Foreground(colorRunning).Render(label)
	case domain.StatusStopped:
		label := "[stopped]"
		if t.Profile == termenv.Ascii {
			return label
		}
		return lipgloss.NewStyle().Foreground(colorStopped).Render(label)
	case domain.StatusNotInstalled:
		label := "[not installed]"
		if t.Profile == termenv.Ascii {
			return label
		}
		return lipgloss.NewStyle().Foreground(colorNotInstalled).Render(label)
	case domain.StatusUnavailable:
		label := "[unavailable]"
		if t.Profile == termenv.Ascii {
			return label
		}
		return lipgloss.NewStyle().Foreground(colorUnavailable).Render(label)
	default:
		return "[unknown]"
	}
}

// SelectionPrefix returns the selection marker for list items.
// Selected items get the "▸ " symbol; unselected items get equivalent spacing.
// The symbol conveys selection state independent of color.
func (t Theme) SelectionPrefix(selected bool) string {
	if selected {
		return "▸ "
	}
	return "  "
}

// bannerArt is the ASCII-art wordmark for the Installer, in the ANSI Shadow
// block style. Every line is the same visible width so the vertical color
// gradient renders as a clean, glossy block.
const bannerArt = `██████╗ ██╗   ██╗██████╗ ██████╗ ██╗   ██╗███╗   ██╗███████╗████████╗
██╔══██╗██║   ██║██╔══██╗██╔══██╗╚██╗ ██╔╝████╗  ██║██╔════╝╚══██╔══╝
██████╔╝██║   ██║██║  ██║██║  ██║ ╚████╔╝ ██╔██╗ ██║█████╗     ██║   
██╔══██╗██║   ██║██║  ██║██║  ██║  ╚██╔╝  ██║╚██╗██║██╔══╝     ██║   
██████╔╝╚██████╔╝██████╔╝██████╔╝   ██║   ██║ ╚████║███████╗   ██║   
╚═════╝  ╚═════╝ ╚═════╝ ╚═════╝    ╚═╝   ╚═╝  ╚═══╝╚══════╝   ╚═╝   `

// bannerSubtitle is a plain, descriptive label shown beneath the wordmark.
const bannerSubtitle = "Registry Installer"

// bannerGradient is a top-to-bottom dark purple gradient applied across the
// wordmark's rows, giving a rich, deep look against dark terminal backgrounds.
var bannerGradient = []lipgloss.Color{
	lipgloss.Color("141"), // light lavender (top highlight)
	lipgloss.Color("135"), // medium purple
	lipgloss.Color("99"),  // purple
	lipgloss.Color("98"),  // deep purple
	lipgloss.Color("55"),  // dark violet
	lipgloss.Color("54"),  // darkest violet (bottom shadow)
}

// RenderBanner returns the ASCII-art wordmark styled with the theme. In color
// terminals each row is tinted with a vertical blue-to-teal gradient and a
// dim subtitle is shown beneath. Under NO_COLOR (Ascii profile) the same text
// is emitted without any color escapes.
func (t Theme) RenderBanner() string {
	lines := strings.Split(bannerArt, "\n")
	subtitleIndent := bannerSubtitleIndent(lines)

	if t.Profile == termenv.Ascii {
		return strings.Join(lines, "\n") + "\n\n" + subtitleIndent + bannerSubtitle
	}

	var b strings.Builder
	for i, line := range lines {
		if i > 0 {
			b.WriteByte('\n')
		}
		color := bannerGradient[i%len(bannerGradient)]
		b.WriteString(lipgloss.NewStyle().Foreground(color).Bold(true).Render(line))
	}
	b.WriteString("\n\n")
	b.WriteString(subtitleIndent)
	b.WriteString(lipgloss.NewStyle().Foreground(colorDim).Render(bannerSubtitle))
	return b.String()
}

// bannerSubtitleIndent computes leading spaces that center the subtitle beneath
// the wordmark based on the widest art line.
func bannerSubtitleIndent(lines []string) string {
	maxWidth := 0
	for _, line := range lines {
		if w := lipgloss.Width(line); w > maxWidth {
			maxWidth = w
		}
	}
	pad := (maxWidth - len(bannerSubtitle)) / 2
	if pad < 0 {
		pad = 0
	}
	return strings.Repeat(" ", pad)
}

// RenderTitledBox wraps content in sharp box-drawing borders (┌┐└┘─│),
// optionally embedding a title in the top border (e.g. "┌── Title ───┐").
// width is the total outer width including border characters. margin is
// prepended to each border line before styling, matching how bordered cards
// with a left indent are drawn. If title is empty, the top border is plain.
func (t Theme) RenderTitledBox(content string, width int, title string, margin string) string {
	if width < 4 {
		width = 4
	}

	innerWidth := width - 2 // subtract left and right border characters

	lines := strings.Split(content, "\n")

	var b strings.Builder

	// Top border, optionally with an embedded title.
	var top string
	if title == "" {
		top = margin + "┌" + strings.Repeat("─", innerWidth) + "┐"
	} else {
		cardTitle := " " + title + " "
		dashesBefore := 2
		dashesAfter := innerWidth - dashesBefore - len(cardTitle)
		if dashesAfter < 0 {
			dashesAfter = 0
		}
		top = margin + "┌" + strings.Repeat("─", dashesBefore) + cardTitle + strings.Repeat("─", dashesAfter) + "┐"
	}
	b.WriteString(t.Border.Render(top))
	b.WriteByte('\n')

	// Content lines
	for _, line := range lines {
		// Pad or truncate line to innerWidth
		padded := padRight(line, innerWidth)
		b.WriteString(t.Border.Render(margin + "│"))
		b.WriteString(padded)
		b.WriteString(t.Border.Render("│"))
		b.WriteByte('\n')
	}

	// Bottom border
	bottom := margin + "└" + strings.Repeat("─", innerWidth) + "┘"
	b.WriteString(t.Border.Render(bottom))

	return b.String()
}

// RenderBorder wraps content in sharp box-drawing borders (┌┐└┘─│).
// The width parameter specifies the total outer width including border characters.
// Content lines are padded or truncated to fit within the border.
func (t Theme) RenderBorder(content string, width int) string {
	return t.RenderTitledBox(content, width, "", "")
}

// padRight pads s with spaces to the given visible width, or truncates if longer.
// Uses lipgloss.Width() for accurate measurement with ANSI escape sequences.
func padRight(s string, width int) string {
	visible := lipgloss.Width(s)
	if visible >= width {
		return padToWidth(s, width)
	}
	return s + strings.Repeat(" ", width-visible)
}

// Decorative ASCII elements for the aquatic/frutiger aero theme.
// These are tasteful and sparse, conveying the aesthetic without cluttering the UI.

// containerName is the name of the Docker container managed by this installer.
const containerName = "buddynet-registry"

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

// RenderProgressBar renders a bracket-enclosed block progress bar.
// Format: [████░░░░░░] 42%
// When colored is true, filled/empty segments are tinted using the theme's
// running/dim colors; when false, the bar is rendered as plain text.
func (t Theme) RenderProgressBar(fraction float64, barWidth int, colored bool) string {
	if barWidth < 4 {
		barWidth = 4
	}

	filled := int(fraction * float64(barWidth))
	if filled > barWidth {
		filled = barWidth
	}
	if filled < 0 {
		filled = 0
	}

	empty := barWidth - filled
	pct := int(fraction * 100)

	filledStr := strings.Repeat("█", filled)
	emptyStr := strings.Repeat("░", empty)

	if colored {
		filledStyle := lipgloss.NewStyle().Foreground(colorRunning)
		emptyStyle := lipgloss.NewStyle().Foreground(colorDim)
		return fmt.Sprintf("[%s%s] %3d%%",
			filledStyle.Render(filledStr),
			emptyStyle.Render(emptyStr),
			pct)
	}

	return fmt.Sprintf("[%s%s] %3d%%", filledStr, emptyStr, pct)
}

// RenderIndeterminateBar renders a pulsing indeterminate progress bar.
// The pulse position cycles based on spinnerFrame. When colored is true,
// the bar is tinted with the theme's dim color.
func (t Theme) RenderIndeterminateBar(barWidth, spinnerFrame int, colored bool) string {
	if barWidth < 4 {
		barWidth = 4
	}

	pulseWidth := 4
	pos := (spinnerFrame * 2) % (barWidth + pulseWidth)

	var bar strings.Builder
	bar.WriteByte('[')
	for i := 0; i < barWidth; i++ {
		if i >= pos-pulseWidth && i < pos {
			bar.WriteRune('█')
		} else {
			bar.WriteRune('░')
		}
	}
	bar.WriteByte(']')

	if colored {
		return lipgloss.NewStyle().Foreground(colorDim).Render(bar.String()) + "  ..."
	}
	return bar.String() + "  ..."
}

// SeparatorWidth returns the width for wave separators, adapting to the
// given terminal width (minimum 10, default 40, shrinking for narrow terminals).
func SeparatorWidth(termWidth int) int {
	sepWidth := 40
	if termWidth > 0 && termWidth-8 < sepWidth {
		sepWidth = termWidth - 8
	}
	if sepWidth < 10 {
		sepWidth = 10
	}
	return sepWidth
}

// RenderSimpleChoices renders a 2-space-indented list of plain selectable
// labels, marking the selected item with "▸ ".
func (t Theme) RenderSimpleChoices(items []string, selected int) string {
	var b strings.Builder

	for i, item := range items {
		prefix := t.SelectionPrefix(i == selected)
		b.WriteString("  ")
		if i == selected {
			b.WriteString(t.SelectedItem.Render(prefix + item))
		} else {
			b.WriteString(t.Item.Render(prefix + item))
		}
		b.WriteByte('\n')
	}

	return b.String()
}

// ActionItem describes one entry in a selectable action list.
type ActionItem struct {
	Label string
	Desc  string // optional; shown indented beneath the item
}

// RenderActionList renders items with a "▸ " marker on the selected item,
// each prefixed by margin. If an item has a non-empty Desc, it's shown on
// the next line (indented margin+"  "), either always (showDescAlways) or
// only when selected. If extraSpacing, a blank line follows each non-last item.
func (t Theme) RenderActionList(items []ActionItem, selected int, margin string, showDescAlways, extraSpacing bool) string {
	var b strings.Builder

	for i, item := range items {
		isSelected := i == selected
		prefix := t.SelectionPrefix(isSelected)

		b.WriteString(margin)
		b.WriteString(prefix)
		if isSelected {
			b.WriteString(t.SelectedItem.Render(item.Label))
		} else {
			b.WriteString(t.Item.Render(item.Label))
		}
		b.WriteByte('\n')

		if item.Desc != "" && (showDescAlways || isSelected) {
			b.WriteString(margin + "  ")
			b.WriteString(t.KeyHint.Render(item.Desc))
			b.WriteByte('\n')
		}

		if extraSpacing && i < len(items)-1 {
			b.WriteByte('\n')
		}
	}

	return b.String()
}
