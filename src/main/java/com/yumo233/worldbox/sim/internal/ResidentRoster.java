package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.internal.SandboxSim.ResidentSpot;
import com.yumo233.worldbox.sim.internal.SandboxSim.Spot;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicBook;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.CityTrend;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentAppearance;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimResidentDeath;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimStateRecord;

/** 居民名册（ADR 0028 S4）：从 {@link SandboxSim} 整体搬出的名册、落位与名牌相关方法。 */
final class ResidentRoster {

    private static final Comparator<Resident> BY_ID = Comparator.comparingInt(resident -> resident.id);

    private final SandboxSim sim;
    private final SimState state;
    private final SimConfig config;

    ResidentRoster(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
        this.config = sim.config;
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
        var entry = this.state.residentsByCity.find(residentId);
        return entry == null ? null : entry.resident();
    }

    /**
     * 名册入口 ② 的按编号版本：某个居民死了，从名册里把他一个人摘掉，人口同步减 1。
     * 返回摘掉的那条；本来就不在名册里（例如 {@code /summon} 出来的散兵）返回 null。
     *
     * <p>和 {@link #removeResidents} 的区别：死亡是「特定一个人」没了，不是从尾部批量减；
     * 名册的 id 顺序保持原样，不会把后面的居民顶上来。</p>
     */
    Resident removeResident(int residentId) {
        return removeResident(residentId, null);
    }

    Resident removeResident(int residentId, SimResidentDeath.Cause cause) {
        var entry = this.state.residentsByCity.find(residentId);
        if (entry == null) return null;
        this.state.residentsByCity.get(entry.cityId()).remove(entry.resident());
        this.state.cityTrends.loss(this.state.cities.get(entry.cityId()), CityTrend.Cause.RESIDENT_DEATH);
        this.state.nearby.invalidateResidentSample();
        syncPopulation(entry.cityId());
        if (cause != null) recordSimulationDeath(entry.resident(), cause);
        return entry.resident();
    }

    /** 城内和在途居民都照常寿终，只有城内的寿终缺位参与当天的出生结算。 */
    Map<Integer, Integer> settleNaturalDeaths() {
        Map<Integer, Integer> localDeaths = new HashMap<>();
        List<Resident> deceased = new ArrayList<>();
        for (var entry : state.residentsByCity.entrySet()) {
            List<Resident> residents = entry.getValue();
            if (!residents.removeIf(resident -> {
                if (resident.ageAt(state.day) < resident.lifespanDays()) return false;
                deceased.add(resident);
                return true;
            })) continue;
            state.cityTrends.loss(state.cities.get(entry.getKey()), CityTrend.Cause.RESIDENT_DEATH);
            syncPopulation(entry.getKey());
            state.nearby.invalidateResidentSample();
            if (!sim.relocating(entry.getKey())) localDeaths.put(entry.getKey(), deceased.size());
            for (Resident resident : deceased) recordSimulationDeath(resident, SimResidentDeath.Cause.OLD_AGE);
            deceased.clear();
        }
        return localDeaths;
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
        applyDuties(inIdOrder(roster), soldiers, city);
    }

    private void applyDuties(List<Resident> roster, int soldiers, City city) {
        ResidentSociety.exchange(roster, city.tier, state.day);
        boolean changed = false;
        for (int i = 0; i < roster.size(); i++) {
            Resident person = roster.get(i);
            boolean conscript = soldiers > 0 && availableForGarrison(person);
            if (conscript) soldiers--;
            ResidentDuty want = conscript ? ResidentDuty.SOLDIER : ResidentDuty.CITIZEN;
            if (roster.get(i).duty != want) {
                roster.get(i).duty = want;
                changed = true;
            }
            var before = person.job;
            person.assignJob(state.day, city.tier);
            changed |= before != person.job;
        }
        // 外援计入总兵力，但不从本城幼儿中征召。反复同步不再扣减外援。
        if (soldiers > 0) {
            int adults = Math.min(city.troops, roster.size()) - soldiers;
            city.troops = (int) Math.min(city.troops, adults + Math.max(0L, city.tributeDelta));
        }
        if (changed) this.state.nearby.invalidateResidentSample();
    }

