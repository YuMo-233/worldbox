package com.yumo233.worldbox.client;

import java.util.concurrent.atomic.AtomicLong;
import java.util.function.DoubleSupplier;
import java.util.function.DoubleUnaryOperator;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.far.SeamMask;
import com.yumo233.worldbox.sandbox.SandboxParams;

/**
 * 视角状态机：沙盘里只有「俯瞰段」和「近景段」两个状态。
 *
 * <p>以前是按相机高度 / 屏幕 bpp / 区块加载表各自连续算档位，谁都能算出一个自己的值，
 * 于是出现「远景还在、真方块已走」「接缝开在半空」这类对不上的画面（ADR 0009）。
 * 现在收成一个状态 + 一个进度：</p>
 *
 * <ul>
 *   <li>信号：相机相对海平面的高度（{@link SandboxParams#seaLevel()}）。</li>
 *   <li>相对高度严格超过配置阈值（默认 120 格）进入俯瞰，严格低于其 2/3 回近景。
 *       中间是缓冲带，保持原状态。</li>
 *   <li>候选连续挂满 {@code 400 ms} 才真的切（防止上下抖动来回切）。</li>
 *   <li>切换走 {@code 300 ms} 渐变：{@code progress} 0 = 近景、1 = 俯瞰。</li>
 *   <li>渐变中途条件翻回来：从<strong>当前进度</strong>往回走，不跳回起点；停留计时清零。</li>
 * </ul>
 *
 * <p>这个类<strong>不引用任何 Minecraft 类</strong>，单测直接 new 出来喂时间戳跑。
 * 像素 scale / 量化 / 远景格宽 / 接缝 uniform / 真方块显隐全部从同一个 {@link #progress()} 派生，
 * 见 {@link #snapshot(long)}。</p>
 */
public final class ViewState {

    /** 两个状态。 */
    public enum Phase {
        NEAR,
        OVERVIEW
    }

    /** 俯瞰段远景格宽（V=4，整盘）；近景段远景格宽（V=1，512 窗口）。 */
    public static final int OVERVIEW_GRID = 4;
    public static final int NEAR_GRID = 1;

    /** 俯瞰段把接缝起点推到无穷远：{@code p} 恒 1、{@code eat} 恒 0（一格都不啃）。 */
    public static final float SEAM_OFF = -1.0E6f;

    /** 近景段像素 scale，俯瞰段像素 scale（中间线性插值取整）。 */
    public static final int SCALE_NEAR = 1;
    public static final int SCALE_OVERVIEW = 4;

    private static final ViewState INSTANCE = new ViewState();

    /**
     * 给 mixin 读的客户端状态：静态、无 MC 依赖、每帧由 {@link #update(double, long)} 写。
     * mixin 在 {@code renderSectionLayer} 的 HEAD 只读这一个布尔。
     */
    public static volatile boolean HIDE_REAL_BLOCKS;

    /** 被 mixin 掐掉的方块层绘制次数（G42 实机计数：俯瞰段每秒 >0，近景段 ==0）。 */
    public static final AtomicLong hiddenLayerCalls = new AtomicLong();

    /**
     * mixin 总开关：只给 G47「红圈 before/after」截图用。
     * 关掉就等于回到交付 A 的行为（俯瞰段也画真方块），好让同一机位拍出「改之前」那一眼。
     * 系统属性 {@code worldbox.view.mixin.off} 或 {@code /worldbox view mixin off} 都能关。
     */
    public static volatile boolean MIXIN_ENABLED = !Boolean.getBoolean("worldbox.view.mixin.off");

    private final DoubleSupplier overviewAbove;
    private final DoubleUnaryOperator nearBelow;
    private final long dwellMillis;
    private final long fadeMillis;

    private Phase phase = Phase.NEAR;
    private float progress;
    private boolean transitioning;
    private float fadeFrom;
    private float fadeTo = 1.0f;
    private long fadeStart;

    private Phase candidate;
    private long candidateSince;

    private Phase forced;

    private boolean initialized;

    /** 上一帧 update() 的时间戳：{@link #force} 不走 update，得用同一个时钟。 */
    private long lastNowMillis;

