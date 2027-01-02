package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.internal.FrontBattle;
import com.yumo233.worldbox.sim.internal.FrontBattle.View;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.phys.Vec3;

/** 已接战的模拟军队在近处共用一处真实战场，兵力仍以模拟账本为准。 */
public final class NearBattlefield {
    private static final int RADIUS = 80;
    private static final int MAX_BODIES = 128;
    private static final int BATTLE_SEPARATION = 36;
    private static final int SPAWNS_PER_TICK = 12;
    private static final int SPAWNS_PER_BATTLE = 4;
    private static final int NO_PROGRESS_TICKS = 20 * 45;
    private static final int FORMATION_TICKS = 20;
    private static final int ORDERS_TICKS = 5;
    private static final int TERRAIN_SEARCH = 4;
    private static final double FIELD_LIMIT_SQ = 40 * 40;
    private static final List<Offset> OFFSETS = offsets();
    // 只由服务端线程访问。换盘和服务器退出时以 tick(level, null) 回收。
    private static final Map<ServerLevel, LevelBattles> LEVELS = new IdentityHashMap<>();

    private NearBattlefield() {}

    public static boolean inReach(ServerLevel level, int x, int z) {
        return inReach(level, EntityActivation.centers(level), x, z);
    }

    private static boolean inReach(ServerLevel level, List<SimControl.Point> centers, int x, int z) {
        return EntityActivation.distanceSquared(centers, x + 0.5, z + 0.5) <= RADIUS * RADIUS
                && EntityActivation.entityTicking(level, x + 0.5, z + 0.5);
    }

    public static boolean stalled(long id) {
        for (ServerLevel level : LEVELS.keySet()) {
            if (stalled(level, id)) return true;
        }
        return false;
    }

    public static boolean stalled(ServerLevel level, long id) {
        LevelBattles field = LEVELS.get(level);
        if (field == null) return false;
        Battle battle = field.battles.get(id);
        if (battle != null) return battle.stalled;
        Long queuedSince = field.queuedSince.get(id);
        return queuedSince != null && level.getGameTime() - queuedSince >= NO_PROGRESS_TICKS;
    }

    /** 暂停或停服清理前，先提交实体阶段已经产生的伤亡。 */
    public static void flush(ServerLevel level, SandboxSim sim) {
        LevelBattles field = LEVELS.get(level);
        if (field != null && field.sim == sim) {
            field.report(FrontBattle.active(sim), level.getGameTime());
        }
    }

    public static void tick(ServerLevel level, SandboxSim sim) {
        LevelBattles field = LEVELS.get(level);
        if (field != null && field.sim != sim) {
            field.battles.values().forEach(Battle::discard);
            LEVELS.remove(level);
            field = null;
        }
        if (sim == null) return;

        List<View> active = FrontBattle.active(sim);
        if (field == null) {
            if (active.isEmpty()) return;
            field = new LevelBattles(sim);
            LEVELS.put(level, field);
        }

        long now = level.getGameTime();
        if (field.report(active, now)) active = FrontBattle.active(sim);

        List<SimControl.Point> centers = EntityActivation.centers(level);
        Map<Long, View> reachable = new HashMap<>();
        for (View view : active) {
            if (view.attackers() > 0 && view.defenders() > 0 && inReach(level, centers, view.x(), view.z())) {
                reachable.put(view.id(), view);
            }
        }
        for (var it = field.battles.entrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            View view = reachable.get(entry.getKey());
            if (view == null || !entry.getValue().matches(view)) {
                entry.getValue().discard();
                it.remove();
            }
        }
        if (reachable.isEmpty()) {
            LEVELS.remove(level);
            return;
        }
        // 离开近景的会战立即交还模拟，先清除它的近景排队状态。
        field.queuedSince.keySet().retainAll(reachable.keySet());

        // 在附近的玩家共用这一份预算。已分配的战场保留位置，其余按距离排队。
        int reserved = 0;
        for (long id : field.battles.keySet()) reserved += demand(reachable.get(id));
        List<View> queued = new ArrayList<>(reachable.values());
        queued.sort(Comparator.comparingDouble((View view) -> EntityActivation.distanceSquared(
                centers, view.x() + 0.5, view.z() + 0.5)).thenComparingLong(View::id));
        for (View view : queued) {
            long id = view.id();
            if (field.battles.containsKey(id)) continue;
            int bodies = demand(view);
            if (reserved + bodies > MAX_BODIES || field.battles.values().stream().anyMatch(battle -> battle.overlaps(view))) {
                field.queuedSince.putIfAbsent(id, now);
                continue;
            }
            field.queuedSince.remove(id);
            field.battles.put(id, new Battle(level, sim, view, now));
            reserved += bodies;
        }

        var deployed = new ArrayList<>(field.battles.entrySet());
        if (deployed.isEmpty()) return;
        int spawnBudget = SPAWNS_PER_TICK;
        int start = Math.floorMod(now, deployed.size());
        for (int i = 0; i < deployed.size(); i++) {
            var entry = deployed.get((start + i) % deployed.size());
            int allotment = Math.min(SPAWNS_PER_BATTLE, spawnBudget);
            int left = entry.getValue().tick(level, reachable.get(entry.getKey()), now, allotment);
            spawnBudget -= allotment - left;
        }
    }

