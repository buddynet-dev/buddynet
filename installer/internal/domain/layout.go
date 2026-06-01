package domain

// SelectLayoutTier classifies terminal dimensions into a rendering tier.
//
// Standard: w >= 80 AND h >= 24
// Reduced:  40 <= w <= 79 AND h >= 24
// TooSmall: w < 40 OR h < 24
func SelectLayoutTier(w, h int) LayoutTier {
	if h < 24 || w < 40 {
		return LayoutTooSmall
	}
	if w >= 80 {
		return LayoutStandard
	}
	return LayoutReduced
}
