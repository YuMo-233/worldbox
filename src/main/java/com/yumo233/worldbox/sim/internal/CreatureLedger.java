package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureRaid;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.CreatureState;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimResidentDeath;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.internal.behaviour.SimPathGrid;

/**
 * 野兽表 + 一次 tick（ADR 0024 第 1 / 4 / 5 节）。
 *
 * <p>为什么单开一张表而不是塞进 {@link SandboxSim}：{@code SandboxSim} 已经两千多行，
 * 野兽是一个自成一体的子系统（表 / 决策 / 移动 / 袭城），混进去只会让两边都难读。
 * 但**权威仍在模拟层**：本类只在 {@code SandboxSim.tick()} 的第 ⑨ 步被驱动，
 * 所有改动都是模拟状态的一部分，随 {@code SimStateRecord} 落盘。</p>
 *
 * <p>几件定死的事：</p>
 * <ul>
 *   <li><b>编号空间独立</b>：{@link #nextId} 与居民的 {@code nextResidentId} 互不相干，
 *       免得将来做「谁杀了谁」的历史记录时把两套 id 撞成同一个。</li>
 *   <li><b>回收 ≠ 死亡</b>：走出活跃半径只是实体层 {@code discard()}，本表一条都不删（照 ADR 0018 的语义）。</li>
 *   <li>每种野兽的繁衍和迁入合计不超过 {@link #respawnPerDay}，并受各自名额和食物限制。</li>
 *   <li><b>强盗不算野兽</b>：它同表，但不补种、不吃羊、不算进常驻种群（见 {@link CreatureSpecies#residentBeast()}）。</li>
 * </ul>
 */
public final class CreatureLedger implements SimControl.SpeciesCount {

    /*
     * 参数的默认值是「惰性」的：不补种、不自动袭城。
     *
     * 理由：模拟层是纯 Java，配置项它自己读不到，真正开局由 SimHost#shell 把 Config 灌进来
     * （默认 2 头/天、袭城开）。而大量既有单测直接 new 一个 SandboxSim 推天数、断言的是
     * 「没有野兽这一层时」的确定性基线（驻军数、粮库上限、tick 开销）。如果默认就补种，
     * 那些基线会被野兽咬人改掉 —— 那不是回归，是把别的门禁的判据换掉了。
     * 所以默认惰性、由开局入口显式打开；野兽自己的能力（表 / 决策 / 袭城）照样随时可调可用。
     */

    /** 抽签用途：一次决策。 */
    private static final int PURPOSE_DECISION = 1;
    /** 抽签用途：游荡朝向。 */
    private static final int PURPOSE_WANDER = 2;
    /** 抽签用途：补种撒点。 */
    private static final int PURPOSE_SPAWN = 3;

    /** 抽签用途：蝗虫啃粮。 */
    private static final int PURPOSE_EAT = 4;

    private static final float RESIDENT_WOUND_FRACTION = 0.25f;
    private static final float CIVILIAN_DEFENSE_DAMAGE = 2.0f;
    private static final int RAID_FOOD_PER_BANDIT = 5;
    private static final int RAID_GRACE_DAYS = 30;
    private static final int RAID_MARCH_DAYS = 12;
    private static final int RAID_RETREAT_DAYS = 6;
    private static final double RAID_RETREAT_STEP = 6.0;
    private static final int[] RAID_ENTRY_DISTANCES = {64, 48, 32, 20};
    private static final int RAID_MAX_ROUTE_POINTS = 160;

    /*
     * 常驻物种在名册总上限（{@code rosterCap}）里各自占的份额，分母都是 8。
     *
     * 为什么按份额而不是每物种一个固定数：名册总上限是配置项（{@code sim.creatureRosterCap}），
    * 固定数会跟配置脱节。为什么羊狼不各拿一半：总上限还要留给袭城强盗（{@code add()} 按总上限拒绝），
     * 羊 5/8 + 狼 2/8，余量先为强盗留出一队，再分给鼠和野猪。
    */
    private static final int SPECIES_SHARE_DENOMINATOR = 8;
    private static final int SHEEP_SHARE_NUMERATOR = 5;
    private static final int WOLF_SHARE_NUMERATOR = 2;

    /** 一个活跃野兽连同它的世界坐标（格）。 */
    public record CreatureSpot(Creature creature, double x, double z) {}

    /** key = 野兽编号，插入顺序即编号升序，遍历即确定性。 */
    private final Map<Integer, Creature> byId = new LinkedHashMap<>();
    private long sampleVersion;
    private List<SimControl.Point> observedPoints = List.of();
    private double observedRadiusSq;

    /** 袭城记录，按开始顺序。 */
    private final List<CreatureRaid> raids = new ArrayList<>();

    private int nextId = 1;
    private int nextRaidId = 1;

    /** 表上限（{@code sim.creatureRosterCap}）。 */
    private int rosterCap = SimRules.CREATURE_ROSTER_CAP;
    /** 个体决策间隔（tick，{@code sim.creatureAiPeriodTicks}）。 */
    private int aiPeriodTicks = SimRules.CREATURE_AI_PERIOD_TICKS;
    /** 每个物种每天繁衍和迁入的合计上限。 */
    private int respawnPerDay = 0;

    /** 袭城开关与节奏（{@code sim.banditRaid*}）。 */
    private boolean raidEnabled = false;
    private int raidMinDay = SimRules.CREATURE_RAID_MIN_DAY;
    private int raidIntervalDays = SimRules.CREATURE_RAID_INTERVAL_DAYS;

    /** 上次补种是第几天（同一天只补一次）。 */
    private long lastRespawnDay = Long.MIN_VALUE;
    private long lastSurvivalDay = Long.MIN_VALUE;
    /** 上次袭城是第几天；从袭城表里能算出来，读档后不影响节奏。 */
    private long lastRaidDay = Long.MIN_VALUE;

    // ---------------------------------------------------------------- 参数

    /** 更新生物名册上限、决策与生成节奏，保留名册和既有袭城进度。 */
    public void configure(int rosterCap, int aiPeriodTicks, int respawnPerDay,
                          boolean raidEnabled, int raidMinDay, int raidIntervalDays) {
        if ((this.rosterCap == 0) != (rosterCap <= 0)) {
            sampleVersion++;
        }
        this.rosterCap = Math.max(0, rosterCap);
        this.aiPeriodTicks = Math.max(1, aiPeriodTicks);
        this.respawnPerDay = Math.max(0, respawnPerDay);
        this.raidEnabled = raidEnabled;
        this.raidMinDay = Math.max(1, raidMinDay);
        this.raidIntervalDays = Math.max(1, raidIntervalDays);
    }

