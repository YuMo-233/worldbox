package com.yumo233.worldbox.sim;

/** 一趟外勤。只有服务器线程能修改；worker 是居民名册编号，amount 只含尚未交付的实物。 */
public final class CivicJob {
    public enum Kind { WOOD, ORE, FARM, STONE }
    public enum Stage { QUEUED, OUTBOUND, WORKING, RETURNING, BLOCKED, DONE, CANCELLED }

    public int id, cityId, owner, worker, x, y, z, footX, footY, footZ, amount, progress, waitTicks, remaining = 1;
    public int revision = 1, delivered, failures, lastWorker;
    public String item = "", preferred = "", reason = "";
    public boolean locked, automatic, stopAfterDelivery, urgent;
    public long[] sourceBlocks = new long[0];
    public long[] replantedBlocks = new long[0];
    public boolean researchedHarvest;
    public transient boolean verifySource;
    transient long lastDispatchAttempt;
    public double lastX = Double.NaN, lastY = Double.NaN, lastZ = Double.NaN;
    public Kind kind;
    public Stage stage = Stage.QUEUED;
    public CivicArea area;
    public boolean active() { return stage != Stage.DONE && stage != Stage.CANCELLED; }
    public boolean hasCargo() { return amount > 0; }
    public boolean assigned() { return worker > 0 && active(); }
    public String title() {
        return switch (kind) { case WOOD -> "伐木"; case ORE -> "采矿"; case FARM -> "农务"; case STONE -> "采石"; };
    }
    public String location() {
        return locked || hasCargo() || delivered > 0 ? "（" + x + "，" + z + "）"
                : area.point() ? "（" + area.x0() + "，" + area.z0() + "）" : area.legacySelection() ? "原选区" : "城边";
    }
}
