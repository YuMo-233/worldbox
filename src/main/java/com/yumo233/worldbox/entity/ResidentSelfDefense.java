package com.yumo233.worldbox.entity;

import java.util.function.Predicate;

import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentDuty;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

/** 居民守兵救援和成人还击共用的一套真身近战。 */
final class ResidentSelfDefense {
    private static final int HELP_MEMORY_TICKS = 80;
    private static final int SWING_INTERVAL = 20;
    private static final double HELP_RADIUS_SQ = ResidentBehaviourGoal.THREAT_RADIUS * ResidentBehaviourGoal.THREAT_RADIUS;

    private final AbstractResident resident;
    private LivingEntity opponent;
    private long nextSwing;
    private boolean pursuing;

    ResidentSelfDefense(AbstractResident resident) {
        this.resident = resident;
    }

    @Nullable
    LivingEntity emergency(ServerLevel level, Predicate<LivingEntity> hostile) {
        LivingEntity attacker = recentAttacker(resident, hostile);
        if (resident.getCityId() <= 0) return attacker;
        double bestSq = attacker == null ? HELP_RADIUS_SQ : resident.distanceToSqr(attacker);
        for (AbstractResident victim : level.getEntitiesOfClass(AbstractResident.class,
                resident.getBoundingBox().inflate(ResidentBehaviourGoal.THREAT_RADIUS),
                body -> body != resident && body.getCityId() == resident.getCityId() && body.isAlive()
                        && resident.distanceToSqr(body) <= HELP_RADIUS_SQ)) {
            LivingEntity candidate = recentAttacker(victim, hostile);
            if (candidate == null) continue;
            double d = resident.distanceToSqr(candidate);
            if (d < bestSq || d == bestSq && (attacker == null || candidate.getId() < attacker.getId())) {
                attacker = candidate;
                bestSq = d;
            }
        }
        return attacker;
    }

    @Nullable
    LivingEntity recentAttacker(AbstractResident victim, Predicate<LivingEntity> hostile) {
        LivingEntity attacker = victim.getLastHurtByMob();
        int age = victim.tickCount - victim.getLastHurtByMobTimestamp();
        return attacker == null || age < 0 || age > HELP_MEMORY_TICKS
                || !canEngage(attacker) || !hostile.test(attacker) ? null : attacker;
    }

    boolean canEngage(LivingEntity threat) {
        return threat.isAlive() && resident.distanceToSqr(threat) <= HELP_RADIUS_SQ
                && !(threat instanceof CreatureEntity body && WildlifeContact.withdrawingRaider(body.currentCreature()))
                && resident.canAttack(threat) && resident.hasLineOfSight(threat);
    }

    boolean isGuard() {
        return canDefend() && resident.getDuty() == ResidentDuty.SOLDIER;
    }

    boolean canDefend() {
        return !resident.isChildResident() && !resident.isPassenger();
    }

    boolean hasOpponent() {
        return opponent != null && opponent.isAlive();
    }

    boolean canLandHit(LivingEntity attacker) {
        return resident.isWithinMeleeAttackRange(attacker) && resident.hasLineOfSight(attacker);
    }

    void advance(LivingEntity attacker, long now, boolean pursue) {
        pursuing = pursue;
        if (opponent != attacker) resident.clearSimDestination();
        opponent = attacker;
        if (resident.getTarget() != attacker) resident.setTarget(attacker);
        resident.getLookControl().setLookAt(attacker, 30.0f, 30.0f);
        if (canLandHit(attacker)) {
            resident.clearSimDestination();
            if (now < nextSwing) return;
            nextSwing = now + SWING_INTERVAL;
            resident.swing(InteractionHand.MAIN_HAND);
            resident.doHurtTarget(attacker);
        } else if (pursue) {
            resident.setGroundDestination(attacker.blockPosition(), ResidentActivity.FIGHTING);
        }
    }

    void disengage() {
        if (opponent == null) return;
        if (resident.getTarget() == opponent) resident.setTarget(null);
        if (pursuing) resident.clearSimDestination();
        pursuing = false;
        opponent = null;
    }

    void stopPursuit() {
        if (pursuing) disengage();
    }
}
