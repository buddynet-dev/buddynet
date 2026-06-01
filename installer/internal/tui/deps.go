package tui

// Dependency pins for the TUI stack. These blank imports record the
// Bubbletea/Lipgloss/Bubbles/termenv dependencies for the module scaffold
// (task 1.1); they are replaced by real imports as the screens and Theme are
// implemented in later tasks.
import (
	_ "github.com/charmbracelet/bubbles/spinner"
	_ "github.com/charmbracelet/bubbletea"
	_ "github.com/charmbracelet/lipgloss"
	_ "github.com/muesli/termenv"
)
