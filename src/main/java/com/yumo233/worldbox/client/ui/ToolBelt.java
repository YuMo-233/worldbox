package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.god.GodRecents;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;

/** 格号不随使用、授权或换世界改变。空串也是一个实际占位。 */
final class ToolBelt {
    static final int COUNT = GodRecents.SLOTS;
    private final Path path;
    private final Predicate<String> allowed;
    private List<String> slots;

    ToolBelt(Path path, Predicate<String> allowed) {
        this.path = path;
        this.allowed = allowed;
    }

    List<String> load(List<String> initial) throws IOException {
        if (slots != null) return slots;
        boolean saved = Files.exists(path);
        List<String> source = saved ? Files.readAllLines(path, StandardCharsets.UTF_8) : initial;
        var result = new ArrayList<>(Collections.nCopies(COUNT, ""));
        for (int i = 0; i < Math.min(COUNT, source.size()); i++) {
            String id = source.get(i);
            if (!id.isBlank() && allowed.test(id) && !result.contains(id)) result.set(i, id);
        }
        if (!saved) store(result);
        return slots = List.copyOf(result);
    }

    List<String> drop(String tool, int from, int to) throws IOException {
        if (slots == null || !allowed.test(tool) || tool.isBlank() || from >= COUNT || to >= COUNT) return slots;
        var result = new ArrayList<>(slots);
        if (from >= 0) {
            if (!tool.equals(slots.get(from))) return slots;
            if (to < 0) result.set(from, "");
            else Collections.swap(result, from, to);
        } else if (to >= 0) {
            int previous = result.indexOf(tool);
            if (previous >= 0) result.set(previous, "");
            result.set(to, tool);
        }
        if (!slots.equals(result)) store(result);
        return slots = List.copyOf(result);
    }

    private void store(List<String> next) throws IOException {
        Files.createDirectories(path.getParent());
        Path temp = Files.createTempFile(path.getParent(), "belt-", ".tmp");
        try {
            Files.write(temp, next, StandardCharsets.UTF_8);
            try {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (java.nio.file.AtomicMoveNotSupportedException ex) {
                Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
