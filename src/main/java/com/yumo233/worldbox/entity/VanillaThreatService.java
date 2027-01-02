package com.yumo233.worldbox.entity;

import java.util.Comparator;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** 给空闲的原版敌对生物寻找可见的居民真身，攻击由原版目标和伤害流程执行。 */
public final class VanillaThreatService {
    static final int SCAN_INTERVAL_TICKS = 20;
    static final double TARGET_RADIUS = 16.0d;

    private VanillaThreatService() {}

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % SCAN_INTERVAL_TICKS != 0) return;
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox != null) tick(sandbox);
    }

    static void tick(ServerLevel sandbox) {
        for (Entity entity : sandbox.getAllEntities()) {
            if (!(entity instanceof Mob mob) || !mob.isAlive() || !VanillaThreats.isThreat(mob)) continue;
            try {
                findTarget(sandbox, mob);
            } catch (RuntimeException error) {
                WorldBoxMod.LOGGER.warn("[worldbox] 原版威胁寻找居民目标失败 type={} id={}",
                        mob.getType(), mob.getId(), error);
            }
        }
    }

    private static void findTarget(ServerLevel sandbox, Mob mob) {
        if (mob.getTarget() != null && mob.getTarget().isAlive()) return;
        sandbox.getEntitiesOfClass(AbstractResident.class, mob.getBoundingBox().inflate(TARGET_RADIUS),
                body -> body.isAlive() && mob.distanceToSqr(body) <= TARGET_RADIUS * TARGET_RADIUS
                        && mob.canAttack(body) && mob.getSensing().hasLineOfSight(body))
                .stream()
                .min(Comparator.comparingDouble((AbstractResident body) -> mob.distanceToSqr(body))
                        .thenComparingInt(AbstractResident::getResidentId))
                .ifPresent(mob::setTarget);
    }
}