    private static int demand(View view) {
        return BattleFormation.bodies(view.attackers()) + BattleFormation.bodies(view.defenders());
    }

    private static final class LevelBattles {
        final SandboxSim sim;
        final Map<Long, Battle> battles = new LinkedHashMap<>();
        final Map<Long, Long> queuedSince = new HashMap<>();

        LevelBattles(SandboxSim sim) {
            this.sim = sim;
        }

        boolean report(List<View> active, long now) {
            boolean reported = false;
            for (View view : active) {
                Battle battle = battles.get(view.id());
                if (battle != null) reported |= battle.report(sim, view, now);
            }
            return reported;
        }
    }

    private static final class Battle {
        private final View initial;
        private final Site site;
        private final Side attackers = new Side();
        private final Side defenders = new Side();
        private long lastProgress;
        private long nextFormation;
        private long nextOrders;
        private boolean stalled;

        Battle(ServerLevel level, SandboxSim sim, View initial, long now) {
            this.initial = initial;
            site = Site.create(level, sim, initial);
            lastProgress = now;
            nextFormation = now;
            nextOrders = now;
        }

        boolean overlaps(View view) {
            double dx = (double) view.x() - initial.x();
            double dz = (double) view.z() - initial.z();
            return dx * dx + dz * dz < BATTLE_SEPARATION * BATTLE_SEPARATION;
        }

        boolean matches(View view) {
            return view.x() == initial.x() && view.z() == initial.z() && view.siege() == initial.siege()
                    && view.attackerPolity() == initial.attackerPolity() && view.defenderPolity() == initial.defenderPolity();
        }

        boolean report(SandboxSim sim, View view, long now) {
            int lostAttackers = attackers.takeCasualties();
            int lostDefenders = defenders.takeCasualties();
            if (lostAttackers == 0 && lostDefenders == 0) return false;

            lastProgress = now;
            return FrontBattle.report(sim, view.id(), Math.max(0, view.attackers() - lostAttackers),
                    Math.max(0, view.defenders() - lostDefenders));
        }

        int tick(ServerLevel level, View view, long now, int spawnBudget) {
            if (stalled) return spawnBudget;
            if (now - lastProgress >= NO_PROGRESS_TICKS) {
                stalled = true;
                discard();
                return spawnBudget;
            }

            boolean changed = attackers.resize(view.attackers(), site);
            changed |= defenders.resize(view.defenders(), site);
            int attackerSlots = BattleFormation.bodies(view.attackers());
            int defenderSlots = BattleFormation.bodies(view.defenders());
            if (now >= nextFormation || changed) {
                Ground ground = new Ground(level, site);
                for (int i = 0; i < Math.max(attackerSlots, defenderSlots); i++) {
                    if (i < attackerSlots) attackers.positions[i] = ground.position(i, -1);
                    if (i < defenderSlots) defenders.positions[i] = ground.position(i, 1);
                }
                nextFormation = now + FORMATION_TICKS;
            }

            if (!attackers.canDeploy() || !defenders.canDeploy()) return spawnBudget;
            boolean haveAttackers = attackers.hasBodies();
            boolean haveDefenders = defenders.hasBodies();
            if (spawnBudget > 1 || spawnBudget == 1 && (haveAttackers || haveDefenders)) {
                if (!haveAttackers && attackers.spawnFirst(level, view.id(), view.attackerPolity(), view.attackers(), now)) {
                    spawnBudget--;
                    changed = true;
                    haveAttackers = true;
                }
                if (!haveDefenders && defenders.spawnFirst(level, view.id(), view.defenderPolity(), view.defenders(), now)) {
                    spawnBudget--;
                    changed = true;
                    haveDefenders = true;
                }
            }
            int formationSlots = haveAttackers && haveDefenders ? Math.max(attackerSlots, defenderSlots) : 0;
            for (int i = 0; spawnBudget > 0 && i < formationSlots; i++) {
                if (i < attackerSlots && attackers.spawn(level, view.id(), view.attackerPolity(), view.attackers(), i, now)) {
                    spawnBudget--;
                    changed = true;
                }
                if (spawnBudget > 0 && i < defenderSlots
                        && defenders.spawn(level, view.id(), view.defenderPolity(), view.defenders(), i, now)) {
                    spawnBudget--;
                    changed = true;
                }
            }

            if (changed || now >= nextOrders) {
                attackers.order(defenders, attackerSlots, site, -1);
                defenders.order(attackers, defenderSlots, site, 1);
                nextOrders = now + ORDERS_TICKS;
            }
            return spawnBudget;
        }

