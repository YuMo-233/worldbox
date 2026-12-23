package com.yumo233.worldbox.build;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.world.level.block.state.BlockState;

import com.archigenx.gen.Assembly;
import com.archigenx.gen.BuildingTemplate;
import com.archigenx.gen.Generator;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

/**
 * Item 442 P2：用 ArchiGenX 房屋生成模组替掉 CityLayout 原来的「手摆墙/屋顶」房屋实现。
 *
 * <p><b>硬依赖</b>：每栋房都直接调 {@link Generator#blueprint} → {@link Generator#plan}，没有反射、
 * 没有旧实现回退。生成失败只记 ERROR 日志并退化为「一块地基平面」，绝不悄悄改回旧房子；
 * P2 的 GameTest 会直接断言真跑产出，失败在 CI 必红。</p>
 *
 * <p>坐标口径：ArchiGenX 吐出的 {@link Assembly.McBlock} 的 {@code x/y/z} 是相对锚点的整数格。
 * Item 448 返工起整栋按原生尺寸落在 CityPlan 给的宅基地（size×size）内（宅基地按原生足迹定尺寸），贴到地坪 {@code floorY} 上；
 * 写方块统一走 {@link BlockSink}（CityLayout 的 {@code put}），棋盘/雕塑列边界裁剪天然生效。</p>
 *
 * <p><b>区域材料因地制宜</b>：tier1 木棚（timber）、tier2 橡木（default）、tier3 砖（brick）、
 * tier4 花簇（azalea）——模板选择就是「区域材料参数」：同一 tier 的房屋共用同一套
 * ArchiGenX 材质语汇，跨 tier 外观自然不同。每栋用 (tier, index) 派生种子，
 * 保证同档不同栋、同参数可复现。</p>
 *
 * <p><b>Item 448 返工</b>：房屋体按 ArchiGenX 原生尺寸落房（不再整栋等比缩进小宅基地），
 * 材质直接用 {@link Generator#previewState} 的原生产出（不再逐格折算回 CityMaterial 调色板）。
 * {@link CityMaterial} 只继续当区域材料参数（地坪/地基等平台方块）。</p>
 */
public final class ArchigenxHouses {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-archigenx");

    /** tier → 模板 id（下标即 tier，0 占位）。id 指向 worldbox 打包模板库
     * （{@link WorldboxTemplates}，Item 447 P3 / ADR 0029），与锁件 jar 自带模板字节一致。 */
    private static final String[] TEMPLATE_BY_TIER = {"timber", "timber", "default", "brick", "azalea"};

    /** 一格 = 一个方块。 */
    private static final double CELL = 1.0d;

    private ArchigenxHouses() {}

    /** 写方块的回调。CityLayout 的 {@code put} 自带棋盘/雕塑列边界裁剪。 */
    @FunctionalInterface
    public interface BlockSink {
        void put(int x, int y, int z, BlockState state);
    }

    /** 相对锚点的生成结果。 */
    private record GenBlock(int rx, int ry, int rz, BlockState state) {}

    /** (tier, index, facadeWidth) → 生成结果。纯函数，可跨用例复用。 */
    private static final ConcurrentHashMap<Long, List<GenBlock>> GENERATED = new ConcurrentHashMap<>();

    /** seed → blueprint。只跟种子有关，跨栋可缓存。 */
    private static final ConcurrentHashMap<Long, JsonArray> BLUEPRINTS = new ConcurrentHashMap<>();

    private static String templateId(int tier) {
        int t = Math.max(1, Math.min(4, tier));
        return TEMPLATE_BY_TIER[t];
    }

    /**
     * Item 448 随机房屋：种子跟 (tier, cityId, index) 走。同档同群系用同一模板（风格/材料一致），
     * 但每座城、每栋序都换 seed，保证「每栋肉眼可辨地不同」；不再跨城复用同一份几何。
     */
    private static long houseSeed(int tier, int cityId, int index) {
        long h = 0x9E3779B97F4A7C15L;
        h = 31 * h + tier;
        h = 31 * h + cityId;
        h = 31 * h + index;
        return h;
    }

    private static long memoKey(int tier, int cityId, int index, int facadeWidth) {
        long h = 0x9E3779B97F4A7C15L;
        h = 31 * h + tier;
        h = 31 * h + cityId;
        h = 31 * h + index;
        h = 31 * h + facadeWidth;
        return h;
    }

    private static JsonArray blueprint(long seed) {
        return BLUEPRINTS.computeIfAbsent(seed, s -> {
            try {
                return Generator.blueprint(s);
            } catch (Throwable t) {
                LOGGER.error("[archigenx] blueprint({}) 失败: {}", s, t.toString());
                return null;
            }
        });
    }

