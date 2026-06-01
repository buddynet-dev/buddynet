package domain_test

import (
	"testing"

	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/gen"
	"pgregory.net/rapid"
)

// Feature: registry-installer, Property 3: Host_Port validation boundary
// **Validates: Requirements 5.3, 7.4**
func TestValidatePort_Property(t *testing.T) {
	rapid.Check(t, func(t *rapid.T) {
		p := gen.GenBoundaryPort(t)

		got := domain.ValidatePort(p)
		want := p >= 1 && p <= 65535

		if got != want {
			t.Fatalf("ValidatePort(%d) = %v, want %v", p, got, want)
		}
	})
}

// Feature: registry-installer, Property 4: Staleness_Threshold validation boundary
// **Validates: Requirements 5.4**
func TestValidateStaleness_Property(t *testing.T) {
	rapid.Check(t, func(t *rapid.T) {
		ms := gen.GenBoundaryStaleness(t)

		got := domain.ValidateStaleness(ms)
		want := ms >= 1 && ms <= 86400000

		if got != want {
			t.Fatalf("ValidateStaleness(%d) = %v, want %v", ms, got, want)
		}
	})
}

// Feature: registry-installer, Property 5: Restart-policy membership
// **Validates: Requirements 5.5**
func TestValidateRestartPolicy_Property(t *testing.T) {
	allowed := map[string]bool{
		"no":             true,
		"on-failure":     true,
		"always":         true,
		"unless-stopped": true,
	}

	rapid.Check(t, func(t *rapid.T) {
		s := rapid.OneOf(
			rapid.SampledFrom(domain.AllowedRestartPolicies),
			rapid.Just(""),
			rapid.Just(" "),
			rapid.Just("\t"),
			rapid.Just("No"),
			rapid.Just("ON-FAILURE"),
			rapid.Just("Always"),
			rapid.Just("unless_stopped"),
			rapid.Just("restart"),
			rapid.Just("日本語"),
			rapid.Just("émojis 🎉"),
			gen.GenArbitraryString(),
		).Draw(t, "restartPolicy")

		got := domain.ValidateRestartPolicy(s)
		want := allowed[s]

		if got != want {
			t.Fatalf("ValidateRestartPolicy(%q) = %v, want %v", s, got, want)
		}
	})
}