        void discard() {
            attackers.discard();
            defenders.discard();
        }
    }

    private static final class Side {
        private final RealmSoldier[] bodies = new RealmSoldier[BattleFormation.POSITIONS];
        private final RealmSoldier[] targets = new RealmSoldier[BattleFormation.LANES];
        private final Vec3[] positions = new Vec3[BattleFormation.POSITIONS];
        private final long[] nextSpawn = new long[BattleFormation.POSITIONS];
        private int lastSize;

        int takeCasualties() {
            int lost = 0;
            for (RealmSoldier body : bodies) {
                if (body != null) lost += body.drainCasualties();
            }
            return lost;
        }

        boolean resize(int total, Site site) {
            int slots = BattleFormation.bodies(total);
            boolean changed = slots != lastSize;
            lastSize = slots;
            for (int i = 0; i < bodies.length; i++) {
                RealmSoldier body = bodies[i];
                if (body != null && (!body.isAlive() || site.distanceSquared(body) > FIELD_LIMIT_SQ)) {
                    body.discard();
                    bodies[i] = null;
                    nextSpawn[i] = 0;
                    changed = true;
                }
            }
            if (!changed) {
                // 聚合兵受击后仍可留在原位。更新分配时保留它已有的受伤进度。
                applyWeights(total, slots);
                return false;
            }

            for (int front = 0; front < Math.min(BattleFormation.LANES, slots); front++) {
                if (bodies[front] != null) continue;
                int reserve = BattleFormation.reinforcement(front,
                        slot -> bodies[slot] == null ? 0 : bodies[slot].unitCount());
                if (reserve >= 0) move(reserve, front);
            }
            int overflow = slots;
            for (int i = 0; i < slots; i++) {
                if (bodies[i] != null) continue;
                while (overflow < bodies.length && bodies[overflow] == null) overflow++;
                if (overflow == bodies.length) break;
                move(overflow++, i);
            }
            for (int i = slots; i < bodies.length; i++) {
                if (bodies[i] != null) bodies[i].discard();
                bodies[i] = null;
                positions[i] = null;
                nextSpawn[i] = 0;
            }
            applyWeights(total, slots);
            return true;
        }

        private void applyWeights(int total, int slots) {
            for (int i = 0; i < slots; i++) {
                RealmSoldier body = bodies[i];
                if (body == null) continue;
                int weight = BattleFormation.weight(total, i);
                if (body.unitCount() != weight) body.setUnitCount(weight);
            }
        }

        private void move(int from, int to) {
            bodies[to] = bodies[from];
            bodies[from] = null;
            nextSpawn[from] = 0;
            nextSpawn[to] = 0;
        }

        boolean spawn(ServerLevel level, long battleId, int polity, int total, int slot, long now) {
            if (bodies[slot] != null || positions[slot] == null || now < nextSpawn[slot]) return false;
            nextSpawn[slot] = now + FORMATION_TICKS;
            bodies[slot] = RealmSoldier.spawn(level, positions[slot], battleId, polity, BattleFormation.weight(total, slot));
            return bodies[slot] != null;
        }

        boolean spawnFirst(ServerLevel level, long battleId, int polity, int total, long now) {
            for (int i = 0; i < lastSize; i++) {
                if (spawn(level, battleId, polity, total, i, now)) return true;
            }
            return false;
        }

        boolean hasBodies() {
            for (int i = 0; i < lastSize; i++) {
                if (bodies[i] != null) return true;
            }
            return false;
        }

        boolean canDeploy() {
            for (int i = 0; i < lastSize; i++) {
                if (bodies[i] != null || positions[i] != null) return true;
            }
            return false;
        }

