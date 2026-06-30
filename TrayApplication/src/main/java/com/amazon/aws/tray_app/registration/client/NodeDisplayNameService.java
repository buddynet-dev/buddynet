package com.amazon.aws.tray_app.registration.client;

import com.amazon.aws.tray_app.config.NodeProperties;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * Resolves the human-readable name advertised for this node.
 */
@Service
public class NodeDisplayNameService {

    public static final int MAX_DISPLAY_NAME_LENGTH = 64;

    private static final String[] ADJECTIVES = {
            "Blue", "Bright", "Copper", "Golden", "Green", "North",
            "Quiet", "Silver", "Sunny", "Swift", "Warm", "West",
            "Cunning", "Adventurous", "Trusting", "Spiritual",
            "Ethical", "Charming", "Bright", "Dedicated"
    };

    private static final String[] NOUNS = {
            "Harbor", "Field", "Pine", "Ridge", "Station", "Bridge",
            "Beacon", "Forge", "Garden", "Meadow", "Summit", "Valley",
            "Jewel", "Horse", "Potato", "Fish", "Buddy", "Apple",
            "Candle", "Curtain", "Cap", "Book", "Butterfly"
    };

    private final UUID nodeId;
    private final String displayName;

    @Autowired
    public NodeDisplayNameService(NodeIdentityService nodeIdentityService,
                                  NodeProperties nodeProperties) {
        this(nodeIdentityService, nodeProperties.displayName());
    }

    NodeDisplayNameService(NodeIdentityService nodeIdentityService,
                           String configuredDisplayName) {
        this.nodeId = nodeIdentityService.getNodeId();
        this.displayName = resolveDisplayName(nodeId, configuredDisplayName);
    }

    public String displayName() {
        return displayName;
    }

    /**
     * Determines the name to be displayed, either by using the user-defined display name or generating one if necessary.
     * @param nodeId the UUID of the node
     * @param configuredDisplayName the display name provided by the user
     * @return The (normalized) display name or a generated name if empty.
     */
    public static String resolveDisplayName(UUID nodeId, String configuredDisplayName) {
        String normalized = normalizeConfiguredName(configuredDisplayName);
        if (normalized != null) {
            return normalized;
        }
        return generatedName(nodeId);
    }

    /**
     * Checks if the configured name is valid (< 64 chars, not blank).
     * @param configuredDisplayName user-provided display name
     * @return the display name (normalized) or null if empty/invalid.
     */
    private static String normalizeConfiguredName(String configuredDisplayName) {
        if (configuredDisplayName == null) {
            return null;
        }
        String trimmed = configuredDisplayName.strip();
        if (trimmed.isBlank()) {
            return null;
        }
        if (trimmed.length() > MAX_DISPLAY_NAME_LENGTH) {
            return trimmed.substring(0, MAX_DISPLAY_NAME_LENGTH);
        }
        return trimmed;
    }

    /**
     * Generates a deterministic display name for a node based on its UUID.
     * @param nodeId the UUID of the node.
     * @return generated name.
     */
    private static String generatedName(UUID nodeId) {
        int hash = nodeId.hashCode();
        String adjective = ADJECTIVES[Math.floorMod(hash, ADJECTIVES.length)];
        String noun = NOUNS[Math.floorMod(hash / ADJECTIVES.length, NOUNS.length)];
        return adjective + " " + noun;
    }
}
