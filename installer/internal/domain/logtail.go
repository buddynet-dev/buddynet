package domain

// LogTail returns the last max lines from lines. If lines has fewer than max
// entries, all lines are returned. Returns an empty slice (not nil) when lines
// is empty or max is 0.
func LogTail(lines []string, max int) []string {
	if len(lines) == 0 || max <= 0 {
		return []string{}
	}
	if len(lines) <= max {
		result := make([]string, len(lines))
		copy(result, lines)
		return result
	}
	result := make([]string, max)
	copy(result, lines[len(lines)-max:])
	return result
}
