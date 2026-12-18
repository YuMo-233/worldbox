package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.internal.SandboxSim.ResidentSpot;
import com.yumo233.worldbox.sim.internal.SandboxSim.Spot;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimStateRecord;

/** 居民名册（ADR 0028 S4）：从 {@link SandboxSim} 整体搬出的名册、落位与名牌相关方法。 */
final class ResidentRoster {

    private final SimState state;
    private final SimConfig config;

    ResidentRoster(SimState state, SimConfig config) {
        this.state = state;
        this.config = config;
    }

    /** 某城当前活着的居民，按出生顺序。返回只读副本 —— 调用方改不到内部名册。 */
    List<Resident> residentsOf(int cityId) {
        List<Resident> roster = this.state.residentsByCity.get(cityId);
        return roster == null ? List.of() : List.copyOf(roster);
    }

    /** 全局居民总数 = 所有城名册长度之和。 */
    int residentCount() {
        int total = 0;
        for (List<Resident> roster : this.state.residentsByCity.values()) {
            total += roster.size();
        }
        return total;
    }

    /** 名册里最大的居民编号；一个居民都没有时返回 0。诊断命令用。 */
    int maxResidentId() {
        int max = 0;
        for (List<Resident> roster : this.state.residentsByCity.values()) {
            for (Resident resident : roster) {
                if (resident.id > max) {
                    max = resident.id;
                }
            }
        }
        return max;
    }

    /** 下一个居民编号（编号只增不复用）。测试与诊断用。 */
    int nextResidentId() {
        return this.state.nextResidentId;
    }

    /**
     * 按编号查一个还活着的居民；查不到返回 null（已经死了、或者 {@code /summon} 出来的散兵不在名册里）。
     * 死亡记账（{@code LivingDeathEvent}）和 {@code /worldbox residents info} 都从这里查。
     */
    Resident resident(int residentId) {
        for (List<Resident> roster : this.state.residentsByCity.values()) {
            for (Resident resident : roster) {
                if (resident.id == residentId) {
                    return resident;
                }
            }
        }
        return null;
    }

    /**
     * 名册入口 ② 的按编号版本：某个居民死了，从名册里把他一个人摘掉，人口同步减 1。
     * 返回摘掉的那条；本来就不在名册里（例如 {@code /summon} 出来的散兵）返回 null。
     *
     * <p>和 {@link #removeResidents} 的区别：死亡是「特定一个人」没了，不是从尾部批量减；
     * 名册的 id 顺序保持原样，不会把后面的居民顶上来。</p>
     */
    Resident removeResident(int residentId) {
        for (Map.Entry<Integer, List<Resident>> entry : this.state.residentsByCity.entrySet()) {
            List<Resident> roster = entry.getValue();
            for (int i = 0; i < roster.size(); i++) {
                if (roster.get(i).id == residentId) {
                    Resident removed = roster.remove(i);
                    syncPopulation(entry.getKey());
                    return removed;
                }
            }
        }
        return null;
    }

    /**
     * 名册入口 ① 的公开版本：给某城刷 {@code count} 个新居民，返回实际加了几个人。
     *
     * <p>{@code /worldbox residents spawn <n>} 走这里：新居民一律 {@link ResidentDuty#CITIZEN}，
     * 编号从 {@link #nextResidentId} 发；实体层的真实体要等下一轮活跃集扫描才生成（1 秒内）。</p>
     */
    int spawnResidents(int cityId, int count) {
        if (count <= 0) {
            return 0;
        }
        int before = rosterSize(cityId);
        addResidents(cityId, count);
        return Math.max(0, rosterSize(cityId) - before);
    }

    /**
     * 按驻军数把每城名册<b>前 N 个（id 升序）</b>标成 {@link ResidentDuty#SOLDIER}，其余 {@link ResidentDuty#CITIZEN}。
     *
     * <p>判据是 {@link City#troops}（tick ② 重算过的驻军数，已经扣掉在外行军的兵）。<b>幂等</b>：
     * 同一天算几次结果都一样 —— 谁当兵只由「驻军数 + id 排序」决定，和上次是什么职业无关，
     * 所以不会出现「一天里兵越算越多」。</p>
     *
     * <p>名册平时就是 id 升序（出生追加、尾部删除），但读档 / 迁移后不保证，这里先判有序、
     * 无序才拷一份排序：日常路径不分配。</p>
     */
    void syncResidentDuties() {
        for (City city : this.state.cities.values()) {
            syncDuties(city);
        }
    }

