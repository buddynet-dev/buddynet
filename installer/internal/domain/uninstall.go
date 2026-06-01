package domain

// UninstallOptions captures the user's choices during the uninstall flow.
type UninstallOptions struct {
	RemoveImage       bool
	DeletePersistedData bool
}

// UninstallSummary enumerates the items that were acted on during uninstall.
type UninstallSummary struct {
	ContainerRemoved    bool
	ImageRemoved        bool
	PersistedDataDeleted bool
}

// BuildUninstallSummary constructs the completion summary for an uninstall operation.
// The container is always removed. The image is removed if and only if RemoveImage
// was chosen. Persisted data is deleted if and only if DeletePersistedData was chosen.
func BuildUninstallSummary(opts UninstallOptions) UninstallSummary {
	return UninstallSummary{
		ContainerRemoved:    true,
		ImageRemoved:        opts.RemoveImage,
		PersistedDataDeleted: opts.DeletePersistedData,
	}
}
