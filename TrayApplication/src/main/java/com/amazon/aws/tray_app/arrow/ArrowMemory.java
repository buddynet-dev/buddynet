package com.amazon.aws.tray_app.arrow;

import org.apache.arrow.memory.RootAllocator;

/**
 * Keeps Arrow allocator backend selection consistent across source and worker code.
 */
public final class ArrowMemory {

    private static final String ALLOCATION_MANAGER_PROPERTY =
            "arrow.allocation.manager.type";
    private static final String ALLOCATION_MANAGER = "Unsafe";

    private ArrowMemory() {
    }

    public static RootAllocator rootAllocator() {
        System.setProperty(ALLOCATION_MANAGER_PROPERTY, ALLOCATION_MANAGER);
        return new RootAllocator();
    }
}