        void order(Side opponent, int slots, Site site, int direction) {
            int[] attackersPerTarget = new int[opponent.bodies.length];
            for (int slot = 0; slot < slots; slot++) {
                RealmSoldier body = bodies[slot];
                if (body == null) continue;
                Vec3 position = positions[slot];
                int target = -1;
                if (slot < BattleFormation.LANES) {
                    target = target(body, opponent, attackersPerTarget, targets[slot]);
                }
                if (target >= 0 && (position == null || body.distanceToSqr(position) <= 4.0
                        || site.depth(body, direction) <= 5.0d || body.distanceToSqr(opponent.bodies[target]) <= 16.0d)) {
                    attackersPerTarget[target]++;
                    targets[slot] = opponent.bodies[target];
                    body.engage(targets[slot]);
                } else if (position != null) {
                    body.advanceTo(position);
                } else {
                    body.disengage();
                }
            }
        }

        private static int target(RealmSoldier body, Side opponent, int[] assigned, RealmSoldier previous) {
            int best = -1;
            double bestScore = Double.POSITIVE_INFINITY;
            for (int i = 0; i < assigned.length; i++) {
                RealmSoldier candidate = opponent.bodies[i];
                if (candidate == null) continue;
                double score = body.distanceToSqr(candidate) + assigned[i] * 8.0d;
                if (candidate == previous) score -= 16.0d;
                if (score < bestScore) {
                    best = i;
                    bestScore = score;
                }
            }
            return best;
        }

        void discard() {
            for (RealmSoldier body : bodies) {
                if (body != null) body.discard();
            }
            Arrays.fill(bodies, null);
            Arrays.fill(targets, null);
        }
    }

    private record Site(int x, int z, int dx, int dz, City city, CityLayout.Plan plan) {
        static Site create(ServerLevel level, SandboxSim sim, View battle) {
            City defenseHome = nearestCity(sim, battle, battle.defenderPolity());
            City city = battle.siege() ? defenseHome : null;
            Army attacker = nearestArmy(sim, battle, battle.attackerPolity(), city);
            Army defender = battle.siege() ? null : nearestArmy(sim, battle, battle.defenderPolity(), null);
            City attackHome = attacker == null ? nearestCity(sim, battle, battle.attackerPolity()) : sim.city(attacker.homeCityId);
            int vx = defender == null || attacker == null ? 0 : defender.x - attacker.x;
            int vz = defender == null || attacker == null ? 0 : defender.z - attacker.z;
            if (vx == 0 && vz == 0 && attackHome != null) {
                vx = battle.x() - attackHome.x;
                vz = battle.z() - attackHome.z;
            }
            if (vx == 0 && vz == 0 && defenseHome != null) {
                vx = defenseHome.x - battle.x();
                vz = defenseHome.z - battle.z();
            }
            int dx = Math.abs(vx) >= Math.abs(vz) ? (vx < 0 ? -1 : 1) : 0;
            int dz = dx == 0 ? Integer.signum(vz) : 0;

            CityLayout.Plan plan = city == null ? null : CityBuilder.planOf(level.getServer(), city.id);
            // 攻城以朝向来军的城门为接战线。实体要自行通过门道或绕行。
            int wall = plan == null || plan.rings().isEmpty() ? 0 : plan.rings().getFirst().radius();
            Site preferred = new Site(battle.x() - dx * wall, battle.z() - dz * wall, dx, dz, city, plan);
            return battle.siege() ? preferred : preferred.fitField(level, battle);
        }

        private Site fitField(ServerLevel level, View battle) {
            int needed = Math.min(BattleFormation.LANES, Math.min(battle.attackers(), battle.defenders()));
            int preferred = capacity(level, needed);
            if (preferred == needed) return this;
            Site crossed = new Site(x, z, -dz, dx, null, null);
            return crossed.capacity(level, needed) > preferred ? crossed : this;
        }

        private int capacity(ServerLevel level, int needed) {
            Ground ground = new Ground(level, this);
            int attackerSlots = 0;
            int defenderSlots = 0;
            for (int i = 0; i < needed; i++) {
                if (ground.position(i, -1) != null) attackerSlots++;
                if (ground.position(i, 1) != null) defenderSlots++;
            }
            return Math.min(attackerSlots, defenderSlots);
        }

        private static Army nearestArmy(SandboxSim sim, View battle, int polity, City siege) {
            return sim.armies().stream().filter(army -> army.polityId == polity && army.strength > 0)
                    .min(Comparator.comparing((Army army) -> siege != null && army.targetCityId != siege.id)
                            .thenComparingDouble(army -> distanceSquared(battle, army.x, army.z))
                            .thenComparingInt(army -> army.id)).orElse(null);
        }

