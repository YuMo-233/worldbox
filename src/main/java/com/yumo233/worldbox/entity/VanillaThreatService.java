package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.internal.SandboxSim;

/**
 * 原版敌对实体接入模拟层（Item 431）。
 *
 * <p>原版实体（凋零 / 末影龙 / 敌对怪）照常按原版逻辑行动，这里不接管它们的 AI、
 * 不取消原版伤害，只做一件事：<b>每 {@value #SCAN_INTERVAL_TICKS} tick 扫一遍沙盘，
 * 若原版威胁离模拟名册里的居民够近，就把这次攻击回灌给模拟层</b> ——
 * 有真身走原版 {@code hurt} 伤害链（死亡由 {@link ResidentDeathHandler} 摘名册 + 记账），
 * 没真身就直接从名册摘人 + 记死亡账 + 发一条城市反应事件。</p>
 *
 * <p>这样既不让原版实体「在沙盘里打空气」（原来凋零站在居民城里 200 tick 名册 20→20，
 * 零反馈），也不把实体层接管成第二套模拟。</p>
 */
public final class VanillaThreatService {

    /** 扫描间隔（tick）：1 秒一次，与实体层节奏一致。 */
    static final int SCAN_INTERVAL_TICKS = 20;

    /** 威胁的攻击半径（格）。 */
    static final double ATTACK_RADIUS = 16.0d;

    private VanillaThreatService() {}

    @SubscribeEvent
    public static void onServerTick(ServerTickEvent.Post event) {
        MinecraftServer server = event.getServer();
        if (server.getTickCount() % SCAN_INTERVAL_TICKS != 0) {
            return;
        }
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return;
        }
        SimControl sim = SimHost.peek(server);
        if (sim == null) {
            return;
        }
        tick(server, sandbox, sim);
    }

    /** 一轮扫描（拆出来给测试直接调）。对任何实体都只做 instanceof 判定 + 容错，不静默崩服。 */
    static void tick(MinecraftServer server, ServerLevel sandbox, SimControl sim) {
        List<LivingEntity> threats = new ArrayList<>();
        for (Entity entity : sandbox.getAllEntities()) {
            if (entity instanceof LivingEntity living
                    && living.isAlive() && !living.isRemoved()
                    && VanillaThreats.isThreat(living)) {
                threats.add(living);
            }
        }
        for (LivingEntity threat : threats) {
            try {
                attackNearbyResident(server, sandbox, sim, threat);
            } catch (RuntimeException error) {
                WorldBoxMod.LOGGER.warn("[worldbox] 处理原版威胁时出错（跳过该实体） type={} id={}",
                        threat.getType().toString(), threat.getId(), error);
            }
        }
    }

    private static void attackNearbyResident(MinecraftServer server, ServerLevel sandbox,
                                             SimControl sim, LivingEntity threat) {
        float damage = VanillaThreats.attackDamage(threat);
        SandboxSim.ResidentSpot spot = sim.nearestResident(threat.getX(), threat.getZ(), ATTACK_RADIUS);
        if (spot == null) {
            return;
        }
        Resident victim = spot.resident();

        // 有真身：走原版伤害链，死亡由 ResidentDeathHandler 摘名册 + 记账。
        AbstractResident body = bodyOf(sandbox, victim.id);
        if (body != null && body.isAlive()) {
            DamageSource source = sandbox.damageSources().mobAttack(threat);
            body.hurt(source, damage);
            if (body.isDeadOrDying()) {
                emitReaction(sim, threat, victim);
            }
            return;
        }

        // 没真身：模拟层直接落账（与 DisasterService.killResident 同口径）。
        if (damage < SimRules.RESIDENT_HIT_POINTS) {
            return;
        }
        Resident removed = sim.removeResident(victim.id);
        if (removed == null) {
            return;
        }
        ResidentDeaths.get(server).record(new ResidentDeaths.Death(
                removed.id, removed.cityId, raceOf(sim, removed.cityId), removed.duty.name(),
                sim.day(), "mob_attack", threat.getName().getString()));
        emitReaction(sim, threat, removed);
    }

    private static AbstractResident bodyOf(ServerLevel sandbox, int residentId) {
        for (AbstractResident resident : ResidentEntityService.residentsIn(sandbox)) {
            if (resident.getResidentId() == residentId) {
                return resident;
            }
        }
        return null;
    }

    private static void emitReaction(SimControl sim, LivingEntity threat, Resident victim) {
        sim.emitVanillaThreatKilledResident(VanillaThreats.langKey(threat), victim);
    }

    private static String raceOf(SimControl sim, int cityId) {
        City city = sim.city(cityId);
        if (city == null) {
            return "";
        }
        Polity polity = sim.polity(city.polityId);
        return polity == null ? "" : polity.race;
    }
}
