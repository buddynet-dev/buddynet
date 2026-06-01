package tui

import (
	"fmt"
	"strconv"
	"strings"

	"buddynet.dev/installer/internal/app"
	"buddynet.dev/installer/internal/domain"
	"github.com/charmbracelet/bubbles/textinput"
	tea "github.com/charmbracelet/bubbletea"
)

// advancedField identifies a field in the Advanced_Settings form.
type advancedField int

const (
	fieldHostPort advancedField = iota
	fieldStaleness
	fieldImageTag
	fieldVolumes
	fieldEnvVars
	fieldRestartPolicy
	fieldCount // sentinel: total number of fields
)

// AdvancedSettingsModel implements the Advanced_Settings screen.
// It presents editable fields for the full Registry_Config, pre-populated
// from the current config or defaults, validates each field, gates submission
// on all-valid, and collects values back into the config on save.
type AdvancedSettingsModel struct {
	state  *app.AppState
	theme  Theme
	width  int
	height int

	cursor int // index into the field list
	inputs [fieldCount]textinput.Model
	errors [fieldCount]string

	done bool // true when the screen should transition away
}

// NewAdvancedSettingsModel creates an AdvancedSettingsModel pre-populated
// from the given config (or defaults if the config is zero-valued).
func NewAdvancedSettingsModel(state *app.AppState, theme Theme, width, height int) AdvancedSettingsModel {
	cfg := state.Config

	m := AdvancedSettingsModel{
		state:  state,
		theme:  theme,
		width:  width,
		height: height,
	}

	// Host port
	m.inputs[fieldHostPort] = newInput(fmt.Sprintf("%d", cfg.HostPort), "1881")
	// Staleness threshold
	m.inputs[fieldStaleness] = newInput(fmt.Sprintf("%d", cfg.StalenessMs), "1500")
	// Image tag
	m.inputs[fieldImageTag] = newInput(cfg.ImageTag, "latest")
	// Volume mappings (serialized as host:container, one per line)
	m.inputs[fieldVolumes] = newInput(serializeVolumes(cfg.VolumeMappings), "/host:/container")
	// Env vars (serialized as NAME=VALUE, one per line)
	m.inputs[fieldEnvVars] = newInput(serializeEnvVars(cfg.EnvVars), "NAME=VALUE")
	// Restart policy
	m.inputs[fieldRestartPolicy] = newInput(cfg.RestartPolicy, "unless-stopped")

	// Focus the first field.
	m.inputs[fieldHostPort].Focus()

	return m
}

// SetSize updates the terminal dimensions for layout.
func (m *AdvancedSettingsModel) SetSize(w, h int) {
	m.width = w
	m.height = h
}

// Init returns the initial command (textinput blink).
func (m AdvancedSettingsModel) Init() tea.Cmd {
	return textinput.Blink
}

// Transition returns the screen transition triggered by save/cancel, or -1 if none.
func (m AdvancedSettingsModel) Transition() app.Transition {
	if m.done {
		return app.TransitionSaveAdvanced
	}
	return -1
}

// Update handles key messages for navigation, editing, and submission.
func (m AdvancedSettingsModel) Update(msg tea.Msg) (AdvancedSettingsModel, tea.Cmd) {
	switch msg := msg.(type) {
	case tea.KeyMsg:
		switch msg.String() {
		case "tab", "down":
			m.moveCursor(1)
			return m, nil
		case "shift+tab", "up":
			m.moveCursor(-1)
			return m, nil
		case "enter":
			if m.cursor == int(fieldCount) {
				// On the submit "button" row
				if m.AllValid() {
					m.applyToConfig()
					m.done = true
				}
				return m, nil
			}
		case "ctrl+s":
			if m.AllValid() {
				m.applyToConfig()
				m.done = true
			}
			return m, nil
		case "esc":
			// Cancel without saving.
			m.done = true
			return m, nil
		}
	}

	// Delegate to the focused textinput (handles backspace, typing, etc).
	if m.cursor >= 0 && m.cursor < int(fieldCount) {
		var cmd tea.Cmd
		m.inputs[m.cursor], cmd = m.inputs[m.cursor].Update(msg)
		// Validate the field after each keystroke.
		m.errors[m.cursor] = m.validateField(advancedField(m.cursor))
		return m, cmd
	}

	return m, nil
}