    public int rosterCap() {
        return rosterCap;
    }

    int aiPeriodTicks() {
        return aiPeriodTicks;
    }

    int respawnPerDay() {
        return respawnPerDay;
    }

    /** 某物种在名册总上限里自己的上限；强盗等非补种物种返回 0。 */
    int speciesCap(CreatureSpecies species) {
        return speciesCap(species, rosterCap);
    }

    private static int speciesCap(CreatureSpecies species, int rosterCap) {
        if (rosterCap <= 0) {
            return 0;
        }
        // 份额按整除会向下取整：名册很小（如 3）时狼的份额算出来是 0，这里保底 1 个名额，
        // 免得小配置下狼永远补不到；总上限仍由 add() 兜底。
        if (species == CreatureSpecies.SHEEP) {
            return Math.max(1, rosterCap * SHEEP_SHARE_NUMERATOR / SPECIES_SHARE_DENOMINATOR);
        }
        if (species == CreatureSpecies.WOLF) {
            return Math.max(1, rosterCap * WOLF_SHARE_NUMERATOR / SPECIES_SHARE_DENOMINATOR);
        }
        // 小名册优先保障既有羊狼和一场袭城。大名册的剩余空间分给鼠群与野猪。
        if (species == CreatureSpecies.RAT || species == CreatureSpecies.BOAR) {
            int spare = rosterCap - speciesCap(CreatureSpecies.SHEEP, rosterCap)
                    - speciesCap(CreatureSpecies.WOLF, rosterCap) - SimRules.CREATURE_RAID_SIZE;
            if (spare >= 2) {
                int boars = spare >= 6 ? spare / 3 : 0;
                return species == CreatureSpecies.BOAR ? boars : spare - boars;
            }
        }
        return 0;
    }

    boolean raidEnabled() {
        return raidEnabled;
    }

    /** 下一头野兽的编号（诊断与测试用；发号只走 {@link #add}）。 */
    public int nextId() {
        return nextId;
    }

    /** 下一场袭城的编号。 */
    int nextRaidId() {
        return nextRaidId;
    }

    // ---------------------------------------------------------------- 表

    /** 全部活着（未被移除）的野兽，只读副本，按编号升序。 */
    public List<Creature> all() {
        return List.copyOf(byId.values());
    }

    /** 由服务器在日结前更新。观察范围独立于真身名额。 */
    public void setObservedPoints(List<SimControl.Point> centers, double radius) {
        observedPoints = List.copyOf(centers);
        double range = Math.max(0, radius);
        observedRadiusSq = range * range;
    }

    public boolean isObserved(double x, double z) {
        for (SimControl.Point center : observedPoints) {
            double dx = x - center.x();
            double dz = z - center.z();
            if (dx * dx + dz * dz <= observedRadiusSq) return true;
        }
        return false;
    }

    boolean combatProtected(SimControl sim, Creature creature) {
        return sim.nearby().hasCreature(creature) || isObserved(creature.x, creature.z);
    }

    /** 远景追猎使用调用方已检查为可通行的目的地。 */
    public boolean moveUnobserved(SimControl sim, Creature creature, double x, double z) {
        if (creature == null || byId.get(creature.id) != creature || creature.isDead()
                || combatProtected(sim, creature) || isObserved(x, z)
                || !Double.isFinite(x) || !Double.isFinite(z)
                || x < 0 || x >= sim.size()
                || z < 0 || z >= sim.size()) return false;
        if (x != creature.x || z != creature.z) {
            setState(creature, CreatureState.FLEE);
            creature.heading = Math.atan2(z - creature.z, x - creature.x);
            creature.targetCityId = 0;
            creature.targetCreatureId = 0;
            creature.x = x;
            creature.z = z;
            sampleVersion++;
        }
        return true;
    }

    /** 名册、模拟位置、状态或血量变化时递增，用于复用服务端的动物样本。 */
    public long sampleVersion() { return sampleVersion; }

    void setState(Creature creature, CreatureState state) {
        if (creature.state != state) {
            creature.state = state;
            sampleVersion++;
        }
    }

    public void setHealth(Creature creature, float health) {
        if (creature.health != health) {
            creature.health = health;
            sampleVersion++;
        }
    }

    /** 按编号查；没有返回 {@code null}。 */
    public Creature byId(int id) {
        return byId.get(id);
    }

    /** 现在有几头（含袭城强盗）。 */
    public int count() {
        return byId.size();
    }

    /** 某个物种有几头。 */
    public int countOf(String speciesKey) {
        int total = 0;
        for (Creature creature : byId.values()) {
            if (creature.species.key().equals(speciesKey)) {
                total++;
            }
        }
        return total;
    }

    /** 常驻野兽（羊 / 狼 / 野猪 / 鼠 / 蝗，不含袭城强盗）有几头。 */
    int residentBeastCount() {
        int total = 0;
        for (Creature creature : byId.values()) {
            if (creature.species.residentBeast()) {
                total++;
            }
        }
        return total;
    }

    /**
     * 往表里加一头。表满（{@link #rosterCap}）时返回 {@code null} 且不加。
     *
     * <p>编号从 {@link #nextId} 发，<b>只增不复用</b>：删掉再增，拿到的号与被删的号不同。</p>
     */
    public Creature add(CreatureSpecies species, double x, double z, long day) {
        if (species == null || byId.size() >= rosterCap) {
            return null;
        }
        Creature creature = new Creature(nextId++, species, x, z, day);
        byId.put(creature.id, creature);
        sampleVersion++;
        return creature;
    }

    /** 便捷重载（出生日取 0，测试与调试用）。 */
    public Creature add(CreatureSpecies species, double x, double z) {
        return add(species, x, z, 0L);
    }

    /**
     * 从表里移除一头（死亡 / 被吃掉 / 被士兵打死）。返回是否真的移除了。
     *
     * <p>{@code reason} 只用于可读性，事件文案由调用方决定（本类不碰 {@code EventLog}，
     * 免得模拟层多一条对 MC / 日志的依赖）。</p>
     */
    public boolean remove(int id, String reason) {
        Creature creature = eraseCreature(id);
        if (creature == null) return false;
        CreatureRaid raid = creature.species.raider() ? raidForCity(creature.targetCityId) : null;
        if (raid != null && !raid.mustering() && raid.banditDeaths >= 0) raid.banditDeaths++;
        return true;
    }

    private Creature eraseCreature(int id) {
        Creature creature = byId.remove(id);
        if (creature != null) sampleVersion++;
        return creature;
    }

    void recordRaidResidentDeath(int cityId) {
        CreatureRaid raid = raidForCity(cityId);
        if (raid != null && !raid.mustering() && raid.residentDeaths >= 0) raid.residentDeaths++;
    }

