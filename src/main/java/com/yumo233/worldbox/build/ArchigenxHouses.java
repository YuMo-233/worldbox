package com.yumo233.worldbox.build;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import java.util.function.LongSupplier;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.StairsShape;

import com.archigenx.gen.Assembly;
import com.archigenx.gen.BuildingTemplate;
import com.archigenx.gen.Generator;
import com.archigenx.gen.TemplateFiles;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/** 自有住宅部件交由 ArchiGenX 拼装。缓存不含城号、朝向或地域饰面。 */
public final class ArchigenxHouses {

    private static final String[] TEMPLATE_BY_TIER = {"timber", "timber", "default", "brick", "azalea"};

    private ArchigenxHouses() {}

    /** 写方块的回调。CityLayout 的 {@code put} 自带棋盘/雕塑列边界裁剪。 */
    @FunctionalInterface
    public interface BlockSink {
        void put(int x, int y, int z, BlockState state);
    }

    private record Bay(int tier, int width, int depth, int door) {}
    private static volatile BlockState[][] streetColumns;
    private static final ConcurrentHashMap<Integer, List<HouseAssembly.Cell>> HIDES = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Bay, HouseAssembly> BAYS = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<String, BuildingTemplate> TEMPLATES = new ConcurrentHashMap<>();
    private static final ConcurrentHashMap<Long, List<HouseAssembly>> GENERATED = new ConcurrentHashMap<>();

    /** Item 524：房屋几何并行预热用的后台线程池（守护线程，只做纯计算、不碰世界）。 */
    private static final ExecutorService GEN_POOL = Executors.newFixedThreadPool(
            Math.max(1, Math.min(Runtime.getRuntime().availableProcessors(), 8)),
            r -> {
                Thread t = new Thread(r, "worldbox-archigenx-gen");
                t.setDaemon(true);
                return t;
            });

    private static final WarmupQueue WARMUP = new WarmupQueue(GEN_POOL, System::nanoTime, ArchigenxHouses::warmTier);

    private static String templateId(int tier) {
        int t = Math.max(1, Math.min(4, tier));
        return TEMPLATE_BY_TIER[t];
    }

    /** 种子只跟 (tier, index) 走：同一档内不同栋必然不同，跨城同 index 复用同一份几何（省 ONNX 开销）。 */
    private static long houseSeed(int tier, int index) {
        long h = 0x9E3779B97F4A7C15L;
        h = 31 * h + tier;
        h = 31 * h + index;
        return h;
    }

    private static long memoKey(int tier, int index, int facadeWidth) {
        long h = 0x9E3779B97F4A7C15L;
        h = 31 * h + tier;
        h = 31 * h + index;
        h = 31 * h + facadeWidth;
        return h;
    }

