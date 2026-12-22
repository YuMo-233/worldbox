package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.SandboxParams;

/**
 * 世界域边缘瀑布的粒子层（Item 425/426）：海洋边缘翻腾白沫 crest / 落点水花 splash /
 * 水雾 mist / 丝状水束 streak 四类。
 *
 * <p>纯 Java、不引用任何 {@code net.minecraft} 类型，GameTest 与单测里能直接软件比对。</p>
 *
 * <p>粒子池有硬上限 {@link #MAX_PARTICLES}：所有数组一次性按上限分配，永不增长；
 * 超出上限复用最老的粒子（生成序号最小者），不新建。每帧发射预算是写死常量
 * （splash 6 + mist 8 + streak 8 + crest 4，合计 26），不随帧率或粒子数动态放大。</p>
 *
 * <p>透明度衰减沿用 Item 425 水幕口径：{@link WaterfallCurtain#alphaAtDrop(float)}
 * 按归一化落差 t 线性衰减（幕顶最实、坠底最透）。每个粒子按自己当前落差取曲线值，
 * 再乘类型基础值与生命淡入淡出系数 —— 越往下越透明。</p>
 */
public final class WaterfallParticles {

    /** 粒子池硬上限（个）：数组按此尺寸一次分配，永不增长；超出上限复用最老粒子。 */
    public static final int MAX_PARTICLES = 2000;

    /** 四类粒子：海洋边缘翻腾白沫 / 落点水花 / 水雾 / 丝状水束。 */
    public static final byte TYPE_SPLASH = 0;
    public static final byte TYPE_MIST = 1;
    public static final byte TYPE_STREAK = 2;
    public static final byte TYPE_CREST = 3;
    /** 多层翻滚水幕块（Item 426 返工）：像风滚草一样翻滚的立体水团，五层错开叠出瀑布体积。 */
    public static final byte TYPE_SHEET = 4;

    /** 每帧发射预算（写死常量）：四类合计每帧最多 26 个，不动态放大。 */
    public static final int EMIT_SPLASH_PER_FRAME = 6;
    public static final int EMIT_MIST_PER_FRAME = 8;
    public static final int EMIT_STREAK_PER_FRAME = 8;
    public static final int EMIT_CREST_PER_FRAME = 4;

    /** 多层翻滚水幕块：层数 / 每秒发射数（按 dt 累积，帧率高低不改变密度）/ 每层各自的下坠速度（格/秒）。 */
    public static final int SHEET_LAYERS = 5;
    public static final float SHEET_RATE_PER_SEC = 90.0f;
    private static final float[] SHEET_SPEED = new float[] {16.0f, 18.0f, 20.0f, 22.0f, 24.0f};

    /** 水花 / 白沫 / 水束的重力加速度（格/秒²）。 */
    private static final float GRAVITY = 14.0f;

    /** 类型基础透明度乘数（与 425 曲线值相乘后再截断到 [0,1]）：白沫最亮、水花亮、水雾轻、水束中等。 */
    private static final float BASE_SPLASH = 3.5f;
    private static final float BASE_MIST = 2.2f;
    private static final float BASE_STREAK = 1.2f;
    private static final float BASE_CREST = 4.0f;

    /** 粒子尺寸（格）：白沫小圆点、水花稍大圆点、水雾大面积薄雾、水束细而长。实际尺寸再乘每粒子随机缩放。 */
    private static final float SPLASH_SIZE = 0.75f;
    private static final float MIST_W = 6.5f;
    private static final float MIST_H = 4.5f;
    private static final float STREAK_W = 0.3f;
    private static final float STREAK_H = 2.6f;
    private static final float CREST_SIZE = 0.6f;
    /** 水幕块尺寸（格）：比水雾更立体的翻转水团，再乘每粒子随机缩放 0.7~1.4。 */
    private static final float SHEET_W = 5.4f;
    private static final float SHEET_H = 8.2f;
    private static final float BASE_SHEET = 0.85f;
    /** 镜头附近 u 窗半宽（格）：水幕块只在这段窗口里发射，把粒子预算花在看得见的那截幕面。 */
    private static final float SHEET_WINDOW = 90.0f;

