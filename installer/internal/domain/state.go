package domain

// MapContainerState collapses a raw Docker state string and the existence of a
// managed container into one of the documented ContainerStatus values.
func MapContainerState(dockerState string, managedExists bool) ContainerStatus {
	if !managedExists {
		return StatusNotInstalled
	}
	if dockerState == "running" {
		return StatusRunning
	}
	return StatusStopped
}
