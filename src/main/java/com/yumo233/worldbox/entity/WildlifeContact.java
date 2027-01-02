package com.yumo233.worldbox.entity;

import java.util.Comparator;

import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.CreatureState;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimRules;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;

/** 只在两具真实身体之间寻路、接敌和退避。模拟层提供远处的行进意图。 */
final class WildlifeContact {
    private static final double SIGHT_RADIUS = 12.0;
    private static final double SIGHT_SQUARED = SIGHT_RADIUS * SIGHT_RADIUS;
    private static final double CHASE_SQUARED = 18.0 * 18.0;
    private static final int THREAT_TICKS = 40;
    private static final int ATTACK_PREPARATION = 5;
    private static final int ATTACK_INTERVAL = 24;
    private static final double[] ESCAPE_ANGLES = {0, Math.PI / 3, -Math.PI / 3, Math.PI / 2, -Math.PI / 2};
    private static final int[] ESCAPE_HEIGHTS = {0, 1, -1, 2, -2};

    private final CreatureEntity body;
    private LivingEntity enemy;
    private LivingEntity threat;
    private LivingEntity attacker;
    private Vec3 lastSeen;
    private int forgetEnemy;
    private int forgetThreat;
    private int forgetAttacker;
    private int nextSearch;
    private int nextEscape;
    private int nextAttack;
    private int strikeAt = -1;
    private boolean driving;

    WildlifeContact(CreatureEntity body) {
        this.body = body;
    }

    static boolean isSmallPrey(CreatureSpecies species) {
        return species == CreatureSpecies.SHEEP || species == CreatureSpecies.RAT;
    }

    static boolean raidsCity(Creature source, int cityId) {
        return source != null && source.species.raider() && source.state == CreatureState.MARCH
                && cityId > 0 && source.targetCityId == cityId;
    }

    static boolean withdrawingRaider(Creature source) {
        return source != null && source.species.raider() && source.state == CreatureState.FLEE
                && source.targetCityId > 0;
    }

    boolean fleeFrom(LivingEntity source) {
        if (!valid(source, SIGHT_SQUARED)) return false;
        boolean active = body.tickCount < forgetThreat && valid(threat, SIGHT_SQUARED);
        if (active && threat != source && body.distanceToSqr(threat) < body.distanceToSqr(source)) return false;
        if (threat != source || !active) {
            nextEscape = body.tickCount;
            body.endTrip();
        }
        threat = source;
        forgetThreat = body.tickCount + THREAT_TICKS;
        return true;
    }

    void hurtBy(LivingEntity source) {
        if (withdrawingRaider(body.currentCreature())) return;
        if (!body.getSpecies().hostile() || badlyHurt()) {
            fleeFrom(source);
        } else if (valid(source, CHASE_SQUARED)) {
            attacker = source;
            forgetAttacker = body.tickCount + THREAT_TICKS;
        }
    }

    boolean drive(Creature source) {
        if (withdrawingRaider(source)) {
            threat = null;
            attacker = null;
            stop();
            return false;
        }
        if (body.tickCount >= forgetThreat || !valid(threat, SIGHT_SQUARED)) threat = null;
        if (threat != null) {
            setEnemy(null);
            escape();
            driving = true;
            return true;
        }
        if (source.species.hostile() && !badlyHurt()) {
            chooseEnemy(source);
            if (enemy != null) {
                chase();
                driving = true;
                return true;
            }
        }
        stop();
        return false;
    }

    void stop() {
        setEnemy(null);
        if (driving) body.endTrip();
        driving = false;
    }

    private boolean badlyHurt() {
        return body.getHealth() <= body.getMaxHealth() * SimRules.CREATURE_FLEE_HEALTH_RATIO;
    }

    private void chooseEnemy(Creature source) {
        if (body.tickCount < forgetAttacker && valid(attacker, CHASE_SQUARED) && body.canAttack(attacker)
                && body.hasLineOfSight(attacker)) {
            setEnemy(attacker);
            return;
        }
        boolean eligible = enemy != null && preference(source, enemy) >= 0;
        if (eligible && valid(enemy, CHASE_SQUARED)
                && (body.tickCount < forgetEnemy || body.hasLineOfSight(enemy))) return;
        setEnemy(null);
        if (body.tickCount < nextSearch) return;
        nextSearch = body.tickCount + 6 + (body.getId() & 3);
        var area = body.getBoundingBox().inflate(SIGHT_RADIUS, 5, SIGHT_RADIUS);
        var candidates = body.level().getEntitiesOfClass(LivingEntity.class, area, candidate ->
                preference(source, candidate) >= 0 && valid(candidate, SIGHT_SQUARED)
                        && body.canAttack(candidate) && body.hasLineOfSight(candidate));
        var order = Comparator.comparingInt((LivingEntity candidate) -> preference(source, candidate))
                .thenComparingDouble(body::distanceToSqr).thenComparingInt(LivingEntity::getId);
        setEnemy(candidates.stream().min(order).orElse(null));
    }

