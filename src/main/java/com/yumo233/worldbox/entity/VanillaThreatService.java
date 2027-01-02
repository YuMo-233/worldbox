package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.sandbox.SandboxDimension;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.living.FinalizeSpawnEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.neoforged.neoforge.event.entity.living.MobSpawnEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** 沙盘的原版生成与接敌规则。 */
public final class VanillaThreatService {
    private VanillaThreatService() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void checkSpawnPlacement(MobSpawnEvent.SpawnPlacementCheck event) {
        if (automaticSpawn(event.getSpawnType()) && SandboxDimension.isSandbox(event.getLevel().getLevel())
                && VanillaThreats.isVanilla(event.getEntityType())) {
            event.setResult(MobSpawnEvent.SpawnPlacementCheck.Result.FAIL);
        }
    }

    /** 补拦未执行刷怪位置检查的原版入口。手动和鱼册直接入场的实体没有这一生成原因。 */
    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public static void finalizeSpawn(FinalizeSpawnEvent event) {
        if (automaticSpawn(event.getSpawnType()) && SandboxDimension.isSandbox(event.getLevel().getLevel())
                && VanillaThreats.isVanilla(event.getEntity().getType())) {
            event.setSpawnCancelled(true);
            event.setCanceled(true);
        }
    }

    private static boolean automaticSpawn(MobSpawnType type) {
        return type == MobSpawnType.NATURAL || type == MobSpawnType.CHUNK_GENERATION;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onChangeTarget(LivingChangeTargetEvent event) {
        if (event.getEntity() instanceof Mob mob && unsolicitedResidentTarget(mob, event.getNewAboutToBeSetTarget())
                && mob.level() instanceof ServerLevel level && SandboxDimension.isSandbox(level)
                && VanillaThreats.isThreat(mob)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void clearOldTarget(EntityTickEvent.Pre event) {
        if (!(event.getEntity() instanceof Mob mob) || !(mob.level() instanceof ServerLevel level)
                || !SandboxDimension.isSandbox(level) || !VanillaThreats.isThreat(mob)) return;

        var brain = mob.getBrain();
        boolean oldGoalTarget = unsolicitedResidentTarget(mob, mob.getTarget());
        boolean oldBrainTarget = brain.hasMemoryValue(MemoryModuleType.ATTACK_TARGET)
                && unsolicitedResidentTarget(mob, brain.getMemory(MemoryModuleType.ATTACK_TARGET).orElse(null));
        if (oldBrainTarget) {
            brain.eraseMemory(MemoryModuleType.ATTACK_TARGET);
            brain.eraseMemory(MemoryModuleType.WALK_TARGET);
        }
        if (oldGoalTarget) mob.setTarget(null);
        if (oldGoalTarget || oldBrainTarget) mob.getNavigation().stop();
    }

    private static boolean unsolicitedResidentTarget(Mob mob, LivingEntity target) {
        return target instanceof AbstractResident && mob.getLastHurtByMob() != target;
    }
}
