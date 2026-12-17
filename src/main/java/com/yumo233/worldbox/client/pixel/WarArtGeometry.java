package com.yumo233.worldbox.client.pixel;

import java.util.List;

import com.yumo233.worldbox.client.ui.TerritoryClaim;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SimSnapshot;

/**
 * 战争可视化三件套的几何（纯 Java，不引用任何 Minecraft 类，单测可直接跑）。
 *
 * <p>工单 Item 104 / ADR 0015：</p>
 *
 * <ul>
 *   <li><b>战线</b>：交战两国（快照 {@code wars()} 里的交战国对）互相接壤的那条采样格边，
 *       画一条骑在边界上的红色窄条。判定复用 {@link TerritoryClaim#ownerAt(int, int)}，
 *       不另建地图；四条边只看右边和下边，避免同一段边界画两遍。</li>
 *   <li><b>血迹</b>：战场格周围随机撒红色方块（血量像素风，不用圆形），alpha 随生存期线性衰减；
 *       破城再加一小簇橙色/黄色火焰像素。位置由 {@code seq} 决定，重画不会跳。</li>
 *   <li><b>行军虚线</b>：从军队当前位置到目标城的直线虚线，段长 {@link #MARCH_DASH} 格、
 *       间隔 {@link #MARCH_GAP} 格、线宽 {@link #MARCH_WIDTH} 格，颜色 = 该军的王国色。
 *       每段再切成 {@link #MARCH_STEP} 格的短块采样地表高度，翻山时线不会钻进山体。</li>
 * </ul>
 *
 * <p>顶点格式跟 {@link FarGeometry} 一致：颜色 {@code 0xAABBGGRR}，每四边形 4 个顶点下标。
 * 所有几何都只给 art RT 用（调用点 {@link SandboxPixelRenderer#drawTerritory}），
 * 不碰主画面原生分辨率。</p>
 */
public final class WarArtGeometry {

    /** 战线红（ARGB）：高饱和，和王国色系拉开，不发光、不外扩。 */
    public static final int FRONTLINE_COLOR_ARGB = 0xFFD32F2F;
    /** 战线抬地高度（格）：比领土边界 0.10 再高一点，免得和边界条打架。 */
    public static final float FRONTLINE_LIFT = 0.12F;
    /** 血迹主色（ARGB）。 */
    public static final int BLOOD_COLOR_ARGB = 0xFF8E1414;
    /** 血迹抬地高度（格）。 */
    public static final float BLOOD_LIFT = 0.12F;
    /** 火焰主色（ARGB）。 */
    public static final int FLAME_COLOR_ARGB = 0xFFFFA000;
    /** 火焰高光色（ARGB）。 */
    public static final int FLAME_HOT_COLOR_ARGB = 0xFFFFE082;
    /** 行军虚线抬地高度（格）。 */
    public static final float MARCH_LIFT = 0.14F;
    /**
     * 行军虚线颜色：纯白（ARGB）。
     *
     * <p>工单 Item 166 第 9 条：原先用 {@code snapshot.polityColor(...)}，和自家领土同色同 alpha，
     * 压在自家领土上等于零对比度、根本看不见。原版世界内那条行军箭头就是白的
     * （{@code arrows_unit_cursor_destination}，白 {@code (1,1,1,0.95)}）。</p>
     */
    public static final int MARCH_COLOR_ARGB = 0xFFFFFFFF;
    /**
     * 行军虚线 alpha：140 → 200。
     *
     * <p>白线压草地/沙地对比度天然够，但 art RT 是 1/4 分辨率，虚线只有 1 格宽（0.5 艺术像素），
     * 140 经过 4× 降采样后边缘会碎成断续的灰点；200 在降采样后仍是一条清楚的亮线。</p>
     */
    public static final int MARCH_ALPHA = 200;
    /**
     * 虚线实段长度（方块）。
     *
     * <p>用方块作单位（不是格）—— 量化粒度 {@link TerritoryClaim#CELL} 从 2 改到 4 后，
     * 「格」的含义变了；行军虚线是战争可视化几何，工单 Item 166 只让改颜色与 alpha，
     * 所以长度/宽度全部钉在方块上，几何不跟着 CELL 变。</p>
     */
    public static final int MARCH_DASH = 8;
    /** 虚线空段长度（方块）。 */
    public static final int MARCH_GAP = 6;
    /** 虚线线宽（方块）。 */
    public static final float MARCH_WIDTH = 2.0F;
    /** 虚线沿地表采样的步长（方块）：越小越贴地形。 */
    public static final float MARCH_STEP = 2.0F;

