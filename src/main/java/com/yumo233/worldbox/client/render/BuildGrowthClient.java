package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.BuildGrowth;
import com.yumo233.worldbox.net.BuildGrowthInbox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Item 372 P2 客户端动画状态：收服务端推的建城生长快照（{@link BuildGrowth}，只读账本），
 * 按时间做「纯视觉插值」：
 * <ul>
 *   <li>落城网格：城第一次出现 → {@link #GRID_MS} 毫秒内由内向外散开，显形后留一会儿再淡出；</li>
 *   <li>道路：从 {@link #ROAD_START_MS} 起追赶服务端已铺占比；</li>
 *   <li>围墙：从 {@link #WALL_START_MS} 起追赶；</li>
 *   <li>房屋：从 {@link #HOUSE_START_MS} 起逐栋追赶各自已铺占比（从下往上冒）。</li>
 * </ul>
 *
 * <p>这里只读快照、不改任何 sim/builder 数据，也不影响真实铺块节奏。</p>
 */
public final class BuildGrowthClient {
    public static final long GRID_MS = 2600L;
    public static final long ROAD_START_MS = 1800L;
    public static final long WALL_START_MS = 3800L;
    public static final long HOUSE_START_MS = 5600L;
    /** 网格在全部显形后再留这么久，然后淡出。 */
    public static final long GRID_HOLD_MS = 9500L;
    public static final long GRID_FADE_MS = 2500L;
    /** 全部铺满且显示进度追平后，覆盖层再留这么久，然后淡出（淡完就彻底不画，交还给真方块）。 */
    public static final long OVERLAY_HOLD_MS = 1200L;
    public static final long OVERLAY_FADE_MS = 700L;
    /** 上一阶段显示到这个比例，下一阶段才起步。 */
    private static final double STAGE_GATE = 0.85;
    private static final long LOG_INTERVAL_NANOS = 350_000_000L;

    private static BuildGrowth.Report report;
    private static final Map<Integer, Anim> ANIMS = new LinkedHashMap<>();
    private static long lastLogNanos;

    private BuildGrowthClient() {
    }

    /** 一座城的显示进度（全部是视觉插值出的 0..1）。 */
    public static final class Anim {
        private final long appearance;
        private final long bornNanos;
        private long lastNanos;
        private double roadShown;
        private double wallShown;
        private double houseShown;
        private double[] houseFrac = new double[0];
        /** 建完的那一刻；0 = 还没完（仍在铺 / 还没追平）。 */
        private long doneNanos;

        private Anim(long appearance, long now) {
            this.appearance = appearance;
            this.bornNanos = now;
            this.lastNanos = now;
        }

        public long ageMillis(long now) {
            return Math.max(0L, (now - bornNanos) / 1_000_000L);
        }

        public double gridReveal(long now) {
            return clamp(ageMillis(now) / (double) GRID_MS);
        }

        public double gridAlpha(long now) {
            long age = ageMillis(now);
            double fadeIn = clamp(age / 450.0);
            double fadeOut = clamp((age - (GRID_MS + GRID_HOLD_MS)) / (double) GRID_FADE_MS);
            return fadeIn * (1.0 - fadeOut);
        }

        public double roadShown() {
            return roadShown;
        }

        public double wallShown() {
            return wallShown;
        }

        public double houseShown() {
            return houseShown;
        }

        public double houseFrac(int index) {
            return index >= 0 && index < houseFrac.length ? houseFrac[index] : 0.0;
        }

        /** 覆盖层（道路/围墙/房屋盒）的整层不透明度：建完留一会儿就淡出，淡完返回 0。 */
        public double overlayAlpha(long now) {
            if (doneNanos == 0L) {
                return 1.0;
            }
            long since = Math.max(0L, (now - doneNanos) / 1_000_000L);
            if (since <= OVERLAY_HOLD_MS) {
                return 1.0;
            }
            return 1.0 - clamp((since - OVERLAY_HOLD_MS) / (double) OVERLAY_FADE_MS);
        }
    }

    public static BuildGrowth.Report report() {
        return report;
    }

    public static Anim anim(int cityId) {
        return ANIMS.get(cityId);
    }

    /** 离开沙盘/换世界时清空：下一次收到快照就当新落城重新演。 */
    public static void reset() {
        report = null;
        ANIMS.clear();
        BuildGrowthInbox.CLIENT.watch(null, 0);
        lastLogNanos = 0L;
    }

    /** 客户端 tick 接收网络线程已重建好的城市表。 */
    public static void poll() {
        BuildGrowthInbox.Frame frame = BuildGrowthInbox.CLIENT.poll();
        if (frame == null) {
            return;
        }
        long now = System.nanoTime();
        List<BuildGrowth.City> cities = new ArrayList<>(frame.cities().size());
        Set<Integer> live = new HashSet<>();
        for (BuildGrowthInbox.CityState entry : frame.cities()) {
            BuildGrowth.City city = entry.city();
            cities.add(city);
            live.add(city.cityId());
            Anim anim = ANIMS.get(city.cityId());
            if (anim == null || anim.appearance != entry.appearance()) {
                ANIMS.put(city.cityId(), new Anim(entry.appearance(), now));
            }
        }
        ANIMS.keySet().removeIf(id -> !live.contains(id));
        report = new BuildGrowth.Report(frame.revision(), frame.gameTimeMillis(), List.copyOf(cities));
    }

    /** 每帧推进显示进度（只读 target，不改任何服务端数据）。 */
    public static void advance(long now) {
        if (report == null) {
            return;
        }
        for (BuildGrowth.City c : report.cities()) {
            Anim a = ANIMS.get(c.cityId());
            if (a == null) {
                continue;
            }
            double dtMs = Math.min(250.0, Math.max(0.0, (now - a.lastNanos) / 1_000_000.0));
            a.lastNanos = now;
            long age = a.ageMillis(now);
            if (age >= ROAD_START_MS) {
                a.roadShown = chase(a.roadShown, c.roadRatio(), dtMs / 1200.0);
            }
            // 后一步只在前一步显示到 0.85 后才起步：服务端铺块顺序不保证 道路→围墙→房屋，
            // 这样画面顺序（网格→道路→围墙→房屋）只由本客户端决定。
            if (stageOpen(a.roadShown, c.roadRatio(), age, WALL_START_MS)) {
                a.wallShown = chase(a.wallShown, c.wallRatio(), dtMs / 1000.0);
            }
            List<BuildGrowth.House> houses = c.houses();
            if (a.houseFrac.length != houses.size()) {
                a.houseFrac = Arrays.copyOf(a.houseFrac, houses.size());
            }
            if (stageOpen(a.wallShown, c.wallRatio(), age, HOUSE_START_MS)) {
                a.houseShown = chase(a.houseShown, c.houseRatio(), dtMs / 900.0);
                for (int i = 0; i < houses.size(); i++) {
                    BuildGrowth.House h = houses.get(i);
                    double target = h.total() <= 0 ? 1.0 : h.placed() / (double) h.total();
                    a.houseFrac[i] = chase(a.houseFrac[i], target, dtMs / 900.0);
                }
            }
            // 铺满且显示进度追平 → 记下完成时刻，覆盖层随后淡出（再涨就重新开始算）。
            boolean filled = c.total() <= 0 || c.placed() >= c.total();
            boolean caught = a.roadShown >= c.roadRatio() - 0.01
                    && a.wallShown >= c.wallRatio() - 0.01
                    && a.houseShown >= c.houseRatio() - 0.01;
            if (filled && caught) {
                if (a.doneNanos == 0L) {
                    a.doneNanos = now;
                }
            } else {
                a.doneNanos = 0L;
            }
        }
        maybeLog(now);
    }

    private static void maybeLog(long now) {
        if (report == null || report.cities().isEmpty()) {
            return;
        }
        if (now - lastLogNanos < LOG_INTERVAL_NANOS) {
            return;
        }
        lastLogNanos = now;
        for (BuildGrowth.City c : report.cities()) {
            Anim a = ANIMS.get(c.cityId());
            if (a == null) {
                continue;
            }
            WorldBoxMod.LOGGER.info(String.format(Locale.ROOT,
                    "[worldbox] build-growth 判据 城#%d 已铺=%d/%d 帧龄=%dms 显示网格=%.3f 显示道路=%.3f 显示围墙=%.3f 显示房屋=%.3f 目标道路=%.3f 目标围墙=%.3f 目标房屋=%.3f",
                    c.cityId(), c.placed(), c.total(), a.ageMillis(now),
                    a.gridReveal(now), a.roadShown(), a.wallShown(), a.houseShown(),
                    c.roadRatio(), c.wallRatio(), c.houseRatio()));
        }
    }

    /** 上一阶段显示够了才放行下一阶段；上一阶段本来就没这类块（目标 0）时隔 2.5 秒放行。 */
    private static boolean stageOpen(double prevShown, double prevTarget, long age, long startMs) {
        if (age < startMs) {
            return false;
        }
        if (prevShown >= STAGE_GATE) {
            return true;
        }
        return prevTarget <= 0.001 && age >= startMs + 2500L;
    }

    private static double chase(double current, double target, double step) {
        if (current >= target) {
            return target;
        }
        return Math.min(target, current + (target - current) * Math.min(1.0, Math.max(0.0, step)) + 0.0001);
    }

    private static double clamp(double value) {
        return Math.max(0.0, Math.min(1.0, value));
    }
}