    /** 清空（读档 / 重开一局）。 */
    public void clear() {
        if (!byId.isEmpty()) sampleVersion++;
        byId.clear();
        raids.clear();
        nextId = 1;
        nextRaidId = 1;
        lastRespawnDay = Long.MIN_VALUE;
        lastSurvivalDay = Long.MIN_VALUE;
        lastRaidDay = Long.MIN_VALUE;
    }

    /**
     * 按存档字段原样建一头野兽（<b>不重发编号</b>）。
     *
     * <p>读档专用：{@link #add} 会把编号重排，而存档里的编号是权威值（居民 / 野兽两套 id 空间都不许撞）。</p>
     */
    void restoreCreature(int id, CreatureSpecies species, double x, double z, float health,
                                CreatureState state, int targetCreatureId, int targetCityId,
                                long bornDay) {
        restoreCreature(id, species, x, z, health, state, targetCreatureId, targetCityId, bornDay, 0);
    }

    void restoreCreature(int id, CreatureSpecies species, double x, double z, float health,
                         CreatureState state, int targetCreatureId, int targetCityId, long bornDay, int herdCityId) {
        Creature creature = new Creature(id, species, x, z, bornDay);
        creature.herdCityId = species == CreatureSpecies.SHEEP ? Math.max(0, herdCityId) : 0;
        creature.health = Math.max(0.0F, health);
        creature.state = state == null ? CreatureState.IDLE : state;
        creature.targetCreatureId = Math.max(0, targetCreatureId);
        creature.targetCityId = Math.max(0, targetCityId);
        byId.put(creature.id, creature);
        sampleVersion++;
    }

    /** 读档后把发号器抬到「不小于存档里的下一个号」，防止新旧编号撞车。 */
    void ensureNextId(int next) {
        this.nextId = Math.max(this.nextId, next);
    }

    /** 按存档字段原样建一条袭城记录（不重发编号）。 */
    void restoreRaid(SimStateRecord.RaidRecord record) {
        CreatureRaid raid = new CreatureRaid(record.id(), record.targetCityId(), record.startDay(), record.remaining());
        raid.stage = CreatureRaid.RaidStage.fromOrdinal(record.stageOrdinal());
        raid.outcome = CreatureRaid.RaidOutcome.fromOrdinal(record.outcomeOrdinal());
        raid.retreatDay = record.retreatDay();
        raid.foodStolen = record.foodStolen();
        raid.banditDeaths = record.banditDeaths();
        raid.residentDeaths = record.residentDeaths();
        raid.survivors = record.survivors();
        raids.add(raid);
        // 袭城节奏靠「上次袭城是哪天」，从表里重算，读档后不会立刻又打一次。
        lastRaidDay = Math.max(lastRaidDay, raid.startDay);
    }

    /** 读档后把袭城发号器抬到「不小于存档里的下一个号」。 */
    void ensureNextRaidId(int next) {
        this.nextRaidId = Math.max(this.nextRaidId, next);
    }

    /**
     * 以每个玩家为圆心、{@code radius} 格内的野兽并集，按编号升序，最多 {@code limit} 个。
     * <b>没有圆心 → 空表</b>（沙盘里没人看的时候一份都不发）。
     */
    public List<CreatureSpot> activeSpots(Collection<SandboxSim.Spot> centers, double radius, int limit) {
        return activeSpots(centers, radius, limit, null);
    }

    /**
     * 同上，但只收 {@code accept} 认的活物（{@code null} = 全收）。
     *
     * <p>筛选发生在名额截断之前，保证被过滤的物种不会占用名额。</p>
     */
    public List<CreatureSpot> activeSpots(Collection<SandboxSim.Spot> centers, double radius, int limit,
                                          java.util.function.Predicate<Creature> accept) {
        if (rosterCap == 0 || centers == null || centers.isEmpty() || limit <= 0) {
            return List.of();
        }
        double radiusSq = Math.max(0.0d, radius) * Math.max(0.0d, radius);
        TreeMap<Integer, CreatureSpot> hit = new TreeMap<>();
        for (Creature creature : byId.values()) {
            if (accept != null && !accept.test(creature)) {
                continue;
            }
            for (SandboxSim.Spot spot : centers) {
                double dx = spot.x() - creature.x;
                double dz = spot.z() - creature.z;
                if (dx * dx + dz * dz <= radiusSq) {
                    hit.put(creature.id, new CreatureSpot(creature, creature.x, creature.z));
                    break;
                }
            }
        }
        if (hit.isEmpty()) {
            return List.of();
        }
        List<CreatureSpot> out = new ArrayList<>(hit.values());
        if (out.size() > limit) {
            out = out.subList(0, limit);
        }
        return List.copyOf(out);
    }

    // ---------------------------------------------------------------- 主 tick

    /**
     * 每天一步：补种 → 袭城推进 → 逐个决策 → 移动 → 远景接触结算。
     *
     * <p>由 {@code SandboxSim.tick()} 的第 ⑨ 步调用（在 ⑧ 粮库收口之后），所以同一天里
     * 名册对账、驻军重算都已经跑完了，野兽这边的伤亡不会和它们互相覆盖。</p>
     *
     * @param sim       权威模拟层（读写名册、城、事件）
     * @param tickIndex 从开局起的 tick 序号，用来算「每 8 tick 决策一次」
     */
    public void tick(SandboxSim sim, long tickIndex) {
        if (sim == null || rosterCap == 0) {
            return;
        }
        long day = sim.day();
        WildlifeEcology ecology = new WildlifeEcology(sim, this, day);
        boolean newDay = day != lastSurvivalDay;
        if (newDay) {
            lastSurvivalDay = day;
            if (!byId.isEmpty()) {
                ecology.survive();
                new SheepHusbandry(sim, this, ecology, day).settle();
            }
        }
        dailyRespawn(sim, respawnPerDay, rosterCap, day);
        raidTick(sim, day);
        if (byId.isEmpty()) {
            return;
        }

        boolean decideAll = aiPeriodTicks <= 1;
        // 名册快照复用于局部索引。伤害结算可以在遍历时删表。
        List<Creature> animals = all();
        animals.forEach(ecology::index);
        // 群体先感知，再移动。先迈步的同伴仍能给这一轮的兽群预警。
        Set<Integer> pursued = new HashSet<>();
        for (City city : sim.cities()) {
            var pursuit = sim.civic().huntPursuit(city.id);
            if (pursuit != null && !pursuit.recalled()) pursued.add(pursuit.prey());
        }
        Set<Creature> guided = new HashSet<>();
        for (Creature creature : animals) {
            if (!creature.isDead() && !pursued.contains(creature.id)
                    && !(creature.species.raider() && creature.targetCityId > 0)
                    && creature.state != CreatureState.MARCH && ecology.guide(creature)) {
                guided.add(creature);
            }
        }
        CreatureService contacts = new CreatureService(sim);
        for (Creature creature : animals) {
            if (!byId.containsKey(creature.id) || pursued.contains(creature.id)) {
                continue;
            }
            // 决策按编号分相：{@code tickIndex % period == id % period}。全表同相的话，
            // 新生的野兽要等到下一个整除点才动（最多站 8 天，够被驻军砍死两轮了），
            // 分相之后每头各有各的节拍，同一 tick 上要算的个体也少，摊得更平。
            boolean decideNow = decideAll
                    || Math.floorMod(tickIndex, aiPeriodTicks) == Math.floorMod(creature.id, aiPeriodTicks);
            boolean guidedMove = guided.contains(creature);
            if (decideNow && !guidedMove) {
                decide(sim, creature, tickIndex, ecology);
            }
            double oldX = creature.x;
            double oldZ = creature.z;
            SandboxSim.ResidentSpot target = raidResidentTarget(sim, contacts, creature);
            boolean protectedBeforeMove = combatProtected(sim, creature);
            move(sim, creature, guidedMove, ecology, contacts, target);
            ecology.trackMove(creature, oldX, oldZ);
            if (!protectedBeforeMove) resolveContact(sim, contacts, creature, target);
            if (creature.isDead()) {
                remove(creature.id, "血尽");
            }
        }
        if (newDay) {
            ecology.settleCropLoss();
        }
    }

