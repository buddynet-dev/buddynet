package domain

const imageRepository = "sfirat/registry"

// AssembleImageReference returns the full Docker image reference for the given tag.
func AssembleImageReference(tag string) string {
	return imageRepository + ":" + tag
}

// ResolveTag returns userTag when non-empty, otherwise falls back to configTag.
func ResolveTag(userTag, configTag string) string {
	if userTag != "" {
		return userTag
	}
	return configTag
}
