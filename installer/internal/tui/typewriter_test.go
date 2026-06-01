package tui

import (
	"testing"
	"time"

	tea "github.com/charmbracelet/bubbletea"
)

func TestTypewriter_RevealsProgressively(t *testing.T) {
	m := NewTypewriterModel("abc", 10*time.Millisecond)

	if m.View() != "" {
		t.Fatalf("initial view should be empty, got %q", m.View())
	}

	for i, want := range []string{"a", "ab", "abc"} {
		m, _ = m.Update(typewriterTickMsg{})
		if m.View() != want {
			t.Fatalf("tick %d: got %q, want %q", i+1, m.View(), want)
		}
	}
	if !m.Done() {
		t.Fatal("should be done after all runes revealed")
	}
}

func TestTypewriter_KeypressSkipsToEnd(t *testing.T) {
	m := NewTypewriterModel("hello world", 10*time.Millisecond)
	m, _ = m.Update(typewriterTickMsg{}) // reveal 1 char

	m, cmd := m.Update(tea.KeyMsg{Type: tea.KeyRunes, Runes: []rune{'x'}})

	if m.View() != "hello world" {
		t.Fatalf("keypress should complete text, got %q", m.View())
	}
	if !m.Done() {
		t.Fatal("should be done after skip")
	}
	if msg := cmd(); msg == nil {
		t.Fatal("expected TypewriterDoneMsg")
	} else if _, ok := msg.(TypewriterDoneMsg); !ok {
		t.Fatalf("expected TypewriterDoneMsg, got %T", msg)
	}
}

func TestTypewriter_Unicode(t *testing.T) {
	m := NewTypewriterModel("日本語", 10*time.Millisecond)
	for range 3 {
		m, _ = m.Update(typewriterTickMsg{})
	}
	if m.View() != "日本語" {
		t.Fatalf("got %q, want 日本語", m.View())
	}
}

func TestTypewriter_EmptyText_ImmediatelyDone(t *testing.T) {
	m := NewTypewriterModel("", 10*time.Millisecond)
	msg := m.Init()()
	if _, ok := msg.(TypewriterDoneMsg); !ok {
		t.Fatalf("empty text should emit TypewriterDoneMsg immediately, got %T", msg)
	}
}

func TestTypewriter_DefaultDelay(t *testing.T) {
	m := NewTypewriterModel("x", 0)
	if m.delay != DefaultTypewriterDelay {
		t.Fatalf("zero delay should use default %v, got %v", DefaultTypewriterDelay, m.delay)
	}
}

func TestTypewriter_NoUpdateAfterDone(t *testing.T) {
	m := NewTypewriterModel("a", 10*time.Millisecond)
	m, _ = m.Update(typewriterTickMsg{})
	m, cmd := m.Update(typewriterTickMsg{})
	if cmd != nil {
		t.Fatal("no command should be returned after done")
	}
}
