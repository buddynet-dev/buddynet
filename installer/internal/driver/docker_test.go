package driver

import "testing"

func TestIsNotFoundError(t *testing.T) {
	tests := []struct {
		name   string
		output string
		want   bool
	}{
		{"docker 29+ lowercase object", "[]\nerror: no such object: buddynet-registry", true},
		{"older CLI capitalized object", "Error: No such object: buddynet-registry", true},
		{"capitalized container", "Error: No such container: buddynet-registry", true},
		{"unrelated error", "docker: permission denied while trying to connect to the Docker daemon socket", false},
		{"empty", "", false},
	}
	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			if got := isNotFoundError(tt.output); got != tt.want {
				t.Errorf("isNotFoundError(%q) = %v, want %v", tt.output, got, tt.want)
			}
		})
	}
}
