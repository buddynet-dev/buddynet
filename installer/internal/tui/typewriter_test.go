package tui

import (
	"testing"
	"time"

	tea "github.com/charmbracelet/bubbletea"
)

func TestTypewriterModel_RevealsCharacterByCharacter(t *testing.T) {
	m := NewTypewriterModel("hello", 10*time.Millisecond)

	// Initially no characters revealed.
	if m.View() != "" {
		t.Errorf("expected empty view initially, got %q", m.View())
	}

	// Simulate ticks revealing one character at a time.
	m, _ = m.Update(typewriterTickMsg{})
	if m.View() != "h" {
		t.Errorf("after 1 tick expected %q, got %q", "h", m.View())
	}

	m, _ = m.Update(typewriterTickMsg{})
	if m.View() != "he" {
		t.Errorf("after 2 ticks expected %q, got %q", "he", m.View())
	}

	m, _ = m.Update(typewriterTickMsg{})
	if m.View() != "hel" {
		t.Errorf("after 3 ticks expected %q, got %q", "hel", m.View())
	}

	m, _ = m.Update(typewriterTickMsg{})
	if m.View() != "hell" {
		t.Errorf("after 4 ticks expected %q, got %q", "hell", m.View())
	}

	m, _ = m.Update(typewriterTickMsg{})
	if m.View() != "hello" {
		t.Errorf("after 5 ticks expected %q, got %q", "hello", m.View())
	}
}

func TestTypewriterModel_KeypressCompletesInstantly(t *testing.T) {
	m := NewTypewriterModel("world", 10*time.Millisecond)

	// Reveal one character first.
	m, _ = m.Update(typewriterTickMsg{})
	if m.View() != "w" {
		t.Errorf("expected %q after first tick, got %q", "w", m.View())
	}

	// Any keypress should complete the text.
	m, _ = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'a'}})
	if m.View() != "world" {
		t.Errorf("expected full text after keypress, got %q", m.View())
	}
	if !m.Done() {
		t.Error("expected Done() to be true after keypress skip")
	}
}

func TestTypewriterModel_EmitsDoneWhenComplete(t *testing.T) {
	m := NewTypewriterModel("ab", 10*time.Millisecond)

	// First tick: reveals 'a', not done yet.
	var cmd tea.Cmd
	m, cmd = m.Update(typewriterTickMsg{})
	if m.Done() {
		t.Error("should not be done after first tick")
	}
	if cmd == nil {
		t.Error("expected a tick command after first tick")
	}

	// Second tick: reveals 'b', should be done.
	m, cmd = m.Update(typewriterTickMsg{})
	if !m.Done() {
		t.Error("should be done after revealing all characters")
	}
	// The command should emit TypewriterDoneMsg.
	if cmd == nil {
		t.Fatal("expected a done command")
	}
	msg := cmd()
	if _, ok := msg.(TypewriterDoneMsg); !ok {
		t.Errorf("expected TypewriterDoneMsg, got %T", msg)
	}
}

func TestTypewriterModel_DoneEmittedOnKeypress(t *testing.T) {
	m := NewTypewriterModel("test", 10*time.Millisecond)

	var cmd tea.Cmd
	m, cmd = m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'x'}})
	if !m.Done() {
		t.Error("should be done after keypress")
	}
	if cmd == nil {
		t.Fatal("expected a done command on keypress")
	}
	msg := cmd()
	if _, ok := msg.(TypewriterDoneMsg); !ok {
		t.Errorf("expected TypewriterDoneMsg, got %T", msg)
	}
}

func TestTypewriterModel_EmptyText(t *testing.T) {
	m := NewTypewriterModel("", 10*time.Millisecond)

	cmd := m.Init()
	if cmd == nil {
		t.Fatal("expected a command from Init with empty text")
	}
	msg := cmd()
	if _, ok := msg.(TypewriterDoneMsg); !ok {
		t.Errorf("expected TypewriterDoneMsg for empty text, got %T", msg)
	}
}

func TestTypewriterModel_DefaultDelay(t *testing.T) {
	m := NewTypewriterModel("x", 0)
	if m.delay != DefaultTypewriterDelay {
		t.Errorf("expected default delay %v, got %v", DefaultTypewriterDelay, m.delay)
	}
}

func TestTypewriterModel_UnicodeText(t *testing.T) {
	m := NewTypewriterModel("日本語", 10*time.Millisecond)

	m, _ = m.Update(typewriterTickMsg{})
	if m.View() != "日" {
		t.Errorf("expected %q, got %q", "日", m.View())
	}

	m, _ = m.Update(typewriterTickMsg{})
	if m.View() != "日本" {
		t.Errorf("expected %q, got %q", "日本", m.View())
	}

	m, _ = m.Update(typewriterTickMsg{})
	if m.View() != "日本語" {
		t.Errorf("expected %q, got %q", "日本語", m.View())
	}
	if !m.Done() {
		t.Error("should be done after all runes revealed")
	}
}

func TestTypewriterModel_NoUpdateAfterDone(t *testing.T) {
	m := NewTypewriterModel("a", 10*time.Millisecond)

	// Complete the text.
	m, _ = m.Update(typewriterTickMsg{})
	if !m.Done() {
		t.Fatal("should be done")
	}

	// Further ticks should not change anything.
	m, cmd := m.Update(typewriterTickMsg{})
	if cmd != nil {
		t.Error("no command should be returned after done")
	}
	if m.View() != "a" {
		t.Errorf("view should remain %q, got %q", "a", m.View())
	}
}

func TestTypewriterModel_Init_ReturnsTick(t *testing.T) {
	m := NewTypewriterModel("hi", 10*time.Millisecond)
	cmd := m.Init()
	if cmd == nil {
		t.Error("Init should return a tick command for non-empty text")
	}
}