    /** 单城版（{@code updateCityDaily} 里用，别在城循环里再套一层全城循环）。 */
    void syncDuties(City city) {
        List<Resident> roster = this.state.residentsByCity.get(city.id);
        if (roster == null || roster.isEmpty()) {
            return;
        }
        int soldiers = Math.max(0, Math.min(city.troops, roster.size()));
        if (isSortedById(roster)) {
            applyDuties(roster, soldiers);
        } else {
            List<Resident> sorted = new ArrayList<>(roster);
            sorted.sort(java.util.Comparator.comparingInt(r -> r.id));
            applyDuties(sorted, soldiers);
        }
    }

    private static void applyDuties(List<Resident> roster, int soldiers) {
        for (int i = 0; i < roster.size(); i++) {
            ResidentDuty want = i < soldiers ? ResidentDuty.SOLDIER : ResidentDuty.CITIZEN;
            if (roster.get(i).duty != want) {
                roster.get(i).duty = want;
            }
        }
    }

    private static boolean isSortedById(List<Resident> roster) {
        for (int i = 1; i < roster.size(); i++) {
            if (roster.get(i).id < roster.get(i - 1).id) {
                return false;
            }
        }
        return true;
    }

    /**
     * 以每个玩家为圆心、{@code radius} 格内的居民<b>并集</b>，按 id 升序，最多 {@code limit} 个。
     *
     * <p>位置由 {@link ResidentPlacement} 从城中心撒出来（离城中心最多 12 格），所以先用
     * 「玩家到城中心 ≤ radius + 12」筛城，再逐个居民算精确距离 —— 城多的时候省掉大部分算术。
     * <b>没有玩家 → 空集</b>：沙盘里没人看的时候一份居民都不发，不退化成全图全量。</p>
     */
    List<Resident> activeResidents(java.util.Collection<Spot> centers, double radius, int limit) {
        List<ResidentSpot> spots = activeResidentSpots(centers, radius, limit);
        if (spots.isEmpty()) {
            return List.of();
        }
        List<Resident> out = new ArrayList<>(spots.size());
        for (ResidentSpot spot : spots) {
            out.add(spot.resident());
        }
        return List.copyOf(out);
    }

    /** 活跃居民 + 世界坐标（格）。{@code activeResidents} 的带坐标版，下发快照用。 */
    List<ResidentSpot> activeResidentSpots(java.util.Collection<Spot> centers, double radius, int limit) {
        if (centers == null || centers.isEmpty() || limit <= 0) {
            return List.of();
        }
        double reach = Math.max(0.0, radius) + ResidentPlacement.MAX_OFFSET;
        double reachSq = reach * reach;
        double radiusSq = Math.max(0.0, radius) * Math.max(0.0, radius);
        java.util.TreeMap<Integer, ResidentSpot> hit = new java.util.TreeMap<>();
        for (City city : this.state.cities.values()) {
            if (!anyWithin(centers, city.x, city.z, reachSq)) {
                continue;
            }
            List<Resident> roster = this.state.residentsByCity.get(city.id);
            if (roster == null || roster.isEmpty()) {
                continue;
            }
            int territory = city.territoryRadius();
            for (Resident resident : roster) {
                double rx = ResidentPlacement.x(city.id, resident.id, city.x, territory);
                double rz = ResidentPlacement.z(city.id, resident.id, city.z, territory);
                if (anyWithin(centers, rx, rz, radiusSq)) {
                    hit.putIfAbsent(resident.id, new ResidentSpot(resident, rx, rz));
                }
            }
        }
        if (hit.isEmpty()) {
            return List.of();
        }
        List<ResidentSpot> out = new ArrayList<>(hit.values());
        if (out.size() > limit) {
            out = out.subList(0, limit);
        }
        return List.copyOf(out);
    }

