// Adapted from Village Colony, copyright (c) 2026 Lucas Riboldi. See META-INF/LICENSE-village-colony.txt.
package com.yumo233.worldbox.sim.internal.colony;

public enum TaskType {
    COLLECT_WOOD(Capability.COLLECT_WOOD, true, true),
    COLLECT_STONE(Capability.COLLECT_STONE, true, true),
    COLLECT_SURFACE_RESOURCE(Capability.COLLECT_SURFACE_RESOURCE, true, true),
    COLLECT_FOOD(Capability.MAINTAIN_FOOD, true, true);
    private final Capability required;
    private final boolean resourceRequest;
    private final boolean ownStorage;
    TaskType(Capability required, boolean resourceRequest, boolean ownStorage) {
        this.required = required;
        this.resourceRequest = resourceRequest;
        this.ownStorage = ownStorage;
    }

    public Capability required() {
        return required;
    }

    public boolean isResourceRequest() {
        return resourceRequest;
    }

    public boolean needsOwnStorage() {
        return ownStorage;
    }
}