    private boolean availableForGarrison(Resident resident) {
        return !resident.childAt(state.day)
                && (!sim.usesPhysicalFood() || !protectsLivelihood(resident));
    }

    int garrisonAfterExpedition(City city, List<Resident> passengers, int escort) {
        var roster = state.residentsByCity.get(city.id);
        int troops = Math.max(0, city.troops - escort);
        int local = Math.min(troops, roster.size() - passengers.size());
        var departing = new HashSet<>(passengers);
        int adults = 0;
        for (Resident resident : roster) {
            if (adults == local) break;
            if (!departing.contains(resident) && availableForGarrison(resident)) adults++;
        }
        return adults < local ? (int) Math.min(troops, adults + Math.max(0L, city.tributeDelta)) : troops;
    }

    private static boolean isSortedById(List<Resident> roster) {
        for (int i = 1; i < roster.size(); i++) {
            if (roster.get(i).id < roster.get(i - 1).id) {
                return false;
            }
        }
        return true;
    }

    private static List<Resident> inIdOrder(List<Resident> roster) {
        if (isSortedById(roster)) {
            return roster;
        }
        List<Resident> sorted = new ArrayList<>(roster);
        sorted.sort(BY_ID);
        return sorted;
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
        double radiusSq = Math.max(0.0, radius) * Math.max(0.0, radius);
        java.util.TreeMap<Integer, ResidentSpot> hit = new java.util.TreeMap<>();
        for (City city : this.state.cities.values()) {
            double reach = Math.max(0.0, radius) + state.nearby.residentReach(city);
            var moving = RefugeMigration.position(sim, city.id);
            double x = moving == null ? city.x : moving.x();
            double z = moving == null ? city.z : moving.z();
            if (!anyWithin(centers, x, z, reach * reach)) {
                continue;
            }
            List<Resident> roster = this.state.residentsByCity.get(city.id);
            if (roster == null || roster.isEmpty()) {
                continue;
            }
            for (Resident resident : roster) {
                double rx = state.nearby.residentX(city, resident);
                double rz = state.nearby.residentZ(city, resident);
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
     * 全盘居民抽样：按城 id 升序，每座城优先展示各职业的 {@code perCity} 个人，总数不超过 {@code limit}。
     *
     * <p>给俯瞰段用。{@link #activeResidentSpots} 只认玩家周围 {@code ACTIVE_RADIUS} 格，镜头拉到正交俯瞰
     * 时画面覆盖整张盘、活跃集那圈外空无一人，读出来就是「整张地图只有中央一两个人」——
     * 那不是名册空了，是取数口径只取了身边。这里不做距离筛选：名册本身就是全量的，
     * 每座城抽一批人出来，俯瞰画面里才看得到一簇一簇的居民点。</p>
     *
     * <p>每个职业先取一人，再按名册补齐：同一局里两次抽出来的是同一批人，快照指纹稳定，不会每帧抖。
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
            int take = 0;
            for (Resident resident : sampleOccupations(roster, Math.min(perCity, limit - out.size()))) {
                if (take >= perCity || out.size() >= limit) {
                    break;
                }
                out.add(new ResidentSpot(resident,
                        state.nearby.residentX(city, resident), state.nearby.residentZ(city, resident)));
                take++;
            }
        }
        return List.copyOf(out);
    }

    private static List<Resident> sampleOccupations(List<Resident> roster, int limit) {
        if (roster.size() <= limit) return roster;
        var sample = new ArrayList<Resident>(limit);
        var seen = java.util.EnumSet.noneOf(com.yumo233.worldbox.sim.ResidentJob.class);
        for (Resident r : roster) {
            if (seen.add(r.job)) sample.add(r);
            if (sample.size() == limit) return sample;
        }
        for (Resident r : roster) {
            if (!sample.contains(r)) sample.add(r);
            if (sample.size() == limit) break;
        }
        return sample;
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

    /** 验证档案里的编号，在补齐名册之前恢复发号起点。 */
    static int nextIdForRestore(SimStateRecord state) {
        Map<Integer, Integer> missingByCity = new HashMap<>();
        for (SimStateRecord.CityRecord city : state.cities) {
            missingByCity.put(city.id(), Math.max(0, city.population()));
        }
        int maxId = 0;
        var usedIds = new HashSet<Integer>();
        if (state.dataVersion >= SimStateRecord.RESIDENT_VERSION && state.residents != null) {
            for (SimStateRecord.ResidentRecord record : state.residents) {
                maxId = Math.max(maxId, checkedId(record.id(), usedIds));
                missingByCity.computeIfPresent(record.cityId(), (cityId, missing) -> missing - 1);
            }
        }
        if (state.dataVersion >= SimStateRecord.COLONY_RESIDENT_VERSION) {
            for (SimStateRecord.ColonyExpeditionRecord expedition : state.colonyExpeditions) {
                for (SimStateRecord.ResidentRecord record : expedition.residents()) {
                    maxId = Math.max(maxId, checkedId(record.id(), usedIds));
                }
            }
        }
        int savedNextId = state.dataVersion >= SimStateRecord.RESIDENT_CURSOR_VERSION ? state.nextResidentId : 1;
        int nextId = Math.max(savedNextId, maxId + 1);
        long missing = 0;
        for (int count : missingByCity.values()) {
            missing += Math.max(0, count);
        }
        if (nextId + missing > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("居民编号不足，无法补齐名册");
        }
        return nextId;
    }

    private static int checkedId(int id, HashSet<Integer> usedIds) {
        if (id <= 0 || id == Integer.MAX_VALUE) {
            throw new IllegalArgumentException("居民编号超出范围：" + id);
        }
        if (!usedIds.add(id)) {
            throw new IllegalArgumentException("居民编号重复：" + id);
        }
        return id;
    }

    /** 灌居民名册。丢弃未知城的记录，缺少居民的城市按人口补齐。 */
    void restoreResidents(SimStateRecord state) {
        boolean hasBlock = state.dataVersion >= SimStateRecord.RESIDENT_VERSION;
        if (hasBlock && state.residents != null) {
            for (SimStateRecord.ResidentRecord record : state.residents) {
                if (!this.state.cities.containsKey(record.cityId())) {
                    continue; // 城没了的孤儿记录：名册里挂一个没人认领的城没有意义
                }
                Resident resident = restoreResident(record);
                resident.assignJob(this.state.day, this.state.cities.get(record.cityId()).tier);
                this.state.residentsByCity.computeIfAbsent(record.cityId(), id -> new ArrayList<>()).add(resident);
            }
        }
        // 用原始档案计数补齐旧档。City 构造器把开局人口至少设为 1，不能借此给零人口档补人。
        for (SimStateRecord.CityRecord savedCity : state.cities) {
            int cityId = savedCity.id();
            int missing = Math.max(0, savedCity.population()) - rosterSize(cityId);
            if (missing > 0) {
                backfillResidents(cityId, missing);
            }
            syncPopulation(cityId);
        }
    }

    static Resident restoreResident(SimStateRecord.ResidentRecord record) {
        Resident resident = new Resident(record.id(), record.cityId(), record.name(),
                ResidentDuty.fromOrdinal(record.dutyOrdinal()), record.bornDay(),
                ResidentAppearance.decode(record.appearanceCode(), record.id()));
        resident.parentA = record.parentA();
        resident.parentB = record.parentB();
        resident.lastBirthDay = record.lastBirthDay();
        return resident;
    }

    /** 按人数补齐一座城的空名册（旧档迁移用）。名字用 0 起的城内序号算，生日取 {@code day - (序号 % 20)}。 */
    private void backfillResidents(int cityId, int count) {
        if (count <= 0 || !this.state.cities.containsKey(cityId)) {
            return;
        }
        int firstId = reserveIds(count);
        List<Resident> roster = this.state.residentsByCity.computeIfAbsent(cityId, id -> new ArrayList<>());
        for (int i = 0; i < count; i++) {
            int serial = roster.size();
            int id = firstId + i;
            long born = Math.max(0L, this.state.day - (serial % 20));
            roster.add(new Resident(id, cityId, ResidentNames.name(config.seed(), cityId, serial),
                    ResidentDuty.CITIZEN, born));
            roster.getLast().assignJob(this.state.day, this.state.cities.get(cityId).tier);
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
        int firstId = reserveIds(count);
        List<Resident> roster = this.state.residentsByCity.computeIfAbsent(cityId, id -> new ArrayList<>());
        for (int i = 0; i < count; i++) {
            int id = firstId + i;
            roster.add(new Resident(id, cityId, ResidentNames.name(config.seed(), cityId, id),
                    ResidentDuty.CITIZEN, this.state.day));
            roster.getLast().assignJob(this.state.day, this.state.cities.get(cityId).tier);
        }
        this.state.nearby.invalidateResidentSample();
        syncPopulation(cityId);
    }

    /** 当日粮食和承载量只给名额。双亲必须在同城，直接亲属和同胞不能配对。 */
    int births(City city, int places) {
        var residents = state.residentsByCity.get(city.id);
        if (places <= 0 || residents == null || residents.size() < 2) return 0;
        int count = residents.size();
        int start = Math.floorMod(state.day + city.id, count);
        int born = 0;
        Resident first = null;
        for (int i = 0; i < count && born < places; i++) {
            Resident next = residents.get((start + i) % count);
            if (!next.canParentAt(state.day)) continue;
            if (first == null || related(first, next)) {
                first = next;
                continue;
            }
            int id = reserveIds(1);
            var child = new Resident(id, city.id, ResidentNames.name(config.seed(), city.id, id),
                    ResidentDuty.CITIZEN, state.day, ResidentAppearance.inherit(id, first.appearance, next.appearance));
            child.parentA = first.id;
            child.parentB = next.id;
            ResidentSociety.inherit(child, first, next, city.tier);
            child.assignJob(state.day, city.tier);
            residents.add(child);
            first.lastBirthDay = next.lastBirthDay = state.day;
            first = null;
            born++;
        }
        if (born > 0) {
            state.nearby.invalidateResidentSample();
            syncPopulation(city.id);
        }
        return born;
    }

    private static boolean related(Resident a, Resident b) {
        return a.id == b.parentA || a.id == b.parentB || b.id == a.parentA || b.id == a.parentB
                || hasParent(b, a.parentA) || hasParent(b, a.parentB);
    }

    private static boolean hasParent(Resident resident, int parentId) {
        return parentId > 0 && (resident.parentA == parentId || resident.parentB == parentId);
    }

    private int reserveIds(int count) {
        int firstId = this.state.nextResidentId;
        long nextId = (long) firstId + count;
        if (nextId > Integer.MAX_VALUE) {
            throw new IllegalStateException("居民编号已用尽");
        }
        this.state.nextResidentId = (int) nextId;
        return firstId;
    }

    /**
     * 名册入口 ②：饥荒 / 超容 / 战死 / 分城迁出。从名册尾部（最新出生的人）开始减，
     * 比例减员保留最后一人。个体死亡和显式人口对账可以清空名册。
     *
     * <p>饥荒、超容与战死按实际摘除的居民记死亡账本。</p>
     */
    void removeResidents(int cityId, int count, String reason) {
        List<Resident> roster = this.state.residentsByCity.get(cityId);
        if (roster == null || count <= 0) {
            syncPopulation(cityId);
            return;
        }
        int minimum = "对账".equals(reason) ? 0 : 1;
        int limit = Math.min(count, Math.max(0, roster.size() - minimum));
        boolean preserveWork = sim.usesPhysicalFood() && ("饥荒".equals(reason) || "超容".equals(reason));
        SimResidentDeath.Cause deathCause = switch (reason) {
            case "饥荒" -> SimResidentDeath.Cause.STARVATION;
            case "超容" -> SimResidentDeath.Cause.OVERCAPACITY;
            case "战死" -> SimResidentDeath.Cause.BATTLE_LOSS;
            case null, default -> null;
        };
        int removed = 0;
        for (int i = roster.size() - 1; i >= 0 && removed < limit; i--) {
            if (preserveWork && protectsLivelihood(roster.get(i))) continue;
            Resident resident = roster.remove(i);
            if (deathCause != null) recordSimulationDeath(resident, deathCause);
            removed++;
        }
        if (removed > 0) {
            this.state.nearby.invalidateResidentSample();
            City city = this.state.cities.get(cityId);
            if ("战死".equals(reason)) this.state.cityTrends.loss(city, com.yumo233.worldbox.sim.CityTrend.Cause.BATTLE_LOSS);
            if ("被野兽咬死".equals(reason)) this.state.cityTrends.loss(city, com.yumo233.worldbox.sim.CityTrend.Cause.BEAST_LOSS);
        }
        syncPopulation(cityId);
    }

    /** 按扣损前的驻军人数核对具名士兵。其余战损只记兵力。 */
    void removeGarrisonCasualties(City city, int losses) {
        List<Resident> roster = this.state.residentsByCity.get(city.id);
        if (roster == null || (losses == 0 && city.troops > 0)) {
            return;
        }

        int limit = Math.min(losses, Math.max(0, roster.size() - 1));
        var casualties = new ArrayDeque<Resident>();
        if (limit > 0) {
            int garrisonSlots = city.troops;
            for (Resident person : inIdOrder(roster)) {
                if (person.duty != ResidentDuty.SOLDIER) continue;
                // 驻军人数可能已经在派兵时减少，较高编号的未同步士兵不占名额。
                if (garrisonSlots-- <= 0) break;
                if (person.childAt(state.day) || sim.civic().worker(person.id) != null
                        || protectsLivelihood(person)) continue;
                if (casualties.size() == limit) casualties.removeFirst();
                casualties.addLast(person);
            }
        }

        if (!casualties.isEmpty()) {
            roster.removeAll(new HashSet<>(casualties));
            this.state.cityTrends.loss(city, com.yumo233.worldbox.sim.CityTrend.Cause.BATTLE_LOSS);
            syncPopulation(city.id);
            for (Resident resident : casualties) recordSimulationDeath(resident, SimResidentDeath.Cause.BATTLE_LOSS);
        }
        // 破城后仍在册的旧职务在这里撤掉，防止攻方接管时把旧主居民当成自己的驻军。
        boolean cleared = city.troops == losses && clearGarrisonDuties(city, roster);
        if (!casualties.isEmpty() || cleared) this.state.nearby.invalidateResidentSample();
    }

    private void recordSimulationDeath(Resident resident, SimResidentDeath.Cause cause) {
        if (sim.residentDeathSink == null) return;
        City city = state.cities.get(resident.cityId);
        var polity = city == null ? null : state.polities.get(city.polityId);
        sim.residentDeathSink.accept(new SimResidentDeath(resident.id, resident.cityId,
                polity == null ? "" : polity.race, resident.duty, state.day, cause));
    }

    private boolean clearGarrisonDuties(City city, List<Resident> roster) {
        boolean changed = false;
        int tier = SimRules.tierForPopulation(city.population);
        for (Resident person : roster) {
            if (person.duty != ResidentDuty.SOLDIER) continue;
            person.duty = ResidentDuty.CITIZEN;
            person.assignJob(state.day, tier);
            changed = true;
        }
        return changed;
    }

    /** 先凑齐队员再迁出，发起人及其近亲优先占名额。 */
    List<Resident> departExpedition(int cityId, int count, int initiatorId) {
        List<Resident> passengers = expeditionPassengers(cityId, count, initiatorId);
        if (!passengers.isEmpty()) departExpedition(cityId, passengers);
        return passengers;
    }

    List<Resident> expeditionPassengers(int cityId, int count, int initiatorId) {
        City city = state.cities.get(cityId);
        List<Resident> roster = state.residentsByCity.get(cityId);
        if (city == null || roster == null || count <= 0 || count > roster.size() - Math.max(1, city.troops)) {
            return List.of();
        }
        Resident initiator = null;
        List<Resident> candidates = new ArrayList<>();
        List<Resident> byId = inIdOrder(roster);
        for (int i = byId.size() - 1; i >= 0; i--) {
            Resident person = byId.get(i);
            if (availableForExpedition(person)) {
                candidates.add(person);
                if (person.id == initiatorId) initiator = person;
            }
        }
        if (initiatorId != 0 && (initiator == null || initiator.childAt(state.day))) return List.of();

        var departing = new HashSet<Resident>();
        List<Resident> passengers = new ArrayList<>(count);
        if (initiator != null) {
            passengers.add(initiator);
            departing.add(initiator);
            var coParents = new HashSet<Integer>();
            for (Resident person : roster) {
                if (person.parentA == initiatorId) coParents.add(person.parentB);
                if (person.parentB == initiatorId) coParents.add(person.parentA);
            }
            for (Resident person : candidates) {
                if (passengers.size() == count) break;
                if ((related(initiator, person) || coParents.contains(person.id)) && departing.add(person)) {
                    passengers.add(person);
                }
            }
        }
        for (Resident person : candidates) {
            if (passengers.size() == count) break;
            if (!person.childAt(state.day) && departing.add(person)) passengers.add(person);
        }
        return passengers.size() == count ? List.copyOf(passengers) : List.of();
    }

    void departExpedition(int cityId, List<Resident> passengers) {
        state.residentsByCity.get(cityId).removeAll(new HashSet<>(passengers));
        state.nearby.invalidateResidentSample();
        syncPopulation(cityId);
    }

    /** 老档的开拓队只有人数，落户时按原规则补发编号。 */
    void settleExpedition(City city, ColonyExpedition expedition) {
        if (expedition.residents.isEmpty()) {
            addResidents(city.id, expedition.population);
            return;
        }
        settlePassengers(city, expedition.residents);
    }

    void settlePassengers(City city, List<Resident> passengers) {
        List<Resident> roster = state.residentsByCity.computeIfAbsent(city.id, id -> new ArrayList<>());
        for (Resident passenger : passengers) {
            Resident resident = withCity(passenger, city.id);
            resident.assignJob(state.day, city.tier);
            roster.add(resident);
        }
        roster.sort(BY_ID);
        state.nearby.invalidateResidentSample();
        syncPopulation(city.id);
    }

    /**
     * 名册入口 ③：城破易主，整批改归属。{@link Resident#cityId} 是 final，所以用同 id / 同名字 /
     * 同生日 / 同职业重建一个只换城的副本 —— 居民编号和历史（生日）原样保留，不会因为换城
     * 变成「另一个人」。
     *
     * <p>{@code captureCity} 原地换 {@code polityId}，城 id 不变。每日的少量平民安置走
     * {@link #relocateCivilians}。</p>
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
            to.add(withCity(resident, toCityId));
        }
        from.clear();
        this.state.nearby.invalidateResidentSample();
        syncPopulation(fromCityId);
        syncPopulation(toCityId);
    }

    /** 整城安顿时以原编号合并名册，包括家属与在位国王。 */
    void transferRefuge(int fromCityId, int toCityId) {
        transferResidents(fromCityId, toCityId);
        this.state.residentsByCity.get(toCityId).sort(BY_ID);
    }

    /** 按编号从新到旧选人。近景实体、驻军和当天出生的人留在原城。 */
    Deque<Resident> relocationCandidates(City city, int count, IntPredicate protectedResident) {
        Deque<Resident> candidates = new ArrayDeque<>(count);
        List<Resident> roster = this.state.residentsByCity.get(city.id);
        int garrison = Math.max(0, city.troops);
        int limit = Math.min(count, roster == null ? 0 : roster.size() - Math.max(1, garrison));
        if (limit > 0) {
            List<Resident> byId = inIdOrder(roster);
            for (int i = byId.size() - 1; i >= garrison && candidates.size() < limit; i--) {
                Resident resident = byId.get(i);
                if (resident.duty == ResidentDuty.CITIZEN && resident.bornDay < this.state.day && !resident.childAt(this.state.day)
                        && !protectedResident.test(resident.id) && !protectsLivelihood(resident)) {
                    candidates.addLast(resident);
                }
            }
        }
        return candidates;
    }

    /** 每个入籍名额只带走一个平民。已经落户的人从当日待安置队列摘除。 */
    int relocateCivilians(City fromCity, City toCity, Deque<Resident> candidates, int places) {
        List<Resident> from = this.state.residentsByCity.get(fromCity.id);
        List<Resident> to = this.state.residentsByCity.get(toCity.id);
        if (fromCity.id == toCity.id || fromCity.polityId != toCity.polityId || from == null || to == null) {
            return 0;
        }

        // 驻军重算会征召编号最小的人，给接收城预留足够老兵以免平民到城即转职。
        int baseGarrison = SimRules.garrisonForPopulation(toCity.population + places, toCity.policy);
        int guardLimit = Math.max(toCity.troops, SimRules.garrisonWithTribute(baseGarrison, toCity.tributeDelta, 0));
        if (guardLimit > to.size()) {
            return 0;
        }
        int guardFence = guardLimit == 0 ? 0 : inIdOrder(to).get(guardLimit - 1).id;
        int moved = 0;
        while (moved < places && !candidates.isEmpty() && candidates.getFirst().id > guardFence) {
            Resident resident = candidates.removeFirst();
            if (from.remove(resident)) {
                to.add(withCity(resident, toCity.id));
                moved++;
            }
        }
        if (moved > 0) {
            to.sort(BY_ID);
            this.state.nearby.invalidateResidentSample();
            syncPopulation(fromCity.id);
            syncPopulation(toCity.id);
        }
        return moved;
    }

    /** 避开正在履行本城工单、狩猎、捕鱼或携带猎获的居民。 */
    boolean availableForExpedition(Resident resident) {
        return resident.duty == ResidentDuty.CITIZEN && resident.hazardHealth > 0
                && sim.civic().worker(resident.id) == null && !protectsLivelihood(resident);
    }

    boolean protectsLivelihood(Resident resident) {
        var job = sim.civic().worker(resident.id);
        if (job != null && (job.kind == CivicJob.Kind.FARM || CivicBook.farmMaterial(job) || job.hasCargo())) return true;
        var pursuit = sim.civic().huntPursuit(resident.cityId);
        var cargo = sim.civic().huntCargo(resident.cityId);
        var fishing = sim.civic().fishingOrder(resident.cityId);
        var city = sim.city(resident.cityId);
        return pursuit != null && pursuit.worker() == resident.id || cargo != null && cargo.worker() == resident.id
                || fishing != null && city != null && fishing.owner() == city.polityId && fishing.worker() == resident.id;
    }

    boolean carryingSupplies(int cityId, int residentId) {
        var job = sim.civic().worker(residentId);
        if (job != null && job.hasCargo()) return true;
        var hunt = sim.civic().huntCargo(cityId);
        return hunt != null && hunt.worker() == residentId;
    }

    private static Resident withCity(Resident resident, int cityId) {
        return resident.moveTo(cityId);
    }

    /** 允许名册归零，废弃城市的判定由日结完成。 */
    void syncPopulation(int cityId) {
        City city = this.state.cities.get(cityId);
        if (city == null) {
            return;
        }
        city.population = rosterSize(cityId);
        if (city.population == 0) city.troops = 0;
    }

    /** 名册人数；没有名册返回 0。内部用，不拷贝。 */
    int rosterSize(int cityId) {
        List<Resident> roster = this.state.residentsByCity.get(cityId);
        return roster == null ? 0 : roster.size();
    }
}
