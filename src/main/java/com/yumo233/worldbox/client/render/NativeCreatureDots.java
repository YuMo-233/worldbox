package com.yumo233.worldbox.client.render;

import java.util.HashMap;
import java.util.Map;

/** 本帧提交过模型的羊狼点。点源先产生活体点，再补快照点。 */
final class NativeCreatureDots {
    private final Map<CreatureDotSource.Dot, Integer> remaining = new HashMap<>();

    void submit(CreatureDotSource.Dot dot) {
        remaining.merge(dot, 1, Integer::sum);
    }

    boolean consume(CreatureDotSource.Dot dot) {
        Integer count = remaining.get(dot);
        if (count == null) return false;
        if (count == 1) {
            remaining.remove(dot);
        } else {
            remaining.put(dot, count - 1);
        }
        return true;
    }

    void clear() {
        remaining.clear();
    }
}
