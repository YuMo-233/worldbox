package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Consumer;

import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.BanditCreature;
import com.yumo233.worldbox.sim.CreatureRaid;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimRules;
import net.minecraft.server.MinecraftServer;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import org.slf4j.Logger;

/** Reads the real raid lifecycle, roster and positive entity damage during the long game. */
final class LivingWorldRaidEvidence implements AutoCloseable {
    private static final String UNOBSERVED = "UNOBSERVED";

    private final Logger logger;
    private final MinecraftServer server;
    private final SimControl sim;
    private final String group;
    private final int startTick;
    private final Consumer<LivingDamageEvent.Post> damage = this::observeDamage;
    private RaidSample current;

    LivingWorldRaidEvidence(Logger logger, MinecraftServer server, SimControl sim, String group, int startTick) {
        this.logger = logger;
        this.server = server;
        this.sim = sim;
        this.group = group;
        this.startTick = startTick;
        NeoForge.EVENT_BUS.addListener(EventPriority.NORMAL, LivingDamageEvent.Post.class, damage);
    }

    void event(SimEvent event, int tick) {
        switch (event.kind()) {
            case RAID_WARNED -> {
                var raid = sim.activeCreatureRaid();
                if (raid != null) {
                    current = new RaidSample(raid);
                    current.warning = new Moment(event.day(), tick);
                    current.warnedSize = raid.remaining;
                }
            }
            case RAID_STARTED -> {
                var raid = sim.activeCreatureRaid();
                if (raid == null) return;
                if (current == null || current.raid.id != raid.id) current = new RaidSample(raid);
                current.departure = new Moment(event.day(), tick);
                current.deployedSize = count(event.params(), 1);
                for (var creature : sim.creatures().all()) {
                    if (!creature.isDead() && creature.species == CreatureSpecies.BANDIT
                            && creature.targetCityId == raid.targetCityId && creature.bornDay == event.day()) {
                        current.bandits.add(creature.id);
                    }
                }
            }
            case RAID_ENDED -> {
                if (current == null || !current.raid.over()) return;
                current.end = new Moment(event.day(), tick);
                Object[] params = event.params();
                current.stolenFood = count(params, 2);
                current.banditsKilled = count(params, 3);
                current.residentsKilled = count(params, 4);
                current.beforeCleanup = count(params, 5);
                log(current);
                current = null;
            }
            default -> { }
        }
    }

    void observeTick(int tick) {
        if (current == null || current.bandits.isEmpty() || current.raid.over()) return;
        var city = sim.city(current.raid.targetCityId);
        if (city == null) return;
        for (int id : current.bandits) {
            var bandit = sim.creatureById(id);
            if (bandit == null || bandit.isDead() || bandit.targetCityId != city.id) continue;
            double distance = Math.hypot(bandit.x - city.x, bandit.z - city.z);
            if (current.firstOnMap == null) {
                current.firstOnMap = new Position(new Moment(sim.day(), tick), id, bandit.x, bandit.z, distance);
            }
            if (current.firstAtCity == null && distance <= SimRules.CREATURE_RAID_ENGAGE_RADIUS) {
                current.firstAtCity = new Position(new Moment(sim.day(), tick), id, bandit.x, bandit.z, distance);
            }
            if (current.closest == null || distance < current.closest.distance()) {
                current.closest = new Position(new Moment(sim.day(), tick), id, bandit.x, bandit.z, distance);
            }
        }
    }

    private void observeDamage(LivingDamageEvent.Post event) {
        if (current == null || current.raid.over() || event.getNewDamage() <= 0
                || event.getEntity().getServer() != server) return;
        var victim = event.getEntity();
        var attacker = event.getSource().getEntity();
        if (attacker instanceof BanditCreature bandit && victim instanceof AbstractResident resident
                && current.bandits.contains(bandit.getCreatureId()) && resident.getCityId() == current.raid.targetCityId) {
            if (current.firstResidentHit == null) current.firstResidentHit = hit(bandit, resident, event.getNewDamage());
            current.residentsHit.add(resident.getResidentId());
        } else if (victim instanceof BanditCreature bandit && attacker instanceof AbstractResident resident
                && current.bandits.contains(bandit.getCreatureId())) {
            if (current.firstBanditHit == null) current.firstBanditHit = hit(bandit, resident, event.getNewDamage());
            current.banditsHit.add(bandit.getCreatureId());
        }
    }