    /** 自然繁衍与外地迁入共用每日预算；物种上限之外还要服从名册总上限。 */
    public void dailyRespawn(SandboxSim sim, int perDay, int cap, long day) {
        if (sim == null || perDay <= 0 || cap <= 0 || day == lastRespawnDay) {
            return;
        }
        lastRespawnDay = day;
        int limit = Math.min(cap, rosterCap);
        WildlifeEcology ecology = new WildlifeEcology(sim, this, day);
        for (CreatureSpecies species : CreatureSpecies.ALL) {
            int budget = Math.min(perDay, limit - count());
            int share = speciesCap(species, limit);
            if (share > 0 && budget > 0) {
                ecology.repopulate(species, budget, share);
            }
        }
    }

    // ---------------------------------------------------------------- 决策

    /**
     * 一次决策只出一条行为（ADR 0024 第 5 节）。
     *
     * <p>候选表是野兽自己的，与居民那份（回家 / 求职 / 进食）不同源；但「优先级层压权重、
     * 权重只在同层比、一次只出一条」的语义与抽签工具是共用的。</p>
     */
    private void decide(SandboxSim sim, Creature creature, long tickIndex, WildlifeEcology ecology) {
        if (creature.species.raider()) {
            // 强盗不听候选表：它只有一个任务——朝目标城走。
            if (creature.state == CreatureState.FLEE && creature.targetCityId > 0) return;
            setState(creature, creature.targetCityId > 0 ? CreatureState.MARCH : CreatureState.WANDER);
            return;
        }
        if (creature.state == CreatureState.MARCH) {
            return;
        }
        if (creature.species.eatsCrops() && tryEatCrops(sim, creature, tickIndex)) {
            // 蝗虫这 tick 在啃粮库：吃上了就不再去走捕猎 / 游荡候选表。
            return;
        }
        Creature prey = ecology.nearestPrey(creature, SimRules.CREATURE_SIGHT_RADIUS);
        boolean hurt = creature.health <= creature.species.maxHealth() * SimRules.CREATURE_FLEE_HEALTH_RATIO;

        List<WeightedDraw.Candidate> candidates = new ArrayList<>(4);
        candidates.add(new WeightedDraw.Candidate("IDLE", 0, SimRules.CREATURE_WEIGHT_IDLE, true));
        candidates.add(new WeightedDraw.Candidate("WANDER", 0, SimRules.CREATURE_WEIGHT_WANDER, true));
        boolean canHunt = creature.species.hostile() && prey != null;
        candidates.add(new WeightedDraw.Candidate("HUNT", 2, SimRules.CREATURE_WEIGHT_HUNT, canHunt));
        candidates.add(new WeightedDraw.Candidate("FLEE", 3, SimRules.CREATURE_WEIGHT_FLEE, hurt));

        long bits = SimRandom.bits(sim.seed(), creature.id, PURPOSE_DECISION,
                (int) (tickIndex & 0x7FFFFFFFL));
        String pick = WeightedDraw.draw(candidates, bits);
        if (pick == null) {
            pick = "IDLE";
        }
        switch (pick) {
            case "HUNT" -> {
                setState(creature, CreatureState.HUNT);
                creature.targetCreatureId = prey.id;
                creature.targetCityId = 0;
            }
            case "FLEE" -> {
                setState(creature, CreatureState.FLEE);
                creature.targetCreatureId = 0;
                creature.targetCityId = 0;
            }
            case "WANDER" -> setWander(sim, creature, tickIndex);
            default -> {
                setState(creature, CreatureState.IDLE);
                creature.targetCreatureId = 0;
                creature.targetCityId = 0;
            }
        }
    }

    private void setWander(SandboxSim sim, Creature creature, long tickIndex) {
        setState(creature, CreatureState.WANDER);
        creature.targetCreatureId = 0;
        creature.targetCityId = 0;
        creature.heading = SimRandom.unit(sim.seed(), creature.id, PURPOSE_WANDER,
                (int) (tickIndex & 0x7FFFFFFFL)) * Math.PI * 2.0d;
    }

    // ---------------------------------------------------------------- 移动

