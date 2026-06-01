package domain_test

import (
	"testing"

	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/gen"
	"pgregory.net/rapid"
)

// Feature: registry-installer, Property 15: Layout-tier selection is total
// **Validates: Requirements 15.2, 15.3, 15.4**
func TestProperty15_LayoutTierSelection(t *testing.T) {
	rapid.Check(t, func(t *rapid.T) {
		w, h := gen.GenDimensions(t)

		tier := domain.SelectLayoutTier(w, h)

		// Exactly one tier must be returned (the type system guarantees a single value,
		// but we verify it matches exactly one of the documented conditions).
		isStandard := tier == domain.LayoutStandard
		isReduced := tier == domain.LayoutReduced
		isTooSmall := tier == domain.LayoutTooSmall

		count := 0
		if isStandard {
			count++
		}
		if isReduced {
			count++
		}
		if isTooSmall {
			count++
		}
		if count != 1 {
			t.Fatalf("SelectLayoutTier(%d, %d) = %d: expected exactly one tier, got %d matches", w, h, tier, count)
		}

		// Verify the documented boundary conditions.
		wantStandard := w >= 80 && h >= 24
		wantReduced := w >= 40 && w <= 79 && h >= 24
		wantTooSmall := w < 40 || h < 24

		if isStandard != wantStandard {
			t.Fatalf("SelectLayoutTier(%d, %d) = Standard(%v), want Standard(%v)", w, h, isStandard, wantStandard)
		}
		if isReduced != wantReduced {
			t.Fatalf("SelectLayoutTier(%d, %d) = Reduced(%v), want Reduced(%v)", w, h, isReduced, wantReduced)
		}
		if isTooSmall != wantTooSmall {
			t.Fatalf("SelectLayoutTier(%d, %d) = TooSmall(%v), want TooSmall(%v)", w, h, isTooSmall, wantTooSmall)
		}
	})
}