    private static int preference(Creature source, LivingEntity candidate) {
        if (candidate instanceof CreatureEntity animal) {
            if (animal.currentCreature() == null || !source.species.prey().contains(animal.getSpeciesKey())) return -1;
            return animal.getCreatureId() == source.targetCreatureId ? 0 : 1;
        }
        if (candidate instanceof AbstractResident resident) {
            if (!raidsCity(source, resident.getCityId())) return -1;
            return resident.getDuty() == ResidentDuty.SOLDIER && !resident.isChildResident() ? 2 : 3;
        }
        return -1;
    }

    private void setEnemy(LivingEntity source) {
        if (enemy == source) return;
        enemy = source;
        strikeAt = -1;
        lastSeen = null;
        forgetEnemy = body.tickCount;
    }

    private void chase() {
        body.setStateName(CreatureState.HUNT.name());
        boolean visible = body.hasLineOfSight(enemy);
        if (visible) {
            lastSeen = enemy.position();
            forgetEnemy = body.tickCount + THREAT_TICKS;
            body.getLookControl().setLookAt(enemy, 30.0f, 30.0f);
            if (enemy instanceof CreatureEntity prey) prey.fleeFrom(body);
            if (body.isWithinMeleeAttackRange(enemy) && body.canAttack(enemy) && clearStrike()) {
                // 已经贴身时停下蓄力，继续寻路会把狼推过目标并打断这一口。
                body.endTrip();
                strike();
                return;
            } else {
                strikeAt = -1;
            }
        } else {
            strikeAt = -1;
        }
        if (lastSeen == null) return;
        if (Math.abs(lastSeen.y - body.getY()) <= 0.75) body.setSimTarget(lastSeen.x, lastSeen.z);
        else body.setSimTarget(BlockPos.containing(lastSeen));
    }

    private boolean clearStrike() {
        return body.level() instanceof ServerLevel level && CivicRemoteRoute.clearLine(level,
                body.getBoundingBox().getCenter(), enemy.getBoundingBox().getCenter());
    }

    private void strike() {
        if (body.tickCount < nextAttack) return;
        if (strikeAt < 0) {
            strikeAt = body.tickCount + ATTACK_PREPARATION;
            return;
        }
        if (body.tickCount < strikeAt) return;
        strikeAt = -1;
        nextAttack = body.tickCount + ATTACK_INTERVAL;
        if (!body.doHurtTarget(enemy)) return;
        float facing = (float) Math.toDegrees(Math.atan2(body.getX() - enemy.getX(), enemy.getZ() - body.getZ()));
        body.setYRot(facing);
        body.setYBodyRot(facing);
        body.animateAttack();
        if (!enemy.isAlive() && enemy instanceof CreatureEntity prey
                && body.getSpecies().prey().contains(prey.getSpeciesKey())) {
            body.heal(SimRules.CREATURE_HIT_DAMAGE);
        }
    }

    private void escape() {
        body.setStateName(CreatureState.FLEE.name());
        if (body.tickCount < nextEscape || !(body.level() instanceof ServerLevel level)) return;
        nextEscape = body.tickCount + 10 + (body.getId() & 3);
        BlockPos destination = findEscape(level);
        if (destination == null) {
            if (!driving || body.getNavigation().isDone()) body.endTrip();
        } else {
            body.setSimTarget(destination);
        }
    }

    private BlockPos findEscape(ServerLevel level) {
        double dx = body.getX() - threat.getX();
        double dz = body.getZ() - threat.getZ();
        double away = dx == 0 && dz == 0 ? Math.toRadians(body.getYRot()) : Math.atan2(dz, dx);
        double originalDistance = dx * dx + dz * dz;
        var activation = new EntityActivation(level, null);
        boolean sandbox = SandboxDimension.isSandbox(level);
        for (double angle : ESCAPE_ANGLES) {
            BlockPos column = BlockPos.containing(body.getX() + 6 * Math.cos(away + angle), body.getY(),
                    body.getZ() + 6 * Math.sin(away + angle));
            double x = column.getX() + 0.5, z = column.getZ() + 0.5;
            double separationX = x - threat.getX(), separationZ = z - threat.getZ();
            if (separationX * separationX + separationZ * separationZ <= originalDistance) continue;
            if (sandbox && !EntityActivation.withinBoard(body.getBoundingBox().move(x - body.getX(), 0, z - body.getZ()))) continue;
            for (int height : ESCAPE_HEIGHTS) {
                BlockPos candidate = column.above(height);
                if (activation.resume(body, x, candidate.getY(), z) == null) continue;
                var path = body.getNavigation().createPath(candidate, 0);
                if (path != null && path.canReach()) return candidate;
            }
        }
        return null;
    }

    private boolean valid(LivingEntity other, double limitSquared) {
        return other != null && other != body && other.isAlive() && other.level() == body.level()
                && !other.isSpectator() && !(other instanceof Player player && player.isCreative())
                && body.distanceToSqr(other) <= limitSquared;
    }
}