    /** 按状态朝目标走一步；越出棋盘就夹回边界内。 */
    private void move(SandboxSim sim, Creature creature, boolean guided, WildlifeEcology ecology,
                      CreatureService contacts, SandboxSim.ResidentSpot residentTarget) {
        City raidCity = creature.species.raider() ? sim.city(creature.targetCityId) : null;
        if (raidCity != null) {
            moveRaidBandit(sim, creature, contacts, raidCity, residentTarget);
            return;
        }
        // 模拟层一个 tick 就是一个「天」，所以速度表里的格/天直接用，不再除补间数。
        double speed = creature.species.moveSpeed();
        double dirX = 0.0d;
        double dirZ = 0.0d;
        boolean moves = false;

        switch (creature.state) {
            case WANDER -> {
                dirX = Math.cos(creature.heading);
                dirZ = Math.sin(creature.heading);
                moves = true;
            }
            case HUNT, MARCH -> {
                double[] target = targetPoint(sim, creature, residentTarget);
                if (target == null) {
                    setWander(sim, creature, 0L);
                    dirX = Math.cos(creature.heading);
                    dirZ = Math.sin(creature.heading);
                    moves = true;
                } else {
                    double vx = target[0] - creature.x;
                    double vz = target[1] - creature.z;
                    double length = Math.sqrt(vx * vx + vz * vz);
                    if (length > 1.0E-6d) {
                        dirX = vx / length;
                        dirZ = vz / length;
                        moves = true;
                        if (creature.state == CreatureState.MARCH) speed *= SimRules.CREATURE_MARCH_SPEED_FACTOR;
                        speed = Math.min(speed, length);
                    }
                }
            }
            case FLEE -> {
                if (guided) {
                    dirX = Math.cos(creature.heading);
                    dirZ = Math.sin(creature.heading);
                    moves = true;
                    break;
                }
                double[] threat = nearestThreatPoint(sim, creature);
                if (threat == null) {
                    setWander(sim, creature, 0L);
                    dirX = Math.cos(creature.heading);
                    dirZ = Math.sin(creature.heading);
                    moves = true;
                } else {
                    double vx = creature.x - threat[0];
                    double vz = creature.z - threat[1];
                    double length = Math.sqrt(vx * vx + vz * vz);
                    if (length > 1.0E-6d) {
                        dirX = vx / length;
                        dirZ = vz / length;
                        moves = true;
                    }
                }
            }
            default -> {
                // IDLE：站着。
            }
        }
        if (!moves) {
            if (sim.nearby().steer(creature, creature.x, creature.z)
                    || !ecology.hot((int) Math.floor(creature.x), (int) Math.floor(creature.z))) return;
            dirX = Math.cos(creature.heading);
            dirZ = Math.sin(creature.heading);
        }
        if (sim.nearby().hasCreature(creature)) {
            // 低速时也给导航留几步前瞻，捕猎和进军到目标即止。
            double length = Math.max(3.0, 2.5 * speed);
            if (creature.state == CreatureState.HUNT || creature.state == CreatureState.MARCH) {
                double[] destination = targetPoint(sim, creature, residentTarget);
                if (destination != null) length = Math.min(length,
                        Math.hypot(destination[0] - creature.x, destination[1] - creature.z));
            }
            sim.nearby().steer(creature,
                    clamp(creature.x + dirX * length, sim.worldMinBlock() + 1.0, sim.worldMaxBlock() - 1.0),
                    clamp(creature.z + dirZ * length, sim.worldMinBlock() + 1.0, sim.worldMaxBlock() - 1.0));
            return;
        }
        double x = clamp(creature.x + dirX * speed, sim.worldMinBlock() + 1.0d, sim.worldMaxBlock() - 1.0d);
        double z = clamp(creature.z + dirZ * speed, sim.worldMinBlock() + 1.0d, sim.worldMaxBlock() - 1.0d);
        if (ecology.crossesHeat(creature, x, z)) {
            double angle = ecology.detour(creature, Math.atan2(dirZ, dirX), speed);
            if (!Double.isFinite(angle)) return;
            x = creature.x + Math.cos(angle) * speed;
            z = creature.z + Math.sin(angle) * speed;
        }
        if (creature.species.hostile() && !contacts.clearTravel(creature, x, z)) return;
        if (creature.x != x || creature.z != z) sampleVersion++;
        creature.x = x;
        creature.z = z;
    }

    private void moveRaidBandit(SandboxSim sim, Creature bandit, CreatureService contacts, City city,
                                SandboxSim.ResidentSpot residentTarget) {
        boolean retreating = bandit.state == CreatureState.FLEE;
        List<SimPathGrid.Point> path;
        if (retreating) {
            path = raidRetreatPath(contacts, bandit, city);
        } else {
            path = residentTarget == null ? List.of()
                    : contacts.raidPath(bandit.x, bandit.z, residentTarget.x(), residentTarget.z());
            if (path.isEmpty()) path = contacts.raidPathToCity(bandit.x, bandit.z, city);
        }
        double speed = retreating ? RAID_RETREAT_STEP
                : bandit.species.moveSpeed() * SimRules.CREATURE_MARCH_SPEED_FACTOR;
        followRaidPath(sim, bandit, path, speed);
    }

    private List<SimPathGrid.Point> raidRetreatPath(CreatureService contacts, Creature bandit, City city) {
        double away = Math.atan2(bandit.z - city.z, bandit.x - city.x);
        for (int offset : new int[]{0, 1, -1, 2, -2}) {
            double angle = away + offset * Math.PI / 4.0;
            List<SimPathGrid.Point> path = contacts.raidPath(bandit.x, bandit.z,
                    bandit.x + 12 * Math.cos(angle), bandit.z + 12 * Math.sin(angle));
            if (path.size() > 1) return path;
        }
        return List.of();
    }

    /** 真身只收到第一段直路的意图；远景可以沿网格路径走完今日的步数。 */
    private void followRaidPath(SandboxSim sim, Creature bandit, List<SimPathGrid.Point> path, double speed) {
        boolean hasBody = sim.nearby().hasCreature(bandit);
        double budget = hasBody ? Math.min(speed, 6.0) : speed;
        double x = bandit.x;
        double z = bandit.z;
        for (int i = 1; i < path.size() && budget > 1.0E-6; i++) {
            SimPathGrid.Point start = path.get(i - 1);
            SimPathGrid.Point next = path.get(i);
            if (hasBody && i > 1) {
                SimPathGrid.Point previous = path.get(i - 2);
                if (next.x() - start.x() != start.x() - previous.x()
                        || next.z() - start.z() != start.z() - previous.z()) break;
            }
            double dx = next.x() - x;
            double dz = next.z() - z;
            double length = Math.hypot(dx, dz);
            if (length <= budget) {
                x = next.x();
                z = next.z();
            } else {
                x += dx * budget / length;
                z += dz * budget / length;
            }
            budget -= length;
        }
        if (hasBody) {
            sim.nearby().steer(bandit, x, z);
        } else if (x != bandit.x || z != bandit.z) {
            bandit.heading = Math.atan2(z - bandit.z, x - bandit.x);
            bandit.x = x;
            bandit.z = z;
            sampleVersion++;
        }
    }