    /**
     * 全盘居民抽样：按城 id 升序，每座城取名册里 id 最小的 {@code perCity} 个人，总数不超过 {@code limit}。
     *
     * <p>给俯瞰段用。{@link #activeResidentSpots} 只认玩家周围 {@code ACTIVE_RADIUS} 格，镜头拉到正交俯瞰
     * 时画面覆盖整张盘、活跃集那圈外空无一人，读出来就是「整张地图只有中央一两个人」——
     * 那不是名册空了，是取数口径只取了身边。这里不做距离筛选：名册本身就是全量的，
     * 每座城抽一批人出来，俯瞰画面里才看得到一簇一簇的居民点。</p>
     *
     * <p>取 id 最小的前 N 个（不是随机）：同一局里两次抽出来的是同一批人，快照指纹稳定，不会每帧抖。
     * 位置仍走 {@link ResidentPlacement}，跟活跃集同源。</p>
     */
    List<ResidentSpot> boardResidentSpots(int perCity, int limit) {
        if (perCity <= 0 || limit <= 0 || this.state.cities.isEmpty()) {
            return List.of();
        }
        List<Integer> cityIds = new ArrayList<>(this.state.cities.keySet());
        cityIds.sort(java.util.Comparator.naturalOrder());
        List<ResidentSpot> out = new ArrayList<>(Math.min(limit, cityIds.size() * perCity));
        for (int cityId : cityIds) {
            if (out.size() >= limit) {
                break;
            }
            City city = this.state.cities.get(cityId);
            List<Resident> roster = this.state.residentsByCity.get(cityId);
            if (city == null || roster == null || roster.isEmpty()) {
                continue;
            }
            int territory = city.territoryRadius();
            int take = 0;
            for (Resident resident : roster) {
                if (take >= perCity || out.size() >= limit) {
                    break;
                }
                out.add(new ResidentSpot(resident,
                        ResidentPlacement.x(cityId, resident.id, city.x, territory),
                        ResidentPlacement.z(cityId, resident.id, city.z, territory)));
                take++;
            }
        }
        return List.copyOf(out);
    }

    private static boolean anyWithin(java.util.Collection<Spot> centers, double x, double z, double distanceSq) {
        for (Spot spot : centers) {
            double dx = spot.x() - x;
            double dz = spot.z() - z;
            if (dx * dx + dz * dz <= distanceSq) {
                return true;
            }
        }
        return false;
    }

    /**
     * 灌居民名册。v4 按条目原样建（未知城的孤儿记录直接丢）；v3 及更早没有居民块，
     * 按每城 {@code population} 用 {@link ResidentNames} 一次性补齐，读进来就和 v4 一样。
     *
     * <p>补齐之后 {@link #nextResidentId} 定在「已用最大编号 + 1」，重进后出生的人不会和老人撞号。</p>
     */
    void restoreResidents(SimStateRecord state) {
        boolean hasBlock = state.dataVersion >= SimStateRecord.RESIDENT_VERSION;
        if (hasBlock && state.residents != null) {
            for (SimStateRecord.ResidentRecord record : state.residents) {
                if (!this.state.cities.containsKey(record.cityId())) {
                    continue; // 城没了的孤儿记录：名册里挂一个没人认领的城没有意义
                }
                this.state.residentsByCity.computeIfAbsent(record.cityId(), id -> new ArrayList<>())
                        .add(new Resident(record.id(), record.cityId(), record.name(),
                                ResidentDuty.fromOrdinal(record.dutyOrdinal()), record.bornDay()));
            }
            this.state.nextResidentId = Math.max(1, maxResidentId() + 1);
        }
        // v3 老档、以及「v4 但某城名册空着」（手改档 / 空局）都从人口补齐；
        // 出生日取 day - (序号 % 20)，同一份档每次读出来的生日一样。
        for (City city : this.state.cities.values()) {
            int missing = Math.max(1, city.population) - rosterSize(city.id);
            if (missing > 0) {
                backfillResidents(city.id, missing);
            }
            syncPopulation(city.id);
        }
        this.state.nextResidentId = Math.max(this.state.nextResidentId, maxResidentId() + 1);
    }

