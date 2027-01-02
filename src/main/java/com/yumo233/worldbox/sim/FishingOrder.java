package com.yumo233.worldbox.sim;

import java.util.UUID;

/** 捕获前的渔单，保留活鱼、岸边站位、浅水目标和居民进度。 */
public record FishingOrder(int cityId, int owner, int worker, UUID fish,
                           int bankX, int bankY, int bankZ, int waterX, int waterY, int waterZ,
                           long deadline, boolean ordered, double lastX, double lastY, double lastZ, int windup) {
    public FishingOrder {
        if (cityId <= 0 || owner <= 0 || worker <= 0 || fish == null || deadline <= 0 || windup < 0
                || !Double.isFinite(lastX) || !Double.isFinite(lastY) || !Double.isFinite(lastZ)) {
            throw new IllegalArgumentException("无效的在途渔单。");
        }
    }

    public FishingOrder asPlayerOrder() {
        if (ordered) return this;
        return new FishingOrder(cityId, owner, worker, fish, bankX, bankY, bankZ, waterX, waterY, waterZ,
                deadline, true, lastX, lastY, lastZ, windup);
    }
}