    /** 当前状态要走去的点；没有目标返回 {@code null}。 */
    private double[] targetPoint(SandboxSim sim, Creature creature, SandboxSim.ResidentSpot residentTarget) {
        if (residentTarget != null) return new double[]{residentTarget.x(), residentTarget.z()};
        if (creature.targetCreatureId > 0) {
            Creature prey = byId.get(creature.targetCreatureId);
            if (prey != null && !prey.isDead() && creature.species.prey().contains(prey.species.key())
                    && Math.hypot(prey.x - creature.x, prey.z - creature.z) <= 3 * SimRules.CREATURE_SIGHT_RADIUS) {
                return new double[]{prey.x, prey.z};
            }
        }
        if (creature.state == CreatureState.MARCH && creature.targetCityId > 0) {
            City city = sim.city(creature.targetCityId);
            if (city != null) {
                return new double[]{city.x, city.z};
            }
        }
        return null;
    }

    private static double clamp(double value, double min, double max) {
        return value < min ? min : Math.min(value, max);
    }

    /** 逃开时参考的威胁点：最近的敌对野兽或最近的城。 */
    private double[] nearestThreatPoint(SandboxSim sim, Creature creature) {
        double bestSq = Double.MAX_VALUE;
        double[] best = null;
        for (Creature other : byId.values()) {
            if (other.id == creature.id || !other.species.hostile()) {
                continue;
            }
            double dx = other.x - creature.x;
            double dz = other.z - creature.z;
            double distSq = dx * dx + dz * dz;
            if (distSq < bestSq) {
                bestSq = distSq;
                best = new double[]{other.x, other.z};
            }
        }
        City city = sim.nearestCity(creature.x, creature.z, SimRules.CREATURE_SIGHT_RADIUS);
        if (city != null) {
            double dx = city.x - creature.x;
            double dz = city.z - creature.z;
            double distSq = dx * dx + dz * dz;
            if (distSq < bestSq) {
                best = new double[]{city.x, city.z};
            }
        }
        return best;
    }

    // ---------------------------------------------------------------- 接触结算

    private SandboxSim.ResidentSpot raidResidentTarget(SandboxSim sim, CreatureService contacts, Creature creature) {
        if (!creature.species.raider() || creature.state != CreatureState.MARCH || creature.targetCityId <= 0) return null;
        City city = sim.city(creature.targetCityId);
        if (city == null || Math.hypot(creature.x - city.x, creature.z - city.z) > SimRules.CREATURE_SIGHT_RADIUS) return null;
        SandboxSim.ResidentSpot defender = contacts.nearestContact(city.id, creature,
                SimRules.CREATURE_SIGHT_RADIUS, true);
        if (defender != null) return defender;
        if (city.troops <= 0) return null;
        return contacts.nearestContact(city.id, creature,
                SimRules.CREATURE_SIGHT_RADIUS, false);
    }

    /** 所有远景命中都需要双方接触，任意一方可见或有真身时由实体层处理。 */
    private void resolveContact(SandboxSim sim, CreatureService contacts, Creature creature,
                                SandboxSim.ResidentSpot raidTarget) {
        if (creature.isDead() || !creature.species.hostile() || combatProtected(sim, creature)) return;
        if (creature.species.raider() && creature.state == CreatureState.FLEE && creature.targetCityId > 0) return;

        if (creature.state == CreatureState.HUNT && creature.targetCreatureId > 0) {
            Creature prey = byId.get(creature.targetCreatureId);
            if (prey != null && !prey.isDead() && creature.species.prey().contains(prey.species.key())
                    && withinReach(creature, prey.x, prey.z) && !combatProtected(sim, prey)
                    && contacts.clearContact(creature, prey.x, sim.nearby().creatureFeet(prey), prey.z)) {
                setHealth(prey, SimRules.applyHit(prey.health, SimRules.CREATURE_HIT_DAMAGE));
                if (prey.isDead()) {
                    String cause = "worldbox.log.cause.eaten_by." + creature.species.key();
                    remove(prey.id, cause);
                    setHealth(creature, Math.min(creature.species.maxHealth(),
                            creature.health + SimRules.CREATURE_HIT_DAMAGE));
                    sim.emitCreatureKilled(prey, cause, prey.x, prey.z);
                    creature.targetCreatureId = 0;
                }
            }
        }

        SandboxSim.ResidentSpot defender = contacts.nearestContact(0, creature, SimRules.CREATURE_BITE_RANGE, true);
        if (defender != null) {
            // 守兵先命中。普通捕食者只能回击刚刚击中自己的守兵。
            hurtByResident(sim, creature, SimRules.CREATURE_HIT_DAMAGE, "worldbox.log.cause.soldier");
            if (creature.isDead()) return;
        }
        if (creature.state == CreatureState.FLEE
                || creature.health <= creature.species.maxHealth() * SimRules.CREATURE_FLEE_HEALTH_RATIO) return;

        SandboxSim.ResidentSpot raidOpponent = raidTarget != null && withinReach(creature, raidTarget.x(), raidTarget.z())
                && contacts.clearContact(creature, raidTarget.x(), sim.nearby().residentFeet(raidTarget.resident()), raidTarget.z())
                ? raidTarget : null;
        SandboxSim.ResidentSpot opponent = raidOpponent != null ? raidOpponent : defender;
        if (opponent == null) return;
        float healthBefore = opponent.resident().hazardHealth;
        // 远景没有实体伤害链：死因按实际凶手分流，强盗袭城算战死，狼/野猪等常驻野兽咬死单记野兽袭击。
        SimResidentDeath.Cause deathCause = creature.species.raider()
                ? SimResidentDeath.Cause.BATTLE_LOSS : SimResidentDeath.Cause.BEAST_ATTACK;
        Resident killed = contacts.hitResident(opponent, RESIDENT_WOUND_FRACTION, deathCause);
        if (killed != null) {
            contacts.emitCreatureKilledResident(creature, killed, opponent.x(), opponent.z());
        } else if (defender == null && !opponent.resident().childAt(sim.day())
                && opponent.resident().hazardHealth < healthBefore) {
            // 遭袭的成年人已经贴身，有存活机会时可以自卫。
            hurtByResident(sim, creature, CIVILIAN_DEFENSE_DAMAGE, "worldbox.log.cause.world");
        }
    }

    private void hurtByResident(SandboxSim sim, Creature creature, float damage, String cause) {
        setHealth(creature, SimRules.applyHit(creature.health, damage));
        if (creature.isDead()) {
            remove(creature.id, cause);
            sim.emitCreatureKilled(creature, cause, creature.x, creature.z);
        }
    }

    private boolean withinReach(Creature creature, double x, double z) {
        double dx = x - creature.x;
        double dz = z - creature.z;
        return dx * dx + dz * dz <= SimRules.CREATURE_BITE_RANGE * SimRules.CREATURE_BITE_RANGE;
    }

    // ---------------------------------------------------------------- 袭城

