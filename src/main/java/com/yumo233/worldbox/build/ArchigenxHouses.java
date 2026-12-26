package com.yumo233.worldbox.build;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.core.Direction;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;

import com.archigenx.gen.Assembly;
import com.archigenx.gen.BuildingTemplate;
import com.archigenx.gen.Generator;
import com.archigenx.gen.PlanRotation;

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

    /** 相对锚点的生成结果（已 previewState，state 随朝向对齐）。 */
    private record GenBlock(int rx, int ry, int rz, BlockState state) {}

    /** (tier, cityId, index, facadeWidth) → 基准（未朝向对齐）生成 {@link Generator.Plan}。纯函数，可跨用例复用。
     * Item 540：缓存 Plan 而非预览后的方块，门口转法向在 {@link #place} 里按临街 facing 用
     * {@link PlanRotation} 现转（state-aware，绕开纯布局不碰 Level 的限制），转完才 previewState，
     * 门/楼梯/方块的朝向一起转，门必朝临街道路。 */
    private static final ConcurrentHashMap<Long, Generator.Plan> GENERATED = new ConcurrentHashMap<>();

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

    /** Item 524：每档只起一次后台预热，避免重复跑同一批推理。Item 528：键加入模板 id，群系模板各自预热。 */
    private static final Set<String> PREWARMED_TIERS = ConcurrentHashMap.newKeySet();

    /** Item 524：后台预热的 future，buildHouses 收尾时 join 排空。Item 528：键加入模板 id。 */
    private static final ConcurrentHashMap<String, List<Future<?>>> PENDING_PREWARM = new ConcurrentHashMap<>();

    private static String templateId(int tier) {
        int t = Math.max(1, Math.min(4, tier));
        return TEMPLATE_BY_TIER[t];
    }

    /**
     * Item 528：该 tier 的默认（非群系）模板 id。群系模板由
     * {@link BiomeHouseStyle#templateFor} 决定，其余地形回落到这里。
     */
    public static String defaultTemplateId(int tier) {
        return templateId(tier);
    }

    /**
     * Item 448 随机房屋：每栋序 (tier, index) 换一个 seed；
     * Item 529 预烘焙：seed 必须命中以 (tier,index) 为键的烘焙库，故委托
     * {@link BlueprintSeeds#seed(int, int)}（对房位上限取模兜底，与离线烘焙逐位一致）。
     * cityId 不再进 seed——它只参与基准朝向的确定性朝向选择（见 {@link #defaultFacing}），
     * 承担「同一栋序跨城不重样」，同时保持同城 replay 一致。Item 540 起朝向真正对齐临街道路。
     *
     * <p>Item 687 全量叠加：住宅（typeOrdinal=0）走全矩阵种子 {@link #houseSeedFull}，
     * 与旧 {@link BlueprintSeeds#seed(int, int)} 在 default 组逐位一致（连续性）。</p>
     */
    private static long houseSeed(int tier, int cityId, int index) {
        return houseSeedFull(0, tier, HouseTypeCatalog.BuildingType.RESIDENTIAL, index);
    }

    /** Item 534：类型种子（legacy 盐口径，已不再进 seed 派生，仅保留兼容）。 */
    private static long houseSeedTyped(int tier, int index, int typeSalt) {
        return BlueprintSeeds.seedFor(tier, index, typeSalt);
    }

    /**
     * Item 687 全量叠加：全矩阵种子。由 (群系组, tier, 建筑类型, 房位索引) 派生，
     * 委托 {@link BlueprintSeeds#seedFull(int, int, int, int)}；模板 id → 群系组见
     * {@link BiomeHouseStyle#groupForTemplate(String)}。
     */
    private static long houseSeedFull(int group, int tier, HouseTypeCatalog.BuildingType type, int index) {
        return BlueprintSeeds.seedFull(group, tier, type == null ? 0 : type.ordinal(), index);
    }

    private static long memoKey(int tier, int cityId, int index, int facadeWidth, String templateId) {
        long h = 0x9E3779B97F4A7C15L;
        h = 31 * h + tier;
        h = 31 * h + cityId;
        h = 31 * h + index;
        h = 31 * h + facadeWidth;
        h = 31 * h + (templateId == null ? 0 : templateId.hashCode());
        return h;
    }

    /**
     * Item 534：带类型盐的缓存键（legacy）。Item 687 起 seed 已含类型/群系维度，
     * 此键仅作兼容保留；真实缓存分键走 {@link #fullKey}。
     */
    private static long typedKey(int tier, int cityId, int index, int facadeWidth, String templateId, int seedSalt) {
        long base = memoKey(tier, cityId, index, facadeWidth, templateId);
        return seedSalt == 0 ? base : base * 0x100000001B3L + seedSalt;
    }

    /**
     * Item 687 全量叠加：全矩阵缓存键。混入群系组、建筑类型序号、模板 id 哈希与房位，
     * 保证不同群系组/不同类型的同 (tier,cityId,index) 不互踩。
     */
    private static long fullKey(int group, int tier, int typeOrdinal, int cityId, int index,
                                int facadeWidth, String templateId) {
        long h = 0x9E3779B97F4A7C15L;
        h = 31 * h + BlueprintSeeds.clampGroup(group);
        h = 31 * h + BlueprintSeeds.clampTier(tier);
        h = 31 * h + BlueprintSeeds.clampType(typeOrdinal);
        h = 31 * h + cityId;
        h = 31 * h + index;
        h = 31 * h + facadeWidth;
        h = 31 * h + (templateId == null ? 0 : templateId.hashCode());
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
    public static void prewarm(int cityId, int tier, int[] indices) {
        prewarm(templateId(tier), cityId, tier, indices);
    }

    /** Item 528：同 {@link #prewarm(int, int, int[])}，但用指定模板 id（群系模板 birch/jungle 等）。 */
    public static void prewarm(String templateId, int cityId, int tier, int[] indices) {
        if (indices == null || indices.length == 0) {
            return;
        }
        // 先把 planCity 阶段起跑的后台预热收尾；正常情况下它已经跑完了，这里几乎是空操作。
        awaitPending(prewarmKey(tier, cityId, templateId));
        // Item 687：住宅（typeOrdinal=0）预热键与 place() 的全矩阵键一致，保证预热命中。
        int group = BiomeHouseStyle.groupForTemplate(templateId);
        List<Integer> missing = new ArrayList<>();
        for (int index : indices) {
            if (!GENERATED.containsKey(fullKey(group, tier, 0, cityId, index,
                    facadeWidthFor(templateId, tier, cityId, index), templateId))) {
                missing.add(index);
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        // 第一栋同步生成：把 ONNX 模型装载（一次性、非并发安全）钉在调用线程上。
        int first = missing.get(0);
        int firstWidth = facadeWidthFor(templateId, tier, cityId, first);
        GENERATED.computeIfAbsent(fullKey(group, tier, 0, cityId, first, firstWidth, templateId),
                k -> generatePlan(houseSeedFull(group, tier, HouseTypeCatalog.BuildingType.RESIDENTIAL, first),
                        templateId, tier, firstWidth));
        if (missing.size() == 1) {
            return;
        }
        List<Future<?>> futures = new ArrayList<>(missing.size() - 1);
        for (int i = 1; i < missing.size(); i++) {
            int index = missing.get(i);
            int width = facadeWidthFor(templateId, tier, cityId, index);
            long key = fullKey(group, tier, 0, cityId, index, width, templateId);
            long seed = houseSeedFull(group, tier, HouseTypeCatalog.BuildingType.RESIDENTIAL, index);
            futures.add(GEN_POOL.submit(
                    () -> GENERATED.computeIfAbsent(key, k -> generatePlan(seed, templateId, tier, width))));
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
            // generatePlan() 自己会吞异常返回 null；真冒出执行期异常就当场抛出，绝不留半热缓存当成功。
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
    public static void prewarmAsync(int cityId, int tier) {
        prewarmAsync(templateId(tier), cityId, tier);
    }

    /** Item 528：同 {@link #prewarmAsync(int, int)}，但用指定模板 id（群系模板）。 */
    public static void prewarmAsync(String templateId, int cityId, int tier) {
        int t = Math.max(1, Math.min(4, tier));
        String pwKey = prewarmKey(t, cityId, templateId);
        if (!PREWARMED_TIERS.add(pwKey)) {
            return;
        }
        int cap = CityPlots.HOUSE_CAP[t];
        if (cap <= 0) {
            return;
        }
        // Item 687：住宅（typeOrdinal=0）异步预热键与 place() 的全矩阵键一致。
        int group = BiomeHouseStyle.groupForTemplate(templateId);
        // 第一栋在调用线程同步生成：把 ONNX 模型装载（一次性、非并发安全）钉在调用线程上。
        int firstWidth = facadeWidthFor(templateId, t, cityId, 0);
        GENERATED.computeIfAbsent(fullKey(group, t, 0, cityId, 0, firstWidth, templateId),
                k -> generatePlan(houseSeedFull(group, t, HouseTypeCatalog.BuildingType.RESIDENTIAL, 0),
                        templateId, t, firstWidth));
        List<Future<?>> futures = new ArrayList<>(cap);
        for (int index = 1; index < cap; index++) {
            int idx = index;
            int width = facadeWidthFor(templateId, t, cityId, idx);
            long key = fullKey(group, t, 0, cityId, idx, width, templateId);
            long seed = houseSeedFull(group, t, HouseTypeCatalog.BuildingType.RESIDENTIAL, idx);
            futures.add(GEN_POOL.submit(
                    () -> GENERATED.computeIfAbsent(key, k -> generatePlan(seed, templateId, t, width))));
        }
        PENDING_PREWARM.put(pwKey, futures);
    }

    /** Item 524 预热账本键：(tier, cityId, 模板id) 组合，避免同城不同 id 或同档不同城/不同模板互踩。 */
    private static String prewarmKey(int tier, int cityId, String templateId) {
        return tier + "|" + cityId + "|" + (templateId == null ? "" : templateId);
    }

    /** Item 524：等这一档的后台预热跑完；失败/中断照样当场抛，绝不留半热缓存。 */
    private static void awaitPending(String pwKey) {
        List<Future<?>> pending = PENDING_PREWARM.remove(pwKey);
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

    /**
     * Item 529：优先读 jar 内预烘焙蓝图（运行时零推理）；烘焙资源缺失才回退在线 ONNX
     * （正常发行包不应走到，缺失路径只 WARN 一次、每栋房走缓存）。
     */
    private static JsonArray blueprint(long seed) {
        JsonArray baked = BlueprintStore.load(seed);
        if (baked != null) {
            return baked;
        }
        return BLUEPRINTS.computeIfAbsent(seed, s -> {
            try {
                return Generator.blueprint(s);
            } catch (Throwable t) {
                LOGGER.error("[archigenx] blueprint({}) 失败: {}", s, t.toString());
                return null;
            }
        });
    }

    /** FACE_* 方向常量，与 {@code CityLayout.HORIZONTAL} / {@code Direction.get2DDataValue} 一致：北0/东1/南2/西3。 */
    private static final int FACE_NORTH = 0;
    private static final int FACE_EAST = 1;
    private static final int FACE_SOUTH = 2;
    private static final int FACE_WEST = 3;

    /** {@code facing} 方向索引 → Direction（与 {@code CityLayout.HORIZONTAL} 同序：0北/1东/2南/3西）。 */
    private static final Direction[] FACE_DIR = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};

    /**
     * Item 529 变体哈希：由 (cityId, index) 派生的确定性哈希（replay 一致、跨城不重样）。
     */
    private static long variantHash(int cityId, int index) {
        long h = 0x9E3779B97F4A7C15L ^ (0x9E3779B97F4A7C15L * (long) cityId);
        h = 0x9E3779B97F4A7C15L * (h ^ (0x9E3779B97F4A7C15L * (long) index));
        h = (h ^ (h >>> 30)) * 0xBF58476D1CE4E5B9L;
        h = (h ^ (h >>> 27)) * 0x94D049BB133111EBL;
        return h ^ (h >>> 31);
    }

    /**
     * Item 540：无道路上下文时的确定性兜底朝向（单测/预烘焙用）。朝向真正对齐临街道路
     * 由 {@link #place} 的 {@code facing} 参数负责；这里只为旧调用方保留一个稳定的变体。
     */
    private static int defaultFacing(int cityId, int index) {
        return (int) Math.floorMod(variantHash(cityId, index), 4L);
    }

    /**
     * Item 540：把基准 Plan 旋转到「门口（entranceIndex 那块门）正对临街道路」。
     *
     * <p>门口方块的 {@code DoorBlock.FACING} 是「朝外」的法向——模板里门在 footprint 的临街边上、
     * 门廊在 FACING 一侧（如门 FACING=north、门廊在 -Z/北），FACING 指向街道。所以目标条件就是
     * 「门 FACING == 道路方向」，直接比对即可；此时门落在临街那面墙上。旋转用生成器自带的
     * {@link PlanRotation#rotateClockwise}（state-aware：门/楼梯/方块的 state 一起转），每次重读门
     * FACING 比对，不依赖「顺时针=北→东」的约定。门 FACING 读不到时退回「门口相对 footprint 最近边」
     * 的立面启发式兜底（facadeDir 已是道路方向口径，与这里一致）。</p>
     */
    private static Generator.Plan orientTo(Generator.Plan plan, int targetFacing) {
        if (plan == null) {
            return null;
        }
        Direction want = FACE_DIR[targetFacing & 3];
        Generator.Plan p = plan;
        for (int i = 0; i < 4; i++) {
            Direction df = doorFacing(p);
            if (df != null && df == want) {
                return p;
            }
            p = PlanRotation.rotateClockwise(p);
        }
        p = plan;
        for (int i = 0; i < 4; i++) {
            if (facadeDir(p) == (targetFacing & 3)) {
                return p;
            }
            p = PlanRotation.rotateClockwise(p);
        }
        return p; // 4 次已是恒等；走到这里说明检测不到门，由测试兜底报警。
    }

        /** Item 540：读门口方块的 FACING（朝外法向，指街道）；读不到返回 null，交给立面启发式兜底。 */
    private static Direction doorFacing(Generator.Plan plan) {
        Assembly.McBlock door = doorOf(plan);
        if (door == null) {
            return null;
        }
        try {
            BlockState st = Generator.previewState(door);
            if (st != null && st.getBlock() instanceof DoorBlock) {
                return st.getValue(DoorBlock.FACING);
            }
        } catch (RuntimeException ignored) {
            // previewState 不可用就交给立面启发式兜底
        }
        return null;
    }

    /**
     * Item 540：兜底用——门 FACING 读不到时，从 entrance 方块相对 footprint 的边缘位置反推立面朝向。
     * 门在 footprint 的哪条边上，立面就朝哪边（门在 minZ 边 → 立面朝北）；检测不到门时保守返回南。
     */
    private static int facadeDir(Generator.Plan plan) {
        List<Assembly.McBlock> blocks = plan.blocks();
        if (blocks == null || blocks.isEmpty()) {
            return FACE_SOUTH;
        }
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (Assembly.McBlock b : blocks) {
            if (b.x < minX) minX = b.x;
            if (b.x > maxX) maxX = b.x;
            if (b.z < minZ) minZ = b.z;
            if (b.z > maxZ) maxZ = b.z;
        }
        Assembly.McBlock door = doorOf(plan);
        if (door == null) {
            return FACE_SOUTH;
        }
        int dN = door.z - minZ;
        int dS = maxZ - door.z;
        int dW = door.x - minX;
        int dE = maxX - door.x;
        int nearest = Math.min(Math.min(dN, dS), Math.min(dW, dE));
        if (nearest == dN) return FACE_NORTH;
        if (nearest == dS) return FACE_SOUTH;
        if (nearest == dW) return FACE_WEST;
        return FACE_EAST;
    }

    /**
     * Item 540：取 Plan 里的门口方块。优先信生成器给的 entrance 下标（它指向门口方块本身，
     * 不必按 kind 复核，kind 串不在我们的契约里）；越界才退到扫 {@link Assembly#DOOR} 方块。
     */
    private static Assembly.McBlock doorOf(Generator.Plan plan) {
        List<Assembly.McBlock> blocks = plan.blocks();
        if (blocks == null || blocks.isEmpty()) {
            return null;
        }
        int ei = plan.entranceIndex();
        if (ei >= 0 && ei < blocks.size()) {
            return blocks.get(ei);
        }
        for (Assembly.McBlock b : blocks) {
            if (Assembly.DOOR.equals(b.kind)) {
                return b;
            }
        }
        return null;
    }

    /** Item 540：把（已朝向对齐的）Plan previewState 成相对锚点的方块列表，state 在该步一次性定格。 */
    private static List<GenBlock> previewPlan(Generator.Plan plan) {
        List<Assembly.McBlock> blocks = plan.blocks();
        List<GenBlock> out = new ArrayList<>(blocks.size());
        for (Assembly.McBlock b : blocks) {
            BlockState state = null;
            try {
                state = Generator.previewState(b);
            } catch (Throwable t) {
                LOGGER.warn("[archigenx] previewState 失败 kind={} ({},{},{})：{}", b.kind, b.x, b.y, b.z, t.toString());
            }
            if (state != null) {
                out.add(new GenBlock(b.x, b.y, b.z, state));
            }
        }
        return out;
    }

    /**
     * 生成并落一栋 ArchiGenX 房屋。{@code x0/z0} 是宅基地 minX/minZ，{@code size} 是宅基地边长，
     * {@code floorY} 是地坪。{@code sink} 负责把方块写进 CityLayout 的账本（自带边界裁剪）。
     * 无道路上下文的旧调用方（单测/预烘焙）：朝向用 {@link #defaultFacing(int, int)} 的确定性兜底。
     *
     * @return 生成出的方块数（不含地基平面）。
     */
    /**
     * Item 534 返工：按建筑类型批量预热（后台池并行 + 全批 join）。
     * 住宅档盐 0、模板走 {@code templateId(tier)}，缓存键与既有 {@link #prewarm} 一致 ⇒ 共享同一批
     * 已烘焙户型；市政/餐饮/生活用各自模板 + 种子盐，命中各自烘焙槽位，都不新增烘焙。
     */
    public static void prewarmTypes(int cityId, int tier, int[] indices, HouseTypeCatalog.BuildingType[] types) {
        prewarmTypes(templateId(tier), cityId, tier, indices, types);
    }

    /** Item 687：同 {@link #prewarmTypes(int, int, int[], HouseTypeCatalog.BuildingType[])}，但用指定模板 id（群系模板）。 */
    public static void prewarmTypes(String templateId, int cityId, int tier, int[] indices,
                                    HouseTypeCatalog.BuildingType[] types) {
        int group = BiomeHouseStyle.groupForTemplate(templateId);
        List<Future<?>> futures = new ArrayList<>();
        for (int i = 0; i < indices.length; i++) {
            HouseTypeCatalog.BuildingType type = types[i];
            if (type == null || type == HouseTypeCatalog.BuildingType.RESIDENTIAL) {
                continue;
            }
            String tid = HouseTypeCatalog.templateFor(type, templateId);
            int width = facadeWidthFor(tid, tier, cityId, indices[i], HouseTypeCatalog.profileFor(type).facadeRank());
            // Item 687：全矩阵键与 seed（群系组 + 类型序号），不再用 legacy 盐。
            long key = fullKey(group, tier, type.ordinal(), cityId, indices[i], width, tid);
            if (GENERATED.containsKey(key)) {
                continue;
            }
            final long fKey = key;
            final long fSeed = houseSeedFull(group, tier, type, indices[i]);
            futures.add(GEN_POOL.submit(() -> {
                try {
                    GENERATED.computeIfAbsent(fKey, k -> generatePlan(fSeed, tid, tier, width));
                } catch (Throwable ex) {
                    // 预热失败不致命：place() 会退回同步生成并 WARN。
                }
            }));
        }
        for (Future<?> f : futures) {
            try {
                f.get();
            } catch (Exception ignore) {
            }
        }
    }

    public static int place(int x0, int z0, int size, int floorY, int tier, long layoutSeed, int cityId,
                            int index, BlockState floor, BlockSink sink) {
        return place(x0, z0, size, floorY, tier, layoutSeed, cityId, index, null,
                defaultFacing(cityId, index), floor, sink);
    }

    /**
     * Item 528：同上一重载，但用指定模板 id（群系模板 birch/jungle 等）；传 {@code null} 走 tier 默认模板。
     * 无道路上下文，朝向用 {@link #defaultFacing(int, int)} 的确定性兜底。
     */
    public static int place(int x0, int z0, int size, int floorY, int tier, long layoutSeed, int cityId,
                            int index, String templateId, BlockState floor, BlockSink sink) {
        return place(x0, z0, size, floorY, tier, layoutSeed, cityId, index, templateId,
                defaultFacing(cityId, index), floor, sink);
    }

    /**
     * Item 534：带建筑类型、无道路上下文的落房。朝向用 {@link #defaultFacing(int, int)} 的确定性兜底。
     */
    public static int place(int x0, int z0, int size, int floorY, int tier, long layoutSeed, int cityId,
                            int index, HouseTypeCatalog.BuildingType buildingType, String templateId,
                            BlockState floor, BlockSink sink) {
        return place(x0, z0, size, floorY, tier, layoutSeed, cityId, index, buildingType, templateId,
                defaultFacing(cityId, index), floor, sink);
    }

    /**
     * Item 540：带临街朝向的主实现。{@code facing} 指向临街道路（门口法向必须指向它，北0/东1/南2/西3），
     * 由 {@code CityLayout.buildHouse} 传入 {@code house.doorFacing()} 的方向索引。房屋门口会旋转到该方向。
     */
    public static int place(int x0, int z0, int size, int floorY, int tier, long layoutSeed, int cityId,
                            int index, String templateId, int facing, BlockState floor, BlockSink sink) {
        return place(x0, z0, size, floorY, tier, layoutSeed, cityId, index, HouseTypeCatalog.BuildingType.RESIDENTIAL,
                templateId, facing, floor, sink);
    }

    /**
     * Item 534 返工 + Item 540：带建筑类型与临街朝向的落房。类型 → 模板/种子盐/立面宽度 在此生效，
     * 仍然只调 {@code Generator.blueprint/plan}；朝向走 Plan 层 state-aware 旋转，门口正对临街道路。
     */
    public static int place(int x0, int z0, int size, int floorY, int tier, long layoutSeed, int cityId,
                            int index, HouseTypeCatalog.BuildingType buildingType, String templateId, int facing,
                            BlockState floor, BlockSink sink) {
        HouseTypeCatalog.GenerativeProfile profile = HouseTypeCatalog.profileFor(buildingType);
        String tid = HouseTypeCatalog.templateFor(profile.type(), templateId != null ? templateId : templateId(tier));
        int facadeWidth = facadeWidthFor(tid, tier, cityId, index, profile.facadeRank());
        // Item 687 全量叠加：seed 与缓存键都带 (群系组, tier, 类型, 房位) 全矩阵维度。
        // 群系组必须由传入的群系模板（外层，定风格）反查，不能用 tid：tid 是类型模板（内层，定规模），
        // 会覆盖群系模板，导致群系身份在 seed 维度丢失。
        int group = BiomeHouseStyle.groupForTemplate(templateId != null ? templateId : templateId(tier));
        long seed = houseSeedFull(group, tier, profile.type(), index);
        long key = fullKey(group, tier, profile.type().ordinal(), cityId, index, facadeWidth, tid);

        // Item 540：取基准 Plan（未朝向对齐），按临街 facing 做 Plan 层 state-aware 旋转，再 previewState。
        Generator.Plan base = GENERATED.computeIfAbsent(key, k -> generatePlan(seed, tid, tier, facadeWidth));
        List<GenBlock> gen = base != null ? previewPlan(orientTo(base, facing)) : List.of();
        // Item 528：按城归属的房屋生成日志，供云端视觉门禁解析「同城每栋样式随机区分」与「门口朝路」。
        LOGGER.info("[archigenx] 城#{} 栋#{} 模板={} seed={} facadeWidth={} facing={} → {} 块 type={}",
                cityId, index, tid, seed, facadeWidth, facing, gen.size(), profile.type().name());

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

    /**
     * Item 540：返回「朝向对齐后」主入口门口方块的绝对世界坐标 {@code {x,y,z}}，与 {@link #place}
     * 同一套 seed/facing/偏移逻辑，供 GameTest 精确核验主门是否朝路。{@code orientTo} 比对与这里取的是
     * 同一块门（{@code doorOf(plan) == blocks[entranceIndex]}），所以这里读到的即被对齐到道路方向的法向。
     * 因 {@link #previewPlan} 会跳过 previewState 失败的块（索引与 {@code blocks()} 不一一对应），
     * 这里按「入口块坐标」在生成列表里定位，而非直接用下标。生成失败返回 {@code null}。
     */
    public static int[] entranceDoorWorldPos(int x0, int z0, int size, int floorY, int tier, long layoutSeed,
                                             int cityId, int index, String templateId, int facing) {
        String tid = templateId != null ? templateId : templateId(tier);
        int facadeWidth = facadeWidthFor(tid, tier, cityId, index);
        // Item 687：住宅（typeOrdinal=0）全矩阵键与 seed，与 place() 预热/落房键一致。
        int group = BiomeHouseStyle.groupForTemplate(tid);
        long seed = houseSeedFull(group, tier, HouseTypeCatalog.BuildingType.RESIDENTIAL, index);
        long key = fullKey(group, tier, 0, cityId, index, facadeWidth, tid);
        Generator.Plan base = GENERATED.computeIfAbsent(key, k -> generatePlan(seed, tid, tier, facadeWidth));
        if (base == null) {
            return null;
        }
        Generator.Plan oriented = orientTo(base, facing);
        List<GenBlock> gen = previewPlan(oriented);
        Assembly.McBlock eb = doorOf(oriented);
        if (eb == null || gen.isEmpty()) {
            return null;
        }
        // 按入口块坐标在生成列表里定位（坐标一一对应，避开 previewPlan 的跳过导致的下标错位）。
        GenBlock door = null;
        for (GenBlock b : gen) {
            if (b.rx() == eb.x && b.ry() == eb.y && b.rz() == eb.z) {
                door = b;
                break;
            }
        }
        if (door == null) {
            return null;
        }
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
        int sx = 1;
        int sz = 1;
        if (w > size || d > size) {
            sx = Math.max(1, ceilDiv(w, size));
            sz = Math.max(1, ceilDiv(d, size));
        }
        int offX = sx == 1 ? (size - w) / 2 : 0;
        int offZ = sz == 1 ? (size - d) / 2 : 0;
        int nx = x0 + offX + (door.rx() - minX) / sx;
        int ny = floorY + (door.ry() - minY);
        int nz = z0 + offZ + (door.rz() - minZ) / sz;
        return new int[]{nx, ny, nz};
    }

    private static int ceilDiv(int a, int b) {
        return (a + b - 1) / b;
    }

    /**
     * 真跑 ArchiGenX 生成：blueprint(seed) → plan(params, template)，产出未朝向对齐的基准 Plan。
     * Item 540：previewState 不在这里做——门口转法向在 {@link #place} 里按临街 facing 旋转 Plan 之后才 preview。
     *
     * <p>facadeWidth 必须命中模板实际提供的立面宽度（模板自身 {@code width}，或其 {@code facadeVariants}
     * 的某个键），否则 ArchiGenX 抛「X has no facade of width N」。这里按候选宽度逐个尝试，
     * 取第一个真出 Plan 的；全部未命中返回 null（{@link #place} 只铺地基）。</p>
     */
    private static Generator.Plan generatePlan(long seed, String templateId, int tier, int preferredWidth) {
        List<Integer> candidates = facadeCandidates(templateId);
        // Item 448 随机房屋：先试按 (tier,cityId,index) 选定的立面宽度，让每栋的宽度也错开；
        // 该宽度跑不动再退回其余候选，保证总能落房。Item 540：返回未朝向对齐的基准 Plan，
        // 门口转法向在 {@link #place} 里按临街 facing 现做；全部未命中返回 null（place 只铺地基）。
        for (int w : candidates) {
            if (w == preferredWidth) {
                Generator.Plan out = tryGeneratePlan(seed, w, templateId, tier);
                if (out != null) {
                    return out;
                }
            }
        }
        for (int w : candidates) {
            if (w != preferredWidth) {
                Generator.Plan out = tryGeneratePlan(seed, w, templateId, tier);
                if (out != null) {
                    return out;
                }
            }
        }
        return null;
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
     * Item 534：带类型的立面宽度取序。{@link HouseTypeCatalog.FacadeWidthRank#HASHED} 走旧哈希（住宅行为不变），
     * NARROW/MEDIUM/WIDE 直接取候选序列的窄/中/宽。
     */
    private static int facadeWidthFor(String templateId, int tier, int cityId, int index,
                                      HouseTypeCatalog.FacadeWidthRank rank) {
        List<Integer> candidates = facadeCandidates(templateId);
        if (rank == HouseTypeCatalog.FacadeWidthRank.HASHED || rank == null) {
            return facadeWidthFor(templateId, tier, cityId, index);
        }
        int size = candidates.size();
        if (rank == HouseTypeCatalog.FacadeWidthRank.NARROW) {
            return candidates.get(0);
        }
        if (rank == HouseTypeCatalog.FacadeWidthRank.WIDE) {
            return candidates.get(size - 1);
        }
        return candidates.get(size / 2);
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

    private static Generator.Plan tryGeneratePlan(long seed, int facadeWidth, String templateId, int tier) {
        long t0 = System.nanoTime();
        try {
            JsonArray bp = blueprint(seed);
            if (bp == null) {
                return null;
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
                return null;
            }
            // Item 540：这里不再 previewState——缓存基准 Plan，preview 推迟到 place() 里按临街朝向
            // 旋转之后做。previewState 依赖 BlockState，纯布局阶段拿不到 Level；而 Plan 层旋转是
            // state-aware 的，转完再 preview，门/楼梯的 FACING 才能跟着转。
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            for (Assembly.McBlock b : blocks) {
                minX = Math.min(minX, b.x); maxX = Math.max(maxX, b.x);
                minY = Math.min(minY, b.y); maxY = Math.max(maxY, b.y);
                minZ = Math.min(minZ, b.z); maxZ = Math.max(maxZ, b.z);
            }
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            LOGGER.info("[archigenx] seed={} facadeWidth={} 模板={} → {} 块 bbox={}x{}x{} ({} ms)", seed, facadeWidth,
                    templateId, blocks.size(),
                    maxX - minX + 1, maxZ - minZ + 1, maxY - minY + 1, ms);
            return plan;
        } catch (Throwable t) {
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            LOGGER.warn("[archigenx] seed={} facadeWidth={} 模板={} 该立面宽度跑不动，换下一个候选（{} ms）: {}",
                    seed, facadeWidth, templateId, ms, t.toString());
            return null;
        }
    }

}