    /** 一场战斗在地图上留下的痕迹（客户端本地状态）。 */
    public record Trace(long seq, int x, int z, long bornNanos, boolean captured) {
    }

    /** 一支行军中军队的起点与终点（军队端每帧插值，城端固定）。 */
    public record March(double fromX, double fromZ, int toX, int toZ, int colorArgb) {
    }

    private WarArtGeometry() {
    }

    // ------------------------------------------------------------------ 战线

    /**
     * 战线几何：所有「交战双方相邻」的采样格边上画红色窄条。
     *
     * <p>只检查每格右边和下边的邻居，一条边界只由一个格子出一次，宽度 {@link TerritoryClaim#CELL}
     * 骑在边界线上（每侧 1 格），正好 1 格带宽。</p>
     */
    public static FarGeometry frontline(SimSnapshot snapshot, TerritoryClaim claim, TerritoryClaim.Height height) {
        if (snapshot == null || claim == null || height == null || claim.gridWidth() <= 0
                || snapshot.wars().isEmpty()) {
            return empty();
        }
        Builder out = new Builder(1024);
        int grid = claim.gridWidth();
        int size = claim.gridWidth() * TerritoryClaim.CELL;

        for (int gz = 0; gz < grid; gz++) {
            for (int gx = 0; gx < grid; gx++) {
                int owner = claim.ownerAt(gx, gz);
                if (owner == TerritoryClaim.UNCLAIMED) {
                    continue;
                }
                if (gx + 1 < grid && isFrontline(snapshot, owner, claim.ownerAt(gx + 1, gz))) {
                    float x = (gx + 1) * TerritoryClaim.CELL;
                    float z0 = gz * TerritoryClaim.CELL;
                    float z1 = Math.min(size, z0 + TerritoryClaim.CELL);
                    addVerticalStrip(out, x, z0, z1, height);
                }
                if (gz + 1 < grid && isFrontline(snapshot, owner, claim.ownerAt(gx, gz + 1))) {
                    float z = (gz + 1) * TerritoryClaim.CELL;
                    float x0 = gx * TerritoryClaim.CELL;
                    float x1 = Math.min(size, x0 + TerritoryClaim.CELL);
                    addHorizontalStrip(out, z, x0, x1, height);
                }
            }
        }
        return out.toGeometry();
    }

    /** 两格归属是不是一条战线：都不是无主、不是同一国、且快照里处于交战。 */
    public static boolean isFrontline(SimSnapshot snapshot, int polityA, int polityB) {
        if (snapshot == null || polityA == TerritoryClaim.UNCLAIMED || polityB == TerritoryClaim.UNCLAIMED
                || polityA == polityB) {
            return false;
        }
        return snapshot.atWar(polityA, polityB);
    }

    /** 纵向边界（左右两格）：条带以 {@code x} 为中心，跨 {@code z0..z1}。 */
    private static void addVerticalStrip(Builder out, float x, float z0, float z1,
                                         TerritoryClaim.Height height) {
        float half = TerritoryClaim.CELL * 0.5F;
        float y0 = surface(height, x, z0) + FRONTLINE_LIFT;
        float y1 = surface(height, x, z1) + FRONTLINE_LIFT;
        int color = TerritoryClaim.packColor(FRONTLINE_COLOR_ARGB, 255);
        out.quad(
                out.vertex(x - half, y0, z0, color),
                out.vertex(x + half, y0, z0, color),
                out.vertex(x + half, y1, z1, color),
                out.vertex(x - half, y1, z1, color));
    }