    private final byte[] type = new byte[MAX_PARTICLES];
    private final float[] px = new float[MAX_PARTICLES];
    private final float[] py = new float[MAX_PARTICLES];
    private final float[] pz = new float[MAX_PARTICLES];
    private final float[] vx = new float[MAX_PARTICLES];
    private final float[] vy = new float[MAX_PARTICLES];
    private final float[] vz = new float[MAX_PARTICLES];
    private final float[] life = new float[MAX_PARTICLES];
    private final float[] maxLife = new float[MAX_PARTICLES];
    private final float[] alphaBase = new float[MAX_PARTICLES];
    private final float[] scale = new float[MAX_PARTICLES];
    /** 水幕块的翻滚角（弧度）与角速度；层号用于相位错开。 */
    private final float[] angle = new float[MAX_PARTICLES];
    private final float[] spin = new float[MAX_PARTICLES];
    private final byte[] layer = new byte[MAX_PARTICLES];
    /** 片元着色器用的种子：整数部分是类型、小数部分是每粒子随机值。 */
    private final float[] seed = new float[MAX_PARTICLES];
    /** 生成序号：池满时按它挑最老的粒子复用。 */
    private final int[] stamps = new int[MAX_PARTICLES];
    private final boolean[] active = new boolean[MAX_PARTICLES];

    private int activeCount;
    private int nextStamp = 1;
    private int cursor;
    private long rngState;

    private float topY;
    private float landingY;
    private float lo;
    private float hi;

    /** 镜头位置与水平朝向（渲染器每帧喂）：水幕块只在镜头正对的边、镜头附近的 u 窗内发射。 */
    private float camX, camZ, camFx, camFz;
    private boolean hasCam;
    private float sheetAccum;

    /** 换世界 / 换尺寸时调：重算幕顶 / 落点高度与世界域边界，并清空粒子池。 */
    public void configure(int seaLevel, int boardSize) {
        this.topY = WaterfallCurtain.topY(seaLevel);
        this.landingY = topY - WaterfallCurtain.DROP_DEPTH;
        this.lo = SandboxParams.worldMinBlock(boardSize);
        this.hi = SandboxParams.worldMaxBlock(boardSize);
        java.util.Arrays.fill(active, false);
        activeCount = 0;
        nextStamp = 1;
        cursor = 0;
        rngState = 0x5EED1234L;
        hasCam = false;
        sheetAccum = 0.0f;
    }

    /** 池容量（恒等于硬上限，永不增长 —— 单测钉住这条）。 */
    public int capacity() {
        return MAX_PARTICLES;
    }

    /** 推进一帧：先积分、消亡，再按预算发射补位 —— 死亡空出的槽位同帧即被新粒子填上，
     *  池满时复用最老粒子。dt 截断到 [0, 0.1] 秒。 */
    public void update(float dt) {
        if (dt <= 0.0f) {
            return;
        }
        if (dt > 0.1f) {
            dt = 0.1f;
        }
        for (int i = 0; i < MAX_PARTICLES; i++) {
            if (!active[i]) {
                continue;
            }
            byte t = type[i];
            if (t == TYPE_SPLASH || t == TYPE_CREST) {
                vy[i] -= GRAVITY * dt;
            }
            px[i] += vx[i] * dt;
            py[i] += vy[i] * dt;
            pz[i] += vz[i] * dt;
            life[i] -= dt;
            if (t == TYPE_SHEET) {
                angle[i] += spin[i] * dt; // 翻滚：像风滚草一样边落边转
            }
            boolean dead = life[i] <= 0.0f;
            if (!dead && t == TYPE_SPLASH && py[i] <= landingY - 0.5f) {
                dead = true; // 水花落回落点以下：入水消亡
            }
            if (!dead && t == TYPE_CREST && py[i] <= topY - 30.0f) {
                dead = true; // 白沫在幕面上半段耗散：碰不到落点，提前消亡
            }
            if (!dead && t == TYPE_STREAK && py[i] <= landingY) {
                dead = true; // 水束落到落点：消亡
            }
            if (!dead && t == TYPE_SHEET && py[i] <= landingY + 0.3f) {
                dead = true; // 水幕块砸到落点：化入水花
            }
            if (dead) {
                active[i] = false;
                activeCount--;
            }
        }
        emit(dt);
    }

