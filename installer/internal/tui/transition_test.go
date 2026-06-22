package tui

import (
	"testing"
	"time"

	tea "github.com/charmbracelet/bubbletea"
)

func TestTransitionModel_StartsInDimmingPhase(t *testing.T) {
	theme := NewTheme()
	tm := NewTransitionModel("old content", theme)

	if tm.Phase() != TransitionPhaseDimming {
		t.Errorf("expected phase Dimming, got %d", tm.Phase())
	}
	if tm.Done() {
		t.Error("transition should not be done in dimming phase")
	}
}

func TestTransitionModel_InitReturnsTick(t *testing.T) {
	theme := NewTheme()
	tm := NewTransitionModel("old content", theme)

	cmd := tm.Init()
	if cmd == nil {
		t.Fatal("Init should return a non-nil command (tick)")
	}
}

func TestTransitionModel_DimDoneMoveToShowing(t *testing.T) {
	theme := NewTheme()
	tm := NewTransitionModel("old content", theme)

	// Simulate the tick message arriving.
	updated, _ := tm.Update(transitionDimDoneMsg{})

	if updated.Phase() != TransitionPhaseShowing {
		t.Errorf("expected phase Showing after dim done, got %d", updated.Phase())
	}
	if !updated.Done() {
		t.Error("transition should be done after moving to showing phase")
	}
}

func TestTransitionModel_ViewDuringDimming(t *testing.T) {
	theme := NewTheme()
	oldContent := "hello world"
	tm := NewTransitionModel(oldContent, theme)

	view := tm.View()
	if view == "" {
		t.Error("view during dimming phase should not be empty")
	}
	// The dimmed view should contain the old content text (possibly with ANSI styling).
	if len(view) == 0 {
		t.Error("dimmed view should have content")
	}
}

func TestTransitionModel_ViewAfterDone(t *testing.T) {
	theme := NewTheme()
	tm := NewTransitionModel("old content", theme)

	// Move to showing phase.
	tm, _ = tm.Update(transitionDimDoneMsg{})

	view := tm.View()
	if view != "" {
		t.Errorf("view after transition done should be empty, got %q", view)
	}
}

func TestTransitionModel_IgnoresUnrelatedMessages(t *testing.T) {
	theme := NewTheme()
	tm := NewTransitionModel("old content", theme)

	// Send an unrelated message.
	updated, _ := tm.Update(tea.KeyMsg{})

	if updated.Phase() != TransitionPhaseDimming {
		t.Errorf("unrelated message should not change phase, got %d", updated.Phase())
	}
}

func TestTransitionModel_DimDurationUnder200ms(t *testing.T) {
	// Verify the constant is under 200ms as required.
	if transitionDimDuration >= 200*time.Millisecond {
		t.Errorf("transition dim duration %v should be under 200ms", transitionDimDuration)
	}
}

func TestTransitionModel_DoubleUpdateDoesNotRegress(t *testing.T) {
	theme := NewTheme()
	tm := NewTransitionModel("old content", theme)

	// First dim done moves to showing.
	tm, _ = tm.Update(transitionDimDoneMsg{})
	if tm.Phase() != TransitionPhaseShowing {
		t.Fatalf("expected Showing, got %d", tm.Phase())
	}

	// Second dim done should not change anything (already past dimming).
	tm, _ = tm.Update(transitionDimDoneMsg{})
	if tm.Phase() != TransitionPhaseShowing {
		t.Errorf("second dim done should not change phase, got %d", tm.Phase())
	}
}
