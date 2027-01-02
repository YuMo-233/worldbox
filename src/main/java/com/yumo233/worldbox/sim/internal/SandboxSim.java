package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.WoodlandSite;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Consumer;
import com.yumo233.worldbox.sim.Alliance;
import com.yumo233.worldbox.sim.AllianceBonuses;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.AttackOrderResult;
import com.yumo233.worldbox.sim.Battle;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.CityTrend;
import com.yumo233.worldbox.sim.CivicBook;
import com.yumo233.worldbox.sim.TrialLifeState;
import com.yumo233.worldbox.sim.ColonyOrderResult;
import com.yumo233.worldbox.sim.ColonySurvey;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureRaid;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.DevelopmentFocus;
import com.yumo233.worldbox.sim.FieldOrder;
import com.yumo233.worldbox.sim.Mission;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimEnding;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SiteResources;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimResidentDeath;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.SimView;
import com.yumo233.worldbox.sim.SimWorldProbe;
import com.yumo233.worldbox.sim.Stance;

/**
 * 沙盘模拟核心（M2）。纯 Java，一行 {@code net.minecraft} 都不 import。
 *
 * <p>ADR 0028 S9：规则实现已拆进 {@code sim.internal} 各归属服务类，这里只留持有、装配与薄委托。</p>
 */
public final class SandboxSim implements SimView, SimControl {
    final SimConfig config;
    final SimState state = new SimState();
    private final RealmDecisions realmDecisions = new RealmDecisions(this::isPlayerPolity,
            id -> state.polities.containsKey(id) && !state.polities.get(id).cityIds.isEmpty());
    public RealmDecisions realmDecisions() { return realmDecisions; }
    boolean trialFrontier;
    private boolean autonomousRealmAllowed;
    boolean endingEnabled = true;
    @FunctionalInterface public interface HomesteadCheck {
        boolean suitable(int x, int z, int population);
    }
    HomesteadCheck homestead;
    HomesteadCheck homeCenter;
    @FunctionalInterface public interface HarborCheck {
        boolean usable(int cityId, int shoreX, int shoreZ, int waterX, int waterZ);
    }
    HarborCheck harbor;
    public void setHarborCheck(HarborCheck check) { harbor = check; }
    public void setHomeCenterCheck(HomesteadCheck check) { homeCenter = check; }
    @FunctionalInterface public interface RefugeCheck {
        boolean suitable(int cityId, int x, int z, int population);
    }
    RefugeCheck refugeHomestead;
    public void setRefugeCheck(RefugeCheck check) { refugeHomestead = check; }
    public void setHomesteadCheck(HomesteadCheck check) { homestead = check; }
    private final List<FrontierNotice> frontierNotices = new ArrayList<>();
    public record FrontierNotice(int polityId, String message) {}
    public record FrontierSite(int x, int z) {}
    public record FrontierWait(int armyId, int polityId, long millis, List<FrontierSite> sites) {}

    final Map<Integer, SimStateRecord.FoodDelivery> deliveries = new LinkedHashMap<>();

    @Override public int trialTime() { return trialFrontier ? state.advanceUnits : -1; }
    @Override public boolean usesPhysicalFood() { return trialFrontier; }
    @Override public boolean autonomousRealm() { return trialFrontier && autonomousRealmAllowed; }

    public void setAutonomousRealm(boolean allowed) {
        autonomousRealmAllowed = allowed;
    }

    @Override public boolean deliverFood(int cityId, int amount, boolean hunt) {
        City city = state.cities.get(cityId);
        if (!trialFrontier || city == null || amount <= 0) return false;
        int stock = Math.max(0, city.food);
        int accepted = Math.min(Integer.MAX_VALUE - stock, amount);
        if (accepted == 0) return false;
        var prev = deliveries.get(cityId);
        boolean same = prev != null && prev.owner() == city.polityId;
        int crops = same ? prev.crops() : 0;
        int game = same ? prev.game() : 0;
        if ((long) crops + game + accepted > Integer.MAX_VALUE) return false;
        city.food = stock + accepted;
        deliveries.put(cityId, new SimStateRecord.FoodDelivery(cityId, city.polityId,
                crops + (hunt ? 0 : accepted), game + (hunt ? accepted : 0)));
        return true;
    }

    public void setTrialFrontier(boolean enabled) {
        if (!enabled && trialFrontier) state.advanceUnits = 0;
        trialFrontier = enabled;
        if (!enabled) {
            frontierNotices.clear(); deliveries.clear();
            homestead = null; homeCenter = null; refugeHomestead = null;
        }
    }

    void checkFrontier(Army army) {
        if (!trialFrontier) return;
        ColonyExpedition expedition = state.colonyExpeditions.get(army.id);
        if (expedition != null) FrontierWarnings.check(this, army, expedition);
    }

    void frontierNotice(int polityId, String message) {
        frontierNotices.add(new FrontierNotice(polityId, message));
    }

    public List<FrontierNotice> drainFrontierNotices() {
        if (frontierNotices.isEmpty()) return List.of();
        var result = List.copyOf(frontierNotices);
        frontierNotices.clear();
        return result;
    }

    public List<String> openingAdvice(int polityId) {
        return trialFrontier ? FrontierAdvice.opportunities(this, polityId) : List.of();
    }

    public int waitingArmy(int polityId) {
        if (!trialFrontier) return 0;
        for (var entry : state.colonyExpeditions.entrySet()) {
            if (entry.getValue().waitMillis <= 0) continue;
            Army army = army(entry.getKey());
            if (army != null && army.polityId == polityId) return army.id;
        }
        return 0;
    }

    public FrontierWait frontierWait(int polityId) {
        int id = waitingArmy(polityId);
        if (id == 0) return null;
        var sites = expansion.alternatives(id).stream().map(p -> new FrontierSite(p.x(), p.z())).toList();
        return new FrontierWait(id, polityId, state.colonyExpeditions.get(id).waitMillis, sites);
    }

    public String redirectColony(int polityId, int armyId, int x, int z) {
        return expansion.redirect(polityId, armyId, x, z);
    }