    /**
     * Item 524：把一批 (tier, index) 的房屋几何并行预热进 {@link #GENERATED} 缓存。
     *
     * <p>根因：1024 档 GameTest 一帧规划 32 栋房，{@code place()} 的
     * {@code GENERATED.computeIfAbsent((tier,index,facadeWidth))} 每栋 index 递增必 miss，
     * 单栋 ONNX 推理 2~4s，32 栋全在服务端主线程同步跑，单条 tick 超过看门狗 180s 判死。
     * 这里在摆房之前把整批 index 丢到后台线程池并行推理，主线程 join 排空，后续无需再执行推理。</p>
     *
     * <p>ONNX 模型装载只在首次 {@code blueprint} 发生（约 4s、129MB，且非并发安全），
     * 所以第一栋在调用线程同步生成先把 session 装好，其余栋才是对已装载 session 的并发推理
     * （{@code OrtSession.run} 线程安全）。</p>
     */
    public static void prewarm(int tier, int[] indices) {
        if (indices == null || indices.length == 0) {
            return;
        }
        String templateId = templateId(tier);
        int facadeWidth = primaryFacadeWidth(templateId);
        if (cached(tier, indices, facadeWidth)) return;
        WARMUP.awaitScheduled(CityPlots.clampTier(tier));
        List<Integer> missing = new ArrayList<>();
        for (int index : indices) {
            if (!GENERATED.containsKey(memoKey(tier, index, facadeWidth))) {
                missing.add(index);
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        // 第一栋同步生成：把 ONNX 模型装载（一次性、非并发安全）钉在调用线程上。
        int first = missing.get(0);
        GENERATED.computeIfAbsent(memoKey(tier, first, facadeWidth),
                k -> generate(houseSeed(tier, first), templateId));
        if (missing.size() == 1) {
            return;
        }
        List<Future<?>> futures = new ArrayList<>(missing.size() - 1);
        for (int i = 1; i < missing.size(); i++) {
            int index = missing.get(i);
            long key = memoKey(tier, index, facadeWidth);
            long seed = houseSeed(tier, index);
            futures.add(GEN_POOL.submit(
                    () -> GENERATED.computeIfAbsent(key, k -> generate(seed, templateId))));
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
            throw new IllegalStateException("[archigenx] 并行预热失败", e.getCause());
        }
    }

    private static boolean cached(int tier, int[] indices, int facadeWidth) {
        for (int index : indices) {
            if (!GENERATED.containsKey(memoKey(tier, index, facadeWidth))) return false;
        }
        return true;
    }

    /** 同一档在一个后台任务内生成，重试复用已经完成的宅地几何。 */
    public static void prewarmAsync(int tier) {
        WARMUP.schedule(CityPlots.clampTier(tier));
    }

    private static void warmTier(int tier) {
        String template = templateId(tier);
        int width = primaryFacadeWidth(template);
        for (int i = 0; i < CityPlots.HOUSE_CAP[tier]; i++) {
            long seed = houseSeed(tier, i);
            GENERATED.computeIfAbsent(memoKey(tier, i, width), k -> generate(seed, template));
        }
    }

    static boolean readyForTick(int tier) {
        return warmupStatus(tier) == WarmupStatus.READY;
    }

    enum WarmupStatus { PENDING, READY, FAILED }

    static WarmupStatus warmupStatus(int tier) {
        return WARMUP.status(CityPlots.clampTier(tier));
    }

    static final class WarmupQueue {
        private static final long INITIAL_DELAY = TimeUnit.SECONDS.toNanos(1);
        private static final long MAX_DELAY = TimeUnit.SECONDS.toNanos(8);

        private final ConcurrentHashMap<Integer, Attempt> attempts = new ConcurrentHashMap<>();
        private final Executor executor;
        private final LongSupplier clock;
        private final IntConsumer warmTier;

        WarmupQueue(Executor executor, LongSupplier clock, IntConsumer warmTier) {
            this.executor = executor;
            this.clock = clock;
            this.warmTier = warmTier;
        }

        private Attempt schedule(int tier) {
            return attempts.compute(tier, (key, previous) -> {
                if (previous != null && !previous.canRetry()) return previous;
                long delay = previous == null ? INITIAL_DELAY : Math.min(previous.delay * 2, MAX_DELAY);
                Attempt next = new Attempt(key, delay);
                executor.execute(next.task);
                return next;
            });
        }

        WarmupStatus status(int tier) {
            return switch (schedule(tier).task.state()) {
                case RUNNING -> WarmupStatus.PENDING;
                case SUCCESS -> WarmupStatus.READY;
                case FAILED, CANCELLED -> WarmupStatus.FAILED;
            };
        }

        void awaitScheduled(int tier) {
            if (!attempts.containsKey(tier)) return;
            try {
                schedule(tier).task.get();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("[archigenx] 后台预热被中断", e);
            } catch (ExecutionException e) {
                throw new IllegalStateException("[archigenx] 后台预热失败", e.getCause());
            }
        }

        private final class Attempt {
            private final long delay;
            private final FutureTask<Void> task;
            private long retryAt;

            private Attempt(int tier, long delay) {
                this.delay = delay;
                this.task = new FutureTask<>(() -> {
                    try {
                        warmTier.accept(tier);
                    } catch (RuntimeException | Error failure) {
                        retryAt = clock.getAsLong() + delay;
                        throw failure;
                    }
                }, null);
            }

            private boolean canRetry() {
                // FutureTask 发布失败状态时，执行线程已经写入 retryAt。
                return task.state() == Future.State.FAILED && clock.getAsLong() - retryAt >= 0;
            }
        }
    }

    static BuildingTemplate template(int tier) {
        return TEMPLATES.computeIfAbsent(templateId(tier), ArchigenxHouses::load);
    }

    private static int primaryFacadeWidth(String id) {
        return TEMPLATES.computeIfAbsent(id, ArchigenxHouses::load).width;
    }

    private static BuildingTemplate load(String id) {
        String path = "/data/worldbox/house-templates/" + id + ".json";
        try (var stream = ArchigenxHouses.class.getResourceAsStream(path)) {
            if (stream == null) throw new IllegalStateException("缺住宅模板 " + path);
            var json = JsonParser.parseReader(new InputStreamReader(stream, StandardCharsets.UTF_8)).getAsJsonObject();
            BuildingTemplate result = new BuildingTemplate(id, json);
            TemplateFiles.validate(result);
            if (id.equals("timber") && json.has("hide")) readHides(json);
            if (id.equals("azalea")) streetColumns = readStreet(result, json);
            return result;
        } catch (IOException e) {
            throw new IllegalStateException("住宅模板读取失败 " + path, e);
        }
    }

    /** 原库固定加墙、天花和屋顶。保留框架原点与低围，按实际进深沿脊展开皮面横断件。 */
    private static HouseAssembly tent(Bay bay, HouseAssembly frame) {
        int width = bay.width(), back = frame.depth() - 1;
        var strip = HIDES.get(width);
        if (strip == null) throw new IllegalStateException("缺少帐面开间 " + width);
        List<HouseAssembly.Cell> out = new ArrayList<>();
        for (var c : frame.cells()) {
            if (c.roof() || c.trim() || c.state().getBlock() instanceof DoorBlock) continue;
            int column = c.x() + frame.left();
            boolean end = column == 0 || column == width - 1;
            // 五格的外沿是落地披片，原来的两列柱脚向内退一格。
            if (width == 5 && end) {
                if (c.y() == 0) {
                    int foot = c.x() + (column == 0 ? 1 : -1);
                    out.add(new HouseAssembly.Cell(foot, 0, c.z(), c.state(), false, false));
                }
                continue;
            }
            if (width == 5 && Math.abs(c.x()) == 1) continue;
            // 前披自带两个落地边角，各占一格。四格帐的帘边保留到门肩。
            if (width <= 4 && c.z() == 0) {
                if (end) continue;
                if (width == 4 && c.x() != 0 && c.y() == 1) out.add(c);
            }
            if (c.y() == 0 || (c.z() == back && !end && c.y() <= (width == 5 ? 2 : 1))) out.add(c);
        }
        // 中跨脚杆与后围在原下摆位置换材，保留原来的落格顺序。
        var lining = new HashMap<BlockPos, Integer>();
        for (int i = 0; width < 5 && i < out.size(); i++) {
            var c = out.get(i);
            if (c.z() > 0) lining.put(new BlockPos(c.x(), c.y(), c.z()), i);
        }
        for (int z = 0; z <= back; z++) {
            int section = z == 0 ? 0 : z == back ? 2 : 1;
            for (var c : strip) {
                if (c.z() != section) continue;
                int x = c.x() - frame.left();
                var state = c.state();
                // 偶数面宽的门可在两条中心线上，骨脊对门、红边对帘。
                if (width == 4 && frame.left() == 2 && (c.x() == 1 || c.x() == 2)) {
                    x = 3 - c.x() - frame.left();
                    if (state.getBlock() instanceof StairBlock) state = state.rotate(Rotation.CLOCKWISE_180);
                }
                if (x == 0 && c.y() < 2 && z <= 1) throw new IllegalStateException("皮帘遮挡入口");
                Integer old = lining.remove(new BlockPos(x, c.y(), z));
                var cell = new HouseAssembly.Cell(x, c.y(), z, state, old == null, false);
                if (old == null) out.add(cell);
                else out.set(old, cell);
            }
        }
        return new HouseAssembly(List.copyOf(out), frame.left(), frame.right(), frame.depth());
    }

    private static void readHides(JsonObject root) {
        for (int width = 3; width <= 5; width++) {
            // 复用库的部件解析、合法性校验及状态解析，三个切片依次为前披、中披、后披。
            var sample = root.deepCopy();
            sample.remove("facadeVariants");
            sample.addProperty("width", width);
            sample.getAsJsonObject("parts").add("facade", root.getAsJsonObject("hide").get(Integer.toString(width)));
            var sheet = new BuildingTemplate("timber", sample);
            TemplateFiles.validate(sheet);
            List<HouseAssembly.Cell> strip = new ArrayList<>();
            for (var raw : Assembly.sampleComponent(sheet, "facade")) {
                var state = Generator.previewState(raw);
                if (state == null || state.isAir()) throw new IllegalStateException("帐面含未解析的方块");
                strip.add(new HouseAssembly.Cell(raw.x, raw.y, -raw.z, state, true, false));
            }
            HIDES.put(width, List.copyOf(strip));
        }
    }

    /** 原库按宽度选整片立面。把三个单列样件作为一片读取，只替换入口所在墙面完整的补墙列。 */
    private static BlockState[][] readStreet(BuildingTemplate base, JsonObject root) {
        var sample = root.deepCopy();
        sample.remove("facadeVariants");
        sample.addProperty("width", 3);
        sample.getAsJsonObject("parts").add("facade", root.getAsJsonArray("street"));
        var sheet = new BuildingTemplate(base.id, sample);
        TemplateFiles.validate(sheet);
        BlockState[][] columns = new BlockState[4][base.height];
        for (var raw : Assembly.sampleComponent(base, "wall")) {
            if (raw.x == 0 && raw.z == 0) columns[0][raw.y] = Generator.previewState(raw);
        }
        for (var raw : Assembly.sampleComponent(sheet, "facade")) {
            columns[1 + raw.x][raw.y] = Generator.previewState(raw);
        }
        for (var column : columns) {
            for (var block : column) {
                if (block == null || block.isAir()) throw new IllegalStateException("高邸窗件不完整");
            }
        }
        return columns;
    }

    private static List<HouseAssembly.Cell> streetFront(HouseAssembly house, int index) {
        var columns = streetColumns;
        var original = columns[0];
        int left = house.left(), width = left + 1 + house.right();
        int[] matches = new int[width];
        for (var c : house.cells()) {
            if (c.z() != 0 || c.roof() || c.trim() || c.y() >= original.length) continue;
            if (c.state().equals(original[c.y()])) matches[left + c.x()]++;
        }
        // 窄宅保留双窗，轮换低檐小窗与错层窗。宽面每隔一列留一道实柱。
        int style = Math.floorMod(index, 3);
        if (width <= 5 && style == 0) return house.cells();
        var cells = new ArrayList<HouseAssembly.Cell>(house.cells().size());
        for (var c : house.cells()) {
            if (c.z() == 0 && c.x() != 0 && !c.roof() && !c.trim() && c.y() < original.length
                    && matches[left + c.x()] == original.length) {
                int part = style == 2 && c.x() < 0 ? 0 : style;
                if (width > 5) {
                    int neighbor = left + c.x() - Integer.signum(c.x());
                    part = c.x() % 2 == 0 && matches[neighbor] == original.length ? 3 : 0;
                }
                if (part != 0) c = new HouseAssembly.Cell(c.x(), c.y(), 0, columns[part][c.y()], false, false);
            }
            cells.add(c);
        }
        return cells;
    }

    private static List<HouseAssembly> generate(long seed, String id) {
        BuildingTemplate t = TEMPLATES.computeIfAbsent(id, ArchigenxHouses::load);
        JsonArray bp = Generator.blueprint(seed);
        if (bp == null || bp.isEmpty()) throw new IllegalStateException("空住宅蓝图 " + id + " / " + seed);
        Generator.Plan plan = Generator.plan(bp, new Generator.Params(seed, 1.0d, t.width), t);
        if (plan.blocks().isEmpty()) throw new IllegalStateException("空住宅装配 " + id + " / " + seed);
        var original = HouseAssembly.read(plan);
        if (original == null) return List.of();
        // 至多再试一个统一格距。坐标取整、房间连通和屋面都由原库重新计算。
        int extent = Math.max(original.left() + 1 + original.right(), original.depth());
        if (extent <= 5) return List.of(original);
        var fitted = Generator.plan(bp, new Generator.Params(seed, (extent - 1) / 4.0d, 3), t);
        var small = HouseAssembly.read(fitted);
        return small == null ? List.of(original) : List.of(original, small);
    }

    /** 只有平面过大或入口不合法才投影成一个开间，不会再跑 ONNX 或加载原来的五件。 */
    private static HouseAssembly compact(Bay bay) {
        BuildingTemplate t = template(bay.tier());
        int run = Math.max(bay.width(), bay.depth()) - 2;
        int span = bay.tier() == 2 ? Math.clamp(run, 3, 5) : run >= t.width ? t.width : 3;
        JsonArray bp = HouseAssembly.bay(bay.width(), bay.depth(), bay.door());
        var plan = Generator.plan(bp, new Generator.Params(houseSeed(bay.tier(), 0), 1.0d, span), t);
        var result = HouseAssembly.read(plan);
        if (result == null || !result.fits(bay.width(), bay.door(), bay.depth())
                || result.left() != bay.door() || result.right() + bay.door() + 1 != bay.width()
                || result.depth() != bay.depth()) {
            throw new IllegalStateException("宅地开间装配失败 " + bay + " / " + t.id);
        }
        return bay.tier() == 1 && !HIDES.isEmpty() ? tent(bay, result) : result;
    }

    /** 四坡顶外圈会随地界裁掉。只在实际墙头与第一道坡阶之间的空格补檐梁。 */
    private static void tieEaves(List<HouseAssembly.Cell> cells, int height) {
        var walls = new HashSet<Long>();
        var occupied = new HashSet<Long>();
        for (var c : cells) {
            long key = BlockPos.asLong(c.x(), 0, c.z());
            if (c.y() == height - 1 && !c.roof() && !c.trim()) walls.add(key);
            if (c.y() == height) occupied.add(key);
        }
        int count = cells.size();
        for (int i = 0; i < count; i++) {
            var c = cells.get(i);
            if (!c.roof() || c.y() != height + 1 || !(c.state().getBlock() instanceof StairBlock)
                    || c.state().getValue(StairBlock.HALF) != Half.BOTTOM) continue;
            long key = BlockPos.asLong(c.x(), 0, c.z());
            if (!walls.contains(key) || !occupied.add(key)) continue;
            var axis = c.state().getValue(StairBlock.FACING).getClockWise().getAxis();
            var beam = c.state().getValue(StairBlock.SHAPE) == StairsShape.STRAIGHT
                    ? Blocks.OAK_LOG.defaultBlockState().setValue(RotatedPillarBlock.AXIS, axis)
                    : Blocks.STONE_BRICKS.defaultBlockState();
            cells.add(new HouseAssembly.Cell(c.x(), height, c.z(), beam, false, false));
        }
    }

    /** 兼容不带门向的独立调用，约定北向，和实际城市共用落位逻辑。 */
    public static int place(int x0, int z0, int size, int floorY, int tier, long layoutSeed, int cityId,
                            int index, BlockState floor, BlockSink sink) {
        var plot = new CityLayout.House(index, x0, z0, size, floorY, x0 + (size - 1) / 2, z0, Direction.NORTH);
        return place(plot, tier, HouseFinish.WARM, floor, sink);
    }

    static int place(CityLayout.House plot, int tier, HouseFinish finish, BlockState floor, BlockSink sink) {
        return place(plot, tier, finish, floor, sink, false);
    }

    static int place(CityLayout.House plot, int tier, HouseFinish finish, BlockState floor, BlockSink sink,
                     boolean compactOnly) {
        int size = plot.size();
        Direction out = plot.doorFacing();
        int door = switch (out) {
            case NORTH -> plot.doorX() - plot.minX();
            case EAST -> plot.doorZ() - plot.minZ();
            case SOUTH -> plot.maxX() - plot.doorX();
            case WEST -> plot.maxZ() - plot.doorZ();
            default -> throw new IllegalArgumentException("非法门向 " + out);
        };
        if (door < 1 || door >= size - 1) throw new IllegalArgumentException("门落在墙角 " + plot);
        String id = templateId(tier);
        long key = memoKey(tier, plot.index(), primaryFacadeWidth(id));
        List<HouseAssembly> full = compactOnly ? List.of()
                : GENERATED.computeIfAbsent(key, k -> generate(houseSeed(tier, plot.index()), id));
        boolean shelter = tier == 1 && !HIDES.isEmpty();
        HouseAssembly assembly = full.stream().filter(a -> !shelter && a.fits(size, door, size)).findFirst()
                .orElseGet(() -> {
                    // 优先保留原始墙线；实在太宽时，用原平面长宽比确定单间的进深。
                    int depth = size;
                    if (!compactOnly && !shelter && size >= 5) {
                        int inset = full.stream().findFirst().map(a -> {
                            int width = a.left() + a.right() + 1;
                            return Math.clamp(Math.round(size * (1.0 - a.depth() / (double) width)), 0, size - 5);
                        }).orElse(0);
                        depth -= inset + (plot.index() & 1);
                    }
                    return BAYS.computeIfAbsent(new Bay(tier, size, depth, door), ArchigenxHouses::compact);
                });
        Rotation turn = HouseAssembly.turn(out);
        List<HouseAssembly.Cell> placed = new ArrayList<>(assembly.cells().size());
        var cells = tier == 4 ? streetFront(assembly, plot.index()) : assembly.cells();
        for (var local : cells) {
            var cell = local.rotate(turn);
            int x = plot.doorX() + cell.x(), z = plot.doorZ() + cell.z();
            int y = plot.floorY() + 1 + cell.y();
            if (x < plot.minX() || x > plot.maxX() || z < plot.minZ() || z > plot.maxZ()) {
                // 只收回超出宅地的屋面外圈和模板凸饰，居室墙线与门绝不裁剪。
                if (cell.roof() || cell.trim()) continue;
                throw new IllegalStateException("墙线越界 " + plot + " / " + cell);
            }
            if (y > CityLayout.MAX_Y || y <= CityLayout.MIN_Y) {
                throw new IllegalStateException("住宅超高 " + plot + " / " + y);
            }
            placed.add(cell);
        }
        if (tier == 3) tieEaves(placed, template(tier).height);
        for (int z = plot.minZ(); z <= plot.maxZ(); z++) {
            for (int x = plot.minX(); x <= plot.maxX(); x++) sink.put(x, plot.floorY(), z, shelter ? Blocks.DIRT.defaultBlockState() : floor);
        }
        for (var c : placed) {
            sink.put(plot.doorX() + c.x(), plot.floorY() + 1 + c.y(), plot.doorZ() + c.z(),
                    finish.apply(c.state(), tier, c.roof()));
        }
        return placed.size();
    }
}
