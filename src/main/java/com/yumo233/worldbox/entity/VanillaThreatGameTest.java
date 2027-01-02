package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.gametest.SandboxLevelFixture;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobSpawnType;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.EventHooks;
import net.neoforged.neoforge.event.tick.EntityTickEvent;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class VanillaThreatGameTest {
    @GameTest(template = "empty", batch = "vanilla_threats", timeoutTicks = 1200)
    public static void blocks_automatic_vanilla_spawns_in_sandbox(GameTestHelper helper) {
        var outside = helper.getLevel();
        var sandbox = SandboxLevelFixture.get(outside.getServer());
        helper.assertTrue(sandbox != null, "沙盘维度已准备");
        var pos = new BlockPos(256, 155, 256);
        for (var reason : new MobSpawnType[]{MobSpawnType.NATURAL, MobSpawnType.CHUNK_GENERATION}) {
            for (var type : new EntityType<?>[]{EntityType.HUSK, EntityType.SHEEP, EntityType.SALMON, EntityType.WOLF}) {
                helper.assertTrue(!EventHooks.checkSpawnPlacements(type, sandbox, reason, pos, sandbox.random, true),
                        "沙盘拦截不同类别的原版生成 " + type + " / " + reason);
            }
            helper.assertTrue(EventHooks.checkSpawnPlacements(EntityType.SHEEP, outside, reason, pos, outside.random, true),
                    "其他维度的原版生成仍按原版结果处理");
            helper.assertTrue(EventHooks.checkSpawnPlacements(ResidentEntityTypes.HUMAN_RESIDENT.get(), sandbox,
                    reason, pos, sandbox.random, true), "沙盘原创实体遵循自己的生成条件");

            var sheep = EntityType.SHEEP.create(sandbox);
            helper.assertTrue(sheep != null, "羊已创建");
            sheep.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
            EventHooks.finalizeMobSpawn(sheep, sandbox, sandbox.getCurrentDifficultyAt(pos), reason, null);
            helper.assertTrue(sheep.isSpawnCancelled() && !sandbox.addFreshEntity(sheep),
                    "绕过位置检查的自动生成也无法把实体加入沙盘");
        }
        var manualReasons = new MobSpawnType[]{MobSpawnType.COMMAND, MobSpawnType.SPAWN_EGG,
                MobSpawnType.BUCKET, MobSpawnType.BREEDING};
        for (var reason : manualReasons) {
            helper.assertTrue(EventHooks.checkSpawnPlacements(EntityType.WOLF, sandbox, reason, pos, sandbox.random, true),
                    "手动生成与繁殖维持原版处理 " + reason);
        }
        var wolf = EntityType.WOLF.create(sandbox);
        helper.assertTrue(wolf != null, "手动召唤的狼已创建");
        wolf.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        EventHooks.finalizeMobSpawn(wolf, sandbox, sandbox.getCurrentDifficultyAt(pos), MobSpawnType.COMMAND, null);
        try {
            helper.assertTrue(!wolf.isSpawnCancelled() && sandbox.addFreshEntity(wolf), "手动生成的狼可实际入场");
        } finally {
            wolf.discard();
        }

        var fish = EntityType.SALMON.create(sandbox);
        helper.assertTrue(fish != null, "鲑鱼已创建");
        fish.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        var home = new net.minecraft.world.level.ChunkPos(pos);
        sandbox.getChunkSource().addRegionTicket(RiverFishHabitatGameTest.FISH_TICKET, home, 3, home);
        boolean forced = sandbox.setChunkForced(home.x, home.z, true);
        sandbox.getChunk(home.x, home.z);
        Runnable cleanup = () -> {
            fish.discard();
            sandbox.getChunkSource().removeRegionTicket(RiverFishHabitatGameTest.FISH_TICKET, home, 3, home);
            if (forced) sandbox.setChunkForced(home.x, home.z, false);
        };
        com.yumo233.worldbox.gametest.EntityTickFixture.ready(helper, sandbox, pos, cleanup, () -> {
            try {
                helper.assertTrue(sandbox.addFreshEntity(fish), "鱼册仍可把原版鲑鱼直接加入沙盘");
                RiverFish.registerTestFish(fish);
                helper.assertTrue(RiverFish.edible(fish), "加入沙盘的鱼仍可登记为食物");
            } finally {
                cleanup.run();
            }
            helper.succeed();
        });
    }

    @GameTest(template = "empty", batch = "vanilla_threats")
    public static void rejects_unprovoked_resident_targets_and_clears_legacy_memory(GameTestHelper helper) {
        var outside = helper.getLevel();
        var sandbox = SandboxLevelFixture.get(outside.getServer());
        helper.assertTrue(sandbox != null, "沙盘维度已准备");
        var resident = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), sandbox);
        var zombie = EntityType.ZOMBIE.create(sandbox);
        var piglin = EntityType.PIGLIN.create(sandbox);
        var outsideZombie = EntityType.ZOMBIE.create(outside);
        var outsideResident = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), outside);
        helper.assertTrue(zombie != null && piglin != null && outsideZombie != null, "对照生物已创建");

        zombie.setTarget(resident);
        helper.assertTrue(zombie.getTarget() == null, "原版敌对生物不能无故锁定沙盘居民");
        piglin.getBrain().setMemory(MemoryModuleType.ATTACK_TARGET, resident);
        helper.assertTrue(piglin.getTarget() == resident, "豚灵已经持有旧目标");
        NeoForge.EVENT_BUS.post(new EntityTickEvent.Pre(piglin));
        helper.assertTrue(piglin.getTarget() == null, "行动前清除旧的居民攻击记忆");
        outsideZombie.setTarget(outsideResident);
        helper.assertTrue(outsideZombie.getTarget() == outsideResident, "此限制只在沙盘生效");

        helper.assertTrue(zombie.hurt(sandbox.damageSources().mobAttack(resident), 1.0f), "居民实际打伤了原版生物");
        zombie.setTarget(resident);
        NeoForge.EVENT_BUS.post(new EntityTickEvent.Pre(zombie));
        helper.assertTrue(zombie.getTarget() == resident, "原版生物可以对实际攻击自己的居民还击");
        helper.succeed();
    }
}
