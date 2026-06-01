package tui

import (
	"strings"
	"testing"
)

func TestTooSmallModel_View_ContainsMinimumSizeMessage(t *testing.T) {
	m := NewTooSmallModel(30, 20)
	view := m.View()

	if !strings.Contains(view, "80x24") {
		t.Error("view should state the minimum 80x24 size")
	}
}

func TestTooSmallModel_View_ShowsCurrentSize(t *testing.T) {
	m := NewTooSmallModel(35, 18)
	view := m.View()

	if !strings.Contains(view, "35x18") {
		t.Error("view should display the current terminal size")
	}
}

func TestTooSmallModel_View_ShowsQuitHint(t *testing.T) {
	m := NewTooSmallModel(30, 20)
	view := m.View()

	if !strings.Contains(view, "ctrl+c") {
		t.Error("view should show the quit key binding")
	}
}

func TestTooSmallModel_View_NoColorEscapes(t *testing.T) {
	m := NewTooSmallModel(30, 20)
	view := m.View()

	if strings.Contains(view, "\x1b[") {
		t.Error("view should contain no ANSI color escape sequences")
	}
}

func TestTooSmallModel_View_ShowsResizeGuidance(t *testing.T) {
	m := NewTooSmallModel(30, 20)
	view := m.View()

	if !strings.Contains(view, "Resize") {
		t.Error("view should instruct the user to resize")
	}
}

func TestTooSmallModel_SetSize(t *testing.T) {
	m := NewTooSmallModel(30, 20)
	m.SetSize(50, 10)
	view := m.View()

	if !strings.Contains(view, "50x10") {
		t.Error("view should reflect the updated dimensions after SetSize")
	}
}

func TestTooSmallModel_Update_ReturnsNoCommand(t *testing.T) {
	m := NewTooSmallModel(30, 20)
	updated, cmd := m.Update(nil)

	if cmd != nil {
		t.Error("Update should return nil command")
	}
	if updated.width != 30 || updated.height != 20 {
		t.Error("Update should not alter the model state")
	}
}

func TestTooSmallModel_Init_ReturnsNil(t *testing.T) {
	m := NewTooSmallModel(30, 20)
	cmd := m.Init()

	if cmd != nil {
		t.Error("Init should return nil")
	}
}
