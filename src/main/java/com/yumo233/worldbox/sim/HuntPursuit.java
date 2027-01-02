package com.yumo233.worldbox.sim;

/** 猎获产生前的追猎凭据，近景与无人时沿用同一人、同一猎物和站位。 */
public record HuntPursuit(int cityId, int owner, int worker, int prey, long deadline,
                          boolean ordered, boolean recalled, boolean fixedPrey, double lastX, double lastY, double lastZ) {
    public HuntPursuit {
        if (cityId <= 0 || owner <= 0 || worker <= 0 || deadline <= 0
                || (recalled ? prey != 0 : prey <= 0)
                || !Double.isFinite(lastX) || !Double.isFinite(lastY) || !Double.isFinite(lastZ)) {
            throw new IllegalArgumentException("无效的在途追猎记录。");
        }
    }
}
