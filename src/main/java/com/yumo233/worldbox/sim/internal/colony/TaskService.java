// Adapted from Village Colony, copyright (c) 2026 Lucas Riboldi. See META-INF/LICENSE-village-colony.txt.
package com.yumo233.worldbox.sim.internal.colony;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class TaskService {
    private final Map<UUID, Task> tasks = new LinkedHashMap<>();

    public Task create(
            UUID id,
            UUID colonyId,
            TaskType type,
            TaskPriority priority,
            ResourceType targetResource,
            int amount) {
        Task task = Task.create(id, colonyId, type, priority, targetResource, amount);
        if (tasks.putIfAbsent(task.id(), task) != null) throw new IllegalArgumentException("重复工单");
        return task;
    }

    public Optional<Task> find(UUID taskId) {
        if (taskId == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(tasks.get(taskId));
    }

    public List<Task> ofColony(UUID colonyId) {
        Objects.requireNonNull(colonyId, "colonyId");
        List<Task> result = new ArrayList<>();
        for (Task task : tasks.values()) {
            if (task.belongsTo(colonyId)) {
                result.add(task);
            }
        }
        return List.copyOf(result);
    }

    public List<Task> availableFor(UUID colonyId) {
        List<Task> available = new ArrayList<>();
        for (Task task : ofColony(colonyId)) {
            if (task.state() == TaskState.AVAILABLE) {
                available.add(task);
            }
        }
        available.sort(Comparator.comparing(Task::priority, TaskPriority.MOST_URGENT_FIRST));
        return List.copyOf(available);
    }

    public Optional<Task> nextFor(UUID colonyId, Capability capability) {
        if (capability == null) {
            return Optional.empty();
        }
        for (Task task : availableFor(colonyId)) {
            if (task.requiredCapability() == capability) {
                return Optional.of(task);
            }
        }
        return Optional.empty();
    }

    public Optional<Task> nextFor(UUID colonyId, Capability capability, java.util.function.Predicate<Task> allowed) {
        if (capability == null) {
            return Optional.empty();
        }
        for (Task task : availableFor(colonyId)) {
            if (task.requiredCapability() == capability && allowed.test(task)) {
                return Optional.of(task);
            }
        }
        return Optional.empty();
    }

    public List<Task> assignedTo(UUID workerId) {
        Objects.requireNonNull(workerId, "workerId");
        List<Task> result = new ArrayList<>();
        for (Task task : tasks.values()) {
            if (task.isOpen() && task.executor().filter(workerId::equals).isPresent()) {
                result.add(task);
            }
        }
        return List.copyOf(result);
    }

    public int releaseAllOf(UUID workerId) {
        return releaseAllOf(workerId, "");
    }

    public int releaseAllOf(UUID workerId, String reason) {
        int released = 0;
        for (Task task : assignedTo(workerId)) {
            task.release(reason);
            released++;
        }
        return released;
    }

    public int purgeClosed() {
        int before = tasks.size();
        tasks.values().removeIf(task -> !task.isOpen());
        return before - tasks.size();
    }

    public Collection<Task> all() {
        return Collections.unmodifiableCollection(tasks.values());
    }

    public int count() {
        return tasks.size();
    }

    public boolean remove(UUID taskId) {
        return taskId != null && tasks.remove(taskId) != null;
    }

    public void clear() {
        tasks.clear();
    }
}
