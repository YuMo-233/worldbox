package com.yumo233.worldbox.sim;

/**
 * 当前服务端世界的环境探针（{@link SimWorldProbe}）槽位。
 *
 * <p>{@code SimHost} 建沙盘时注入；{@code SimControl.ResidentBrain} 这条没有世界引用的寻路入口
 * 在这里取当前探针。没有装世界时返回 {@link SimWorldProbe#SAFE}。</p>
 */
public final class SimWorldProbes {

    private static volatile SimWorldProbe active;

    private SimWorldProbes() {
    }

    public static void setActive(SimWorldProbe probe) {
        active = probe;
    }

    public static void clear() {
        active = null;
    }

    public static boolean hasActive() {
        return active != null;
    }

    public static SimWorldProbe active() {
        SimWorldProbe probe = active;
        return probe == null ? SimWorldProbe.SAFE : probe;
    }
}