    /** 横向边界（上下两格）：条带以 {@code z} 为中心，跨 {@code x0..x1}。 */
    private static void addHorizontalStrip(Builder out, float z, float x0, float x1,
                                           TerritoryClaim.Height height) {
        float half = TerritoryClaim.CELL * 0.5F;
        float y0 = surface(height, x0, z) + FRONTLINE_LIFT;
        float y1 = surface(height, x1, z) + FRONTLINE_LIFT;
        int color = TerritoryClaim.packColor(FRONTLINE_COLOR_ARGB, 255);
        out.quad(
                out.vertex(x0, y0, z - half, color),
                out.vertex(x1, y1, z - half, color),
                out.vertex(x1, y1, z + half, color),
                out.vertex(x0, y0, z + half, color));
    }

    /** 近景高度容差：真方块顶面和远景网格高度差超过这个数，就认为这列没有跟地形对上的方块。 */
    public static final int NEAR_BLOCK_TOLERANCE = 4;

    /**
     * 近景覆盖层用的高度：优先用**真方块顶面**（{@code topAirY}，heightmap 给的「最高方块 + 1」），
     * 但只在它跟远景网格高度 {@code farY} 对得上（差 ≤ {@link #NEAR_BLOCK_TOLERANCE} 格）时才用。
     *
     * <p>为什么要这道闸：沙盘世界的真方块不一定是地形本体（实测不少地方只有 y≈-6 的平台，
     * 地形是远景网格铺的），无脑信 heightmap 会把血点摆到地形下面 70 多格去。空列或对不上的列一律退回
     * {@code farY}。</p>
     *
     * <p>放这里而不是 {@code WarArtLayer}：本类不碰 Minecraft 类型，能被纯 Java 单测直接跑。</p>
     */
    public static int nearSurfaceY(int topAirY, int minBuildHeight, float farY) {
        int far = Math.round(farY);
        if (topAirY > minBuildHeight && Math.abs(topAirY - far) <= NEAR_BLOCK_TOLERANCE) {
            return topAirY;
        }
        return far;
    }

    // ------------------------------------------------------------------ 血迹与火焰

    /** 火焰竖片高度（格）：平贴地面的小火苗在近景平视时只剩一条线，投影下来常常 0 像素。 */
    public static final float FLAME_HEIGHT = 2.0F;

    /** 一步算出的两半：血点（横）与破城火焰（竖片）。分开是为了能各自报四边形数。 */
    public record BattleArt(FarGeometry blood, FarGeometry flames) {
    }

    /**
     * 取证开关：把衰减时钟钉在某个时刻（{@code -1} = 跟随传入的 {@code nowNanos}，默认）。
     *
     * <p><b>为什么门禁需要它：</b>alpha 按 {@code nowNanos - bornNanos} 做墙钟衰减，是产品行为。
     * 但「同机位连拍两帧看空间抖动（z-fighting）」的取证里，两次 HTTP 截图之间真实会隔 1~1.5 秒，
     * 期间 alpha 还在走 —— 两帧比的就成了这段时间的衰减，不是抖动，判据会假红。钉住时钟后两帧
     * alpha 完全一致，测到的才是空间分量。</p>
     *
     * <p><b>只影响测量窗口：</b>只替换算 alpha 用的时刻；痕迹的生灭仍由调用方按真实时间
     * （{@code WarTraceBook} 的收割与过期）决定，产品渲染路径不受影响。
     * 由 {@code /worldbox view war freeze on|off} 开关。</p>
     */
    private static volatile long frozenNowNanos = -1L;

    /** 把衰减时钟钉在这个时刻（取证用；{@code nowNanos} 必须与痕迹的 {@code bornNanos} 同一时基）。 */
    public static void setFrozenClock(long nowNanos) {
        frozenNowNanos = nowNanos;
    }

    /** 解除冻结，恢复跟随调用方传入的 {@code nowNanos}。 */
    public static void clearFrozenClock() {
        frozenNowNanos = -1L;
    }