    public String recallColony(int polityId, int armyId) {
        return expansion.recall(polityId, armyId);
    }

    /** 只由服务器的真实时钟驱动。模拟日跳跃、倍速和行军格数不计入。 */
    public void advanceFrontier(long elapsedMillis) {
        if (!trialFrontier || speed() == 0 || elapsedMillis <= 0 || state.colonyExpeditions.isEmpty()) return;
        for (int id : List.copyOf(state.colonyExpeditions.keySet())) {
            var expedition = state.colonyExpeditions.get(id);
            if (expedition == null || expedition.waitMillis <= 0 || missions.expeditionPaused(id)) continue;
            if (expedition.waitMillis > elapsedMillis) {
                expedition.waitMillis -= elapsedMillis;
                continue;
            }
            Army army = army(id);
            if (army != null && recallColony(army.polityId, id).isEmpty()) {
                frontierNotice(army.polityId, "开拓队等待超时，已自动返回母城方向。");
            }
        }
    }


    final ResidentRoster roster;
    Consumer<SimResidentDeath> residentDeathSink;
    final DayLedger dayLedger;
    final ArmyService army;
    final ExpansionScheduler expansion;
    final MissionScheduler missions;
    private final CivicBook civic = new CivicBook();
    final SimLoop loop;
    final DiplomacyAI aiDiplomacy;
    final SimStateCodec codec;
    final CreatureService beasts;
    final DisasterService disaster;
    final SiteSelector site;
    final HazardService hazard;
    /** 天灾自动调度器（Item 493）：只由模拟层决定落点与种类，落地走 god/DisasterService。 */
    final AutoDisasterScheduler autoDisasters = new AutoDisasterScheduler();
    public static final int DEFAULT_SETTLE_MIN_DISTANCE = 100;
    public static final int MIN_SETTLE_DISTANCE = 16;
    public static final int MAX_SETTLE_DISTANCE = 512;
    public static final int BATTLE_HISTORY_LIMIT = 64;
    public static final int TICKS_PER_DAY_AT_1X = 40;
    public SandboxSim(long seed, int size) { this(seed, size, SimTerrain.allLand()); }
    public SandboxSim(long seed, int size, SimTerrain terrain) {
        this(seed, size, terrain, null);
    }
    public SandboxSim(long seed, int size, SimTerrain terrain,
                      com.yumo233.worldbox.sim.SimWorldProbe hazardProbe) {
        if (size <= 0) {
            throw new IllegalArgumentException("沙盘边长必须 > 0，收到 " + size);
        }
        this.config = new SimConfig(seed, size, terrain, hazardProbe);
        this.roster = new ResidentRoster(this);
        this.dayLedger = new DayLedger(this);
        this.army = new ArmyService(this);
        this.site = new SiteSelector(this);
        this.expansion = new ExpansionScheduler(this, this.site);
        this.missions = new MissionScheduler(this);
        this.loop = new SimLoop(this);
        this.aiDiplomacy = new DiplomacyAI(this);
        this.codec = new SimStateCodec(this);
        this.beasts = new CreatureService(this);
        this.disaster = new DisasterService(this);
        this.hazard = new HazardService(this);
        this.state.speed = 0;
        this.state.day = 0L;
        this.state.playerPolityId = 0;
    }
    public double foodYieldAt(int x, int z) { return config.terrain().foodYield(x, z); }
    @Override public SiteResources siteResourcesAt(int x, int z) { return config.terrain().siteResources(x, z); }

    public SimWorldProbe worldProbe() { return config.hazardProbe(); }

    public void refreshTerrainColumn(int x, int z, int topSolid) {
        SimTerrain terrain = config.terrain();
        if (!terrain.refreshColumn(x, z, topSolid)) return;
        // A column can affect its neighbors’ slope and the pass classification one tile beyond them.
        for (City city : state.cities.values()) {
            if (Math.abs(city.x - x) + Math.abs(city.z - z) <= 2) {
                city.pass = SimRules.isPassTile(terrain, city.x, city.z);
            }
        }
    }

    public void refreshTerrainSurface(int x, int z) {
        config.terrain().refreshSurface(x, z);
    }

    public void refreshTerrainAfterRemoval(int x, int z, int removedY, int topSolid) {
        if (config.terrain().isSurfaceAt(x, z, removedY)) {
            refreshTerrainColumn(x, z, topSolid);
        } else {
            refreshTerrainSurface(x, z);
        }
    }
    @Override public long day() { return this.state.day; }
    @Override public com.yumo233.worldbox.sim.NearbyActors nearby() { return state.nearby; }
    @Override public int size() { return config.size(); }

    // ---------------------------------------------------------------- 世界域（海洋外扩）

    /**
     * 世界域下界（含，方块坐标）：棋盘中心 - 棋盘边长。
     *
     * <p>与 {@code sandbox.SandboxParams#worldMinBlock(int)} 同一公式（sim 不许 import sandbox，
     * 由跨包单测锁死两处一致）。世界域边长是棋盘的 2 倍、中心不动，棋盘外那一圈是海洋。</p>
     */
    public static int worldMinBlock(int size) {
        return size / 2 - size;
    }

    /** 世界域上界（不含，方块坐标）：棋盘中心 + 棋盘边长。 */
    public static int worldMaxBlock(int size) {
        return size / 2 + size;
    }

    /** 世界域边长（方块）= 2 × 棋盘边长。 */
    public static int worldSize(int size) {
        return size * 2;
    }

    /** 本盘的世界域下界（含，方块坐标）。 */
    public int worldMinBlock() { return worldMinBlock(config.size()); }

    /** 本盘的世界域上界（不含，方块坐标）。 */
    public int worldMaxBlock() { return worldMaxBlock(config.size()); }

