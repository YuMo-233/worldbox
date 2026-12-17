package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.yumo233.worldbox.client.ui.ScreenProjector;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;

/**
 * 目标定位三路（拍照取点 / 当前选中 / 文字方位）的纯函数第一版
 * （Item 373 · 玩法深度 Phase 1 · 活 B）。
 *
 * <p>三路产出同一种 {@link Target}（城 / 军 / 格子），优先级写死：
 * <b>拍照取点 &gt; 当前选中 / 光标 &gt; 文字方位</b>（玩家亲手指的为准）。
 * 文字方位落在同一象限且距离接近时判为有歧义，把候选摆出来让调用方问一句
 * 「你是指赤岸城还是青石城？」。</p>
 *
 * <p>「敌国城」口径（第一版）：不是自己、也不在自己的盟友名单里。想打盟友是更晚的玩法，
 * 第一版先按「外国城」筛。</p>
 */
public final class TargetLocator {

    public static final int KIND_NONE = 0;
    public static final int KIND_CITY = SimSnapshot.SELECT_CITY;
    public static final int KIND_ARMY = SimSnapshot.SELECT_ARMY;
    public static final int KIND_CELL = 3;

    /** 方位候选第二近的距离开到第一近的 1.15 倍以内 → 算「差不多近」，要问一句。 */
    public static final double AMBIGUITY_RATIO = 1.15d;

    /**
     * 定位结果。
     *
     * @param kind  类别（{@link #KIND_NONE} / {@link #KIND_CITY} / {@link #KIND_ARMY} / {@link #KIND_CELL}）
     * @param id    城 id 或军队 id（格子为 0）
     * @param x     世界 x
     * @param z     世界 z
     * @param label 人话标签
     */
    public record Target(int kind, int id, int x, int z, String label) {

        public Target {
            label = label == null ? "" : label;
        }

        public static Target none() {
            return new Target(KIND_NONE, 0, 0, 0, "");
        }

        public boolean found() {
            return kind != KIND_NONE;
        }

        public boolean isCity() {
            return kind == KIND_CITY && id > 0;
        }

        public boolean isArmy() {
            return kind == KIND_ARMY && id > 0;
        }
    }

    /** 方位候选：目标 + 到都城的平面距离。 */
    public record Candidate(Target target, double distance) {}

    /** 文字方位定位结果。{@code ambiguous} 时 {@link #target()} 为空，候选见 {@link #options()}。 */
    public record Directional(Direction.Dir direction, List<Candidate> ranked, boolean ambiguous) {

        public Directional {
            ranked = ranked == null ? List.of() : List.copyOf(ranked);
        }

        /** 唯一命中时的目标；没命中 / 有歧义返回 {@link Target#none()}。 */
        public Target target() {
            return ambiguous || ranked.isEmpty() ? Target.none() : ranked.get(0).target();
        }

        /** 需要反问时摆出来的前两个候选。 */
        public List<Target> options() {
            return ranked.stream().limit(2).map(Candidate::target).toList();
        }
    }

    /** 三路来源。 */
    public enum Source { PHOTO_AIM, SELECTION, DIRECTION, NONE }

    /**
     * 三路合流的结果。
     *
     * @param source    命中的那一路
     * @param target    目标（有歧义 / 都没命中时是 {@link Target#none()}）
     * @param ambiguous 文字方位是否多候选难分
     * @param options   可选项（歧义时 2 个）
     */
    public record Resolution(Source source, Target target, boolean ambiguous, List<Target> options) {

        public Resolution {
            options = options == null ? List.of() : List.copyOf(options);
        }
    }

    private TargetLocator() {}

    /**
     * 当前选中这一路：选中态（城 / 军队）→ 目标；id 已不在快照里就当没有。
     */
    public static Target fromSelection(SimSnapshot snapshot, int kind, int id) {
        if (snapshot == null) {
            return Target.none();
        }
        if (kind == KIND_CITY) {
            CityInfo city = snapshot.city(id);
            if (city == null) {
                return Target.none();
            }
            return cityTarget(snapshot, city);
        }
        if (kind == KIND_ARMY) {
            ArmyInfo army = snapshot.army(id);
            if (army == null) {
                return Target.none();
            }
            return new Target(KIND_ARMY, army.id(), army.x(), army.z(), "军队#" + army.id());
        }
        return Target.none();
    }

    /** 光标点选这一路（{@link ScreenProjector#pick} 的候选）→ 目标。 */
    public static Target fromCursor(SimSnapshot snapshot, ScreenProjector.Candidate candidate) {
        if (candidate == null) {
            return Target.none();
        }
        return fromSelection(snapshot, candidate.kind(), candidate.id());
    }

    /** 光标命中只给 kind/id 时的重载（纯数据，单测方便）。 */
    public static Target fromCursor(SimSnapshot snapshot, int kind, int id) {
        return fromSelection(snapshot, kind, id);
    }