    /** 按人数补齐一座城的空名册（旧档迁移用）。名字用 0 起的城内序号算，生日取 {@code day - (序号 % 20)}。 */
    private void backfillResidents(int cityId, int count) {
        if (count <= 0 || !this.state.cities.containsKey(cityId)) {
            return;
        }
        List<Resident> roster = this.state.residentsByCity.computeIfAbsent(cityId, id -> new ArrayList<>());
        for (int i = 0; i < count; i++) {
            int serial = roster.size();
            int id = this.state.nextResidentId++;
            long born = Math.max(0L, this.state.day - (serial % 20));
            roster.add(new Resident(id, cityId, ResidentNames.name(config.seed(), cityId, serial),
                    ResidentDuty.CITIZEN, born));
        }
    }

    /**
     * 名册入口 ①：出生 / 建城。给某城添 {@code count} 个新居民，编号从 {@link #nextResidentId} 一路发。
     *
     * <p>名字按 {@code (seed, cityId, 居民编号)} 现算；生日是今天。新居民一律 {@link ResidentDuty#CITIZEN}。</p>
     */
    void addResidents(int cityId, int count) {
        if (count <= 0 || !this.state.cities.containsKey(cityId)) {
            return;
        }
        List<Resident> roster = this.state.residentsByCity.computeIfAbsent(cityId, id -> new ArrayList<>());
        for (int i = 0; i < count; i++) {
            int id = this.state.nextResidentId++;
            roster.add(new Resident(id, cityId, ResidentNames.name(config.seed(), cityId, id),
                    ResidentDuty.CITIZEN, this.state.day));
        }
        syncPopulation(cityId);
    }

    /**
     * 名册入口 ②：饥荒 / 超容 / 战死 / 分城迁出。从名册尾部（最新出生的人）开始减，
     * 至少留 1 个人，和 {@link City#population} 的老下限一致。
     *
     * <p>{@code reason} 只用于可读性 / 调试 —— A1 不按死因记账，A3 做家族与战史时在这儿分账。</p>
     */
    void removeResidents(int cityId, int count, String reason) {
        List<Resident> roster = this.state.residentsByCity.get(cityId);
        if (roster == null || count <= 0) {
            syncPopulation(cityId);
            return;
        }
        int removable = Math.min(count, Math.max(0, roster.size() - 1));
        for (int i = 0; i < removable; i++) {
            roster.remove(roster.size() - 1);
        }
        syncPopulation(cityId);
    }

    /**
     * 名册入口 ③：城破易主，整批改归属。{@link Resident#cityId} 是 final，所以用同 id / 同名字 /
     * 同生日 / 同职业重建一个只换城的副本 —— 居民编号和历史（生日）原样保留，不会因为换城
     * 变成「另一个人」。
     *
     * <p>当前 A1 的 {@code captureCity} 是城对象原地换 {@code polityId}，城 id 不变，
     * 所以 tick 里没有跨城迁移的调用点；这个入口按设计留好，A2 / A3 处理屠城幸存者、
     * 难民潮时直接用。</p>
     */
    void transferResidents(int fromCityId, int toCityId) {
        if (fromCityId == toCityId || !this.state.cities.containsKey(toCityId)) {
            return;
        }
        List<Resident> from = this.state.residentsByCity.get(fromCityId);
        if (from == null || from.isEmpty()) {
            syncPopulation(fromCityId);
            syncPopulation(toCityId);
            return;
        }
        List<Resident> to = this.state.residentsByCity.computeIfAbsent(toCityId, id -> new ArrayList<>());
        for (Resident resident : from) {
            to.add(new Resident(resident.id, toCityId, resident.name, resident.duty, resident.bornDay));
        }
        from.clear();
        syncPopulation(fromCityId);
        syncPopulation(toCityId);
    }

    /** 人口只能由名册同步写：{@code population = max(1, 名册人数)}。 */
    void syncPopulation(int cityId) {
        City city = this.state.cities.get(cityId);
        if (city == null) {
            return;
        }
        List<Resident> roster = this.state.residentsByCity.get(cityId);
        city.population = Math.max(1, roster == null ? 0 : roster.size());
    }

    /** 名册人数；没有名册返回 0。内部用，不拷贝。 */
    int rosterSize(int cityId) {
        List<Resident> roster = this.state.residentsByCity.get(cityId);
        return roster == null ? 0 : roster.size();
    }
}
