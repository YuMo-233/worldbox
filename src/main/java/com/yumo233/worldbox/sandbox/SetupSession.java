package com.yumo233.worldbox.sandbox;

import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import net.minecraft.server.MinecraftServer;

/**
 * 一台服务器上的开局进度：现在是选点还是开跑、走的是手动还是三国、谁已经投过部落。
 *
 * <p>纯状态，不碰方块也不碰 sim —— 真正的动作在 {@link SetupService} 里。
 * 用 {@link IdentityHashMap}：服务器对象是唯一身份。服务器一停就 {@link #clear}。</p>
 */
public final class SetupSession {

    /** 选点阶段：时间暂停，等玩家投部落。 */
    public enum Phase {
        PAUSED,
        RUNNING,
        CLOSED
    }

    /** 谁来投城：玩家自己点（manual）还是直接摆好三国（three）。 */
    public enum Mode {
        MANUAL,
        THREE
    }

    private static final Map<MinecraftServer, SetupSession> SESSIONS = new IdentityHashMap<>();

    private Phase phase = Phase.PAUSED;
    private Mode mode = Mode.MANUAL;
    private long seed;
    private boolean competitiveRound;
    private boolean placementPrepared;
    private final Set<UUID> placed = new LinkedHashSet<>();

    private SetupSession(long seed) {
        this.seed = seed;
    }

    /** 拿这台服务器的开局进度；没有就建一个（默认暂停 + 手动 + 没人投过）。 */
    public static SetupSession get(MinecraftServer server) {
        return SESSIONS.computeIfAbsent(server, s -> new SetupSession(0L));
    }

    /** 服务器停了就把进度忘掉。 */
    public static void clear(MinecraftServer server) {
        SESSIONS.remove(server);
    }

    public Phase phase() {
        return phase;
    }

    public Mode mode() {
        return mode;
    }

    public long seed() {
        return seed;
    }

    public boolean paused() {
        return phase != Phase.RUNNING;
    }

    /** 手动选点模式：客户端要画绿/红网格。 */
    public boolean selecting() {
        return phase == Phase.PAUSED && mode == Mode.MANUAL;
    }

    public boolean competitiveRound() {
        return competitiveRound;
    }

    public void setCompetitiveRound(boolean competitiveRound) {
        this.competitiveRound = competitiveRound;
    }

    /** 已从空局或正式对局存档取齐选点状态。 */
    public boolean placementPrepared() {
        return placementPrepared;
    }

    public int placedCount() {
        return placed.size();
    }

    public boolean hasPlaced(UUID player) {
        return player != null && placed.contains(player);
    }

    /** 记一次投部落；已经投过返回 false（每人一次，除非 reset）。 */
    public boolean markPlaced(UUID player) {
        return player != null && placed.add(player);
    }

    /**
     * 撤回一次投部落（Item 325）：只把人从已投名单里拿掉，模拟核心与方块由
     * {@code SetupService#withdrawTribe} 负责。没投过返回 false。
     */
    public boolean unmarkPlaced(UUID player) {
        return player != null && placed.remove(player);
    }

    /** 重新开局时调用：清空已投名单、换 seed、回到「暂停 + 指定模式」。 */
    public void reset(Mode mode, long seed) {
        this.mode = mode;
        this.seed = seed;
        this.phase = Phase.PAUSED;
        this.placed.clear();
        this.placementPrepared = true;
    }

    public void markRunning() {
        this.phase = Phase.RUNNING;
    }

    public void closePlacement() {
        this.phase = Phase.CLOSED;
    }

    /**
     * 从模拟存档恢复时调用：选点进度本身不进存档，所以这里按模拟的样子补一个说得通的会话状态。
     * 有城就说明开局已经摆过了（走三国），别再让客户端画「点左键投部落」的网格；没城就仍是一次没开局的
     * 手动选点。速度决定是不是正在跑：暂停态重进仍然是暂停态，等房主 {@code setup go}。
     */
    public void restoreFromSaved(boolean hasCities, boolean running) {
        this.mode = hasCities ? Mode.THREE : Mode.MANUAL;
        this.phase = running ? Phase.RUNNING : Phase.PAUSED;
        this.placed.clear();
        this.placementPrepared = false;
    }

    /** 一行状态：{@code phase=paused mode=manual players=0 cities=0 day=0}。 */
    public String describe(int cities, long day) {
        return "phase=" + (paused() ? "paused" : "running")
                + " mode=" + (mode == Mode.MANUAL ? "manual" : "three")
                + " players=" + placed.size()
                + " cities=" + cities
                + " day=" + day;
    }
}