    /**
     * 「开始一次视角段渐变」的次数，只增不减（{@link #forget} 也不回退）。
     *
     * <p>这是给中心渐变过渡用的触发信号（ADR 0017）：客户端每帧比对它有没有变，
     * 变了就在本帧尾巴抓一帧旧画面开 0.3 秒淡出。用计数器而不是「正在渐变」布尔，
     * 是因为渐变可能在两帧之间就开始并结束（卡顿/首帧），计数器不会漏；</p>
     */
    private long transitionGeneration;

    public ViewState() {
        this(Config::sandboxEntryThreshold,
                intProperty("worldbox.view.dwellMillis", 400),
                intProperty("worldbox.view.fadeMillis", 300));
    }

    /** 单测用：阈值与时间都给定，不读系统属性。 */
    public ViewState(int overviewAbove, int nearBelow, long dwellMillis, long fadeMillis) {
        this(() -> Math.max(1, overviewAbove), ignored -> Math.max(0, nearBelow), dwellMillis, fadeMillis);
    }

    ViewState(DoubleSupplier overviewAbove, long dwellMillis, long fadeMillis) {
        this(overviewAbove, entry -> entry * 2.0D / 3.0D, dwellMillis, fadeMillis);
    }

    private ViewState(DoubleSupplier overviewAbove, DoubleUnaryOperator nearBelow, long dwellMillis, long fadeMillis) {
        this.overviewAbove = overviewAbove;
        this.nearBelow = nearBelow;
        this.dwellMillis = Math.max(0L, dwellMillis);
        this.fadeMillis = Math.max(1L, fadeMillis);
    }

    /** 全局单例（客户端每帧用这一个）。 */
    public static ViewState get() {
        return INSTANCE;
    }

    // ------------------------------------------------------------------ 主循环

    /**
     * 每帧调一次。
     *
     * @param cameraY   相机（眼睛）在世界里的 y
     * @param nowMillis 单调毫秒（客户端用 {@code Util.getMillis()}）
     */
    public void update(double cameraY, long nowMillis) {
        lastNowMillis = nowMillis;
        int seaLevel = SandboxParams.get().seaLevel();
        double relative = cameraY - seaLevel;
        if (!initialized) {
            initialize(relative);
            return;
        }

        Phase raw = forced != null ? forced : phaseAtHeight(relative);

        if (transitioning) {
            advanceFade(nowMillis);
            // 渐变没走完就翻向（含 force 改主意）：从当前进度往回走，不跳回起点；停留计时清零
            if (transitioning && raw != null) {
                float target = raw == Phase.OVERVIEW ? 1.0f : 0.0f;
                if (target != fadeTo) {
                    beginFade(raw, nowMillis);
                    candidate = null;
                    candidateSince = nowMillis;
                }
            }
            publish();
            return;
        }

        if (raw == null || raw == phase) {
            candidate = null;
            candidateSince = 0L;
            publish();
            return;
        }
        if (forced != null) {
            // /worldbox view force 是调试手段：立刻开始渐变，不等 400 ms 停留
            candidate = null;
            beginFade(raw, nowMillis);
            advanceFade(nowMillis);
            publish();
            return;
        }
        if (candidate != raw) {
            candidate = raw;
            candidateSince = nowMillis;
            publish();
            return;
        }
        if (nowMillis - candidateSince >= dwellMillis) {
            candidate = null;
            beginFade(raw, nowMillis);
            advanceFade(nowMillis);
        }
        publish();
    }

    /** 相机相对海平面高度 → 候选状态；缓冲带返回 {@code null}（保持原状态）。 */
    public Phase phaseAtHeight(double relative) {
        double entry = overviewAbove();
        if (relative > entry) {
            return Phase.OVERVIEW;
        }
        if (relative < nearBelow.applyAsDouble(entry)) {
            return Phase.NEAR;
        }
        return null;
    }

    /** 进世界 / 传送回来：按当前高度直接定状态，不播渐变。 */
    private void initialize(double relative) {
        Phase initial = forced != null ? forced : phaseAtHeight(relative);
        phase = initial == Phase.OVERVIEW ? Phase.OVERVIEW : Phase.NEAR;
        progress = phase == Phase.OVERVIEW ? 1.0f : 0.0f;
        transitioning = false;
        fadeFrom = progress;
        fadeTo = progress;
        fadeStart = 0L;
        candidate = null;
        candidateSince = 0L;
        initialized = true;
        publish();
    }