    /**
     * 「当前选中 / 光标」一路的完整取法：先看玩家点选的那座城 / 那支军，
     * 没有有效点选就退到光标指着的城 / 军（{@code ScreenProjector.pick} 的结果）。
     */
    public static Target current(SimSnapshot snapshot, int selectedKind, int selectedId,
                                 ScreenProjector.Candidate cursor) {
        Target selected = fromSelection(snapshot, selectedKind, selectedId);
        if (selected.found()) {
            return selected;
        }
        return fromCursor(snapshot, cursor);
    }

    /** 同上，光标候选只给 kind/id 的重载。 */
    public static Target current(SimSnapshot snapshot, int selectedKind, int selectedId,
                                 int cursorKind, int cursorId) {
        Target selected = fromSelection(snapshot, selectedKind, selectedId);
        if (selected.found()) {
            return selected;
        }
        return fromCursor(snapshot, cursorKind, cursorId);
    }

    /**
     * 拍照取点这一路：坐标落在城疆域内 → 城目标（落到 cityId），否则 → 格子目标（带 whoAt 文案）。
     */
    public static Target fromPoint(SimSnapshot snapshot, int x, int z,
                                   WhoAt.Terrain terrain, int seaLevel) {
        WhoAt.Result who = WhoAt.whoAt(snapshot, x, z, terrain, seaLevel);
        if (who.isCity() && snapshot != null) {
            CityInfo city = snapshot.city(who.cityId());
            if (city != null) {
                return cityTarget(snapshot, city);
            }
        }
        return new Target(KIND_CELL, 0, x, z, who.text());
    }

    /**
     * 文字方位这一路：以玩家都城为原点算八向，筛「非我、非盟友」的城，取最近。
     *
     * @param snapshot     快照
     * @param selfPolityId 玩家政体 id
     * @param dir          方位
     */
    public static Directional locateByDirection(SimSnapshot snapshot, int selfPolityId, Direction.Dir dir) {
        if (snapshot == null || dir == null) {
            return new Directional(dir, List.of(), false);
        }
        PolityInfo self = snapshot.polity(selfPolityId);
        if (self == null) {
            return new Directional(dir, List.of(), false);
        }
        CityInfo capital = snapshot.city(self.capitalCityId());
        if (capital == null) {
            return new Directional(dir, List.of(), false);
        }
        List<Integer> allies = self.allyPolityIds() == null ? List.of() : self.allyPolityIds();
        List<Candidate> ranked = new ArrayList<>();
        for (CityInfo city : snapshot.cities()) {
            if (city.polityId() == selfPolityId || allies.contains(city.polityId())) {
                continue;
            }
            int dx = city.x() - capital.x();
            int dz = city.z() - capital.z();
            if (Direction.of(dx, dz) != dir) {
                continue;
            }
            double distance = Math.sqrt((double) dx * dx + (double) dz * dz);
            ranked.add(new Candidate(cityTarget(snapshot, city), distance));
        }
        ranked.sort(Comparator.comparingDouble(Candidate::distance)
                .thenComparingInt(c -> c.target().id()));
        boolean ambiguous = ranked.size() >= 2
                && ranked.get(1).distance() <= ranked.get(0).distance() * AMBIGUITY_RATIO;
        return new Directional(dir, ranked, ambiguous);
    }

    /** 「东南那个城」：从原话里解析方位再查。 */
    public static Directional locateByText(SimSnapshot snapshot, int selfPolityId, String text) {
        return locateByDirection(snapshot, selfPolityId, Direction.parse(text));
    }

    /**
     * 三路合流：拍照取点 &gt; 当前选中 / 光标 &gt; 文字方位。
     *
     * @param photoAim  拍照取点路的目标（没有传 {@code null} 或 {@link Target#none()}）
     * @param selection 当前选中 / 光标路的目标（没有传 {@code null} 或 {@link Target#none()}）
     * @param text      玩家原话（只在最后一路用来解析方位）
     */
    public static Resolution locate(SimSnapshot snapshot, int selfPolityId,
                                    Target photoAim, Target selection, String text) {
        if (photoAim != null && photoAim.found()) {
            return new Resolution(Source.PHOTO_AIM, photoAim, false, List.of(photoAim));
        }
        if (selection != null && selection.found()) {
            return new Resolution(Source.SELECTION, selection, false, List.of(selection));
        }
        Direction.Dir dir = Direction.parse(text);
        if (dir == null) {
            return new Resolution(Source.NONE, Target.none(), false, List.of());
        }
        Directional directional = locateByDirection(snapshot, selfPolityId, dir);
        if (directional.ranked().isEmpty()) {
            return new Resolution(Source.DIRECTION, Target.none(), false, List.of());
        }
        if (directional.ambiguous()) {
            return new Resolution(Source.DIRECTION, Target.none(), true, directional.options());
        }
        Target chosen = directional.target();
        return new Resolution(Source.DIRECTION, chosen, false, List.of(chosen));
    }

    private static Target cityTarget(SimSnapshot snapshot, CityInfo city) {
        PolityInfo polity = snapshot.polity(city.polityId());
        String label = "城「" + city.name() + "」（"
                + (polity == null ? "未知国家" : polity.name()) + "，#" + city.id() + "）";
        return new Target(KIND_CITY, city.id(), city.x(), city.z(), label);
    }
}