// View renders the Advanced_Settings form.
func (m AdvancedSettingsModel) View() string {
	var b strings.Builder

	b.WriteString(m.theme.Title.Render("Advanced Settings"))
	b.WriteString("\n")
	b.WriteString(m.theme.KeyHint.Render("  Configure the registry to match your environment."))
	b.WriteString("\n\n")

	// Wave separator after header.
	sepWidth := 40
	if m.width > 0 && m.width-8 < sepWidth {
		sepWidth = m.width - 8
	}
	if sepWidth < 10 {
		sepWidth = 10
	}
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteString("\n\n")

	labels := [fieldCount]string{
		"Host Port",
		"Staleness Threshold (ms)",
		"Image Tag",
		"Volumes",
		"Environment Variables",
		"Restart Policy",
	}

	hints := [fieldCount]string{
		"TCP port the registry listens on (1-65535)",
		"How long before a silent node is considered stale (1-86400000)",
		"Docker image tag to pull (e.g. latest, v1.0.0)",
		"host:container mappings, comma-separated (leave empty for none)",
		"NAME=VALUE pairs, comma-separated (leave empty for none)",
		"One of: no, on-failure, always, unless-stopped",
	}

	for i := 0; i < int(fieldCount); i++ {
		focused := m.cursor == i
		prefix := m.theme.SelectionPrefix(focused)

		label := labels[i]
		if focused {
			b.WriteString(m.theme.SelectedItem.Render(prefix + label))
		} else {
			b.WriteString(m.theme.Item.Render(prefix + label))
		}
		b.WriteByte('\n')

		// Show the field hint when focused.
		if focused {
			b.WriteString("    ")
			b.WriteString(m.theme.KeyHint.Render(hints[i]))
			b.WriteByte('\n')
		}

		// Render the textinput indented.
		b.WriteString("    ")
		b.WriteString(m.inputs[i].View())
		b.WriteByte('\n')

		// Show validation error if present.
		if m.errors[i] != "" {
			b.WriteString("    ")
			b.WriteString(m.theme.Error.Render(m.errors[i]))
			b.WriteByte('\n')
		}

		b.WriteByte('\n')
	}

	// Wave separator before submit.
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render(WaveSeparator(sepWidth)))
	b.WriteString("\n\n")

	// Submit row.
	submitFocused := m.cursor == int(fieldCount)
	prefix := m.theme.SelectionPrefix(submitFocused)
	if m.AllValid() {
		if submitFocused {
			b.WriteString(m.theme.SelectedItem.Render(prefix + "[Save]"))
		} else {
			b.WriteString(m.theme.Item.Render(prefix + "[Save]"))
		}
	} else {
		b.WriteString(m.theme.KeyHint.Render(prefix + "[Save] (fix errors first)"))
	}
	b.WriteString("\n\n")

	// Footer with key hints and fish motif.
	b.WriteString("  ")
	b.WriteString(m.theme.KeyHint.Render("tab/arrows: navigate   enter: select   ctrl+s: save   esc: back"))
	b.WriteString("   ")
	b.WriteString(m.theme.KeyHint.Render(Fish))
	b.WriteByte('\n')

	return b.String()
}

// AllValid returns true iff every field passes its validator.
func (m AdvancedSettingsModel) AllValid() bool {
	for i := 0; i < int(fieldCount); i++ {
		if m.validateField(advancedField(i)) != "" {
			return false
		}
	}
	return true
}

// CollectConfig reads the form values and returns a RegistryConfig.
// This is exported for property testing (form round-trip).
func (m AdvancedSettingsModel) CollectConfig() domain.RegistryConfig {
	port, _ := strconv.Atoi(strings.TrimSpace(m.inputs[fieldHostPort].Value()))
	staleness, _ := strconv.Atoi(strings.TrimSpace(m.inputs[fieldStaleness].Value()))

	return domain.RegistryConfig{
		HostPort:       port,
		StalenessMs:    staleness,
		ImageTag:       strings.TrimSpace(m.inputs[fieldImageTag].Value()),
		VolumeMappings: parseVolumes(m.inputs[fieldVolumes].Value()),
		EnvVars:        parseEnvVars(m.inputs[fieldEnvVars].Value()),
		RestartPolicy:  strings.TrimSpace(m.inputs[fieldRestartPolicy].Value()),
		ImageReference: m.state.Config.ImageReference,
	}
}

// PopulateFrom sets the form fields from the given config.
// Exported for property testing (form round-trip).
func (m *AdvancedSettingsModel) PopulateFrom(cfg domain.RegistryConfig) {
	m.inputs[fieldHostPort].SetValue(fmt.Sprintf("%d", cfg.HostPort))
	m.inputs[fieldStaleness].SetValue(fmt.Sprintf("%d", cfg.StalenessMs))
	m.inputs[fieldImageTag].SetValue(cfg.ImageTag)
	m.inputs[fieldVolumes].SetValue(serializeVolumes(cfg.VolumeMappings))
	m.inputs[fieldEnvVars].SetValue(serializeEnvVars(cfg.EnvVars))
	m.inputs[fieldRestartPolicy].SetValue(cfg.RestartPolicy)
}

// --- internal helpers ---

