// Adapted from Village Colony, copyright (c) 2026 Lucas Riboldi. See META-INF/LICENSE-village-colony.txt.
package com.yumo233.worldbox.sim.internal.colony;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class Task {
    private final UUID id;
    private UUID colonyId;
    private final TaskType type;
    private TaskPriority priority;
    private final ResourceType targetResource;
    private final int amount;
    private TaskState state;
    private UUID executorId;
    private String releaseReason = "";
    private String cancelReason = "";
    private Task(
            UUID id,
            UUID colonyId,
            TaskType type,
            TaskPriority priority,
            ResourceType targetResource,
            int amount,
            TaskState state,
            UUID executorId) {
        this.id = id;
        this.colonyId = colonyId;
        this.type = type;
        this.priority = priority;
        this.targetResource = targetResource;
        this.amount = amount;
        this.state = state;
        this.executorId = executorId;
    }

    public static Task create(
            UUID id,
            UUID colonyId,
            TaskType type,
            TaskPriority priority,
            ResourceType targetResource,
            int amount) {
        if (amount <= 0) {
            throw new IllegalArgumentException("Task amount must be positive: " + amount);
        }
        Task task = new Task(
                Objects.requireNonNull(id),
                Objects.requireNonNull(colonyId, "colonyId"),
                Objects.requireNonNull(type, "type"),
                Objects.requireNonNull(priority, "priority"),
                Objects.requireNonNull(targetResource, "targetResource"),
                amount,
                TaskState.AVAILABLE,
                null);
        return task;
    }

    public UUID id() {
        return id;
    }

    public void joinColony(UUID colonyId) {
        this.colonyId = Objects.requireNonNull(colonyId, "colonyId");
    }

    public UUID colonyId() {
        return colonyId;
    }

    public TaskType type() {
        return type;
    }

    public TaskPriority priority() {
        return priority;
    }

    public void reprioritize(TaskPriority priority) {
        Objects.requireNonNull(priority, "priority");
        if (state == TaskState.AVAILABLE) {
            this.priority = priority;
        }
    }

    public ResourceType targetResource() {
        return targetResource;
    }

    public int amount() {
        return amount;
    }

    public TaskState state() {
        return state;
    }

    public Capability requiredCapability() {
        return type.required();
    }

    public Optional<UUID> executor() {
        return Optional.ofNullable(executorId);
    }

    public boolean isOpen() {
        return state.isOpen();
    }

    public void reserveFor(UUID workerId) {
        Objects.requireNonNull(workerId, "workerId");
        require(TaskState.AVAILABLE, "reserve");
        this.executorId = workerId;
        this.state = TaskState.RESERVED;
        TaskTransitions.check(TaskState.AVAILABLE, state);
    }

    public void start() {
        require(TaskState.RESERVED, "start");
        this.state = TaskState.EXECUTING;
        TaskTransitions.check(TaskState.RESERVED, state);
    }

    public void complete() {
        require(TaskState.EXECUTING, "complete");
        this.state = TaskState.COMPLETED;
        TaskTransitions.check(TaskState.EXECUTING, state);
    }

    public boolean isHeld() {
        return state == TaskState.RESERVED || state == TaskState.EXECUTING;
    }

    public void release() {
        release("");
    }

    public void release(String why) {
        if (!isHeld()) {
            throw new IllegalStateException(
                    "Cannot release a task that is " + state + ": " + id);
        }
        TaskState from = state;
        this.executorId = null;
        this.state = TaskState.AVAILABLE;
        this.releaseReason = java.util.Objects.requireNonNull(why, "why");
        TaskTransitions.check(from, state);
    }

    public String releaseReason() {
        return releaseReason;
    }

    public void cancel() {
        cancel("");
    }

    public void cancel(String why) {
        if (state == TaskState.COMPLETED) {
            throw new IllegalStateException("Cannot cancel a completed task: " + id);
        }
        TaskState from = state;
        this.cancelReason = java.util.Objects.requireNonNull(why, "why");
        this.executorId = null;
        this.state = TaskState.CANCELLED;
        TaskTransitions.check(from, state);
    }

    public String cancelReason() {
        return cancelReason;
    }

    public boolean belongsTo(UUID colonyId) {
        return this.colonyId.equals(colonyId);
    }
    private void require(TaskState expected, String action) {
        if (state != expected) {
            throw new IllegalStateException(
                    "Cannot " + action + " a task that is " + state + ": " + id);
        }
    }
    @Override

    public boolean equals(Object other) {
        return other instanceof Task task && id.equals(task.id);
    }
    @Override

    public int hashCode() {
        return id.hashCode();
    }
    @Override

    public String toString() {
        return "Task[" + type
                + " " + amount + "x" + targetResource
                + ", " + priority
                + ", " + state
                + ", executor=" + (executorId == null ? "none" : executorId)
                + "]";
    }
}