    /** 衰减时钟当前是否被钉住（{@code /worldbox view war} 的 {@code freeze} 读数）。 */
    public static boolean clockFrozen() {
        return frozenNowNanos >= 0L;
    }

    /**
     * 血迹 + 破城火焰几何。
     *
     * @param traces      仍存活的战斗痕迹（调用方已按生存期过滤）
     * @param nowNanos    {@link System#nanoTime()} 的当前值（衰减时钟被钉住时忽略它，见 {@link #setFrozenClock}）
     * @param lifetimeNanos 痕迹总生存期
     */
    public static BattleArt bloodArt(List<Trace> traces, long nowNanos, long lifetimeNanos,
                                     TerritoryClaim.Height height) {
        if (traces == null || traces.isEmpty() || height == null || lifetimeNanos <= 0L) {
            return new BattleArt(empty(), empty());
        }
        long clockNanos = frozenNowNanos >= 0L ? frozenNowNanos : nowNanos;
        Builder bloodOut = new Builder(traces.size() * 40);
        Builder flameOut = new Builder(traces.size() * 12);
        for (Trace trace : traces) {
            long age = clockNanos - trace.bornNanos();
            float life = 1.0F - (float) Math.max(0L, Math.min(lifetimeNanos, age)) / (float) lifetimeNanos;
            if (life <= 0.0F) {
                continue;
            }
            int alpha = Math.round(220.0F * life);
            if (alpha <= 0) {
                continue;
            }
            // 血迹随寿命向外蔓延（出生时半径 1.0 倍，快消失时 2.1 倍），同时 alpha 线性淡出
            splatter(bloodOut, trace, alpha, 1.0F + 1.1F * (1.0F - life), height);
            if (trace.captured()) {
                flames(flameOut, trace, alpha, height);
            }
        }
        return new BattleArt(bloodOut.toGeometry(), flameOut.toGeometry());
    }

    /** 只要血点（不含火焰竖片）；老调用点与单测用这个。 */
    public static FarGeometry blood(List<Trace> traces, long nowNanos, long lifetimeNanos,
                                    TerritoryClaim.Height height) {
        return bloodArt(traces, nowNanos, lifetimeNanos, height).blood();
    }

    /** 战场格及周围几格随机撒红点：数量、位置、大小全由 seq 决定，重画不跳。 */
    private static void splatter(Builder out, Trace trace, int alpha, float spread,
                                 TerritoryClaim.Height height) {
        long seed = trace.seq() * 0x9E3779B97F4A7C15L ^ (trace.x() * 0xC2B2AE3D27D4EB4FL);
        int color = TerritoryClaim.packColor(BLOOD_COLOR_ARGB, alpha);
        // 中央一滩：大一点的方块，先把「这里有仗」立住
        for (int i = 0; i < 3; i++) {
            float dx = ((hash(seed, i) % 5) - 2.0F) * spread;
            float dz = ((hash(seed, i + 32) % 5) - 2.0F) * spread;
            float w = 4.0F + (hash(seed, i + 64) & 3);
            addPatch(out, trace.x() + dx, trace.z() + dz, w, w, height, color);
        }
        // 外围飞溅：小方块，半径 11 格
        for (int i = 0; i < 32; i++) {
            long h1 = hash(seed, i + 128);
            long h2 = hash(seed, i + 256);
            long h3 = hash(seed, i + 384);
            float angle = (float) ((h1 & 0xFFFF) / 65536.0D * Math.PI * 2.0D);
            float radius = (1.5F + (float) ((h2 & 0xFFFF) / 65536.0D * 9.5D)) * spread;
            float x = trace.x() + (float) Math.cos(angle) * radius;
            float z = trace.z() + (float) Math.sin(angle) * radius;
            float w = 1.0F + (h3 & 1);
            float d = 1.0F + ((h3 >>> 1) & 1);
            addPatch(out, x, z, w, d, height, color);
        }
    }

