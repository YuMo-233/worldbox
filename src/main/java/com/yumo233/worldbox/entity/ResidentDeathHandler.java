package com.yumo233.worldbox.entity;

import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimHazardRules;

/**
 * 居民死亡的记账员（Item 110 B3 / G211-5、G211-6）。
 *
 * <p>居民被原版伤害打死时（火、摔落、玩家砍、其它生物），这里做两件事：
 * ① 从模拟名册里摘掉他，人口同步 -1；② 往 {@link ResidentDeaths} 记一条死因 / 凶手。</p>
 *
 * <p><b>不取消事件、不改任何原版行为</b>：死亡动画 20 tick、经验球掉落、死亡提示都照原版走。
 * 只同步模拟名册的死亡结果，真身仍走原版流程 —— 这正是 G211-4 / G211-5 要证明的
 * 「原版伤害链完整」。</p>
 *
 * <p>模拟核心没起来时（{@code SimHost.peek} 返回 null，例如 {@code /summon} 野怪场景）
 * 照样记账，只是名册那一步跳过：账本是实体层的，不依赖模拟层。</p>
 */
public final class ResidentDeathHandler {

    private ResidentDeathHandler() {}

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLivingDeath(LivingDeathEvent event) {
        // 只有服务端有权威状态；客户端收到的是同一条事件的副本，不记账。
        if (!(event.getEntity() instanceof AbstractResident resident)) {
            return;
        }
        if (!(resident.level() instanceof ServerLevel level)) {
            return;
        }
        MinecraftServer server = level.getServer();
        if (server == null) {
            return;
        }

        recordDeath(level, SimHost.peek(server), resident, event.getSource());
    }

    /** 实体以零血退场但原版尚未发出死亡事件时，在释放所有权前结账。 */
    static void onRemovedDead(SimControl sim, AbstractResident resident) {
        if (!(resident.level() instanceof ServerLevel level)) return;
        recordDeath(level, sim, resident, level.damageSources().generic());
    }

    /** 近景真身走原版伤害链。两个场景均以实际摘册为死亡凭据。 */
    public static boolean killByPlague(ServerLevel level, SimControl sim, int residentId) {
        Resident person = sim.resident(residentId);
        if (person == null) return false;
        int ownerId = sim.nearby().residentEntityId(residentId);
        if (ownerId != 0 && level.getEntity(ownerId) instanceof AbstractResident body && body.represents(person)) {
            var source = new PlagueDamageSource(level);
            if (body.isAlive()) body.hurt(source, Float.MAX_VALUE);
            return source.recorded;
        }

        Resident removed = removeFromRoster(sim, residentId);
        if (removed == null) return false;
        var city = sim.city(removed.cityId);
        var polity = city == null ? null : sim.polity(city.polityId);
        ResidentDeaths.get(level.getServer()).record(new ResidentDeaths.Death(
                removed.id, removed.cityId, polity == null ? "" : polity.race, removed.duty.name(),
                sim.day(), "plague", ""));
        return true;
    }

    private static Resident removeFromRoster(SimControl sim, int residentId) {
        Resident removed = sim.removeResident(residentId);
        if (removed == null) return null;
        removed.hazardHealth = 0.0f;
        if (removed.duty == ResidentDuty.SOLDIER) {
            var city = sim.city(removed.cityId);
            if (city != null && city.troops > 0) city.troops--;
        }
        return removed;
    }