    // ---- 发射 ----

    private void emit(float dt) {
        for (int k = 0; k < EMIT_SPLASH_PER_FRAME; k++) {
            spawnSplash();
        }
        for (int k = 0; k < EMIT_MIST_PER_FRAME; k++) {
            spawnMist();
        }
        for (int k = 0; k < EMIT_STREAK_PER_FRAME; k++) {
            spawnStreak();
        }
        for (int k = 0; k < EMIT_CREST_PER_FRAME; k++) {
            spawnCrest();
        }
        // Item 426 返工：多层翻滚水幕块按 dt 累积发射 —— 每秒固定 SHEET_RATE_PER_SEC 个，
        // 帧率高低不改变稳态密度（旧四类按帧发，60fps 打满池子后会把水幕块挤掉）。
        sheetAccum += SHEET_RATE_PER_SEC * dt;
        int nSheet = 0;
        while (sheetAccum >= 1.0f && nSheet < 16) {
            spawnSheet();
            sheetAccum -= 1.0f;
            nSheet++;
        }
        if (sheetAccum > 16.0f) {
            sheetAccum = 0.0f;
        }
    }

    /**
     * 海洋边缘翻腾白沫：贴着肩口弧面（海面翻过边缘的翻腾段）生成，向上向外抛出，
     * 重力拉着一边下落一边在幕面上半段耗散 —— 「水从海面翻过边缘砸下来」的第一现场。
     */
    private void spawnCrest() {
        int edge = rndInt(4);
        float u = lo + rnd() * (hi - lo);
        float o = 1.5f + rnd() * 9.5f;
        float d = shoulderDropAt(o);
        float[] p = WaterfallCurtain.position(edge, lo, hi, u, o);
        float[] n = WaterfallCurtain.edgeOutward(edge);
        float[] tg = WaterfallCurtain.edgeTangent(edge);
        float outward = 1.0f + rnd() * 2.0f;
        float lateral = (rnd() - 0.5f) * 2.5f;
        activate(slot(), TYPE_CREST,
                p[0] + tg[0] * lateral, topY - d + 0.3f, p[1] + tg[1] * lateral,
                n[0] * outward + tg[0] * lateral, 1.5f + rnd() * 2.5f, n[1] * outward + tg[1] * lateral,
                0.55f + rnd() * 0.7f, BASE_CREST, 0.6f + rnd() * 0.7f);
    }

    /** 落点水花：在四条边的落点线上向上溅起，重力拉回落点以下消亡。 */
    private void spawnSplash() {
        int edge = rndInt(4);
        float u = lo + rnd() * (hi - lo);
        float[] p = WaterfallCurtain.position(edge, lo, hi, u, WaterfallCurtain.SHOULDER_RADIUS);
        float[] n = WaterfallCurtain.edgeOutward(edge);
        float[] tg = WaterfallCurtain.edgeTangent(edge);
        float outward = 0.8f + rnd() * 1.4f;
        float lateral = (rnd() - 0.5f) * 3.0f;
        activate(slot(), TYPE_SPLASH,
                p[0], landingY + 0.3f, p[1],
                n[0] * outward + tg[0] * lateral, 8.0f + rnd() * 5.0f, n[1] * outward + tg[1] * lateral,
                0.9f + rnd() * 0.8f, BASE_SPLASH, 0.7f + rnd() * 0.6f);
    }

