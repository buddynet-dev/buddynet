package domain_test

import (
	"testing"

	"buddynet.dev/installer/internal/domain"
	"buddynet.dev/installer/internal/gen"
	"pgregory.net/rapid"
)

// Feature: registry-installer, Property 11: Image-reference assembly
// **Validates: Requirements 17.1, 5.8**
func TestAssembleImageReference_Property(t *testing.T) {
	rapid.Check(t, func(t *rapid.T) {
		tag := gen.GenImageTag(t)

		got := domain.AssembleImageReference(tag)
		want := "sfirat/registry:" + tag

		if got != want {
			t.Errorf("AssembleImageReference(%q) = %q, want %q", tag, got, want)
		}
	})
}

// Feature: registry-installer, Property 12: Update tag-resolution precedence
// **Validates: Requirements 11.1**
func TestResolveTag_Property(t *testing.T) {
	// Sub-property: when userTag is non-empty, resolved tag equals userTag
	t.Run("non_empty_user_tag_takes_precedence", func(t *testing.T) {
		rapid.Check(t, func(t *rapid.T) {
			userTag := gen.GenImageTag(t)
			if userTag == "" {
				t.Skip("only testing non-empty user tags")
			}
			configTag := gen.GenImageTag(t)

			got := domain.ResolveTag(userTag, configTag)
			if got != userTag {
				t.Errorf("ResolveTag(%q, %q) = %q, want %q", userTag, configTag, got, userTag)
			}
		})
	})

	// Sub-property: when userTag is empty, resolved tag equals configTag
	t.Run("empty_user_tag_falls_back_to_config_tag", func(t *testing.T) {
		rapid.Check(t, func(t *rapid.T) {
			configTag := gen.GenImageTag(t)

			got := domain.ResolveTag("", configTag)
			if got != configTag {
				t.Errorf("ResolveTag(%q, %q) = %q, want %q", "", configTag, got, configTag)
			}
		})
	})

	// Combined property: resolved tag = userTag when non-empty, else configTag
	t.Run("precedence_iff", func(t *testing.T) {
		rapid.Check(t, func(t *rapid.T) {
			userTag := gen.GenImageTag(t)
			configTag := gen.GenImageTag(t)

			got := domain.ResolveTag(userTag, configTag)

			var want string
			if userTag != "" {
				want = userTag
			} else {
				want = configTag
			}

			if got != want {
				t.Errorf("ResolveTag(%q, %q) = %q, want %q", userTag, configTag, got, want)
			}
		})
	})
}