    private void beginFade(Phase target, long nowMillis) {
        fadeFrom = progress;
        fadeTo = target == Phase.OVERVIEW ? 1.0f : 0.0f;
        fadeStart = nowMillis;
        transitioning = true;
        transitionGeneration++;
    }

    /**
     * 视角段渐变开始过几次（单调递增）。客户端拿它当「该抓一帧做中心渐变」的信号，
     * 见 {@code ViewStateClient} 与 {@code ViewTransition#beginView()}。
     */
    public long transitionGeneration() {
        return transitionGeneration;
    }

    private void advanceFade(long nowMillis) {
        if (!transitioning) {
            return;
        }
        long elapsed = nowMillis - fadeStart;
        if (elapsed >= fadeMillis) {
            progress = fadeTo;
            phase = fadeTo >= 1.0f ? Phase.OVERVIEW : Phase.NEAR;
            transitioning = false;
            return;
        }
        float t = elapsed <= 0L ? 0.0f : (float) ((double) elapsed / (double) fadeMillis);
        progress = fadeFrom + (fadeTo - fadeFrom) * t;
        if (progress < 0.0f) {
            progress = 0.0f;
        } else if (progress > 1.0f) {
            progress = 1.0f;
        }
    }

    /** 把「真方块要不要藏」写到静态字段，mixin 每帧读它。 */
    private void publish() {
        HIDE_REAL_BLOCKS = shouldHideRealBlocks();
    }

    // ------------------------------------------------------------------ 状态查询

    public Phase phase() {
        return phase;
    }

    /** 0 = 近景，1 = 俯瞰。 */
    public float progress() {
        return progress;
    }

    public boolean transitioning() {
        return transitioning;
    }

    /**
     * 投影正交权重：0 = 纯透视，1 = 纯正交，中间 smoothstep。
     *
     * <p>只是从同一个 {@link #progress()} 派生的视觉值，<b>不参与</b>状态判定；
     * 阈值、停留、渐变时长一个字都没动（工单 §3 / ADR 0011）。</p>
     */
    public float orthoWeight() {
        return ProjectionMorph.orthoWeight(progress);
    }

    /**
     * 90° 正俯锁定只在「纯俯瞰段」生效：{@code phase == OVERVIEW && !transitioning}。
     * 往近景切的一瞬间就放开，玩家可以自由抬头（工单 §5）。
     */
    public boolean overviewCameraLocked() {
        return phase == Phase.OVERVIEW && !transitioning;
    }

    public boolean initialized() {
        return initialized;
    }

    /** 当前候选状态挂着的毫秒数（调试用；没有候选是 0）。 */
    public long dwellHeldMillis(long nowMillis) {
        return candidate == null ? 0L : Math.max(0L, nowMillis - candidateSince);
    }

    public Phase candidate() {
        return candidate;
    }

    /** 强制状态（{@code /worldbox view force}）；{@code null} = 自动。 */
    public Phase forced() {
        return forced;
    }

    public double overviewAbove() {
        return overviewAbove.getAsDouble();
    }

    public double nearBelow() {
        return nearBelow.applyAsDouble(overviewAbove());
    }

    public long dwellMillis() {
        return dwellMillis;
    }

    public long fadeMillis() {
        return fadeMillis;
    }

    // ------------------------------------------------------------------ 一个进度派生所有档位

    /** 真方块地形层只在「progress 满 1 且不在渐变」时藏（ADR 0009 §2.3）。 */
    public boolean shouldHideRealBlocks() {
        return progress >= 1.0f && !transitioning;
    }

    /** 像素 scale：近景 1 → 俯瞰 4，取整。 */
    public int pixelScale() {
        int scale = SCALE_NEAR + Math.round((SCALE_OVERVIEW - SCALE_NEAR) * progress);
        return Math.max(SCALE_NEAR, Math.min(SCALE_OVERVIEW, scale));
    }

    /** 调色板量化强度：近景 0（原色直出）→ 俯瞰 1（完整量化 + 抖动）。 */
    public float quantize() {
        return progress;
    }