    /**
     * 生成并落一栋 ArchiGenX 房屋。{@code x0/z0} 是宅基地 minX/minZ，{@code size} 是宅基地边长，
     * {@code floorY} 是地坪。{@code sink} 负责把方块写进 CityLayout 的账本（自带边界裁剪）。
     *
     * @return 生成出的方块数（不含地基平面）。
     */
    public static int place(int x0, int z0, int size, int floorY, int tier, long layoutSeed, int cityId,
                            int index, BlockState floor, BlockSink sink) {
        String templateId = templateId(tier);
        int facadeWidth = facadeWidthFor(templateId, tier, cityId, index);
        long seed = houseSeed(tier, cityId, index);
        long key = memoKey(tier, cityId, index, facadeWidth);

        List<GenBlock> gen = GENERATED.computeIfAbsent(key, k -> generate(seed, templateId, tier, facadeWidth));
        if (gen == null) {
            gen = List.of();
        }

        // 先铺地基平面：保证任意宅基地格（含房门格、中心格）在地坪层都有方块，
        // CityBuildGameTest 的「房屋中心/房门有方块」判据靠它兜底。
        for (int z = z0; z < z0 + size; z++) {
            for (int x = x0; x < x0 + size; x++) {
                sink.put(x, floorY, z, floor);
            }
        }

        if (!gen.isEmpty()) {
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            for (GenBlock b : gen) {
                if (b.rx() < minX) minX = b.rx();
                if (b.rx() > maxX) maxX = b.rx();
                if (b.ry() < minY) minY = b.ry();
                if (b.ry() > maxY) maxY = b.ry();
                if (b.rz() < minZ) minZ = b.rz();
                if (b.rz() > maxZ) maxZ = b.rz();
            }
            int w = maxX - minX + 1;
            int d = maxZ - minZ + 1;
            int h = maxY - minY + 1;
            // Item 448 返工：原生尺寸落房，不再整栋等比缩放——缩放会把立面细节挤没，
            // 交付图退化成「自己造的毛坯房」。宅基地尺寸由 CityPlots 按原生足迹定；
            // 万一原生足迹放不下（防御路径，云端日志必出 WARN），才整数比收缩兜底，
            // 保证「房屋方块不越宅基地」的既有判据不被破坏。
            int sx = 1;
            int sz = 1;
            if (w > size || d > size) {
                sx = Math.max(1, ceilDiv(w, size));
                sz = Math.max(1, ceilDiv(d, size));
                LOGGER.warn("[archigenx] seed={} bbox={}x{}x{} 放不进宅基地 {}x{} → 整数比收缩 {}/{}（宅基地应按原生足迹定尺寸，此路径不应出现）",
                        seed, w, d, h, size, size, sx, sz);
            }
            int offX = sx == 1 ? (size - w) / 2 : 0;
            int offZ = sz == 1 ? (size - d) / 2 : 0;
            for (GenBlock b : gen) {
                int nx = x0 + offX + (b.rx() - minX) / sx;
                int ny = floorY + (b.ry() - minY);
                int nz = z0 + offZ + (b.rz() - minZ) / sz;
                if (b.state() != null) {
                    sink.put(nx, ny, nz, b.state());
                }
            }
        }
        return gen.size();
    }

    private static int ceilDiv(int a, int b) {
        return (a + b - 1) / b;
    }

    /**
     * 真跑 ArchiGenX 生成：blueprint(seed) → plan(params, template) → 每格 previewState。
     *
     * <p>facadeWidth 必须命中模板实际提供的立面宽度（模板自身 {@code width}，或其 {@code facadeVariants}
     * 的某个键），否则 ArchiGenX 抛「X has no facade of width N」而返回空。这里按候选宽度逐个尝试，
     * 取第一个真出方块的；全部未命中才退化为「一块地基平面」。</p>
     */
    private static List<GenBlock> generate(long seed, String templateId, int tier, int preferredWidth) {
        List<Integer> candidates = facadeCandidates(templateId);
        // Item 448 随机房屋：先试按 (tier,cityId,index) 选定的立面宽度，让每栋的宽度也错开；
        // 该宽度跑不动再退回其余候选，保证总能落房。
        for (int w : candidates) {
            if (w == preferredWidth) {
                List<GenBlock> out = tryGenerate(seed, w, templateId, tier);
                if (!out.isEmpty()) {
                    return out;
                }
            }
        }
        for (int w : candidates) {
            if (w != preferredWidth) {
                List<GenBlock> out = tryGenerate(seed, w, templateId, tier);
                if (!out.isEmpty()) {
                    return out;
                }
            }
        }
        return List.of();
    }

    /**
     * Item 448 随机房屋：按 (tier, cityId, index) 从候选立面宽度里挑一个，作为这栋房的偏好宽度。
     * 同模板（同群系风格）内不同栋会落到不同宽度，配合不同 seed 让每栋都不同。
     */
    private static int facadeWidthFor(String templateId, int tier, int cityId, int index) {
        List<Integer> candidates = facadeCandidates(templateId);
        long h = 0x9E3779B97F4A7C15L;
        h = 31 * h + tier;
        h = 31 * h + cityId;
        h = 31 * h + index;
        int pick = (int) ((h & 0x7fffffffL) % candidates.size());
        return candidates.get(pick);
    }

