package com.yumo233.worldbox.sim.internal;

import java.util.AbstractList;
import java.util.AbstractMap;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.RandomAccess;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Predicate;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.Battle;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.SimEnding;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.TrialLifeState;

/**
 * 沙盘模拟一局的全部可变状态（ADR 0028 S1：从 {@link SandboxSim} 的「状态」一节整体机械搬出，行为不变）。
 *
 * <p>包内可见的纯数据载体，字段名、类型、默认值、初始化顺序都与搬家前一致；算法在 {@link SandboxSim}。</p>
 */
final class SimState {

    long day;
    int speed;

    /**
     * 速度节拍器账本：攒够 {@link SandboxSim#TICKS_PER_DAY_AT_1X} 就推一天。
     * 每次服务端 tick 由 {@link SandboxSim#pollAdvance()} 加 {@link #speed}，与墙钟无关 ——
     * 服务器掉 TPS 时时间跟着慢，不会一口气追好几天的帧。换速度档时清零，避免旧档的零头串味。
     */
    int advanceUnits;

    /** 还没补完的跳跃天数（{@code /worldbox time jump} 大跳排队用）。不进存档：重开一局就作废。 */
    int pendingJumpDays;

    /** 城：插入顺序 = id 升序，遍历即确定性。key 是城 id。 */
    final Map<Integer, City> cities = new LinkedHashMap<>();
    final CityTrendLedger cityTrends = new CityTrendLedger();
    final TrialLifeState life = new TrialLifeState();

    /** 军队：同上。 */
    final Map<Integer, Army> armies = new LinkedHashMap<>();

    /** 王国：同上。 */
    final Map<Integer, Polity> polities = new LinkedHashMap<>();

    /** 关系表：key = {@link SimRules#stanceKey(int, int)}。 */
    final Map<Long, Stance> stances = new LinkedHashMap<>();

    /** 进入 TENSION 的那一天，用来算几天后宣战。 */
    final Map<Long, Long> tensionSince = new LinkedHashMap<>();

    /** 进 TENSION 时抽好的宣战延迟天数（确定性，抽一次就定死）。 */
    final Map<Long, Integer> warDelay = new LinkedHashMap<>();

    /**
     * 战后兵力欠账：城 id → 还没补回来的兵数（Item 310）。
     *
     * <p>阵亡不再是「第二天人口重算顺手补满」，而是记一笔欠账，每天只补回
     * {@link SimRules#MANPOWER_RECOVERY_PERCENT}%。不存盘（本单不动存档格式）：读档按已恢复处理。</p>
     */
    final Map<Integer, Integer> manpowerDebt = new LinkedHashMap<>();

    /**
     * 战争进程账：{@link SimRules#stanceKey} → {@link WarState}（Item 310）。
     *
     * <p>一场仗打完不再无条件停战，要看这账本有没有打到「征服 / 守方投降 / 攻方打不动 / 僵持」。
     * 结束之后留着（停战期内可查结局），停战到期或灭国时清掉。不存盘。</p>
     */
    final Map<Long, WarState> warStates = new LinkedHashMap<>();

    /**
     * 事件日志（item 97）：最近 {@link EventLog#MAX_EVENTS} 条，同步给客户端看。
     * 只在主线程写；别的线程先 {@link SandboxSim#snapshot()}。
     */
    final EventLog events = new EventLog();
    final ArrayDeque<SimEnding.ChronicleRow> chronicle = new ArrayDeque<>();

    /** 外交台账（item 99）：同盟 + 停战冷却。 */
    final DiplomacyOffice diplomacy = new DiplomacyOffice();

    /** 是否允许 AI 向玩家王国宣战（默认 true；false = ADR 0020 v1 的硬关）。 */
    boolean aiCanDeclareWarOnPlayer = true;

    /**
     * 结盟读数落日志的出口。默认空实现——纯 Java 单测里没人注入，一行都不打；
     * MC 侧的 {@code SimHost} 会把它接到 {@code LOGGER} 上。
     */
    java.util.function.Consumer<String> allianceLog = line -> { };

