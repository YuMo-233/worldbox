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
    private boolean needsRebind;

    ToolBelt(Path path, Predicate<String> allowed) {
        this.path = path;
        this.allowed = allowed;
    }

    List<String> load(List<String> initial) throws IOException {
        if (slots != null) return slots;
        boolean saved = Files.exists(path);
        List<String> source = saved ? Files.readAllLines(path, StandardCharsets.UTF_8) : initial;
        var result = new ArrayList<>(Collections.nCopies(COUNT, ""));
        boolean removedBinding = false;
        for (int i = 0; i < Math.min(COUNT, source.size()); i++) {
            String oldId = source.get(i);
            if (oldId.isBlank()) continue;
            String id = migrateId(oldId);
            if (id.isEmpty() || !allowed.test(id)) {
                removedBinding = true;
            } else if (!result.contains(id)) {
                result.set(i, id);
            }
        }
        if (!saved || !source.equals(result)) store(result);
        needsRebind = removedBinding;
        return slots = List.copyOf(result);
    }

    /** 本次载入清掉了无法对应到可用工具的旧绑定。 */
    boolean needsRebind() { return needsRebind; }

    private static String migrateId(String id) {
        return switch (id) {
            case "settle", "order.expand" -> "player.expand";
            case "player.war", "order.attack", "player.work", "player.hunt" -> "";
            case "sculpt.undo", "view.god_on", "view.god_off" -> "";
            default -> id;
        };
    }

    List<String> drop(String tool, int from, int to) throws IOException {
        if (slots == null || tool == null || tool.isBlank() || !tool.equals(migrateId(tool)) || !allowed.test(tool)
                || from >= COUNT || to >= COUNT) return slots;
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