    /** 本盘的世界域边长（方块）。 */
    public int worldSize() { return worldSize(config.size()); }
    @Override public int speed() { return this.state.speed; }
    @Override public Collection<City> cities() { return Collections.unmodifiableCollection(this.state.cities.values()); }
    @Override public Collection<Army> armies() { return Collections.unmodifiableCollection(this.state.armies.values()); }
    @Override public Collection<Polity> polities() { return Collections.unmodifiableCollection(this.state.polities.values()); }
    @Override public City city(int cityId) { return this.state.cities.get(cityId); }
    @Override public Army army(int armyId) { return this.state.armies.get(armyId); }
    @Override public Polity polity(int polityId) { return this.state.polities.get(polityId); }
    @Override public Stance stance(int polityA, int polityB) { if (polityA == polityB) { return Stance.ALLIANCE; } if (!this.state.polities.containsKey(polityA) || !this.state.polities.containsKey(polityB)) { return Stance.PEACE; } Stance s = this.state.stances.get(SimRules.stanceKey(polityA, polityB)); return s == null ? Stance.PEACE : s; }
    @Override public List<War> wars() { return warsOf(this.state.stances); }
    static List<War> warsOf(Map<Long, Stance> table) {
        List<War> wars = new ArrayList<>();
        for (Map.Entry<Long, Stance> entry : table.entrySet()) {
            if (entry.getValue() != Stance.WAR) {
                continue;
            }
            long key = entry.getKey();
            int low = (int) (key >>> 32);
            int high = (int) (key & 0xFFFFFFFFL);
            wars.add(new War(low, high));
        }
        wars.sort((left, right) -> left.polityA() != right.polityA()
                ? Integer.compare(left.polityA(), right.polityA())
                : Integer.compare(left.polityB(), right.polityB()));
        return List.copyOf(wars);
    }
    @Override public int territoryRadius(int cityId) { City city = this.state.cities.get(cityId); return city == null ? 0 : city.territoryRadius(); }
    @Override public long nextTickInMillis() {
        if (state.speed == 0) return Long.MAX_VALUE;
        if (trialFrontier) return 50L * Math.ceilDiv(TRIAL_DAY_TICKS - state.advanceUnits, state.speed);
        long period = speedPeriodMillis(state.speed);
        return Math.max(0L, period - (System.currentTimeMillis() - state.lastAdvanceMillis));
    }
    @Override public SimView snapshot() { return new SimSnapshot(this); }
    @Override public CivicBook civic() { return this.civic; }
    @Override public TrialLifeState life() { return state.life; }
    @Override public boolean foreignProtected(int owner, int x, int z) { return site.foreignProtected(owner, x, z); }
    @Override public boolean entersForeignProtection(int owner, int fromX, int fromZ, int x, int z) {
        return site.entersForeignProtection(owner, fromX, fromZ, x, z);
    }
    @Override public List<Mission> missions(int polityId) { return this.missions.forPolity(polityId); }
    @Override public List<CityTrend> cityTrends(int polityId) {
        return CityTrendLedger.query(polityId, this.state.cities.values(), this.state.cityTrends.history());
    }
    @Override public Mission createMission(int polityId, Mission.Type type, int cityId, int x, int z, int threshold) {
        return missions.create(polityId, type, cityId, x, z, threshold);
    }
    @Override public Mission trackExpansion(int polityId, ColonyOrderResult expedition) {
        return missions.trackExpansion(polityId, expedition);
    }
    @Override public Mission dispatchMission(int polityId, int id) {
        return missions.dispatch(polityId, id);
    }
    @Override public Mission pauseMission(int polityId, int id) {
        return missions.pause(polityId, id);
    }
    @Override public Mission resumeMission(int polityId, int id) {
        return missions.resume(polityId, id);
    }
    @Override public Mission cancelMission(int polityId, int id) {
        return missions.cancel(polityId, id);
    }
    @Override public Mission adjustMission(int polityId, int id, int threshold) {
        return missions.adjust(polityId, id, threshold);
    }
    @Override public int nextCityId() { return this.state.nextCityId; }
    @Override public int nextArmyId() { return this.state.nextArmyId; }
    @Override public int nextPolityId() { return this.state.nextPolityId; }
    @Override public List<SimEvent> recentEvents(int n) { return this.state.events.recent(n); }
    @Override public long eventCount() { return this.state.events.addedCount(); }
    @Override public int allianceLevel(int polityId) { return this.state.diplomacy.allianceLevel(polityId); }
    @Override public int allianceId(int polityId) { Alliance alliance = this.state.diplomacy.allianceOf(polityId); return alliance == null ? 0 : alliance.id; }
    @Override public List<SimView.AllianceColor> alliances() { List<SimView.AllianceColor> out = new ArrayList<>(); for (Alliance alliance : this.state.diplomacy.alliances()) { out.add(new SimView.AllianceColor(alliance.id, alliance.name, alliance.colorArgb)); } return out; }
    public DiplomacyOffice diplomacy() { return this.state.diplomacy; }
    @Override public SimEnding ending() { return this.state.ending; }