    /**
     * 远景<b>地形网格</b>格宽：近景 V=1，中途过半切 V=4。
     *
     * <p>这个名字是历史包袱：它曾经同时被当成「像素画布的缩放倍率」用，item167 之后两者已解耦 ——
     * 像素画布档位走 {@code client.pixel.PixelBand}（按正交视野半高分三档），地形 LOD 只认这个函数，
     * 见 {@link #terrainGridWidth()}。</p>
     *
     * <p><b>保留原义</b>：{@code ViewStateGameTest} 拿它断言近景 1 / 俯瞰 4，别改语义。</p>
     */
    public int gridWidth() {
        return progress >= 0.5f ? OVERVIEW_GRID : NEAR_GRID;
    }

    /**
     * 远景地形网格的格宽（近景 1 / 俯瞰 4）—— 地形 LOD 的唯一来源，和像素档位无关。
     *
     * <p>{@code FarTerrainClient} 只许问这个函数；像素画布问 {@code SandboxPixelRenderer}。
     * 现在数值和 {@link #gridWidth()} 一样，但语义分开之后，以后调像素档位不会再连带重建地形网格
     * （1024 盘近景 V=1 整盘 117 万四边形、建一次 157~214 ms，见 {@code docs/reports/far-mesh-v1.md}）。</p>
     */
    public int terrainGridWidth() {
        return gridWidth();
    }

    /** 接缝起点：近景 {@code 0.6R} → 俯瞰 {@link #SEAM_OFF}，按进度平顺插值。 */
    public float seamStart(float radius) {
        float near = SeamMask.fadeStart(radius);
        if (progress <= 0.0f) {
            return near;
        }
        if (progress >= 1.0f) {
            return SEAM_OFF;
        }
        return near + (SEAM_OFF - near) * progress;
    }

    /** 带内下压：近景 {@link SeamMask#SINK_DEPTH} → 俯瞰 0。 */
    public float sinkDepth() {
        if (progress >= 1.0f) {
            return 0.0f;
        }
        return SeamMask.SINK_DEPTH * (1.0f - progress);
    }

    // ------------------------------------------------------------------ 调试 / 状态切换

    /** {@code /worldbox view force overview|near}；{@code null} = 自动。下次 update 立刻起渐变。 */
    public void force(Phase target) {
        this.forced = target;
        this.candidate = null;
        this.candidateSince = 0L;
    }

    /** 退回自动。 */
    public void clearForce() {
        this.forced = null;
        this.candidate = null;
        this.candidateSince = 0L;
    }

    /**
     * 进世界 / 换维度：忘掉初始化，下一次 {@link #update} 按当时高度直接定状态。
     * 同时把 mixin 的静态开关关掉，避免在别的维度把地形藏了。
     *
     * <p>这里必须连 {@code forced} 一起清：{@code /worldbox view force} 只是调试手段，
     * 一换维度/重进世界就该失效，否则「脚本发的 force overview 忘了收尾」会跟着玩家
     * 一起回到低空，按 forced 跑俯瞰——近景被当成俯瞰段，真方块全藏、精灵按 4 倍格宽画，
     * 屏幕上就是一排巨大的像素房子（Item 88）。清掉之后 {@link #update} 会走
     * {@link #initialize}，按当时的相机高度重判。</p>
     */
    public void forget() {
        initialized = false;
        transitioning = false;
        phase = Phase.NEAR;
        progress = 0.0f;
        fadeFrom = 0.0f;
        fadeTo = 0.0f;
        fadeStart = 0L;
        candidate = null;
        candidateSince = 0L;
        forced = null;
        HIDE_REAL_BLOCKS = false;
    }

    /** 同一份数据给调试打印和单测用：所有派生值必须能由 progress 复算。 */
    public Snapshot snapshot(long nowMillis, float seamRadius) {
        return new Snapshot(phase, progress, transitioning, dwellHeldMillis(nowMillis), forced,
                pixelScale(), quantize(), gridWidth(), seamStart(seamRadius), sinkDepth(),
                shouldHideRealBlocks());
    }

    /** 一帧的派生值快照（纯数据）。 */
    public record Snapshot(Phase phase, float progress, boolean transitioning, long dwellHeldMillis, Phase forced,
                           int pixelScale, float quantize, int gridWidth, float seamStart, float sinkDepth,
                           boolean hideRealBlocks) {
    }

    private static int intProperty(String key, int fallback) {
        try {
            String raw = System.getProperty(key);
            return raw == null ? fallback : Integer.parseInt(raw.trim());
        } catch (RuntimeException e) {
            return fallback;
        }
    }
}