    /**
     * 水雾两区：约四成从海洋边缘的肩口升起（边缘雾气，缓慢外飘上腾），
     * 其余在落点附近弥漫，越靠近落点越浓 —— 离落点线的水平距离按指数分布抽样，
     * 距离越小概率越大；缓慢上飘外扩，寿命长、面积极大、透明度低。
     */
    private void spawnMist() {
        int edge = rndInt(4);
        float u = lo + rnd() * (hi - lo);
        float[] n = WaterfallCurtain.edgeOutward(edge);
        float[] tg = WaterfallCurtain.edgeTangent(edge);
        if (rnd() < 0.4f) {
            // 边缘雾气：贴着肩口弧面升起，往外飘。
            float o = 1.0f + rnd() * 10.0f;
            float d = shoulderDropAt(o);
            float[] p = WaterfallCurtain.position(edge, lo, hi, u, o);
            float lateral = (rnd() - 0.5f) * 4.0f;
            float outward = 0.25f + rnd() * 0.5f;
            activate(slot(), TYPE_MIST,
                    p[0] + tg[0] * lateral, topY - d + 0.5f + rnd() * 2.0f, p[1] + tg[1] * lateral,
                    n[0] * outward, 0.5f + rnd() * 0.8f, n[1] * outward,
                    2.5f + rnd() * 2.5f, BASE_MIST, 0.8f + rnd() * 1.4f);
            return;
        }
        float off = Math.min(12.0f, (float) (-Math.log(1.0 - rnd() * 0.98) * 2.5));
        float[] p = WaterfallCurtain.position(edge, lo, hi, u, WaterfallCurtain.SHOULDER_RADIUS + off * 0.6f);
        float lateral = (rnd() - 0.5f) * 6.0f;
        float outward = 0.1f + rnd() * 0.3f;
        activate(slot(), TYPE_MIST,
                p[0] + tg[0] * lateral, landingY + 0.5f + rnd() * 7.0f, p[1] + tg[1] * lateral,
                n[0] * outward, 0.25f + rnd() * 0.55f, n[1] * outward,
                3.0f + rnd() * 3.0f, BASE_MIST, 0.8f + rnd() * 1.4f);
    }

    /** 丝状水束：下落过程中贴着幕面的细长水丝，匀速下坠，落到落点消亡。 */
    private void spawnStreak() {
        int edge = rndInt(4);
        float u = lo + rnd() * (hi - lo);
        float d0 = WaterfallCurtain.SHOULDER_RADIUS
                + rnd() * (WaterfallCurtain.DROP_DEPTH - WaterfallCurtain.SHOULDER_RADIUS - 6.0f);
        float[] p = WaterfallCurtain.position(edge, lo, hi, u, WaterfallCurtain.SHOULDER_RADIUS * 0.97f);
        float[] n = WaterfallCurtain.edgeOutward(edge);
        float outward = 0.15f + rnd() * 0.2f;
        activate(slot(), TYPE_STREAK,
                p[0], topY - d0, p[1],
                n[0] * outward, -(12.0f + rnd() * 8.0f), n[1] * outward,
                1.2f + rnd() * 1.8f, BASE_STREAK, 0.7f + rnd() * 0.9f);
    }

    /** 肩口弧面上、外扩 o 处的竖直落差：四分之一圆弧 o = R·sinθ、d = R·(1-cosθ) 的反解。 */
    /** 渲染器每帧喂镜头位置与水平朝向（单位向量）：水幕块据此选正对镜头的边与 u 窗。 */
    public void setCamera(float x, float z, float fx, float fz) {
        this.camX = x;
        this.camZ = z;
        this.camFx = fx;
        this.camFz = fz;
        this.hasCam = true;
    }

    /** 镜头正对哪条边：外法线点乘镜头朝向最大者；镜头朝下 / 朝后时返回 -1（退回全边均匀）。 */
    private int frontEdge() {
        float n0 = -camFz; // 北边（-z）
        float n1 = camFz;  // 南边（+z）
        float n2 = -camFx; // 西边（-x）
        float n3 = camFx;  // 东边（+x）
        float best = n0;
        int edge = 0;
        if (n1 > best) { best = n1; edge = 1; }
        if (n2 > best) { best = n2; edge = 2; }
        if (n3 > best) { best = n3; edge = 3; }
        return best > 0.05f ? edge : -1;
    }