    private Hit hit(BanditCreature bandit, AbstractResident resident, float damageAmount) {
        return new Hit(new Moment(sim.day(), server.getTickCount() - startTick), bandit.getCreatureId(),
                resident.getResidentId(), damageAmount);
    }

    private void log(RaidSample sample) {
        // 远景非致死伤害没有双方事件。进城半径与实际命中分别记。
        String contact = sample.firstBanditHit != null || sample.firstResidentHit != null ? "ENTITY_DAMAGE"
                : sample.residentsKilled != null && sample.residentsKilled > 0 ? "RESIDENT_FATALITY" : UNOBSERVED;
        logger.info("[living-world] raid case={} seed={} raid={} city={} warning={} warnedSize={} departure={} deployedSize={} "
                        + "firstOnMap={} firstWithinCityRadius={} closestSample={} contact={} firstResidentHit={} firstBanditHit={} "
                        + "observedResidentsHit={} observedBanditsHit={} end={} stage={} outcome={} "
                        + "remainingBeforeCleanup={} ledgerRemaining={} banditsKilled={} residentsKilled={} stolenFood={}",
                group, sim.seed(), sample.raid.id, sample.raid.targetCityId, value(sample.warning), value(sample.warnedSize),
                value(sample.departure), value(sample.deployedSize), value(sample.firstOnMap), value(sample.firstAtCity),
                value(sample.closest), contact, value(sample.firstResidentHit), value(sample.firstBanditHit),
                sample.residentsHit.size(), sample.banditsHit.size(), value(sample.end), sample.raid.stage,
                sample.end == null ? UNOBSERVED : sample.raid.outcome, value(sample.beforeCleanup),
                sample.raid.mustering() ? UNOBSERVED : sample.raid.remaining, value(sample.banditsKilled),
                value(sample.residentsKilled), value(sample.stolenFood));
    }

    private static Integer count(Object[] params, int index) {
        return index < params.length && params[index] instanceof Integer count && count >= 0 ? count : null;
    }

    private static Object value(Object reading) {
        return reading == null ? UNOBSERVED : reading;
    }

    @Override
    public void close() {
        NeoForge.EVENT_BUS.unregister(damage);
        if (current != null) log(current);
    }

    private static final class RaidSample {
        private final CreatureRaid raid;
        private final List<Integer> bandits = new ArrayList<>();
        private final Set<Integer> residentsHit = new HashSet<>();
        private final Set<Integer> banditsHit = new HashSet<>();
        private Moment warning;
        private Integer warnedSize;
        private Moment departure;
        private Integer deployedSize;
        private Position firstOnMap;
        private Position firstAtCity;
        private Position closest;
        private Hit firstResidentHit;
        private Hit firstBanditHit;
        private Moment end;
        private Integer beforeCleanup;
        private Integer banditsKilled;
        private Integer residentsKilled;
        private Integer stolenFood;

        RaidSample(CreatureRaid raid) {
            this.raid = raid;
        }
    }

    private record Moment(long day, int tick) {
        @Override
        public String toString() { return "day=" + day + "/tick=" + tick; }
    }

    private record Position(Moment time, int bandit, double x, double z, double distance) {
        @Override
        public String toString() {
            return String.format(Locale.ROOT, "%s/bandit=%d/x=%.2f/z=%.2f/distance=%.2f", time, bandit, x, z, distance);
        }
    }

    private record Hit(Moment time, int bandit, int resident, float damage) {}
}