    /**
     * 破城火焰：城中心一簇 5 处，每处两片<b>竖着</b>的四边形（沿 X、沿 Z 各一片，交叉成十字）。
     *
     * <p>原来是平贴地面的小方块：站在地面平视时它几乎是侧着的一条线，投影到屏幕上只有零像素
     * （Item 104 / G170 的实测现象）。竖起来以后任何水平朝向都看得到 1.5~2.5 格宽 × 2 格高的面。
     * 面剔除在 {@code WarArtLayer.drawGeometry} 里本来就关掉了，所以两片都双面可见、不用再翻一遍。</p>
     */
    private static void flames(Builder out, Trace trace, int alpha, TerritoryClaim.Height height) {
        long seed = trace.seq() * 0x9E3779B97F4A7C15L ^ 0x5DEECE66DL;
        for (int i = 0; i < 5; i++) {
            long h = hash(seed, i + 512);
            float dx = (h & 3) - 1.5F;
            float dz = ((h >>> 2) & 3) - 1.5F;
            int argb = (i & 1) == 0 ? FLAME_COLOR_ARGB : FLAME_HOT_COLOR_ARGB;
            int color = TerritoryClaim.packColor(argb, alpha);
            float w = 1.5F + ((h >>> 4) & 1);
            addFlame(out, trace.x() + dx, trace.z() + dz, w, height, color);
        }
    }

    /** 一处火苗：从地面（+{@link #BLOOD_LIFT}）竖到 +{@link #FLAME_HEIGHT}，两片十字交叉。 */
    private static void addFlame(Builder out, float cx, float cz, float width,
                                 TerritoryClaim.Height height, int color) {
        float half = width * 0.5F;
        float base = surface(height, cx, cz) + BLOOD_LIFT;
        float top = base + FLAME_HEIGHT;
        out.quad(
                out.vertex(cx - half, base, cz, color),
                out.vertex(cx + half, base, cz, color),
                out.vertex(cx + half, top, cz, color),
                out.vertex(cx - half, top, cz, color));
        out.quad(
                out.vertex(cx, base, cz - half, color),
                out.vertex(cx, base, cz + half, color),
                out.vertex(cx, top, cz + half, color),
                out.vertex(cx, top, cz - half, color));
    }

    private static void addPatch(Builder out, float cx, float cz, float width, float depth,
                                 TerritoryClaim.Height height, int color) {
        float x0 = cx - width * 0.5F;
        float x1 = cx + width * 0.5F;
        float z0 = cz - depth * 0.5F;
        float z1 = cz + depth * 0.5F;
        float y00 = surface(height, x0, z0) + BLOOD_LIFT;
        float y10 = surface(height, x1, z0) + BLOOD_LIFT;
        float y11 = surface(height, x1, z1) + BLOOD_LIFT;
        float y01 = surface(height, x0, z1) + BLOOD_LIFT;
        out.quad(
                out.vertex(x0, y00, z0, color),
                out.vertex(x1, y10, z0, color),
                out.vertex(x1, y11, z1, color),
                out.vertex(x0, y01, z1, color));
    }

    // ------------------------------------------------------------------ 行军虚线

    /** 所有行军军队的虚线几何；没有行军中军队时返回空。 */
    public static FarGeometry marchLines(List<March> lines, TerritoryClaim.Height height) {
        if (lines == null || lines.isEmpty() || height == null) {
            return empty();
        }
        Builder out = new Builder(lines.size() * 64);
        for (March line : lines) {
            addDashedLine(out, line, height);
        }
        return out.toGeometry();
    }

    private static void addDashedLine(Builder out, March line, TerritoryClaim.Height height) {
        double dx = line.toX() - line.fromX();
        double dz = line.toZ() - line.fromZ();
        double length = Math.sqrt(dx * dx + dz * dz);
        if (length < 1.0E-4D) {
            return;
        }
        double ux = dx / length;
        double uz = dz / length;
        // 全部以方块为单位（见 MARCH_DASH 注释），不随 TerritoryClaim.CELL 变。
        double dash = MARCH_DASH;
        double gap = MARCH_GAP;
        double step = dash + gap;
        int color = TerritoryClaim.packColor(line.colorArgb(), MARCH_ALPHA);
        float half = MARCH_WIDTH * 0.5F;
        // 法线（垂直于行军方向），用来给线加宽度
        double nx = -uz;
        double nz = ux;

        for (double start = 0.0D; start < length; start += step) {
            double end = Math.min(length, start + dash);
            addDashSegment(out, line.fromX(), line.fromZ(), ux, uz, nx, nz, half, start, end, color, height);
        }
    }