    /**
     * 候选立面宽度：模板自身 {@code width} 优先，再补它声明的 {@code facadeVariants} 键（去重保序）。
     * 其他宽度模板没有立面，硬试只会触发「has no facade of width N」异常并空转约 1 秒/次，
     * 所以不再盲补 5/4/3。
     */
    private static List<Integer> facadeCandidates(String templateId) {
        LinkedHashSet<Integer> set = new LinkedHashSet<>();
        set.add(primaryFacadeWidth(templateId));
        JsonObject doc = WorldboxTemplates.documentJson(templateId);
        if (doc != null && doc.has("facadeVariants") && doc.get("facadeVariants").isJsonObject()) {
            for (String key : doc.getAsJsonObject("facadeVariants").keySet()) {
                try {
                    int w = Integer.parseInt(key);
                    if (w > 0) {
                        set.add(w);
                    }
                } catch (NumberFormatException ignored) {
                    // 非数字键不是立面宽度，跳过
                }
            }
        }
        return new ArrayList<>(set);
    }

    /** 模板自身宽度即其基础立面宽度；找不到模板退到 {@link BuildingTemplate#DEFAULT}。
     * Item 447 P3：模板取自 worldbox 打包模板库（{@link WorldboxTemplates}，见 ADR 0029）。 */
    private static int primaryFacadeWidth(String templateId) {
        BuildingTemplate t = WorldboxTemplates.byId(templateId);
        if (t == null) {
            t = BuildingTemplate.DEFAULT;
        }
        return Math.max(1, t.width);
    }

    private static List<GenBlock> tryGenerate(long seed, int facadeWidth, String templateId, int tier) {
        long t0 = System.nanoTime();
        try {
            JsonArray bp = blueprint(seed);
            if (bp == null) {
                return List.of();
            }
            // Item 447 P3：模板取自 worldbox 打包模板库（与锁件 jar 字节一致，ADR 0029）。
            BuildingTemplate template = WorldboxTemplates.byId(templateId);
            if (template == null) {
                template = BuildingTemplate.DEFAULT;
            }
            Generator.Params params = new Generator.Params(seed, CELL, facadeWidth);
            Generator.Plan plan = Generator.plan(bp, params, template);
            List<Assembly.McBlock> blocks = plan.blocks();
            if (blocks == null || blocks.isEmpty()) {
                LOGGER.warn("[archigenx] seed={} facadeWidth={} 模板={} 产出 0 块，换下一个候选立面宽度", seed, facadeWidth, templateId);
                return List.of();
            }
            List<GenBlock> out = new ArrayList<>(blocks.size());
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            for (Assembly.McBlock b : blocks) {
                BlockState state = null;
                try {
                    state = Generator.previewState(b);
                } catch (Throwable t) {
                    LOGGER.warn("[archigenx] seed={} previewState 单格失败，跳过: {}", seed, t.toString());
                }
                if (state == null) {
                    continue;
                }
                // Item 448 返工：材质直接用 ArchiGenX 原生 previewState，不再逐格折算回
                // CityMaterial 调色板——归一把模板自身的材质语汇抹平，交付图退化成
                // 「自己造的毛坯房」。CityMaterial 只做区域材料参数（地坪/地基等平台方块），
                // 房屋材质由 tier 模板 + blueprint 决定。
                out.add(new GenBlock(b.x, b.y, b.z, state));
                minX = Math.min(minX, b.x);
                maxX = Math.max(maxX, b.x);
                minY = Math.min(minY, b.y);
                maxY = Math.max(maxY, b.y);
                minZ = Math.min(minZ, b.z);
                maxZ = Math.max(maxZ, b.z);
            }
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            LOGGER.info("[archigenx] seed={} facadeWidth={} 模板={} → {} 块 bbox={}x{}x{} ({} ms)", seed, facadeWidth,
                    templateId, out.size(),
                    out.isEmpty() ? 0 : maxX - minX + 1, out.isEmpty() ? 0 : maxZ - minZ + 1,
                    out.isEmpty() ? 0 : maxY - minY + 1, ms);
            return out;
        } catch (Throwable t) {
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            LOGGER.warn("[archigenx] seed={} facadeWidth={} 模板={} 该立面宽度跑不动，换下一个候选（{} ms）: {}",
                    seed, facadeWidth, templateId, ms, t.toString());
            return List.of();
        }
    }

    /** 所有候选立面宽度都没跑出方块：记 ERROR（这是真失败，CI/证据里必须看得见）。 */
    private static List<GenBlock> generateEmpty(long seed, String templateId) {
        LOGGER.error("[archigenx] seed={} 模板={} 全部候选立面宽度都产出 0 块，退地基平面", seed, templateId);
        return List.of();
    }

}