    /** Hosted open rounds keep a live chronicle, including one recovered from an older ending. */
    public void setEndingEnabled(boolean enabled) {
        endingEnabled = enabled;
        if (!enabled && state.ending != null) {
            var history = state.ending.chronicle();
            state.chronicle.clear();
            for (var row : history.subList(Math.max(0, history.size() - CHRONICLE_ROWS), history.size())) {
                if (row.day() >= 0 && row.day() <= state.day) state.chronicle.addLast(row);
            }
            state.ending = null;
        }
    }
    public int maxGameDays() { return this.state.maxGameDays; }
    public void setMaxGameDays(int maxGameDays) { this.state.maxGameDays = Math.max(0, maxGameDays); }
    @Override public int foundPolity(String name, int colorArgb) { return this.state.diplomacy.foundPolity(this, name, colorArgb); }
    @Override public int foundCity(int polityId, int x, int z, int population, String name) { return foundCityInternal(polityId, x, z, population, name, true); }
    @Override public void orderExpand(int cityId) { expansion.orderExpand(this, cityId); }
    @Override public ColonyOrderResult orderColony(int selfPolityId, int x, int z) {
        String blocked = missions.capacityBlocked(selfPolityId);
        if (blocked != null) return ColonyOrderResult.refused(blocked);
        ColonyOrderResult result = expansion.orderColony(selfPolityId, x, z);
        if (result.success()) missions.trackExpansion(selfPolityId, result);
        return result;
    }
    @Override public WoodlandSite nearestWoodland(int polityId) {
        return expansion.nearestWoodland(polityId);
    }
    @Override public ColonySurvey surveyColonyCandidates(int polityId, int cityId, ColonySurvey.Preference preference) {
        String blocked = missions.capacityBlocked(polityId);
        return blocked == null ? expansion.surveyCandidates(polityId, cityId, preference) : ColonySurvey.refused(blocked);
    }
    @Override public ColonySurvey surveyColonySite(int polityId, int x, int z) {
        String blocked = missions.capacityBlocked(polityId);
        return blocked == null ? expansion.surveySite(polityId, x, z) : ColonySurvey.refused(blocked);
    }
    @Override public ColonySurvey surveyColonyArea(int polityId, int cityId, int x1, int z1, int x2, int z2) {
        String blocked = missions.capacityBlocked(polityId);
        return blocked == null ? expansion.surveyArea(polityId, cityId, x1, z1, x2, z2) : ColonySurvey.refused(blocked);
    }
    @Override public ColonyOrderResult orderExactColony(int polityId, int cityId, int x, int z) {
        String blocked = missions.capacityBlocked(polityId);
        if (blocked != null) return ColonyOrderResult.refused(blocked);
        ColonyOrderResult result = expansion.orderExactColony(polityId, cityId, x, z);
        if (result.success()) missions.trackExpansion(polityId, result);
        return result;
    }
    @Override public ColonyOrderResult orderCityExpansion(int cityId) {
        City city = city(cityId);
        if (city == null) return ColonyOrderResult.refused("母城不存在");
        String blocked = missions.capacityBlocked(city.polityId);
        if (blocked != null) return ColonyOrderResult.refused(blocked);
        ColonyOrderResult result = expansion.orderCityExpansion(cityId);
        if (result.success()) missions.trackExpansion(city.polityId, result);
        return result;
    }
    @Override public ColonyOrderResult orderPlayerExpansion(int polityId, int cityId, boolean farmland) {
        City city = city(cityId);
        if (polityId <= 0 || city == null || city.polityId != polityId) {
            return ColonyOrderResult.refused("请选择本国的母城");
        }
        String blocked = missions.capacityBlocked(polityId);
        if (blocked != null) return ColonyOrderResult.refused(blocked);
        ColonyOrderResult result = expansion.orderPlayerExpansion(cityId, farmland);
        if (result.success()) missions.trackExpansion(polityId, result);
        return result;
    }
    public record ColonyTarget(int polityId, int x, int z, long setDay) { }
    public enum ColonyChoice {
        
        NONE("还没分过城"),
        
        AUTO("自动"),
        
        COLONY("按落点");

        private final String displayName;

        ColonyChoice(String displayName) {
            this.displayName = displayName;
        }