    /**
     * 袭城推进：先结算已有队伍，再按预警间隔排下一场。
     *
     * <p>触发是一个最小触发器（定时 + 间隔），不是纪元系统——ADR 0024 第 6 节把 Ages 明确列进「不做」。</p>
     */
    private void raidTick(SandboxSim sim, long day) {
        for (CreatureRaid raid : raids) {
            if (!raid.over()) {
                advanceRaid(sim, raid);
            }
        }
        boolean intervalPassed = lastRaidDay == Long.MIN_VALUE
                || day - lastRaidDay >= raidIntervalDays;
        if (raidEnabled && day >= raidMinDay && intervalPassed && activeRaid() == null) {
            City target = raidTarget(sim);
            if (target != null) {
                // 自动触发先预警：报「强盗要来」，队伍 WARN_DAYS 天后才上场（见 #advanceRaid）。
                warnRaid(sim, target.id, SimRules.CREATURE_RAID_SIZE);
            }
        }
    }

    /**
     * 目标城：<b>轮换</b>着来 —— 取「上一场袭城的目标城之后的那座」（按城编号，到末尾绕回开头）。
     *
     * <p>原来固定挑人口最多的那座，结果每场袭城都打同一座城：别的城一辈子挨不到抢，
     * 玩家看两次也就知道强盗只往那一座去。轮换之后连着几场袭城不重复，但仍然只在<b>还有人的城</b>
     * 里挑（空城没人可抢）。按编号排序是为了不吃 {@code cities()} 的遍历顺序，同种子两遍跑出同一个结果。</p>
     */
    private City raidTarget(SandboxSim sim) {
        List<City> candidates = new ArrayList<>();
        for (City city : sim.cities()) {
            if (city.population > 0) {
                candidates.add(city);
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }
        candidates.sort(Comparator.comparingInt((City city) -> city.id));
        int lastTargetId = raids.isEmpty()
                ? Integer.MIN_VALUE
                : raids.get(raids.size() - 1).targetCityId;
        for (City city : candidates) {
            if (city.id > lastTargetId) {
                return city;
            }
        }
        // 上一场打的是编号最大的那座：绕回编号最小的。
        return candidates.get(0);
    }

    /** 正在打（未结束）的那一场；没有返回 {@code null}。 */
    public CreatureRaid activeRaid() {
        for (CreatureRaid raid : raids) {
            if (!raid.over()) {
                return raid;
            }
        }
        return null;
    }

    private CreatureRaid raidForCity(int cityId) {
        for (int i = raids.size() - 1; i >= 0; i--) {
            CreatureRaid raid = raids.get(i);
            if (raid.targetCityId == cityId && !raid.over()) return raid;
        }
        return null;
    }

    /** 全部袭城记录（只读副本）。 */
    public List<CreatureRaid> raids() {
        return List.copyOf(raids);
    }

    /**
     * 立刻对某城发起一次袭城：从与目标城相通的陆地出发。
     *
     * <p>{@code /worldbox sim creatures raid <cityId>} 与自动触发器走同一条路径。</p>
     *
     * @return 新建的袭城记录；无法派出真实队伍时返回 {@code null}
     */
    public CreatureRaid startRaid(SimControl ctl, int cityId, int size) {
        SandboxSim sim = (SandboxSim) ctl;
        City city = sim.city(cityId);
        if (city == null || size <= 0 || raidForCity(cityId) != null) {
            return null;
        }
        CreatureRaid raid = new CreatureRaid(nextRaidId++, cityId, sim.day(), size);
        int spawned = spawnBandits(sim, raid, city, size);
        raid.remaining = spawned;
        if (spawned <= 0) {
            return null;
        }
        raids.add(raid);
        lastRaidDay = sim.day();
        sim.emitRaidStarted(raid, city);
        return raid;
    }

    /**
     * 预警一次袭城：先记一笔「强盗要来」，队伍 {@link SimRules#CREATURE_RAID_WARN_DAYS} 天后
     * 后可以从城外出发（队伍真正上路时才发 {@code RAID_STARTED}）。
     *
     * <p>自动触发器走这条；{@code /worldbox sim creatures raid <cityId>} 那种调试口子仍走
     * {@link #startRaid}（立刻出兵）—— 调试时不该还要再等几天。</p>
     *
     * @return 新建的袭城记录（阶段 {@code MUSTERING}）；城不存在或人数为 0 时返回 {@code null}
     */
    public CreatureRaid warnRaid(SimControl ctl, int cityId, int size) {
        SandboxSim sim = (SandboxSim) ctl;
        City city = sim.city(cityId);
        if (city == null || size <= 0 || raidForCity(cityId) != null) {
            return null;
        }
        // 预警期 remaining 记「要来的人数」：预警事件得报得出规模。
        CreatureRaid raid = new CreatureRaid(nextRaidId++, cityId, sim.day(), size);
        raid.stage = CreatureRaid.RaidStage.MUSTERING;
        raids.add(raid);
        lastRaidDay = sim.day();
        sim.emitRaidWarned(raid, city);
        return raid;
    }

    /** 仅在有实际陆路可以接近目标城时派队伍。 */
    private int spawnBandits(SandboxSim sim, CreatureRaid raid, City city, int size) {
        if (byId.size() >= rosterCap) return 0;
        CreatureService contacts = new CreatureService(sim);
        SimPathGrid.Point entry = raidEntry(contacts, sim, raid, city);
        if (entry == null) return 0;
        int spawned = 0;
        for (int i = 0; i < size; i++) {
            double angle = SimRandom.unit(sim.seed(), raid.id * 131 + i, PURPOSE_SPAWN, 7) * Math.PI * 2.0d;
            double x = cellCenter(entry.x() + Math.cos(angle) * SimRules.CREATURE_RAID_SPREAD);
            double z = cellCenter(entry.z() + Math.sin(angle) * SimRules.CREATURE_RAID_SPREAD);
            List<SimPathGrid.Point> path = contacts.raidPath(x, z, entry.x(), entry.z());
            if (path.isEmpty() || path.size() > 8) {
                x = entry.x();
                z = entry.z();
            }
            Creature bandit = add(CreatureSpecies.BANDIT, x, z, sim.day());
            if (bandit == null) {
                break;
            }
            setState(bandit, CreatureState.MARCH);
            bandit.targetCityId = city.id;
            spawned++;
        }
        return spawned;
    }

    private SimPathGrid.Point raidEntry(CreatureService contacts, SandboxSim sim, CreatureRaid raid, City city) {
        double bearing = SimRandom.unit(sim.seed(), raid.id, PURPOSE_SPAWN, 8) * Math.PI * 2.0;
        for (int distance : RAID_ENTRY_DISTANCES) {
            for (int direction = 0; direction < 8; direction++) {
                double angle = bearing + direction * Math.PI / 4.0;
                double x = cellCenter(city.x + distance * Math.cos(angle));
                double z = cellCenter(city.z + distance * Math.sin(angle));
                List<SimPathGrid.Point> path = contacts.raidPathToCity(x, z, city);
                if (!path.isEmpty() && path.size() <= RAID_MAX_ROUTE_POINTS) return path.getFirst();
            }
        }
        return null;
    }

    private static double cellCenter(double coordinate) {
        return Math.floor(coordinate) + 0.5;
    }

    /** 推进一场袭城：刷新人数、按距离切阶段、判定结果。 */
    private void advanceRaid(SandboxSim sim, CreatureRaid raid) {
        City city = sim.city(raid.targetCityId);
        if (city == null) {
            if (raid.stage != CreatureRaid.RaidStage.RETREATING) {
                raid.outcome = raid.mustering() ? CreatureRaid.RaidOutcome.NONE : CreatureRaid.RaidOutcome.WITHDREW;
                raid.foodStolen = 0;
            }
            finishRaid(sim, raid, null);
            return;
        }
        // 预警期：天数没到就只在城里干等，路上一个强盗都没有。
        if (raid.stage == CreatureRaid.RaidStage.MUSTERING) {
            long daysSinceWarning = sim.day() - raid.startDay;
            if (daysSinceWarning < SimRules.CREATURE_RAID_WARN_DAYS) {
                return;
            }
            int spawned = spawnBandits(sim, raid, city, raid.remaining);
            if (spawned <= 0) {
                // 道路或名额恢复后可以出兵；宽限期用完则取消预警。
                if (daysSinceWarning >= SimRules.CREATURE_RAID_WARN_DAYS + RAID_GRACE_DAYS) {
                    raid.foodStolen = 0;
                    raid.banditDeaths = 0;
                    raid.residentDeaths = 0;
                    finishRaid(sim, raid, city);
                }
                return;
            }
            raid.stage = CreatureRaid.RaidStage.APPROACH;
            raid.remaining = spawned;
            raid.foodStolen = 0;
            raid.banditDeaths = 0;
            raid.residentDeaths = 0;
            sim.emitRaidStarted(raid, city);
            return;
        }
        int alive = 0;
        int atGate = 0;
        long deployedDay = sim.day();
        for (Creature creature : byId.values()) {
            if (creature.species != CreatureSpecies.BANDIT || creature.targetCityId != city.id
                    || creature.isDead()) continue;
            alive++;
            deployedDay = Math.min(deployedDay, creature.bornDay);
            if (Math.hypot(creature.x - city.x, creature.z - city.z) <= SimRules.CREATURE_RAID_ENGAGE_RADIUS) {
                atGate++;
            }
        }
        raid.remaining = alive;
        if (raid.stage == CreatureRaid.RaidStage.RETREATING) {
            if (alive == 0 || raid.retreatDay < 0 || sim.day() - raid.retreatDay >= RAID_RETREAT_DAYS) {
                finishRaid(sim, raid, city);
            }
            return;
        }
        if (alive == 0) {
            raid.outcome = CreatureRaid.RaidOutcome.REPELLED;
            raid.foodStolen = 0;
            finishRaid(sim, raid, city);
            return;
        }
        if (atGate > 0) raid.stage = CreatureRaid.RaidStage.ENGAGED;
        // 人的伤亡走接触结算。无守军且队伍全部抵达时，结算城内库存。
        if (atGate == alive && city.troops <= 0) {
            raid.foodStolen = (int) Math.min(Math.max(0, city.food), (long) alive * RAID_FOOD_PER_BANDIT);
            city.food -= raid.foodStolen;
            beginRetreat(sim, raid, CreatureRaid.RaidOutcome.SACKED);
        } else if (sim.day() - deployedDay >= RAID_MARCH_DAYS + RAID_GRACE_DAYS) {
            raid.foodStolen = 0;
            beginRetreat(sim, raid, CreatureRaid.RaidOutcome.WITHDREW);
        }
    }

    private void beginRetreat(SandboxSim sim, CreatureRaid raid, CreatureRaid.RaidOutcome outcome) {
        raid.stage = CreatureRaid.RaidStage.RETREATING;
        raid.outcome = outcome;
        raid.retreatDay = sim.day();
        for (Creature bandit : byId.values()) {
            if (belongsToRaid(bandit, raid)) setState(bandit, CreatureState.FLEE);
        }
    }

    /** 仅在实际收尾发一次事件，幸存者离场不算阵亡。 */
    private void finishRaid(SandboxSim sim, CreatureRaid raid, City city) {
        if (raid.over()) return;
        raid.survivors = 0;
        if (!raid.mustering()) {
            for (Creature creature : new ArrayList<>(byId.values())) {
                if (belongsToRaid(creature, raid)) {
                    if (!creature.isDead()) raid.survivors++;
                    eraseCreature(creature.id);
                }
            }
        }
        raid.remaining = 0;
        raid.stage = CreatureRaid.RaidStage.OVER;
        sim.emitRaidEnded(raid, city);
    }

    private static boolean belongsToRaid(Creature creature, CreatureRaid raid) {
        return creature.species.raider() && creature.targetCityId == raid.targetCityId;
    }

    /**
     * 蝗虫吃粮（Item 493）：落在城里的蝗虫按确定性概率啃一口最近城的粮库。
     *
     * <p>用 {@link SimRandom} 抽签（世界种子 + 个体编号 + 用途 + tick），不用时钟，同一种子重放一致。
     * 只啃模拟层的 {@code city.food}，不动方块、不动人口 —— 那是粮库与天灾落地的事。</p>
     *
     * @return 这一 tick 是否真的啃了（啃了就别再走捕猎 / 游荡候选表）
     */
    private boolean tryEatCrops(SandboxSim sim, Creature creature, long tickIndex) {
        if (sim.usesPhysicalFood() || combatProtected(sim, creature)) return false;
        double roll = SimRandom.unit(sim.seed(), creature.id, PURPOSE_EAT,
                (int) (tickIndex & 0x7FFFFFFFL));
        if (roll >= SimRules.CREATURE_LOCUST_EAT_CHANCE) {
            return false;
        }
        City city = sim.nearestCity(creature.x, creature.z, SimRules.CREATURE_LOCUST_EAT_RADIUS);
        if (city == null || city.food <= 0 || isObserved(city.x, city.z)) {
            return false;
        }
        city.food = Math.max(0, city.food - 1);
        return true;
    }
}