    /**
     * 待结算的灭国：政体 id → {@code {凶手政体 id, x, z}}。
     * 攻城发生在 {@link SandboxSim#updateArmies()} 的遍历里，不能当场删集合，攒到这里统一处理。
     */
    final Map<Integer, int[]> pendingEliminations = new LinkedHashMap<>();

    /**
     * item 302：这一局的终局，{@code null} = 还没打完。产生后不再变（冻结），随存档落盘。
     */
    SimEnding ending;

    /**
     * 对局的天数上限（item 302 的 TIME_UP 判定）；{@code 0} = 不限。
     *
     * <p>这是<b>规则</b>不是状态，不进存档：{@code SimHost} 每次推进前从
     * {@code SimRuleSet#maxGameDays()} 现读灌进来（和备战天数一个套路），
     * 纯 Java 单测自己 {@link SandboxSim#setMaxGameDays(int)}。</p>
     */
    int maxGameDays = SimRules.GAME_DAYS_UNLIMITED;

    /** 每座城上次分城是哪天，用来算冷却。 */
    final Map<Integer, Long> lastExpandDay = new LinkedHashMap<>();

    /** 每个王国上次出兵是哪天。 */
    final Map<Integer, Long> lastAttackDay = new LinkedHashMap<>();

    /** 被 {@link SandboxSim#orderExpand(int)} 点过名的城，优先在下次检查日分城。 */
    final Set<Integer> expandRequested = new java.util.LinkedHashSet<>();

    /**
     * 玩家指定的「下一座新城落点」（item 210，A 落点式）。{@code null} = 没指定，走原来的自动选点。
     *
     * <p>只改「往哪长」，不动自动分城的任何触发条件（人口门槛 / 冷却 / 检查周期 / 城数上限）。
     * 落点只对 {@code polityId} 名下的城生效；被真的用掉一次后清空（一次性）。</p>
     */
    final LinkedHashMap<Integer, SandboxSim.ColonyTarget> colonyTargets = new LinkedHashMap<>();

    /** 备战中的皇帝军令，每国至多一条。 */
    final Map<Integer, ArmyService.PendingAttack> pendingAttacks = new LinkedHashMap<>();

    /** 皇帝派出的军队只能攻打下令时指定的王国。 */
    final Map<Integer, Integer> orderedEnemyByArmy = new LinkedHashMap<>();

    final Map<Integer, ColonyExpedition> colonyExpeditions = new LinkedHashMap<>();
    final Set<Integer> newColonies = new LinkedHashSet<>();

    /** 上一次真的把城分出去时，落点是玩家点的那一个还是自动找的。诊断读数用，不进存档。 */
    SandboxSim.ColonyChoice lastExpansionChoice = SandboxSim.ColonyChoice.NONE;

    /** 上一次落点被拒的原因（人话）。没被拒过 / 已经成功用掉过 = 空串。诊断读数用，不进存档。 */
    String lastColonyReject = "";

    /** 上一次落点被拒是第几天（0 = 没被拒过）。诊断读数用，不进存档。 */
    long lastColonyRejectDay;


    /** 积累的生长事件，{@link SandboxSim#drainGrowth()} 取走即清。 */
    final List<CityGrowth> growthQueue = new ArrayList<>();

    /** 积累的战斗结果，{@link SandboxSim#drainBattles()} 取走即清。 */
    final List<Battle> battleQueue = new ArrayList<>();

    /**
     * 战斗历史（最近 {@link SandboxSim#BATTLE_HISTORY_LIMIT} 场），只读调试用。
     * 和 {@link #battleQueue} 互不影响：队列是「待消费」，历史是「留个底」，调试指令抄日志用。
     */
    final List<Battle> battleHistory = new ArrayList<>();

    /** 从开局到现在一共打过多少场（不受历史截断影响）。 */
    int battleTotal = 0;

    int nextCityId = 1;
    int nextArmyId = 1;
    int nextPolityId = 1;