        private static City nearestCity(SandboxSim sim, View battle, int polity) {
            return sim.cities().stream().filter(city -> city.polityId == polity)
                    .min(Comparator.comparingDouble((City city) -> distanceSquared(battle, city.x, city.z))
                            .thenComparingInt(city -> city.id)).orElse(null);
        }

        private static double distanceSquared(View battle, int x, int z) {
            double ox = (double) x - battle.x();
            double oz = (double) z - battle.z();
            return ox * ox + oz * oz;
        }

        double depth(RealmSoldier body, int direction) {
            return direction * ((body.getX() - x - 0.5d) * dx + (body.getZ() - z - 0.5d) * dz);
        }

        double distanceSquared(RealmSoldier body) {
            double ox = body.getX() - x - 0.5d;
            double oz = body.getZ() - z - 0.5d;
            return ox * ox + oz * oz;
        }
    }

    private static final class Ground {
        private final ServerLevel level;
        private final Site site;
        private final Set<Long> reserved = new HashSet<>();
        private final Map<Long, Integer> heights = new HashMap<>();

        Ground(ServerLevel level, Site site) {
            this.level = level;
            this.site = site;
        }

        Vec3 position(int slot, int direction) {
            var preferred = BattleFormation.slot(slot);
            for (Offset offset : OFFSETS) {
                int depth = preferred.depth() + offset.depth();
                if (depth < 2) continue;
                int lateral = preferred.lateral() + offset.lateral();
                int x = site.x() + site.dx() * depth * direction - site.dz() * lateral;
                int z = site.z() + site.dz() * depth * direction + site.dx() * lateral;
                long key = BlockPos.asLong(x, 0, z);
                if (reserved.contains(key)) continue;
                int y = heights.computeIfAbsent(key, ignored -> groundY(x, z));
                if (y == Integer.MIN_VALUE) continue;
                reserved.add(key);
                return new Vec3(x + 0.5d, y, z + 0.5d);
            }
            return null;
        }

        private int groundY(int x, int z) {
            if (!EntityActivation.entityTicking(level, x + 0.5d, z + 0.5d)) return Integer.MIN_VALUE;
            var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if (chunk == null) return Integer.MIN_VALUE;
            int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) + 1;
            int highest = top;
            if (level.getChunkSource().getGenerator() instanceof SandboxChunkGenerator generator
                    && generator.boardTerrain() != null) {
                highest = Math.min(top, generator.boardTerrain().topSolidAt(x, z) + platformRise(x, z) + 3);
            }
            int bottom = Math.max(level.getMinBuildHeight() + 1, highest - 6);
            for (int y = highest; y >= bottom; y--) {
                BlockPos feet = new BlockPos(x, y, z);
                var floor = chunk.getBlockState(feet.below());
                if (!floor.getFluidState().isEmpty() || NodeEvaluator.isBurningBlock(floor) || floor.is(Blocks.POWDER_SNOW)) continue;
                if (!inHouse(x, y, z) && ResidentWorksites.standable(level, feet)) return y;
            }
            return Integer.MIN_VALUE;
        }

        private int platformRise(int x, int z) {
            if (site.plan() == null || site.plan().platform() == null) return 0;
            var delta = site.plan().platform().columnDelta();
            int ix = x - site.city().x + delta.length / 2;
            int iz = z - site.city().z + delta.length / 2;
            if (ix < 0 || iz < 0 || ix >= delta.length || iz >= delta[ix].length) return 0;
            return Math.max(0, delta[ix][iz]);
        }

        private boolean inHouse(int x, int y, int z) {
            if (site.plan() == null) return false;
            for (CityLayout.House house : site.plan().houses()) {
                if (x >= house.minX() && x <= house.maxX() && z >= house.minZ() && z <= house.maxZ()
                        && y > house.floorY()) return true;
            }
            return false;
        }
    }

    private record Offset(int lateral, int depth) {}

    private static List<Offset> offsets() {
        List<Offset> offsets = new ArrayList<>();
        for (int lateral = -TERRAIN_SEARCH; lateral <= TERRAIN_SEARCH; lateral++) {
            for (int depth = -TERRAIN_SEARCH; depth <= TERRAIN_SEARCH; depth++) {
                if (lateral * lateral + depth * depth <= TERRAIN_SEARCH * TERRAIN_SEARCH) {
                    offsets.add(new Offset(lateral, depth));
                }
            }
        }
        offsets.sort(Comparator.comparingInt((Offset offset) -> offset.lateral() * offset.lateral()
                + offset.depth() * offset.depth()).thenComparingInt(offset -> -offset.depth()));
        return List.copyOf(offsets);
    }
}
