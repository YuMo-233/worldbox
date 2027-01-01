// Adapted from Village Colony, copyright (c) 2026 Lucas Riboldi. See META-INF/LICENSE-village-colony.txt.
package com.yumo233.worldbox.sim.internal.colony;

import java.util.Comparator;

public enum TaskPriority {
    SURVIVAL(10),
    CONSTRUCTION_MATERIAL(20),
    PRODUCTION(30),
    CONSTRUCTION(40);

    public static final Comparator<TaskPriority> MOST_URGENT_FIRST =
            Comparator.comparingInt(TaskPriority::urgency);
    private final int urgency;
    TaskPriority(int urgency) {
        this.urgency = urgency;
    }

    public int urgency() {
        return urgency;
    }

    public boolean isHigherThan(TaskPriority other) {
        return urgency < other.urgency;
    }
}