    /**
     * 多层翻滚水幕块（Item 426 返工的核心）：像风滚草一样在屏幕里翻滚的大块水团。
     * 五层各自一条下坠速度（16~24 格/秒）、各自翻滚方向与相位（层号奇偶反向、速度随层号加大），
     * 沿肩口外扩 11.5~20 格错开排成有厚度的幕面体积；在镜头正对的边、镜头附近的 u 窗里发射。
     */
    private void spawnSheet() {
        int L = rndInt(SHEET_LAYERS);
        int edge = rndInt(4);
        float u = lo + rnd() * (hi - lo);
        if (hasCam) {
            int fe = frontEdge();
            if (fe >= 0) {
                edge = fe;
                float center = (fe <= 1) ? camX : camZ;
                center = Math.max(lo + 4.0f, Math.min(hi - 4.0f, center));
                float g = (rnd() + rnd() + rnd() - 1.5f) * 2.0f; // 近似三角分布，约 ±90 格
                u = Math.max(lo, Math.min(hi, center + g * SHEET_WINDOW * 0.5f));
            }
        }
        float o = WaterfallCurtain.SHOULDER_RADIUS - 0.5f + L * 1.75f + rnd() * 1.1f;
        float d0 = WaterfallCurtain.SHOULDER_RADIUS + rnd() * 2.5f;
        float[] p = WaterfallCurtain.position(edge, lo, hi, u, o);
        float[] n = WaterfallCurtain.edgeOutward(edge);
        float[] tg = WaterfallCurtain.edgeTangent(edge);
        float speed = SHEET_SPEED[L] * (0.92f + rnd() * 0.16f);
        float lateral = (rnd() - 0.5f) * 1.2f;
        float outward = 0.25f + rnd() * 0.75f;
        float lifeSec = (WaterfallCurtain.DROP_DEPTH - d0) / speed;
        float dir = (L % 2 == 0) ? 1.0f : -1.0f;
        int i = slot();
        activate(i, TYPE_SHEET,
                p[0] + tg[0] * lateral, topY - d0, p[1] + tg[1] * lateral,
                n[0] * outward + tg[0] * lateral * 0.5f, -speed, n[1] * outward + tg[1] * lateral * 0.5f,
                lifeSec, BASE_SHEET, 0.7f + rnd() * 0.7f);
        layer[i] = (byte) L;
        angle[i] = rnd() * 6.2831853f;
        spin[i] = dir * (0.55f + 0.22f * L + rnd() * 0.35f);
    }

    private static float shoulderDropAt(float o) {
        float r = WaterfallCurtain.SHOULDER_RADIUS;
        float c = (float) Math.sqrt(Math.max(0.0, 1.0 - (o / r) * (o / r)));
        return r * (1.0f - c);
    }

    /**
     * 取一个槽位：优先取空槽（游标扫描）；池满时复用最老的粒子（生成序号最小者），不新建。
     */
    private int slot() {
        for (int k = 0; k < MAX_PARTICLES; k++) {
            int i = cursor + k;
            if (i >= MAX_PARTICLES) {
                i -= MAX_PARTICLES;
            }
            if (!active[i]) {
                cursor = (i + 1) % MAX_PARTICLES;
                return i;
            }
        }
        int oldest = 0;
        for (int i = 1; i < MAX_PARTICLES; i++) {
            if (stamps[i] < stamps[oldest]) {
                oldest = i;
            }
        }
        return oldest;
    }

    private void activate(int i, byte t, float x, float y, float z,
            float svx, float svy, float svz, float lifeSec, float base, float scl) {
        boolean wasActive = active[i];
        active[i] = true;
        type[i] = t;
        px[i] = x;
        py[i] = y;
        pz[i] = z;
        vx[i] = svx;
        vy[i] = svy;
        vz[i] = svz;
        this.life[i] = lifeSec;
        maxLife[i] = lifeSec;
        alphaBase[i] = base;
        scale[i] = scl;
        seed[i] = t + 0.05f + rnd() * 0.9f;
        stamps[i] = nextStamp++;
        if (!wasActive) {
            activeCount++;
        }
    }

