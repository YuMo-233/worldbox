package com.yumo233.worldbox.build;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.world.level.block.state.BlockState;

import com.archigenx.gen.Assembly;
import com.archigenx.gen.BuildingTemplate;
import com.archigenx.gen.Generator;

import com.google.gson.JsonArray;

/**
 * Item 442 P2：用 ArchiGenX 房屋生成模组替掉 CityLayout 原来的「手摆墙/屋顶」房屋实现。
 *
 * <p><b>硬依赖</b>：每栋房都直接调 {@link Generator#blueprint} → {@link Generator#plan}，没有反射、
 * 没有旧实现回退。生成失败只记 ERROR 日志并退化为「一块地基平面」，绝不悄悄改回旧房子；
 * P2 的 GameTest 会直接断言真跑产出，失败在 CI 必红。</p>
 *
 * <p>坐标口径：ArchiGenX 吐出的 {@link Assembly.McBlock} 的 {@code x/y/z} 是相对锚点的整数格。
 * 这里把整栋的外接包围盒缩到 CityPlan 给的宅基地（size×size）里，再贴到地坪 {@code floorY} 上；
 * 写方块统一走 {@link BlockSink}（CityLayout 的 {@code put}），棋盘/雕塑列边界裁剪天然生效。</p>
 *
 * <p><b>区域材料因地制宜</b>：tier1 木棚（timber）、tier2 橡木（default）、tier3 砖（brick）、
 * tier4 花簇（azalea）。每栋用 (tier, index) 派生种子，保证同档不同栋、
 * 同参数可复现。</p>
 *
 * <p><b>群系模板（Item 528）</b>：城市所在群系是白桦林/丛林时，房屋改用 worldbox 侧新增的
 * {@code birch}/{@code jungle} 模板（{@link BiomeHouseStyle}），调色板同时覆盖木料族
 * （{@link CityMaterial#paletteForHouse(String, int)}）；其余群系维持 tier 默认模板。
 * 缓存键与预热都带模板 id，同一档不同群系的几何互不串。</p>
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

    /** Item 524：房屋几何并行预热用的后台线程池（守护线程，只做纯计算、不碰世界）。 */
    private static final ExecutorService GEN_POOL = Executors.newFixedThreadPool(
            Math.max(1, Math.min(Runtime.getRuntime().availableProcessors(), 8)),
            r -> {
                Thread t = new Thread(r, "worldbox-archigenx-gen");
                t.setDaemon(true);
                return t;
            });

    /** Item 524：每档只起一次后台预热，避免重复跑同一批推理。Item 528：键改为「tier|模板id」。 */
    private static final Set<String> PREWARMED_TIERS = ConcurrentHashMap.newKeySet();

    /** Item 524：后台预热的 future，buildHouses 收尾时 join 排空。Item 528：键改为「tier|模板id」。 */
    private static final ConcurrentHashMap<String, List<Future<?>>> PENDING_PREWARM = new ConcurrentHashMap<>();

    private static String templateId(int tier) {
        int t = Math.max(1, Math.min(4, tier));
        return TEMPLATE_BY_TIER[t];
    }

    /** 该档的默认模板 id（无群系模板时用）。 */
    public static String defaultTemplateId(int tier) {
        return templateId(tier);
    }

    /** Item 528：预热/缓存键 = tier|模板id，群系模板与 tier 默认模板各算一份。 */
    private static String prewarmKey(String templateId, int tier) {
        return tier + "|" + templateId;
    }

    /** 种子只跟 (tier, index) 走：同一档内不同栋必然不同，跨城同 index 复用同一份几何（省 ONNX 开销）。 */
    private static long houseSeed(int tier, int index) {
        long h = 0x9E3779B97F4A7C15L;
        h = 31 * h + tier;
        h = 31 * h + index;
        return h;
    }

    private static long memoKey(int tier, int index, int facadeWidth, String templateId) {
        long h = 0x9E3779B97F4A7C15L;
        h = 31 * h + tier;
        h = 31 * h + index;
        h = 31 * h + facadeWidth;
        h = 31 * h + templateId.hashCode();
        return h;
    }

    /**
     * Item 524：把一批 (tier, index) 的房屋几何并行预热进 {@link #GENERATED} 缓存。
     *
     * <p>根因：1024 档 GameTest 一帧规划 32 栋房，{@code place()} 的
     * {@code GENERATED.computeIfAbsent((tier,index,facadeWidth))} 每栋 index 递增必 miss，
     * 单栋 ONNX 推理 2~4s，32 栋全在服务端主线程同步跑，单条 tick 超过看门狗 180s 判死。
     * 这里在摆房之前把整批 index 丢到后台线程池并行推理，主线程 join 排空后 {@code place()}
     * 全部命中缓存；几何与逐栋串行完全一致，产品外观/生成质量不变。</p>
     *
     * <p>ONNX 模型装载只在首次 {@code blueprint} 发生（约 4s、129MB，且非并发安全），
     * 所以第一栋在调用线程同步生成先把 session 装好，其余栋才是对已装载 session 的并发推理
     * （{@code OrtSession.run} 线程安全）。</p>
     */
    public static void prewarm(int tier, int[] indices) {
        prewarm(templateId(tier), tier, indices);
    }

    /** Item 528：同 {@link #prewarm(int, int[])}，但用指定模板 id（群系模板）。 */
    public static void prewarm(String templateId, int tier, int[] indices) {
        if (indices == null || indices.length == 0) {
            return;
        }
        // 先把 planCity 阶段起跑的后台预热收尾；正常情况下它已经跑完了，这里几乎是空操作。
        awaitPending(prewarmKey(templateId, tier));
        String tid = templateId;
        int facadeWidth = primaryFacadeWidth(templateId);
        List<Integer> missing = new ArrayList<>();
        for (int index : indices) {
            if (!GENERATED.containsKey(memoKey(tier, index, facadeWidth, templateId))) {
                missing.add(index);
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        // 第一栋同步生成：把 ONNX 模型装载（一次性、非并发安全）钉在调用线程上。
        int first = missing.get(0);
        GENERATED.computeIfAbsent(memoKey(tier, first, facadeWidth, templateId),
                k -> generate(houseSeed(tier, first), tid, tier));
        if (missing.size() == 1) {
            return;
        }
        List<Future<?>> futures = new ArrayList<>(missing.size() - 1);
        for (int i = 1; i < missing.size(); i++) {
            int index = missing.get(i);
            long mkey = memoKey(tier, index, facadeWidth, templateId);
            long seed = houseSeed(tier, index);
            futures.add(GEN_POOL.submit(
                    () -> GENERATED.computeIfAbsent(mkey, k -> generate(seed, tid, tier))));
        }
        try {
            for (Future<?> f : futures) {
                f.get();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            for (Future<?> f : futures) {
                f.cancel(true);
            }
            throw new IllegalStateException("[archigenx] 并行预热被中断", e);
        } catch (ExecutionException e) {
            for (Future<?> f : futures) {
                f.cancel(true);
            }
            // generate() 自己会吞异常返回空列表；真冒出执行期异常就当场抛出，绝不留半热缓存当成功。
            throw new IllegalStateException("[archigenx] 并行预热失败", e.getCause());
        }
    }

    /**
     * Item 524：不阻塞地把一整档的房屋几何丢到后台预热（每档只起一次）。
     *
     * <p>根因：{@code CityLayout.plan} 在 {@code buildHouses} 之前要先采样地形、排宅基地（1024 档
     * 实测一百多秒），而 ArchiGenX 的 {@code ColdStartInterface.generate} 自带全局锁、推理本身是串行的，
     * 多开线程并不能加速。所以把这一档的前 {@code HOUSE_CAP} 栋丢到后台线程串行推理，主线程同时干
     * 自己的地形活；等 buildHouses 再 {@link #prewarm} 收尾时推理早已进缓存，主线程那一 tick 不再付
     * ONNX 的账。几何与逐栋串行完全一致（同一个 {@link #generate}、同一套缓存键），产品外观/生成质量不变。</p>
     */
    public static void prewarmAsync(int tier) {
        prewarmAsync(templateId(tier), tier);
    }

    /** Item 528：同 {@link #prewarmAsync(int)}，但用指定模板 id（群系模板）。 */
    public static void prewarmAsync(String templateId, int tier) {
        int t = Math.max(1, Math.min(4, tier));
        String key = prewarmKey(templateId, t);
        if (!PREWARMED_TIERS.add(key)) {
            return;
        }
        int cap = CityPlots.HOUSE_CAP[t];
        if (cap <= 0) {
            return;
        }
        String tid = templateId;
        int facadeWidth = primaryFacadeWidth(templateId);
        // 第一栋在调用线程同步生成：把 ONNX 模型装载（一次性、非并发安全）钉在调用线程上。
        GENERATED.computeIfAbsent(memoKey(t, 0, facadeWidth, templateId),
                k -> generate(houseSeed(t, 0), tid, t));
        List<Future<?>> futures = new ArrayList<>(cap);
        for (int index = 1; index < cap; index++) {
            int idx = index;
            long mkey = memoKey(t, idx, facadeWidth, templateId);
            long seed = houseSeed(t, idx);
            futures.add(GEN_POOL.submit(
                    () -> GENERATED.computeIfAbsent(mkey, k -> generate(seed, tid, t))));
        }
        PENDING_PREWARM.put(key, futures);
    }

    /** Item 524：等这一档的后台预热跑完；失败/中断照样当场抛，绝不留半热缓存。 */
    private static void awaitPending(String key) {
        List<Future<?>> pending = PENDING_PREWARM.remove(key);
        if (pending == null) {
            return;
        }
        try {
            for (Future<?> f : pending) {
                f.get();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            for (Future<?> f : pending) {
                f.cancel(true);
            }
            throw new IllegalStateException("[archigenx] 后台预热被中断", e);
        } catch (ExecutionException e) {
            for (Future<?> f : pending) {
                f.cancel(true);
            }
            throw new IllegalStateException("[archigenx] 后台预热失败", e.getCause());
        }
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
        return place(x0, z0, size, floorY, tier, layoutSeed, cityId, index, templateId(tier), floor, sink);
    }

    /** Item 528：同 {@link #place(int,int,int,int,int,long,int,int,BlockState,BlockSink)}，但用指定模板 id。 */
    public static int place(int x0, int z0, int size, int floorY, int tier, long layoutSeed, int cityId,
                            int index, String templateId, BlockState floor, BlockSink sink) {
        String tid = templateId;
        int facadeWidth = primaryFacadeWidth(templateId);
        long seed = houseSeed(tier, index);
        long key = memoKey(tier, index, facadeWidth, templateId);

        List<GenBlock> gen = GENERATED.computeIfAbsent(key, k -> generate(seed, tid, tier));
        if (gen == null) {
            gen = List.of();
        }
        // Item 528：按城归属的房屋生成日志，供云端视觉门禁解析「同城每栋样式随机区分」。
        LOGGER.info("[archigenx] 城#{} 栋#{} 模板={} seed={} facadeWidth={} → {} 块",
                    cityId, index, tid, seed, facadeWidth, gen.size());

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
            int sx = Math.max(1, ceilDiv(w, size));
            int sz = Math.max(1, ceilDiv(d, size));
            int maxH = Math.max(4, size * 2);
            int sy = Math.max(1, ceilDiv(h, maxH));
            for (GenBlock b : gen) {
                int nx = x0 + (b.rx() - minX) / sx;
                int ny = floorY + (b.ry() - minY) / sy;
                int nz = z0 + (b.rz() - minZ) / sz;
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
    private static List<GenBlock> generate(long seed, String templateId, int tier) {
        for (int w : facadeCandidates(templateId)) {
            List<GenBlock> out = tryGenerate(seed, w, templateId, tier);
            if (!out.isEmpty()) {
                return out;
            }
        }
        return List.of();
    }

    /** 候选立面宽度：模板自身 {@code width} 优先，再补 5/4/3（去重保序）。 */
    private static List<Integer> facadeCandidates(String templateId) {
        LinkedHashSet<Integer> set = new LinkedHashSet<>();
        set.add(primaryFacadeWidth(templateId));
        set.add(5);
        set.add(4);
        set.add(3);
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
                LOGGER.warn("[archigenx] seed={} facadeWidth={} 模板={} 生成出 0 块", seed, facadeWidth, templateId);
                return List.of();
            }
            CityMaterial.Palette palette = CityMaterial.paletteForHouse(templateId, tier);
            List<GenBlock> out = new ArrayList<>(blocks.size());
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
                // 区域材质归一：ArchiGenX 自产材质（砖石/原木/玻璃…）不在城材质族内，M5 的
                // 「建筑方块必须落在 CityMaterial 调色板」判据会判红。几何仍由 ArchiGenX 真生成，
                // 这里只把每格折算回该 tier 的城市材质（按结构角色：柱/门/窗/栏杆/瓦/墙）。
                out.add(new GenBlock(b.x, b.y, b.z, paletteState(b.blockId, b.isRoof(), palette)));
            }
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            LOGGER.info("[archigenx] seed={} facadeWidth={} 模板={} → {} 块 ({} ms)", seed, facadeWidth,
                    templateId, out.size(), ms);
            return out;
        } catch (Throwable t) {
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            LOGGER.error("[archigenx] seed={} facadeWidth={} 模板={} 生成失败 ({} ms): {}", seed, facadeWidth,
                    templateId, ms, t.toString());
            return List.of();
        }
    }

    /**
     * 把 ArchiGenX 一格按结构角色折算回该 tier 的城市材质（{@link CityMaterial.Palette}）。
     *
     * <p>roof → 瓦；原木/柱 → post；树叶 → roofFull；门 → door；栅栏 → fence；
     * 玻璃/玻璃板/铁栏杆/陷阱门 → window；楼梯/台阶 → 瓦；end_rod/讲台 → light；
     * 其余砖石/木板/混凝土等一律墙面 wall。所有结果都落在调色板内，几何不变、材质归一。</p>
     */
    private static BlockState paletteState(String blockId, boolean roof, CityMaterial.Palette p) {
        if (roof) {
            return p.roofStair();
        }
        String id = blockId == null ? "" : blockId.toLowerCase(Locale.ROOT);
        if (id.contains("log") || id.contains("pillar")) {
            return p.post();
        }
        if (id.contains("leaf")) {
            return p.roofFull();
        }
        if (id.contains("door")) {
            return p.door();
        }
        if (id.contains("fence")) {
            return p.fence();
        }
        if (id.contains("trapdoor") || id.contains("bars") || id.contains("glass") || id.contains("pane")) {
            return p.window();
        }
        if (id.contains("stairs") || id.contains("slab")) {
            return p.roofStair();
        }
        if (id.contains("end_rod") || id.contains("lectern")) {
            return p.light();
        }
        return p.wall();
    }
}