        public String displayName() {
            return displayName;
        }
    }
    public void setColonyTarget(int polityId, int x, int z) { this.site.setColonyTarget(polityId, x, z); }
    public void clearColonyTarget() { this.site.clearColonyTarget(); }
    public ColonyTarget colonyTarget() { return this.site.colonyTarget(); }
    @Override public void clearColonyTarget(int polityId) { this.state.colonyTargets.remove(polityId); }
    @Override public ColonyTarget colonyTarget(int polityId) { return this.state.colonyTargets.get(polityId); }
    public ColonyChoice lastExpansionChoice() { return this.site.lastExpansionChoice(); }
    public String lastColonyReject() { return this.site.lastColonyReject(); }
    public long lastColonyRejectDay() { return this.site.lastColonyRejectDay(); }
    String colonyRejectReason(City city, int x, int z) { return this.site.colonyRejectReason(city, x, z); }
    public void setCityPolicy(int cityId, CityPolicy policy) { site.setCityPolicy(this, cityId, policy); }
    @Override public void setDevelopmentFocus(int cityId, DevelopmentFocus focus) {
        requireCity(cityId).developmentFocus = java.util.Objects.requireNonNull(focus);
    }
    @Override public void orderAttack(int cityId, int targetCityId) { army.orderAttack(this, cityId, targetCityId); }
    @Override public AttackOrderResult orderPolityAttack(int selfPolityId, int targetPolityId, int targetCityId, int sourceCityId) {
        return this.army.orderPolityAttack(selfPolityId, targetPolityId, targetCityId, sourceCityId);
    }
    @Override public AttackOrderResult previewPolityAttack(int selfPolityId, int targetPolityId, int targetCityId, int sourceCityId) {
        return this.army.previewPolityAttack(selfPolityId, targetPolityId, targetCityId, sourceCityId);
    }
    @Override public AttackOrderResult orderDetachment(int self, int city, int target, int troops) {
        return army.orderDetachment(self, city, target, troops);
    }
    @Override public int spawnArmy(int cityId, int strength) { return army.spawnArmy(this, cityId, strength); }
    @Override public FieldOrder.Report dispatchField(int polityId, int cityId, FieldOrder.Mode mode, int x, int z, int troops) {
        return army.field.dispatch(polityId, cityId, mode, x, z, troops);
    }
    @Override public FieldOrder.Report recallField(int polityId, int armyId) {
        return army.field.recall(polityId, armyId);
    }
    @Override public String fieldReport(int polityId, int armyId) {
        return army.field.report(polityId, armyId);
    }
    public void orderArmy(int armyId, int targetCityId) { army.orderArmy(this, armyId, targetCityId); }
    @Override public void setSpeed(int speed) { loop.setSpeed(this, speed); }
    @Override public List<CityGrowth> drainGrowth() { return this.loop.daily.drainGrowth(this); }
    @Override public List<Battle> drainBattles() { return army.drainBattles(this); }
    @Override public void resetToEmpty() {
        setTrialFrontier(false);
        this.state.nearby.clear();
        this.state.royalSuccession.clear();
        this.state.chronicle.clear();
        this.autoDisasters.reset();
        this.missions.reset();
        this.civic.restore(new byte[0]);
        this.state.life.clear();
        this.state.cityTrends.clear();
        this.army.field.clear();
        this.army.fronts.clear();
        this.realmDecisions.reset();
        this.state.clearStrategicAlert();
        this.codec.resetToEmpty(this);
    }
    @Override
    public boolean removePolity(int polityId) {
        Polity polity = this.state.polities.get(polityId);
        if (polity == null) {
            return false;
        }
        List<Integer> goneCities = new ArrayList<>(polity.cityIds);
        for (int cityId : goneCities) {
            civic().retireCity(cityId, "王国不再拥有这座城市。");
            this.state.cities.remove(cityId);
            this.state.life.removeCity(cityId);
            this.state.residentsByCity.remove(cityId);
            this.state.lastExpandDay.remove(cityId);
            this.state.newColonies.remove(cityId);
            this.state.expandRequested.remove(cityId);
        }
        for (int otherId : new ArrayList<>(this.state.polities.keySet())) {
            if (otherId != polityId) {
                this.state.polities.get(otherId).cityIds.removeAll(goneCities);
            }
        }
        this.state.growthQueue.removeIf(growth -> goneCities.contains(growth.cityId()));
        for (Army army : new ArrayList<>(this.state.armies.values())) {
            if (army.polityId == polityId) {
                this.state.armies.remove(army.id);
            }
        }
        for (long key : new ArrayList<>(this.state.stances.keySet())) {
            int low = DiplomacyOffice.lowIdOf(key);
            int high = DiplomacyOffice.highIdOf(key);
            if (low == polityId || high == polityId) {
                this.state.stances.remove(key);
                this.state.tensionSince.remove(key);
                this.state.warDelay.remove(key);
            }
        }
        this.state.diplomacy.clearTrucesFor(polityId);
        this.state.diplomacy.removePolity(polityId);
        this.state.playerPolities.values().removeIf(bound -> bound == polityId);
        if (this.state.playerPolityId == polityId) {
            this.state.playerPolityId = 0;
        }
        this.state.lastAttackDay.remove(polityId);
        this.state.pendingEliminations.remove(polityId);
        this.state.colonyTargets.remove(polityId);
        this.state.battleQueue.removeIf(battle -> battle.attackerPolityId() == polityId
                || battle.defenderPolityId() == polityId);
        polity.cityIds.clear();
        this.state.polities.remove(polityId);
        this.missions.removePolity(polityId);
        this.army.pruneOrders();
        return true;
    }
    @Override public void restoreState(SimStateRecord state) {
        this.state.nearby.clear();
        this.codec.restoreState(state);
        if (!endingEnabled) setEndingEnabled(false);
    }
    public static final int SCORE_PER_CITY = 100;
    static final int CHRONICLE_ROWS = 50;
     void evaluateEnding() { SimSnapshot.evaluateEnding(this); }
    List<SimEnding.ScoreRow> scoreboard() { return SimSnapshot.scoreboard(this); }
    static int scoreOf(int population, int cityCount) { return population + cityCount * SCORE_PER_CITY; }
    List<SimEnding.ChronicleRow> chronicle() { return List.copyOf(state.chronicle); }
    SimEvent lastPolityDestroyed() { return SimSnapshot.lastPolityDestroyed(this); }
    static String killedName(SimEvent event) { if (event == null) { return ""; } Object[] params = event.params(); return params.length > 0 && params[0] != null ? String.valueOf(params[0]) : ""; }
    String nameOrEmpty(int polityId) { return polityId <= 0 ? "" : polityName(polityId); }
    @Override public SimStateRecord currentState() { return this.codec.currentState(); }
    public static final double ACTIVE_RADIUS = 96.0;
    public record Spot(double x, double z) {}
    public record ResidentSpot(Resident resident, double x, double z) {}
    public List<Resident> residentsOf(int cityId) { return this.roster.residentsOf(cityId); }
    public int residentCount() { return this.roster.residentCount(); }
    public int maxResidentId() { return this.roster.maxResidentId(); }
    public int nextResidentId() { return this.roster.nextResidentId(); }
    public Resident resident(int residentId) { return this.roster.resident(residentId); }
    public Resident removeResident(int residentId) { return this.roster.removeResident(residentId); }
    public int spawnResidents(int cityId, int count) { return this.roster.spawnResidents(cityId, count); }
    public void syncResidentDuties() {
        this.roster.syncResidentDuties();
        this.state.royalSuccession.preserveIncumbents(this);
    }
    void syncDuties(City city) { this.roster.syncDuties(city); }
    List<Resident> activeResidents(java.util.Collection<Spot> centers, double radius, int limit) { return this.roster.activeResidents(centers, radius, limit); }
    public List<ResidentSpot> activeResidentSpots(java.util.Collection<Spot> centers, double radius, int limit) { return this.roster.activeResidentSpots(centers, radius, limit); }
    public List<ResidentSpot> boardResidentSpots(int perCity, int limit) { return this.roster.boardResidentSpots(perCity, limit); }
    void restoreResidents(SimStateRecord state) { this.roster.restoreResidents(state); }
    void addResidents(int cityId, int count) { this.roster.addResidents(cityId, count); }
    void removeResidents(int cityId, int count, String reason) { this.roster.removeResidents(cityId, count, reason); }
    void transferResidents(int fromCityId, int toCityId) { this.roster.transferResidents(fromCityId, toCityId); }

    /** 换城保留居民编号、名字、出生日和伤势，同时重新核对两边人口。 */
    Resident moveRoyalResident(Resident incumbent, City from, City to) {
        List<Resident> fromRoster = this.state.residentsByCity.get(from.id);
        List<Resident> toRoster = this.state.residentsByCity.computeIfAbsent(to.id, ignored -> new ArrayList<>());
        Resident moved = incumbent.moveTo(to.id);
        moved.duty = ResidentDuty.CITIZEN;
        fromRoster.remove(incumbent);
        toRoster.add(moved);
        toRoster.sort(Comparator.comparingInt(resident -> resident.id));
        updatePopulationAfterRoyalMove(from);
        updatePopulationAfterRoyalMove(to);
        return moved;
    }