    /**
     * 居民名册：城 id → 该城活着的居民（插入顺序 = 出生顺序）。
     *
     * <p>这是人口的<b>真身</b>：{@link City#population} 只是名册长度的缓存，只能由
     * {@link SandboxSim#syncPopulation(int)} 等人口结算入口写。编号索引由名册集合维护。</p>
     */
    final ResidentRosters residentsByCity = new ResidentRosters();
    final RoyalSuccession royalSuccession = new RoyalSuccession();

    /** 下一个居民编号。1 起自增，世界生命周期内不复用（死人也不回收）。 */
    int nextResidentId = 1;

    /**
     * 野兽表（ADR 0024）：羊 / 狼 / 袭城强盗共用一张表，由模拟层独家持有。
     *
     * <p>它<b>不是</b>名册的一部分：野兽不进 {@code residentsByCity}、不进
     * {@link City#population}、不参与任何外交与战争规则。编号空间也与居民分开
     * （{@link CreatureLedger#nextId()} 独立自增）。</p>
     */
    final CreatureLedger creatures = new CreatureLedger();
    final com.yumo233.worldbox.sim.NearbyActors nearby = new com.yumo233.worldbox.sim.NearbyActors(life);

    /** 野兽层的 tick 序号，同时决定决策相位与随机抽样序号。 */
    long creatureTicks = 0L;

    /** 新城间距（格），默认 {@link SandboxSim#DEFAULT_SETTLE_MIN_DISTANCE}。 */
    int settleMinDistance = SandboxSim.DEFAULT_SETTLE_MIN_DISTANCE;

    /**
     * 军队每天走几格，默认 {@link SimRules#MARCH_SPEED_DEFAULT}（4）。
     * {@code SimHost} 会用 {@code Config.SIM_MARCH_SPEED} 覆盖它。
     */
    int marchSpeed = SimRules.MARCH_SPEED_DEFAULT;

    /**
     * 粮食 +10% 的科技阈值。默认取 {@link SimRules#TECH_FOOD_THRESHOLD}，
     * {@code SimHost} 会用 {@code Config.SIM_TECH_FOOD_THRESHOLD} 覆盖它。
     */
    int techFoodThreshold = SimRules.TECH_FOOD_THRESHOLD;

    /** 玩家王国 id，0 表示还没定。AI 之间才会自动宣战，玩家王国默认不被打。 */
    int playerPolityId;

    /** Item 373：当前急报点名的城 id，0 表示没有。 */
    int alertCityId;

    /** Item 373：急报生效到哪一天（含）；-1 表示从未生效。 */
    long alertUntilDay = -1L;

    /** Item 373：上次发急报是哪天；{@link Long#MIN_VALUE} 表示从未发过。 */
    long lastAlertDay = Long.MIN_VALUE;

    void clearStrategicAlert() {
        alertCityId = 0;
        alertUntilDay = -1L;
        lastAlertDay = Long.MIN_VALUE;
    }

    /**
     * 每个玩家 UUID 名下的王国 id（Item 65 只加字段，不参与任何模拟决策）。
     * 名牌要按玩家 UUID 拉皮肤，多人时各自有各自的国，不能只有 {@link #playerPolityId} 一个。
     */
    final Map<String, Integer> playerPolities = new LinkedHashMap<>();

    /** 上一次自动推进的系统时刻（毫秒），只给界面倒计时用，不参与任何决策。 */
    long lastAdvanceMillis = System.currentTimeMillis();

    record ResidentEntry(int cityId, Resident resident) {}

    /** 只刷新变动过的城市，批量出生、死亡或迁居只需要在下一次按编号查询时更新一次。 */
    static final class ResidentRosters extends AbstractMap<Integer, List<Resident>> {
        private final Map<Integer, List<Resident>> cities = new LinkedHashMap<>();
        private final Set<Entry<Integer, List<Resident>>> entries = Collections.unmodifiableMap(cities).entrySet();
        private final Map<Integer, ResidentEntry> byId = new HashMap<>();
        private final Set<CityRoster> changed = Collections.newSetFromMap(new IdentityHashMap<>());
        private final Set<Integer> duplicateIds = new HashSet<>();

