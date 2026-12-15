package com.yumo233.worldbox.client.pixel;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

import net.minecraft.client.renderer.ShaderInstance;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import com.yumo233.worldbox.far.VoxelBaseColors;
import com.yumo233.worldbox.far.VoxelFarColors;
import com.yumo233.worldbox.far.VoxelSurfaceOverride;
import com.yumo233.worldbox.sandbox.TerrainPalette;

/**
 * 沙盘远景层像素风的「规则表 + 参数注入」。
 *
 * <p>像素观感来自三件事，和 Ink Studio 的 {@code PixelLook} 完全一致：
 * 低分辨率画（见 {@link SandboxPixelRenderer}）、调色板量化、4x4 有序抖动。
 * 这里只管后两件事的参数，以及「我们的地形色号落到调色板第几槽」。</p>
 *
 * <p><b>算法出处</b>：{@code github.com/siliconjungle/shapeshift-labs-ink-studio}
 * 的 {@code src/pixel-look.js} → {@code PixelLook.toneIndex(prepared, r, g, b, x, y)}（MIT）。
 * 我们的 GLSL 版在 {@code assets/worldbox/shaders/core/sandbox_post.fsh}，语义逐行对得上：
 * 亮度重映射 → 色阶（stops）查找 → bayer 阈值比较 → 落进相邻两档之一。
 * 唯一的改造是「色阶查找的输入」——Ink 传的是灯的亮度，我们传的是顶点色相对基色的明暗系数，
 * 因为拾色管线只把颜色交给我们，光已经被烘进顶点色了。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class SandboxPixelLook {
    /** 选中的那套调色板（Ink Studio {@code PALETTES} 里的名字）。 */
    public static final String PALETTE_NAME = "Moss";

    /**
     * {@link TerrainPalette} 色号 → 调色板槽位。全工程只有这一处对应关系。
     *
     * <p>按最近色（RGB 欧氏距离）选：沙滩→4（米白）、草地→3（亮绿）、森林→2（中绿）、
     * 岩石→3（Moss 里没有灰，只能挑最不刺眼的绿）、雪→4（米白）。
     * 海床是唯一一处手调：最近色是 2，但压到 1（几乎黑）——海水本来就该是全图最深的一层，
     * 和森林同色会让海和陆地糊在一起。岩石只占四边形不到 2%，绿一点不影响读图。</p>
     */
    public static final int[] TERRAIN_SLOTS = {1, 4, 3, 2, 3, 4, 0};

    /**
     * 每类地形允许抖动到的槽位窗口（闭区间），下标同 {@link #TERRAIN_SLOTS}。
     *
     * <p>Moss 一共 8 色，能用的只有 0..4 这五个绿阶，6 类地形塞不进去，所以窗口按「抖起来不能串色」定：</p>
     * <ul>
     *   <li>沙滩、雪 → 钉死在 4（米白）。它们往下抖一格是 3（亮绿），海滩上撒一层绿点没法看。</li>
     *   <li>草地、岩石 → 2..3：平地面就在这两格之间抖成棋盘格。</li>
     *   <li>森林 → 1..2，海床 → 0..1：都是压暗的一对。</li>
     * </ul>
     * <p>代价：沙滩和雪在 Moss 里同色（都是米白）。要分开得自建一套调色板，见报告的「这条路的边界」。</p>
     */
    public static final int[] TERRAIN_SLOT_LO = {0, 4, 2, 1, 2, 4, 0};
    public static final int[] TERRAIN_SLOT_HI = {1, 4, 3, 2, 3, 4, 0};

    /** 可用槽位上限：Moss 的 5..7 是红色点缀，用在沙盘上会把亮沙抖成暗红，所以只用 0..4。 */
    public static final int RAMP_MAX = 4;

    /**
     * 受光系数 → 色阶 的归一化窗口。
     *
     * <p>下限就是 {@code FarTerrainMap.shadeNodes} 里那个 {@code 0.62}（背光面的系数），
     * 上限<b>不是</b>那边的 {@code 1.10}，是标定出来的 {@code 1.61}：</p>
     *
     * <p>沙盘远景网格是方块化高度场，绝大多数面是朝上的平顶，`顶点色 = 基色 × 受光系数` 里的
     * 系数恒为 {@code 0.62 + 0.48 × 0.797 ≈ 1.0026}。如果拿 1.10 当上限，这个 1.0026 会被归一化成
     * shade≈0.80 → value≈0.75，正好落在色阶中段和上段的分界（0.5）上，于是平地面在
     * 「亮绿 / 米白」之间来回抖 —— 整屏发白发亮，坡度信息也被吃掉了。</p>
     *
     * <p>把上限放到 1.61，同一个 1.0026 变成 value≈0.2518、share≈0.5036，正好落在
     * <b>下段的中点</b>：4×4 bayer 里 8 格抖到 {@code 槽-1}、8 格抖到 {@code 槽}，
     * 既得到 G22 要的棋盘格，又不越界到相邻地形色。背光到 0.62 的面 value=0（纯暗档），
     * 受光最强的 1.10 面 value≈0.38（几乎全亮档），坡度仍旧分得开。</p>
     */
    public static final float SHADE_MIN = 0.62f;
    public static final float SHADE_MAX = 1.61f;

    /**
     * 色阶（Ink Studio 的 {@code stops}），原样照抄 {@code PAL_HEX} 旁边那份数据：0 / 0.5 / 1。
     *
     * <p>{@code toneIndex} 里那个 {@code while} 循环 + {@code share >= threshold} 是<b>有序抖动的比例混合</b>：
     * value 落在哪一段就在那一段两端之间按 {@code share} 的比例抖。所以值落在段中间（share≈0.5）时
     * 得到一半一半的棋盘格，落在段两端时才是纯色 —— 我们不需要为了让「平地面」落成纯色去挪中枢，
     * 恰好相反：平地面落在段中间才有 G22 要的抖动纹理。</p>
     */
    public static final float[] LADDER = {0.0f, 0.5f, 1.0f};

    /** 地形色号的名字，只用于日志（{@link TerrainPalette} 没给名字表，不想为日志改它）。 */
    public static final String[] TERRAIN_NAMES = {"SEABED", "SAND", "GRASS", "FOREST", "ROCK", "SNOW", "WATER"};

    /** 着色器里地形色数组的定长。 */
    public static final int MAX_TERRAIN = 7;
    /** 着色器里调色板色数组的定长。 */
    public static final int MAX_TONE = 8;
    /** 附着在基色表末尾的覆盖色档数（焦黑 / 病斑，见 {@link VoxelSurfaceOverride}）。 */
    private static final int OVERRIDE_BASES = 2;
    /** 着色器分类基色总数 = 地形 6 + 海面 1 + 覆盖色 2。 */
    public static final int BASE_COUNT = MAX_TERRAIN + OVERRIDE_BASES;

    private SandboxPixelLook() {
    }

    /** 读文件 + 选板 + 自检，返回要用的那份数据。日志里把打分过程全打出来，报告可以直接抄。 */
    public static SandboxPaletteData loadAndVerify(ResourceProvider provider) throws IOException {
        SandboxPaletteData data = SandboxPaletteData.load(provider);
        List<SandboxPaletteData.Palette> all = data.palettes();
        for (SandboxPaletteData.Palette palette : all) {
            log("调色板 {} 共 {} 色，地形配色距离和 {}", palette.name(), palette.colors().length,
                    String.format(Locale.ROOT, "%.1f", score(palette)));
        }
        SandboxPaletteData.Palette chosen = data.palette(PALETTE_NAME);
        if (chosen == null) {
            chosen = all.get(0);
            log("没找到调色板 {}，退回 {}", PALETTE_NAME, chosen.name());
        }
        if (chosen.colors().length > MAX_TONE) {
            throw new IOException("调色板超过着色器上限 " + MAX_TONE + " 色：" + chosen.colors().length);
        }
        if (TerrainPalette.COUNT > MAX_TERRAIN) {
            throw new IOException("地形色号超过着色器上限 " + MAX_TERRAIN + "：" + TerrainPalette.COUNT);
        }
        log("选中调色板 {}：{}", chosen.name(), hexList(chosen));
        log("地形槽位 {}", slotList());
        log("槽位窗口 {}", windowList());
        for (int i = 0; i < MAX_TERRAIN; i++) {
            int rgb = pixelRgb(i);
            int nearest = nearestSlot(chosen, rgb);
            log("地形 {} #{} -> 槽 {}（最近槽 {}）{}", TERRAIN_NAMES[i], String.format(Locale.ROOT, "%06X", rgb),
                    TERRAIN_SLOTS[i], nearest, nearest == TERRAIN_SLOTS[i] ? "" : "← 手调的，不是最近色");
        }
        // 自检：拿每个地形的原色跑一遍 toneIndex，看抖动前的落点是否合理（报告里要用）
        for (int i = 0; i < MAX_TERRAIN; i++) {
            int rgb = pixelRgb(i);
            float r = ((rgb >> 16) & 0xFF) / 255.0f;
            float g = ((rgb >> 8) & 0xFF) / 255.0f;
            float b = (rgb & 0xFF) / 255.0f;
            log("toneIndex 自检 {} 原色 -> 槽 {}（阈值中枢 x=0,y=0）", TERRAIN_NAMES[i],
                    toneIndex(data, chosen, r, g, b, 0, 0));
        }
        // 覆盖色（Item 225）落槽自检：焦黑 / 病斑 与原地形各自量化到第几槽、差多远
        logFarPalette(data, chosen, "原地形", com.yumo233.worldbox.far.VoxelBaseColors.rgb(
                com.yumo233.worldbox.far.VoxelBaseColors.GRASS));
        logFarPalette(data, chosen, "烧后", com.yumo233.worldbox.far.VoxelBaseColors.rgb(
                com.yumo233.worldbox.far.VoxelSurfaceOverride.COAL_COLOR));
        logFarPalette(data, chosen, "病后", com.yumo233.worldbox.far.VoxelBaseColors.rgb(
                com.yumo233.worldbox.far.VoxelSurfaceOverride.BLIGHT_COLOR));
        selected = chosen;
        return data;
    }

    /**
     * 打一行 {@code [far-palette]}：某种顶点色量化到 Moss 第几槽、出来是什么 RGB。
     *
     * <p>判据用：把「原地形 / 烧后 / 病后」三条并排看，Δ 小就是色差不够（要调映射），
     * Δ 大而画面上看不到，就是覆盖色没送到客户端（要查下发链）。</p>
     */
    private static void logFarPalette(SandboxPaletteData data, SandboxPaletteData.Palette palette,
                                      String name, int packed) {
        int r = (packed >> 16) & 0xFF;
        int g = (packed >> 8) & 0xFF;
        int b = packed & 0xFF;
        int slot = toneIndex(data, palette, r / 255.0f, g / 255.0f, b / 255.0f, 0, 0);
        int out = palette != null ? palette.color(Math.min(slot, palette.colors().length - 1)) : 0;
        log("[far-palette] {} 方块色={} rgb={},{},{} 量化槽={} 远景rgb={},{},{}", name,
                String.format(Locale.ROOT, "%06X", packed & 0xFFFFFF), r, g, b, slot,
                (out >> 16) & 0xFF, (out >> 8) & 0xFF, out & 0xFF);
    }

    private static SandboxPaletteData.Palette selected;

    /** 上一次 {@link #loadAndVerify} 选中的调色板，给日志和调试用。 */
    public static SandboxPaletteData.Palette selected() {
        return selected;
    }

    /** 把调色板、色阶、槽位表灌进着色器的 uniform。数组长度必须**恰好**等于 JSON 里的 count。 */
    public static void applyUniforms(ShaderInstance shader, SandboxPaletteData data) {
        // 资源重载后着色器会重注册，这里顺手把贴图平均色重算一次（脏了才真算）。
        com.yumo233.worldbox.client.far.BlockAverageColors.ensure();
        SandboxPaletteData.Palette palette = selected != null ? selected : data.palette(PALETTE_NAME);

        float[] toneColors = new float[MAX_TONE * 3];
        for (int i = 0; i < MAX_TONE; i++) {
            int rgb = palette != null ? palette.color(Math.min(i, palette.colors().length - 1)) : 0;
            toneColors[i * 3] = ((rgb >> 16) & 0xFF) / 255.0f;
            toneColors[i * 3 + 1] = ((rgb >> 8) & 0xFF) / 255.0f;
            toneColors[i * 3 + 2] = (rgb & 0xFF) / 255.0f;
        }
        shader.safeGetUniform("ToneColors").set(toneColors);
        shader.safeGetUniform("ToneCount").set(palette != null ? Math.min(palette.colors().length, MAX_TONE) : 0);
        shader.safeGetUniform("ToneCutoff").set(data.cutoff());
        shader.safeGetUniform("ToneAmount").set(data.amount());
        shader.safeGetUniform("StopCount").set(LADDER.length);
        // 阶梯位置用三个标量 uniform：ToneStops[3] 这种小数组实测传不到 GPU（见 .fsh 里的注释）
        shader.safeGetUniform("Stop0").set(LADDER[0]);
        shader.safeGetUniform("Stop1").set(LADDER[1]);
        shader.safeGetUniform("Stop2").set(LADDER[2]);
        shader.safeGetUniform("RampMax").set(RAMP_MAX);
        shader.safeGetUniform("ShadeMin").set(SHADE_MIN);
        shader.safeGetUniform("ShadeMax").set(SHADE_MAX);

        float[] terrainColors = new float[BASE_COUNT * 3];
        float[] terrainSlots = new float[BASE_COUNT];
        float[] slotLo = new float[BASE_COUNT];
        float[] slotHi = new float[BASE_COUNT];
        for (int i = 0; i < MAX_TERRAIN; i++) {
            int rgb = pixelRgb(i);
            terrainColors[i * 3] = ((rgb >> 16) & 0xFF) / 255.0f;
            terrainColors[i * 3 + 1] = ((rgb >> 8) & 0xFF) / 255.0f;
            terrainColors[i * 3 + 2] = (rgb & 0xFF) / 255.0f;
            terrainSlots[i] = TERRAIN_SLOTS[i];
            slotLo[i] = TERRAIN_SLOT_LO[i];
            slotHi[i] = TERRAIN_SLOT_HI[i];
        }
        // 覆盖色（焦黑 / 病斑）各自单独一档基色：按方向归类时落回自己，俯瞰段的最终色就是覆盖色本身，
        // 不会被最近的地形平均色顶掉，灾害区在俯瞰图里照样一眼认得出。
        // 槽位窗口钉死在 0（lo=hi=0），抖动只能是 1.0，不往调色板槽上抖。
        int[] overrideRgb = {
                VoxelBaseColors.rgb(VoxelSurfaceOverride.COAL_COLOR),
                VoxelBaseColors.rgb(VoxelSurfaceOverride.BLIGHT_COLOR),
        };
        for (int k = 0; k < OVERRIDE_BASES; k++) {
            int i = MAX_TERRAIN + k;
            int rgb = overrideRgb[k];
            terrainColors[i * 3] = ((rgb >> 16) & 0xFF) / 255.0f;
            terrainColors[i * 3 + 1] = ((rgb >> 8) & 0xFF) / 255.0f;
            terrainColors[i * 3 + 2] = (rgb & 0xFF) / 255.0f;
            terrainSlots[i] = 0;
            slotLo[i] = 0;
            slotHi[i] = 0;
        }
        shader.safeGetUniform("TerrainColors").set(terrainColors);
        shader.safeGetUniform("TerrainSlots").set(terrainSlots);
        shader.safeGetUniform("TerrainCount").set(BASE_COUNT);

        // 抖动窗口：每类地形能抖到哪几格，见 TERRAIN_SLOT_LO/HI
        // 海面不落调色板（Moss 没蓝），单独灌两档蓝
        shader.safeGetUniform("SeaIndex").set(TerrainPalette.COUNT);
        int sea = VoxelFarColors.water();
        float sr = ((sea >> 16) & 0xFF) / 255.0f;
        float sg = ((sea >> 8) & 0xFF) / 255.0f;
        float sb = (sea & 0xFF) / 255.0f;
        shader.safeGetUniform("SeaLight").set(sr, sg, sb);
        shader.safeGetUniform("SeaDark").set(sr * 0.62f, sg * 0.62f, sb * 0.62f);
        shader.safeGetUniform("TerrainSlotLo").set(slotLo);
        shader.safeGetUniform("TerrainSlotHi").set(slotHi);
        // 记下灌进 GPU 的是哪一代调色板：晚于着色器就绪的换色由每帧的 {@link #uniformsStale()} 补灌
        uploadedGeneration = VoxelFarColors.generation();

        // 灌进去的值打到日志：G21/G22 排查时先确认 GPU 真拿到了这些数
        StringBuilder fed = new StringBuilder();
        for (int i = 0; i < MAX_TERRAIN; i++) {
            fed.append(i == 0 ? "" : " ").append(TERRAIN_NAMES[i]).append('=')
                    .append(String.format(Locale.ROOT, "%.3f/%.3f/%.3f", terrainColors[i * 3],
                            terrainColors[i * 3 + 1], terrainColors[i * 3 + 2]));
        }
        log("地形基色 uniform：{}", fed);
    }

    /**
     * CPU 侧的 {@code PixelLook.toneIndex} 复刻，只用于自检和报告，不进渲染路径。
     * 参数 {@code x,y} 是艺术分辨率的像素坐标，左上原点。
     */
    public static int toneIndex(SandboxPaletteData data, SandboxPaletteData.Palette palette,
                                float r, float g, float b, int x, int y) {
        float len = (float) Math.sqrt(r * r + g * g + b * b);
        int baseSlot = 0;
        float shade = 0.0f;
        if (len >= 0.02f) {
            float bestDot = -2.0f;
            for (int i = 0; i < MAX_TERRAIN; i++) {
                int rgb = pixelRgb(i);
                float br = ((rgb >> 16) & 0xFF) / 255.0f;
                float bg = ((rgb >> 8) & 0xFF) / 255.0f;
                float bb = (rgb & 0xFF) / 255.0f;
                float baseLen = (float) Math.sqrt(br * br + bg * bg + bb * bb);
                if (baseLen < 1.0e-4f) {
                    continue;
                }
                float dot = (r * br + g * bg + b * bb) / (len * baseLen);
                if (dot > bestDot) {
                    bestDot = dot;
                    baseSlot = TERRAIN_SLOTS[i];
                    shade = (len / baseLen - SHADE_MIN) / (SHADE_MAX - SHADE_MIN);
                }
            }
        }
        shade = Math.max(0.0f, Math.min(1.0f, shade));
        float value = shade > data.cutoff() ? (shade - data.cutoff()) / (1.0f - data.cutoff()) : 0.0f;
        int low = 0;
        while (low < LADDER.length - 2 && value > LADDER[low + 1]) {
            low++;
        }
        float lo = LADDER[low];
        float hi = LADDER[low + 1];
        float share = (value - lo) / Math.max(hi - lo, 1.0e-6f);
        int bayer = data.bayer()[(x & 3) + ((y & 3) << 2)];
        float rank = (bayer + 0.5f) / 16.0f;
        float threshold = 0.5f + (rank - 0.5f) * data.amount();
        int step = low + (share >= threshold ? 1 : 0);
        int slot = baseSlot + step - 1;
        int max = palette != null ? Math.min(RAMP_MAX, palette.colors().length - 1) : RAMP_MAX;
        return Math.max(0, Math.min(max, slot));
    }

    /** 地形色号的 {@code 0xRRGGBB}。 */
    public static int terrainRgb(int index) {
        return VoxelFarColors.terrain(index);
    }

    /**
     * 像素风「分类基色」表的第 {@code index} 项：前 {@link TerrainPalette#COUNT} 项是地形色号，
     * 第 6 项是海面（{@link VoxelBaseColors#WATER}，原版图上色）。
     *
     * <p>单列一项是因为海面是<b>整块平面</b>，面积大得离谱：按颜色方向归类时它会被最近的雪/沙
     * 吃掉（水蓝和冰白的夹角只有 20°），落成满屏米白，看起来像一片沙原。给它独立一档、落到
     * 深色槽，海才读得出来。</p>
     */
    public static int pixelRgb(int index) {
        return index < TerrainPalette.COUNT ? terrainRgb(index)
                : VoxelFarColors.water();
    }

    /** GPU 里的地形/海面 uniform 是哪一代调色板：和 {@link VoxelFarColors#generation()} 对不上就要重灌。 */
    private static volatile int uploadedGeneration = -1;

    /** 着色器 uniform 是不是拿了旧代调色板（首次 ensure 失败、资源重载换色时）。 */
    public static boolean uniformsStale() {
        return uploadedGeneration != VoxelFarColors.generation();
    }

    /** 一套调色板到地形六色的配色距离和，越小越贴。 */
    private static double score(SandboxPaletteData.Palette palette) {
        double total = 0.0;
        for (int i = 0; i < TerrainPalette.COUNT; i++) {
            int rgb = terrainRgb(i);
            int best = Integer.MAX_VALUE;
            for (int c : palette.colors()) {
                int dr = ((rgb >> 16) & 0xFF) - ((c >> 16) & 0xFF);
                int dg = ((rgb >> 8) & 0xFF) - ((c >> 8) & 0xFF);
                int db = (rgb & 0xFF) - (c & 0xFF);
                best = Math.min(best, dr * dr + dg * dg + db * db);
            }
            total += Math.sqrt(best);
        }
        return total;
    }

    private static int nearestSlot(SandboxPaletteData.Palette palette, int rgb) {
        int bestSlot = 0;
        int best = Integer.MAX_VALUE;
        for (int i = 0; i < palette.colors().length; i++) {
            int c = palette.color(i);
            int dr = ((rgb >> 16) & 0xFF) - ((c >> 16) & 0xFF);
            int dg = ((rgb >> 8) & 0xFF) - ((c >> 8) & 0xFF);
            int db = (rgb & 0xFF) - (c & 0xFF);
            int d = dr * dr + dg * dg + db * db;
            if (d < best) {
                best = d;
                bestSlot = i;
            }
        }
        return bestSlot;
    }

    private static String hexList(SandboxPaletteData.Palette palette) {
        StringBuilder builder = new StringBuilder();
        for (int i = 0; i < palette.colors().length; i++) {
            if (i > 0) {
                builder.append(' ');
            }
            builder.append('#').append(String.format(Locale.ROOT, "%06X", palette.color(i)));
        }
        return builder.toString();
    }

    private static String slotList() {
        StringBuilder builder = new StringBuilder("{");
        for (int i = 0; i < MAX_TERRAIN; i++) {
            if (i > 0) {
                builder.append(", ");
            }
            builder.append(TERRAIN_NAMES[i]).append('=').append(TERRAIN_SLOTS[i]);
        }
        return builder.append('}').toString();
    }

    private static String windowList() {
        StringBuilder builder = new StringBuilder("{");
        for (int i = 0; i < MAX_TERRAIN; i++) {
            if (i > 0) {
                builder.append(", ");
            }
            builder.append(TERRAIN_NAMES[i]).append('=').append(TERRAIN_SLOT_LO[i])
                    .append("..").append(TERRAIN_SLOT_HI[i]);
        }
        return builder.append('}').toString();
    }

    /** SLF4J 风格的 {@code {}} 占位（和别处的日志写法一致，别混用 {@code %s}）。 */
    private static void log(String pattern, Object... args) {
        StringBuilder text = new StringBuilder(pattern.length() + 16);
        int cursor = 0;
        for (Object arg : args) {
            int at = pattern.indexOf("{}", cursor);
            if (at < 0) {
                break;
            }
            text.append(pattern, cursor, at).append(arg);
            cursor = at + 2;
        }
        text.append(pattern.substring(cursor));
        com.yumo233.worldbox.WorldBoxMod.LOGGER.info("[worldbox] {}", text);
    }
}