    private void updatePopulationAfterRoyalMove(City city) {
        int previousPopulation = city.population;
        int previousTier = city.tier;
        syncPopulation(city.id);
        city.tier = SimRules.tierForPopulation(city.population);
        if (city.tier != previousTier) {
            city.walls = Math.min(city.walls, SimRules.wallsForTier(city.tier));
            this.state.growthQueue.add(new CityGrowth(city.id, previousPopulation, city.population,
                    previousTier, city.tier));
        }
        if (!usesPhysicalFood()) {
            city.food = (int) Math.min(city.food, (long) city.population * SimRules.FOOD_STORE_MAX_DAYS);
        }
    }

    void syncPopulation(int cityId) { this.roster.syncPopulation(cityId); }
    int rosterSize(int cityId) { return this.roster.rosterSize(cityId); }
    public CreatureLedger creatures() { return this.beasts.creatures(); }
    public Resident biteResident(int cityId, float damage) { return this.beasts.biteResident(cityId, damage); }
    public Resident killSoldier(int cityId) { return this.beasts.killSoldier(cityId); }
    public ResidentSpot nearestResident(double x, double z, double radius) { return this.beasts.nearestResident(x, z, radius); }
    public City nearestCity(double x, double z, double radius) { return this.beasts.nearestCity(x, z, radius); }
    public void emitCreatureSpawned(CreatureSpecies species, int count) { this.beasts.emitCreatureSpawned(species, count); }
    public void emitCreatureKilled(Creature creature, String cause, double x, double z) { this.beasts.emitCreatureKilled(creature, cause, x, z); }
    public void emitCreatureKilledResident(Creature creature, Resident victim) { this.beasts.emitCreatureKilledResident(creature, victim); }
    public void emitVanillaThreatKilledResident(String threatKey, Resident victim) {
        this.emit(SimEventKind.VANILLA_THREAT_KILLED_RESIDENT, this.cityPolity(victim.cityId), 0,
                this.cityX(victim.cityId), this.cityZ(victim.cityId),
                SimEvent.KEY_VANILLA_THREAT_KILLED_RESIDENT, threatKey, victim.name,
                this.cityName(victim.cityId));
    }
    public void emitRaidWarned(CreatureRaid raid, City city) { this.beasts.emitRaidWarned(raid, city); }
    public void emitRaidStarted(CreatureRaid raid, City city) { this.beasts.emitRaidStarted(raid, city); }
    public void emitRaidEnded(CreatureRaid raid, City city) { this.beasts.emitRaidEnded(raid, city); }
    public void emitRaidResidentKilled(CreatureRaid raid, Resident victim, City city) { this.beasts.emitRaidResidentKilled(raid, victim, city); }
    public List<Resident> disasterDeaths(int cityId, int count) { return this.disaster.disasterDeaths(cityId, count); }
    public void emitDisasterFire(int polityId, int x, int z, int radius, int deaths, int burnt) { this.disaster.emitDisasterFire(polityId, x, z, radius, deaths, burnt); }
    public void emitDisasterQuake(int polityId, int x, int z, int radius, int strength, int deaths, int buildings) { this.disaster.emitDisasterQuake(polityId, x, z, radius, strength, deaths, buildings); }
    public void emitDisasterPlague(int deaths, int sick) { this.disaster.emitDisasterPlague(deaths, sick); }
    public void emitDisasterDrought(int polityId, int x, int z, int radius, int deaths, int foodLost) { this.disaster.emitDisasterDrought(polityId, x, z, radius, deaths, foodLost); }
    public void emitDisasterFlood(int polityId, int x, int z, int radius, int deaths, int wallsLost) { this.disaster.emitDisasterFlood(polityId, x, z, radius, deaths, wallsLost); }
    public void emitDisasterSwarm(int polityId, int x, int z, int radius, int deaths, int locusts) { this.disaster.emitDisasterSwarm(polityId, x, z, radius, deaths, locusts); }
    public java.util.List<com.yumo233.worldbox.sim.AutoDisaster> drainAutoDisasters() { return this.autoDisasters.drain(); }
    public int autoDisasterPending() { return this.autoDisasters.pendingCount(); }
    public boolean autoDisasterEnabled() { return this.autoDisasters.enabled(); }
    public void setAutoDisasterEnabled(boolean enabled) { this.autoDisasters.configure(enabled); }
    int cityPolity(int cityId) { City city = this.state.cities.get(cityId); return city == null ? 0 : city.polityId; }
    int cityX(int cityId) { City city = this.state.cities.get(cityId); return city == null ? 0 : city.x; }
    int cityZ(int cityId) { City city = this.state.cities.get(cityId); return city == null ? 0 : city.z; }
    String cityName(int cityId) { City city = this.state.cities.get(cityId); return city == null ? "空城" : city.name; }
    public int battleTotal() { return this.state.battleTotal; }
    public List<Battle> battleHistory() { return List.copyOf(this.state.battleHistory); }
    public int playerPolityId() { return this.state.playerPolityId; }
    public void setStance(int polityA, int polityB, Stance stance) { this.state.diplomacy.setStance(this, polityA, polityB, stance); }
    public void setPlayerPolity(int polityId) { this.state.diplomacy.setPlayerPolity(this, polityId); }
    public int playerPolityId(String playerUuid) { return this.state.diplomacy.playerPolityId(this, playerUuid); }
    public void bindPlayerPolity(String playerUuid, int polityId) { this.state.diplomacy.bindPlayerPolity(this, playerUuid, polityId); }
    public int settleMinDistance() { return this.state.settleMinDistance; }
    @Override public void setSettleMinDistance(int blocks) { if (blocks < MIN_SETTLE_DISTANCE || blocks > MAX_SETTLE_DISTANCE) { throw new IllegalArgumentException("新城间距必须在 " + MIN_SETTLE_DISTANCE + "~" + MAX_SETTLE_DISTANCE + " 格之间，收到 " + blocks); } this.state.settleMinDistance = blocks; }
    @Override public int marchSpeed() { return this.state.marchSpeed; }
    public void setMarchSpeed(int blocksPerDay) { if (blocksPerDay < SimRules.MARCH_SPEED_MIN || blocksPerDay > SimRules.MARCH_SPEED_MAX) { throw new IllegalArgumentException("行军速度必须在 " + SimRules.MARCH_SPEED_MIN + "~" + SimRules.MARCH_SPEED_MAX + " 格/天之间，收到 " + blocksPerDay); } this.state.marchSpeed = blocksPerDay; }
    public long seed() { return config.seed(); }
    public void setTechFoodThreshold(int threshold) { if (threshold < 1) { throw new IllegalArgumentException("科技阈值必须 &gt;= 1，收到 " + threshold); } this.state.techFoodThreshold = threshold; }
    public int techFoodThreshold() { return this.state.techFoodThreshold; }
    public boolean isSettleable(int x, int z) { return site.isSettleable(this, x, z); }
    public int foundCityForce(int polityId, int x, int z, int population, String name) { return foundCityInternal(polityId, x, z, population, name, false); }
    public boolean pollAdvance() { return loop.pollAdvance(this); }
    public static int daysForTicks(int speed, long ticks) { if (speed <= 0 || ticks <= 0L) { return 0; } return (int) Math.min(Integer.MAX_VALUE, ticks * (long) speed / TICKS_PER_DAY_AT_1X); }
    public int pendingJumpDays() { return this.state.pendingJumpDays; }
     public void enqueueJumpDays(int days) { loop.enqueueJumpDays(this, days); }
     @Override public int takeJumpDays(int maxDays) { return loop.takeJumpDays(this, maxDays); }
    public void tick() { state.nearby.advance(this); this.loop.tick(); }
    /** Item 435：日结环境危害扫描（读方块危害 → 按规则扣血/死亡）。 */
    void applyEnvironmentalHazards() { this.hazard.dailySweep(); }
    void updateCityDaily(City city) { this.dayLedger.updateCityDaily(city); }
    void updateArmies() { this.army.updateArmies(); }
    void resolveBattle(Army army, City target) { this.army.resolveBattle(army, target); }
    AllianceBonuses allianceBonusesOf(int polityId) { return this.army.allianceBonusesOf(polityId); }
    void captureCity(City city, Army army) { this.army.captureCity(city, army); }
    void updateExpansion() { this.expansion.updateExpansion(); }
    SiteSelector.SiteChoice chooseExpansionSite(City city) { return this.site.chooseExpansionSite(city); }
    int[] findExpansionSite(City city) { return this.site.findExpansionSite(city); }
    boolean isSiteLegal(int x, int z) { return this.site.isSiteLegal(x, z); }
    boolean tooCloseToOtherCity(int x, int z) { return this.site.tooCloseToOtherCity(x, z); }
    static long squaredDistance(int x1, int z1, int x2, int z2) { return SiteSelector.squaredDistance(x1, z1, x2, z2); }
    public int maxCities() { return this.expansion.maxCities(); }
    void updateAiDiplomacy() { this.aiDiplomacy.updateAiDiplomacy(); }
    public void setAllianceLog(java.util.function.Consumer<String> sink) { this.state.allianceLog = sink == null ? line -> { } : sink; }
    public void setResidentDeathSink(Consumer<SimResidentDeath> sink) { this.residentDeathSink = sink; }
    public void recordAllianceFormed(String a, String b, String via) { this.state.allianceLog.accept(String.format("[alliance] formed a=%s b=%s via=%s day=%d", a, b, via, this.state.day)); }
    void updateAiArmies() {
        this.army.dispatchPendingAttacks();
        this.aiDiplomacy.updateAiArmies(this);
    }
     void recomputePolityTroops() { aiDiplomacy.recomputePolityTroops(this); }
     boolean isAtWar(int polityId) { return aiDiplomacy.isAtWar(this, polityId); }
    boolean isPlayerPolity(int polityId) {
        return polityId != 0 && (this.state.playerPolityId == polityId || this.state.playerPolities.containsValue(polityId));
    }
     int countArmiesFrom(int cityId) { return army.countArmiesFrom(this, cityId); }
    City requireCity(int cityId) { City city = this.state.cities.get(cityId); if (city == null) { throw new IllegalArgumentException("城 #" + cityId + " 不存在"); } return city; }
    int foundCityInternal(int polityId, int x, int z, int population, String name, boolean enforceSpacing) {
        return foundCityInternal(polityId, x, z, population, name, enforceSpacing, 0);
    }

