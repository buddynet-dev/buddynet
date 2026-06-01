package tui

import (
	"strings"
	"testing"
)

func TestTooSmallModel(t *testing.T) {
	m := NewTooSmallModel(35, 18)
	view := m.View()

	for _, want := range []string{"80x24", "35x18", "ctrl+c", "Resize"} {
		if !strings.Contains(view, want) {
			t.Errorf("view missing %q", want)
		}
	}
	if strings.Contains(view, "\x1b[") {
		t.Error("should contain no ANSI escapes")
	}

	// SetSize updates dimensions.
	m.SetSize(50, 10)
	if !strings.Contains(m.View(), "50x10") {
		t.Error("SetSize should update displayed dimensions")
	}

	// Init and Update are no-ops.
	if m.Init() != nil {
		t.Error("Init should return nil")
	}
	if _, cmd := m.Update(nil); cmd != nil {
		t.Error("Update should return nil command")
	}
}
