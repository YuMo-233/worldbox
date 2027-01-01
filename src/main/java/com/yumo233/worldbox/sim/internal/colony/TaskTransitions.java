// Adapted from Village Colony, copyright (c) 2026 Lucas Riboldi. See META-INF/LICENSE-village-colony.txt.
package com.yumo233.worldbox.sim.internal.colony;

/** 核对状态转换，不在对局间共享静态监听器。 */
final class TaskTransitions {
    static void check(TaskState from, TaskState to) {
        boolean allowed = switch (from) {
            case AVAILABLE -> to == TaskState.RESERVED || to == TaskState.CANCELLED;
            case RESERVED -> to == TaskState.EXECUTING || to == TaskState.AVAILABLE || to == TaskState.CANCELLED;
            case EXECUTING -> to == TaskState.AVAILABLE || to == TaskState.COMPLETED || to == TaskState.CANCELLED;
            case COMPLETED, CANCELLED -> false;
        };
        if (!allowed) throw new IllegalStateException(from + " → " + to);
    }
    private TaskTransitions() {}
}