    int foundCityInternal(int polityId, int x, int z, int population, String name, boolean enforceSpacing,
                          int expeditionArmyId) {
        int id = this.site.foundCityInternal(polityId, x, z, population, name, enforceSpacing, expeditionArmyId);
        this.state.cities.get(id).pass = SimRules.isPassTile(this.config.terrain(), x, z);
        if (trialFrontier) expansion.onCityFounded(state.cities.get(id), expeditionArmyId);
        return id;
    }
    public int formAlliance(int polityA, int polityB) { return this.state.diplomacy.formAlliance(this, polityA, polityB); }
     boolean raiseAllianceLevel(int polityId) { return this.state.diplomacy.raiseAllianceLevel(this, polityId); }
    public boolean aiCanDeclareWarOnPlayer() { return this.state.aiCanDeclareWarOnPlayer; }
    public void setAiCanDeclareWarOnPlayer(boolean allowed) { this.state.aiCanDeclareWarOnPlayer = allowed; }
    public boolean canDeclareWar(int polityA, int polityB) { return this.state.diplomacy.canDeclareWar(this, polityA, polityB); }
    public boolean declareWar(int polityA, int polityB) { if (isPlayerPolity(polityA) || !canDeclareWar(polityA, polityB)) { return false; } enterWar(polityA, polityB); return true; }
    public boolean isInTruce(int polityA, int polityB) { return this.state.diplomacy.inTruce(polityA, polityB, this.state.day); }
    @Override public int truceDaysLeft(int polityA, int polityB) { long until = this.state.diplomacy.truceUntilDay(polityA, polityB); return until <= 0L ? 0 : (int) Math.max(0L, until - this.state.day); }
     void enterWar(int polityA, int polityB) { this.state.diplomacy.enterWar(this, polityA, polityB); }
    void startTruceBetween(int polityA, int polityB) { this.state.diplomacy.startTruceBetween(this, polityA, polityB); }
     void updateTruces() { this.state.diplomacy.updateTruces(this); }
     int replenishTroops(int cityId, int full) { return army.replenishTroops(this, cityId, full); }
     void addManpowerDebt(int cityId, int amount) { this.state.diplomacy.addManpowerDebt(this, cityId, amount); }
    void beginWarLedger(long key) { this.state.diplomacy.beginWarLedger(this, key); }
     void settleBattleWar(int attackerPolity, int defenderPolity, boolean captured, int attackerLosses, int defenderLosses, int preAttack, int preDefend) { army.settleBattleWar(this, attackerPolity, defenderPolity, captured, attackerLosses, defenderLosses, preAttack, preDefend); }
    void endWar(long key, WarState state, WarState.Outcome outcome, int winner, int loser) { this.state.diplomacy.endWar(this, key, state, outcome, winner, loser); }
    void settleReparations(WarState state, int winner, int loser) { this.state.diplomacy.settleReparations(this, state, winner, loser); }
     void expireWars() { this.state.diplomacy.expireWars(this); }
    @Override public WarState warState(int polityA, int polityB) { if (polityA == polityB || polityA <= 0 || polityB <= 0) { return null; } return this.state.warStates.get(SimRules.stanceKey(polityA, polityB)); }
    @Override public int manpowerDebtOf(int cityId) { return this.state.manpowerDebt.getOrDefault(cityId, 0); }
    void flushEliminations() {
        if (!this.state.pendingEliminations.isEmpty()) {
            this.state.diplomacy.flushEliminations(this);
            this.state.colonyTargets.keySet().retainAll(this.state.polities.keySet());
            this.army.pruneOrders();
        }
    }
     void notePopulationMilestones(City city, int populationBefore) { dayLedger.notePopulationMilestones(this, city, populationBefore); }
    void emit(SimEventKind kind, int polityId, int otherPolityId, int x, int z, String messageKey, Object... params) {
        var event = new SimEvent(state.day, kind, polityId, otherPolityId, x, z, messageKey, params);
        state.events.add(event);
        // 战史独立保留，漫长的和平期和野兽消息不会冲掉上一场战役。
        switch (kind) {
            case CITY_FOUNDED, CITY_CAPTURED, CITY_DESTROYED, WAR_DECLARED, WAR_ENDED, BATTLE,
                    ALLIANCE_FORMED, ALLIANCE_LEVEL_UP, CAPITAL_FALL, POLITY_DESTROYED,
                    VASSAL_INDEPENDENCE_GRANTED, PLAN_COMPLETED -> {
                String name = kind == SimEventKind.POLITY_DESTROYED ? killedName(event) : polityName(polityId);
                appendChronicle(kind, polityId, name);
            }
            default -> { }
        }
    }