    private static void addDashSegment(Builder out, double ox, double oz, double ux, double uz,
                                       double nx, double nz, float half, double start, double end,
                                       int color, TerritoryClaim.Height height) {
        // 实段再切成 MARCH_STEP 长的小块，每块两端各采一次高度，跟着地形起伏
        double previous = start;
        while (previous < end) {
            double next = Math.min(end, previous + MARCH_STEP);
            float ax = (float) (ox + ux * previous);
            float az = (float) (oz + uz * previous);
            float bx = (float) (ox + ux * next);
            float bz = (float) (oz + uz * next);
            float ay = surface(height, ax, az) + MARCH_LIFT;
            float by = surface(height, bx, bz) + MARCH_LIFT;
            out.quad(
                    out.vertex(ax - (float) nx * half, ay, az - (float) nz * half, color),
                    out.vertex(bx - (float) nx * half, by, bz - (float) nz * half, color),
                    out.vertex(bx + (float) nx * half, by, bz + (float) nz * half, color),
                    out.vertex(ax + (float) nx * half, ay, az + (float) nz * half, color));
            previous = next;
        }
    }

    // ------------------------------------------------------------------ 工具

    private static float surface(TerritoryClaim.Height height, float x, float z) {
        int y = height.surfaceY(Math.round(x), Math.round(z));
        return y < 0 ? TerritoryClaim.FALLBACK_Y : y;
    }

    private static long hash(long seed, int index) {
        long h = seed + index * 0xC2B2AE3D27D4EB4FL;
        h ^= h >>> 29;
        h *= 0xBF58476D1CE4E5B9L;
        h ^= h >>> 32;
        return h & Long.MAX_VALUE;
    }

    private static FarGeometry empty() {
        return new FarGeometry(new float[0], new int[0], new int[0]);
    }

    /** 和 {@link TerritoryClaim} 里同款的自增长顶点攒法。 */
    private static final class Builder {
        private float[] positions;
        private int[] colors;
        private int[] quadVerts;
        private int vertices;
        private int quads;

        Builder(int quadHint) {
            int vertexHint = Math.max(1024, quadHint * 4);
            this.positions = new float[vertexHint * 3];
            this.colors = new int[vertexHint];
            this.quadVerts = new int[Math.max(1024, quadHint) * 4];
        }

        int vertex(float x, float y, float z, int color) {
            if ((this.vertices + 1) * 3 > this.positions.length) {
                this.positions = java.util.Arrays.copyOf(this.positions, this.positions.length * 2);
                this.colors = java.util.Arrays.copyOf(this.colors, this.colors.length * 2);
            }
            this.positions[this.vertices * 3] = x;
            this.positions[this.vertices * 3 + 1] = y;
            this.positions[this.vertices * 3 + 2] = z;
            this.colors[this.vertices] = color;
            return this.vertices++;
        }

        void quad(int a, int b, int c, int d) {
            if ((this.quads + 1) * 4 > this.quadVerts.length) {
                this.quadVerts = java.util.Arrays.copyOf(this.quadVerts, this.quadVerts.length * 2);
            }
            this.quadVerts[this.quads * 4] = a;
            this.quadVerts[this.quads * 4 + 1] = b;
            this.quadVerts[this.quads * 4 + 2] = c;
            this.quadVerts[this.quads * 4 + 3] = d;
            this.quads++;
        }

        FarGeometry toGeometry() {
            return new FarGeometry(
                    java.util.Arrays.copyOf(this.positions, this.vertices * 3),
                    java.util.Arrays.copyOf(this.colors, this.vertices),
                    java.util.Arrays.copyOf(this.quadVerts, this.quads * 4));
        }
    }
}