// moveCursor moves the cursor by delta, wrapping around the field list + submit row.
func (m *AdvancedSettingsModel) moveCursor(delta int) {
	total := int(fieldCount) + 1 // fields + submit row
	m.cursor = (m.cursor + delta + total) % total

	// Update focus state on all inputs.
	for i := 0; i < int(fieldCount); i++ {
		if i == m.cursor {
			m.inputs[i].Focus()
		} else {
			m.inputs[i].Blur()
		}
	}
}

// validateField returns an error message for the given field, or "" if valid.
func (m AdvancedSettingsModel) validateField(f advancedField) string {
	switch f {
	case fieldHostPort:
		v := strings.TrimSpace(m.inputs[f].Value())
		if v == "" {
			return "required"
		}
		p, err := strconv.Atoi(v)
		if err != nil {
			return "must be an integer"
		}
		if !domain.ValidatePort(p) {
			return "must be 1-65535"
		}

	case fieldStaleness:
		v := strings.TrimSpace(m.inputs[f].Value())
		if v == "" {
			return "required"
		}
		ms, err := strconv.Atoi(v)
		if err != nil {
			return "must be an integer"
		}
		if !domain.ValidateStaleness(ms) {
			return "must be 1-86400000"
		}

	case fieldImageTag:
		v := strings.TrimSpace(m.inputs[f].Value())
		if v == "" {
			return "required"
		}

	case fieldVolumes:
		v := strings.TrimSpace(m.inputs[f].Value())
		if v == "" {
			return "" // empty is valid (no volumes)
		}
		vols := parseVolumes(v)
		for _, vol := range vols {
			if !domain.ValidateVolumeMapping(vol) {
				return "each volume must be host:container (both non-empty)"
			}
		}

	case fieldEnvVars:
		v := strings.TrimSpace(m.inputs[f].Value())
		if v == "" {
			return "" // empty is valid (no env vars)
		}
		envs := parseEnvVars(v)
		for _, e := range envs {
			if !domain.ValidateEnvVar(e) {
				return "each var must be NAME=VALUE (both non-empty)"
			}
		}

	case fieldRestartPolicy:
		v := strings.TrimSpace(m.inputs[f].Value())
		if v == "" {
			return "required"
		}
		if !domain.ValidateRestartPolicy(v) {
			return "must be one of: no, on-failure, always, unless-stopped"
		}
	}

	return ""
}

// applyToConfig writes the collected form values into the shared AppState config.
func (m *AdvancedSettingsModel) applyToConfig() {
	m.state.Config = m.CollectConfig()
}

// newInput creates a textinput.Model with the given value and placeholder.
func newInput(value, placeholder string) textinput.Model {
	ti := textinput.New()
	ti.SetValue(value)
	ti.Placeholder = placeholder
	ti.CharLimit = 256
	return ti
}

// serializeVolumes converts a slice of VolumeMappings to a comma-separated string.
func serializeVolumes(vols []domain.VolumeMapping) string {
	parts := make([]string, 0, len(vols))
	for _, v := range vols {
		parts = append(parts, v.HostPath+":"+v.ContainerPath)
	}
	return strings.Join(parts, ",")
}

// parseVolumes parses a comma-separated list of host:container volume mappings.
func parseVolumes(s string) []domain.VolumeMapping {
	s = strings.TrimSpace(s)
	if s == "" {
		return []domain.VolumeMapping{}
	}
	parts := strings.Split(s, ",")
	vols := make([]domain.VolumeMapping, 0, len(parts))
	for _, p := range parts {
		p = strings.TrimSpace(p)
		if p == "" {
			continue
		}
		idx := strings.Index(p, ":")
		if idx < 0 {
			vols = append(vols, domain.VolumeMapping{HostPath: p, ContainerPath: ""})
			continue
		}
		vols = append(vols, domain.VolumeMapping{
			HostPath:      p[:idx],
			ContainerPath: p[idx+1:],
		})
	}
	return vols
}

// serializeEnvVars converts a slice of EnvVars to a comma-separated string.
func serializeEnvVars(envs []domain.EnvVar) string {
	parts := make([]string, 0, len(envs))
	for _, e := range envs {
		parts = append(parts, e.Name+"="+e.Value)
	}
	return strings.Join(parts, ",")
}

// parseEnvVars parses a comma-separated list of NAME=VALUE environment variables.
func parseEnvVars(s string) []domain.EnvVar {
	s = strings.TrimSpace(s)
	if s == "" {
		return []domain.EnvVar{}
	}
	parts := strings.Split(s, ",")
	envs := make([]domain.EnvVar, 0, len(parts))
	for _, p := range parts {
		p = strings.TrimSpace(p)
		if p == "" {
			continue
		}
		idx := strings.Index(p, "=")
		if idx < 0 {
			envs = append(envs, domain.EnvVar{Name: p, Value: ""})
			continue
		}
		envs = append(envs, domain.EnvVar{
			Name:  p[:idx],
			Value: p[idx+1:],
		})
	}
	return envs
}