    /** 发布常规事件，并把带具体人名、地名或关系的摘要留给终局年表。 */
    void emitChronicleEvent(SimEventKind kind, int polityId, int otherPolityId, int x, int z,
                            String messageKey, String chronicleText, Object... params) {
        state.events.add(new SimEvent(state.day, kind, polityId, otherPolityId, x, z, messageKey, params));
        appendChronicle(kind, polityId, chronicleText);
    }

    private void appendChronicle(SimEventKind kind, int polityId, String text) {
        if (state.ending != null || polityId <= 0) return;
        if (state.chronicle.size() >= CHRONICLE_ROWS) state.chronicle.removeFirst();
        state.chronicle.addLast(new SimEnding.ChronicleRow(state.day, kind.ordinal(), polityId,
                ChronicleText.fit(text, ChronicleText.MAX_BYTES)));
    }

    @Override public void recordPlanStarted(int polityId, String title, int steps) {
        String t = title == null || title.isBlank() ? "长线计划" : title;
        emit(SimEventKind.PLAN_STARTED, polityId, 0, SimEvent.NO_POS, SimEvent.NO_POS, SimEvent.KEY_PLAN_STARTED, t, Math.max(0, steps));
    }
    @Override public void recordPlanCompleted(int polityId, String title, int steps) {
        String t = title == null || title.isBlank() ? "长线计划" : title;
        emit(SimEventKind.PLAN_COMPLETED, polityId, 0, SimEvent.NO_POS, SimEvent.NO_POS, SimEvent.KEY_PLAN_COMPLETED, t, Math.max(0, steps));
    }
    StrategicAlertScanner strategicAlerts;
    void scanStrategicAlerts() { if (this.strategicAlerts == null) { this.strategicAlerts = new StrategicAlertScanner(this); } this.strategicAlerts.tick(); }
    String polityName(int polityId) { Polity polity = this.state.polities.get(polityId); return polity == null ? "王国#" + polityId : polity.name; }
    static final int[] POPULATION_MILESTONES = {100, 500, 1000};
    static final int HAPPINESS_START = 50;
    static int clamp(int value, int min, int max) { if (value < min) { return min; } return Math.min(value, max); }
    public static long speedPeriodMillis(int speed) { return switch (speed) { case 0 -> SimRules.SPEED_PAUSED; case 1 -> SimRules.SPEED_1_MILLIS; case 2 -> SimRules.SPEED_2_MILLIS; case 4 -> SimRules.SPEED_4_MILLIS; case 8 -> SimRules.SPEED_8_MILLIS; default -> -1L; }; }
}
