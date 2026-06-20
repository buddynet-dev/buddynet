package tui

import (
	"errors"
	"testing"

	"buddynet.dev/installer/internal/app"
)

func TestLogs_Init_ReturnsExecCommand(t *testing.T) {
	m := NewLogsModel()

	if cmd := m.Init(); cmd == nil {
		t.Fatal("Init should return a command")
	}
	if m.Transition() != -1 {
		t.Fatalf("expected no pending transition, got %d", m.Transition())
	}
}

func TestLogs_ExecDone_ReturnsToMenu(t *testing.T) {
	m := NewLogsModel()
	m, _ = m.Update(logsExecDoneMsg{})

	if m.Transition() != app.TransitionLogsReturn {
		t.Fatalf("expected TransitionLogsReturn, got %d", m.Transition())
	}
}

func TestLogs_ExecDoneWithError_StillReturnsToMenu(t *testing.T) {
	m := NewLogsModel()
	m, _ = m.Update(logsExecDoneMsg{err: errors.New("exit status 1")})

	if m.Transition() != app.TransitionLogsReturn {
		t.Fatalf("expected TransitionLogsReturn even on error, got %d", m.Transition())
	}
}