    // ---- 渲染器读取口 ----

    public int activeCount() {
        return activeCount;
    }

    public int countOfType(byte t) {
        int n = 0;
        for (int i = 0; i < MAX_PARTICLES; i++) {
            if (active[i] && type[i] == t) {
                n++;
            }
        }
        return n;
    }

    public boolean activeAt(int i) {
        return active[i];
    }

    public byte typeAt(int i) {
        return type[i];
    }

    public float xAt(int i) {
        return px[i];
    }

    public float yAt(int i) {
        return py[i];
    }

    public float zAt(int i) {
        return pz[i];
    }

    public float seedAt(int i) {
        return seed[i];
    }

    public int stampAt(int i) {
        return stamps[i];
    }

    /** 水幕块的屏幕内翻滚角（弧度）。 */
    public float angleAt(int i) {
        return angle[i];
    }

    /** 水幕块的翻滚角速度（弧度/秒）。 */
    public float spinAt(int i) {
        return spin[i];
    }

    /** 水幕块所在层（0..SHEET_LAYERS-1）；非水幕块为 0。 */
    public int layerAt(int i) {
        return layer[i];
    }

    public float sizeWAt(int i) {
        if (type[i] == TYPE_SPLASH) {
            return SPLASH_SIZE * scale[i];
        }
        if (type[i] == TYPE_MIST) {
            return MIST_W * scale[i];
        }
        if (type[i] == TYPE_CREST) {
            return CREST_SIZE * scale[i];
        }
        if (type[i] == TYPE_SHEET) {
            return SHEET_W * scale[i];
        }
        return STREAK_W * scale[i];
    }

    public float sizeHAt(int i) {
        if (type[i] == TYPE_SPLASH) {
            return SPLASH_SIZE * scale[i];
        }
        if (type[i] == TYPE_MIST) {
            return MIST_H * scale[i];
        }
        if (type[i] == TYPE_CREST) {
            return CREST_SIZE * scale[i];
        }
        if (type[i] == TYPE_SHEET) {
            return SHEET_H * scale[i];
        }
        return STREAK_H * scale[i];
    }

    /**
     * 粒子当前透明度 [0,1]：425 曲线值（按粒子当前落差取）× 类型基础值 × 生命淡入淡出。
     * 越往下（落差越大）曲线值越小 —— 越往下越透明。
     */
    public float alphaAt(int i) {
        float curve = curveAlphaForY(py[i]) / 255.0f;
        float lifeFrac = life[i] / maxLife[i];
        float ageFrac = 1.0f - lifeFrac;
        float fade = Math.min(1.0f, ageFrac / 0.15f) * Math.min(1.0f, lifeFrac / 0.4f);
        return Math.max(0.0f, Math.min(1.0f, curve * alphaBase[i] * fade));
    }

    /** 425 衰减曲线在高度 y 处的取值（0~255）：t = (幕顶 - y) / 坠落深度，截断到 [0,1]。 */
    public float curveAlphaForY(float y) {
        float t = (topY - y) / WaterfallCurtain.DROP_DEPTH;
        t = Math.max(0.0f, Math.min(1.0f, t));
        return WaterfallCurtain.alphaAtDrop(t);
    }

    /** 幕顶高度（与海面同高）。 */
    public float topY() {
        return topY;
    }

    /** 落点高度：水幕坠底，水花 / 水雾从这里溅起。 */
    public float landingY() {
        return landingY;
    }

    // ---- 确定性伪随机（splitmix64 变体，同种子必同序列，单测钉住） ----

    private float rnd() {
        rngState += 0x9E3779B97F4A7C15L;
        long z = rngState;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        z = z ^ (z >>> 31);
        return ((z >>> 11) & 0x3FFFFFFFL) * (1.0f / 0x3FFFFFFFL);
    }

    private int rndInt(int n) {
        int v = (int) (rnd() * n);
        return v < 0 ? 0 : (v >= n ? n - 1 : v);
    }
}
