package domain_test

import (
	"testing"

	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/gen"
	"pgregory.net/rapid"
)

// Feature: registry-installer, Property 21: Log tail selection
// **Validates: Requirements 10.1, 10.5**
func TestLogTail_Property(t *testing.T) {
	rapid.Check(t, func(t *rapid.T) {
		lines := gen.GenLogBuffer(t)
		n := len(lines)
		const max = 1000

		got := domain.LogTail(lines, max)

		// Expected length: min(n, 1000), empty when n==0
		wantLen := n
		if wantLen > max {
			wantLen = max
		}

		if len(got) != wantLen {
			t.Fatalf("LogTail(lines[%d], %d): len = %d, want %d", n, max, len(got), wantLen)
		}

		// The returned slice must be exactly the suffix of the input
		offset := n - wantLen
		for i := range got {
			if got[i] != lines[offset+i] {
				t.Fatalf("LogTail(lines[%d], %d)[%d] = %q, want %q", n, max, i, got[i], lines[offset+i])
			}
		}
	})
}
