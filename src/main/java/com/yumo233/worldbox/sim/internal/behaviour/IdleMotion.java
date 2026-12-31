package com.yumo233.worldbox.sim.internal.behaviour;

/**
 * IDLE 防站桩（ADR 0023 决定第 3 节）。纯 Java，按 tick 计数，单测直接验。
 *
 * <p>无目标时必须自己动起来，否则就是「永远直愣愣面向同一朝向」。做法是最小的一档：</p>
 * <ul>
 *   <li><b>低频随机位移</b>：按一个随机间隔挑一个附近的小目标点（几格内、不寻路、失败即放弃）。</li>
 *   <li><b>偶尔转身</b>：随机改变朝向，<b>不依赖移动</b>——关掉位移时转身仍然生效。</li>
 * </ul>
 *
 * <p>间隔上下沿、位移最大距离全部来自配置（{@code Config.residentIdle.*}），口径是「改大更静止、
 * 改小更躁动」。这里只算「现在该不该动 / 该转到哪」，真正改位置和 body yaw 的是实体层。</p>
 *
 * <p>确定性：间隔与目标偏移都从 {@link BehaviourRandom} 取，种子由调用方按
 * (世界种子, 居民 id, 用途) 派生，同存档重放一致。</p>
 */
public final class IdleMotion {

    /** 位移间隔上下沿（tick）。 */
    private int moveIntervalMin;
    private int moveIntervalMax;
    /** 位移最大距离（格）。 */
    private int moveMaxDistance;
    /** 转身间隔上下沿（tick）。 */
    private int turnIntervalMin;
    private int turnIntervalMax;

    private long nextMoveTick;
    private long nextTurnTick;

    /** 最近一次算出来的位移目标偏移（格，相对当前位置）；没到点时为 {@code null}。 */
    private double pendingDx;
    private double pendingDz;
    private boolean hasPendingMove;

    public IdleMotion(int moveIntervalMin, int moveIntervalMax, int moveMaxDistance,
                      int turnIntervalMin, int turnIntervalMax) {
        configure(0, moveIntervalMin, moveIntervalMax, moveMaxDistance, turnIntervalMin, turnIntervalMax);
    }

    /** 间隔调整后从当前 tick 重排下一次动作，位移和转身独立计时。 */
    public void configure(long nowTick, int moveIntervalMin, int moveIntervalMax, int moveMaxDistance,
                          int turnIntervalMin, int turnIntervalMax) {
        int moveMin = Math.max(1, Math.min(moveIntervalMin, moveIntervalMax));
        int moveMax = Math.max(moveMin, Math.max(moveIntervalMin, moveIntervalMax));
        if (this.moveIntervalMin != moveMin || this.moveIntervalMax != moveMax) {
            this.moveIntervalMin = moveMin;
            this.moveIntervalMax = moveMax;
            this.nextMoveTick = nowTick + moveMin;
        }
        this.moveMaxDistance = Math.max(1, moveMaxDistance);
        int turnMin = Math.max(1, Math.min(turnIntervalMin, turnIntervalMax));
        int turnMax = Math.max(turnMin, Math.max(turnIntervalMin, turnIntervalMax));
        if (this.turnIntervalMin != turnMin || this.turnIntervalMax != turnMax) {
            this.turnIntervalMin = turnMin;
            this.turnIntervalMax = turnMax;
            this.nextTurnTick = nowTick + turnMin;
        }
    }

    /**
     * 从配置值构造（实体层用）。上下沿写反时 {@link #IdleMotion} 会自己纠正。
     */
    public static IdleMotion fromConfig(int moveMin, int moveMax, int moveMaxDistance,
                                        int turnMin, int turnMax) {
        return new IdleMotion(moveMin, moveMax, moveMaxDistance, turnMin, turnMax);
    }

    /**
     * 推进到 {@code nowTick}：到点就排下一次；返回「这一步该不该动」。
     *
     * <p>返回 true 表示现在该执行一次随机位移，目标偏移用 {@link #pendingDx()} / {@link #pendingDz()}。
     * 位移间隔拉到很大（关掉位移）时这里恒返回 false，但 {@link #shouldTurn} 仍照常工作。</p>
     */
    public boolean shouldStep(long nowTick, BehaviourRandom random) {
        if (nowTick < this.nextMoveTick) {
            return false;
        }
        // 排下一次位移；间隔在 [min, max] 里按确定性随机取。
        this.nextMoveTick = nowTick + random.nextIntBetween(this.moveIntervalMin, this.moveIntervalMax);
        // 在半径 moveMaxDistance 的圆盘内挑一个偏移（sqrt 让分布均匀，不挤在中心）。
        double angle = random.nextDouble() * Math.PI * 2.0;
        double radius = this.moveMaxDistance * Math.sqrt(random.nextDouble());
        this.pendingDx = Math.cos(angle) * radius;
        this.pendingDz = Math.sin(angle) * radius;
        this.hasPendingMove = true;
        return true;
    }

    /**
     * 推进到 {@code nowTick}：到点就排下一次；返回「这一步该不该转身」。
     *
     * <p>转身不依赖移动，所以即使位移被关掉（间隔拉到很大），这条照样按自己的间隔触发。</p>
     */
    public boolean shouldTurn(long nowTick, BehaviourRandom random) {
        if (nowTick < this.nextTurnTick) {
            return false;
        }
        this.nextTurnTick = nowTick + random.nextIntBetween(this.turnIntervalMin, this.turnIntervalMax);
        return true;
    }

    /** 最近一次位移的目标 X 偏移（格）。 */
    public double pendingDx() {
        return this.pendingDx;
    }

    /** 最近一次位移的目标 Z 偏移（格）。 */
    public double pendingDz() {
        return this.pendingDz;
    }

    /** 有没有一个还没消费掉的位移目标。 */
    boolean hasPendingMove() {
        return this.hasPendingMove;
    }

    /** 消费掉当前位移目标（实体层执行完位移后调用）。 */
    public void consumeMove() {
        this.hasPendingMove = false;
    }

    /** 下一次位移的 tick（诊断 / 测试用）。 */
    long nextMoveTick() {
        return this.nextMoveTick;
    }

    /** 下一次转身的 tick（诊断 / 测试用）。 */
    long nextTurnTick() {
        return this.nextTurnTick;
    }
}