    private static void recordDeath(ServerLevel level, SimControl sim, AbstractResident resident, DamageSource source) {
        String cause = source instanceof PlagueDamageSource ? "plague" : causeId(source);
        Entity attacker = killerEntity(source);
        String killer = killerName(attacker);

        int cityId = resident.getCityId();
        String raceKey = resident.getRaceKey();
        String duty = resident.getDuty().name();
        long day = 0L;

        Resident person = sim == null ? null : sim.resident(resident.getResidentId());
        if (person != null) {
            if (!resident.represents(person)
                    || sim.nearby().residentEntityId(person.id) != resident.getId()) return;
            Resident removed = removeFromRoster(sim, person.id);
            if (removed == null) return;
            cityId = removed.cityId;
            duty = removed.duty.name();
            emitReaction(level, sim, attacker, removed);
        } else if (resident.hasOwner()) {
            // 已退场或上一局的真身仍在播放死亡流程。
            return;
        }
        if (sim != null) day = sim.day();

        ResidentDeaths.get(level.getServer()).record(new ResidentDeaths.Death(
                resident.getResidentId(), cityId, raceKey, duty, day, cause, killer));
        if (source instanceof PlagueDamageSource plague) plague.recorded = true;

        // Item 435：实体层死因与模拟层环境规则共用同一张显式规则表（岩浆/火/溺水/坠落/爆炸/龙/凋零）。
        SimHazardRules.Kind hazardRule = SimHazardRules.forDamageCause(cause);
        WorldBoxMod.LOGGER.info("[worldbox] 居民死亡 residentId={} cause={} hazardRule={} killer={} race={} duty={} city={}",
                resident.getResidentId(), cause, hazardRule.id(), killer.isEmpty() ? "-" : killer, raceKey, duty, cityId);
    }

    private static void emitReaction(ServerLevel level, SimControl sim, Entity attacker, Resident victim) {
        if (attacker instanceof CreatureEntity beast) {
            var animal = beast.currentCreature();
            if (animal != null && sim.creatureById(animal.id) == animal) {
                sim.emitCreatureKilledResident(animal, victim);
            }
        } else if (SandboxDimension.isSandbox(level) && VanillaThreats.isThreat(attacker)) {
            sim.emitVanillaThreatKilledResident(VanillaThreats.langKey(attacker), victim);
        }
    }

    /**
     * 死因读数：<b>伤害类型 id</b>，不是死亡提示的 msgId。
     *
     * <p>两者大多数时候一样（{@code fall} / {@code on_fire} / {@code lava}），但玩家攻击不是：
     * {@code DamageTypes.PLAYER_ATTACK} 注册的 msgId 是 {@code "player"}（原版死亡提示
     * 「被 某某 杀死了」用的就是它），而门禁 G211-6 要读 {@code deathCause=player_attack}。
     * 所以这里直接取伤害类型的注册名，让读数跟 {@code /damage ... minecraft:player_attack}
     * 这种命令里写的类型名对得上，不受原版提示文案影响。</p>
     */
    private static String causeId(DamageSource source) {
        // 1.21.1 里 DamageType 的注册名就是 ResourceKey 的 path（player_attack / fall / on_fire ...）。
        return source.typeHolder().unwrapKey().map(key -> key.location().getPath()).orElseGet(source::getMsgId);
    }

    /**
     * 凶手名字：优先取造成伤害的实体（玩家 / 生物），没有就取直接来源（箭、火球，再退一步是发射者）；
     * 环境伤害（火、摔落、岩浆）返回空串。
     *
     * <p>用原版 {@code DamageSource} 自己给的实体，不按伤害类型硬编码名字 ——
     * 模组加的武器 / 宠物只要走原版 {@code hurt}，这里就能记上。</p>
     */
    private static Entity killerEntity(DamageSource source) {
        Entity attacker = source.getEntity();
        return attacker == null ? source.getDirectEntity() : attacker;
    }

    private static String killerName(Entity killer) {
        if (killer == null) {
            return "";
        }
        Component name = killer.getName();
        return name == null ? "" : name.getString();
    }

    /** 沿用原版通用伤害类型，以本次伤害对象为这笔瘟疫死亡的凭据。 */
    private static final class PlagueDamageSource extends DamageSource {
        private boolean recorded;

        private PlagueDamageSource(ServerLevel level) {
            super(level.damageSources().generic().typeHolder());
        }
    }
}