        ResidentEntry find(int id) {
            for (CityRoster roster : changed) {
                for (Resident resident : roster.indexed) {
                    byId.remove(resident.id, new ResidentEntry(roster.cityId, resident));
                }
            }
            for (CityRoster roster : changed) {
                roster.indexed = cities.get(roster.cityId) == roster ? List.copyOf(roster.residents) : List.of();
                for (Resident resident : roster.indexed) {
                    if (byId.putIfAbsent(resident.id, new ResidentEntry(roster.cityId, resident)) != null) {
                        duplicateIds.add(resident.id);
                    }
                }
            }
            changed.clear();
            if (!duplicateIds.contains(id)) return byId.get(id);

            // 手工构造的名册可能有重复编号，保留按城市与名册顺序查找的语义。
            ResidentEntry first = null;
            for (var entry : cities.entrySet()) {
                for (Resident resident : entry.getValue()) {
                    if (resident.id != id) continue;
                    if (first != null) return first;
                    first = new ResidentEntry(entry.getKey(), resident);
                }
            }
            duplicateIds.remove(id);
            if (first == null) byId.remove(id);
            else byId.put(id, first);
            return first;
        }

        @Override public Set<Entry<Integer, List<Resident>>> entrySet() {
            return entries;
        }

        @Override public List<Resident> get(Object cityId) {
            return cities.get(cityId);
        }

        @Override public List<Resident> put(Integer cityId, List<Resident> residents) {
            CityRoster roster = new CityRoster(cityId, residents);
            CityRoster previous = (CityRoster) cities.put(cityId, roster);
            if (previous != null) changed.add(previous);
            changed.add(roster);
            return previous;
        }

        @Override public List<Resident> computeIfAbsent(Integer cityId,
                Function<? super Integer, ? extends List<Resident>> create) {
            List<Resident> roster = cities.get(cityId);
            if (roster != null) return roster;
            List<Resident> residents = create.apply(cityId);
            if (residents == null) return null;
            put(cityId, residents);
            return cities.get(cityId);
        }

        @Override public List<Resident> remove(Object cityId) {
            CityRoster roster = (CityRoster) cities.remove(cityId);
            if (roster != null) changed.add(roster);
            return roster;
        }

        @Override public void clear() {
            cities.clear();
            byId.clear();
            changed.clear();
            duplicateIds.clear();
        }

        private final class CityRoster extends AbstractList<Resident> implements RandomAccess {
            private final int cityId;
            private final List<Resident> residents;
            private List<Resident> indexed = List.of();

            CityRoster(int cityId, List<Resident> residents) {
                this.cityId = cityId;
                this.residents = new ArrayList<>(residents);
            }

            @Override public Resident get(int index) { return residents.get(index); }
            @Override public int size() { return residents.size(); }

            @Override public Resident set(int index, Resident resident) {
                Resident previous = residents.set(index, resident);
                markChanged();
                return previous;
            }

            @Override public void add(int index, Resident resident) {
                residents.add(index, resident);
                membershipChanged();
            }

            @Override public Resident remove(int index) {
                Resident removed = residents.remove(index);
                membershipChanged();
                return removed;
            }

            @Override protected void removeRange(int fromIndex, int toIndex) {
                if (fromIndex == toIndex) return;
                residents.subList(fromIndex, toIndex).clear();
                membershipChanged();
            }

            @Override public boolean removeIf(Predicate<? super Resident> filter) {
                if (!residents.removeIf(filter)) return false;
                membershipChanged();
                return true;
            }

            @Override public boolean removeAll(Collection<?> removals) {
                return removeIf(removals::contains);
            }

            @Override public void sort(Comparator<? super Resident> order) {
                residents.sort(order);
                modCount++;
            }

            private void membershipChanged() {
                modCount++;
                markChanged();
            }

            private void markChanged() {
                if (cities.get(cityId) == this) changed.add(this);
            }
        }
    }
}
