package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.gametest.SandboxLevelFixture;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimHost;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class ResidentDefenseGameTest {
    @GameTest(template = "empty", batch = "resident_defense_intercept")
    public static void guard_intercepts_visible_threat_and_responds_to_real_hit(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos feet = helper.absolutePos(BlockPos.ZERO).atY(260);
        var guard = defender(level, feet, ResidentJob.WARRIOR, ResidentDuty.SOLDIER);
        var wolf = new WolfCreature(CreatureEntityTypes.WOLF_CREATURE.get(), level);
        var husk = EntityType.HUSK.create(level);
        helper.assertTrue(husk != null, "尸壳已创建");
        place(wolf, feet.east(2));
        place(husk, feet.west());
        BlockPos wall = feet.east();
        var lower = level.getBlockState(wall);
        var upper = level.getBlockState(wall.above());
        try {
            helper.assertTrue(level.addFreshEntity(guard) && level.addFreshEntity(wolf)
                    && level.addFreshEntity(husk), "守兵和威胁均在场");
            level.setBlockAndUpdate(wall, Blocks.STONE.defaultBlockState());
            level.setBlockAndUpdate(wall.above(), Blocks.STONE.defaultBlockState());
            var behaviour = guard.behaviourGoal();
            long now = level.getGameTime();
            float wolfHealth = wolf.getHealth();
            behaviour.decide(level, null, now);
            helper.assertTrue(guard.getTarget() == null && wolf.getHealth() == wolfHealth,
                    "隔墙的狼和未攻击居民的尸壳都不触发接敌");

            level.setBlockAndUpdate(wall, Blocks.AIR.defaultBlockState());
            level.setBlockAndUpdate(wall.above(), Blocks.AIR.defaultBlockState());
            behaviour.decide(level, null, now + 4);
            helper.assertTrue(guard.getTarget() == wolf, "守兵应主动拦截可见的狼");
            place(wolf, feet.east());
            behaviour.decide(level, null, now + 40);
            helper.assertTrue(wolf.getHealth() < wolfHealth && wolf.getLastHurtByMob() == guard
                    && guard.getLastHurtByMob() == null, "守兵先发动真实近身攻击");
            wolf.discard();

            husk.setTarget(guard);
            helper.assertTrue(behaviour.nearestThreat(level, null) == husk, "锁定本城居民的尸壳是威胁");
            husk.setTarget(null);
            helper.assertTrue(behaviour.nearestThreat(level, null) == null, "空闲尸壳不触发拦截");
            helper.assertTrue(husk.doHurtTarget(guard) && guard.getLastHurtByMob() == husk, "守兵真实受袭");
            husk.setTarget(null);
            float huskHealth = husk.getHealth();
            behaviour.decide(level, null, now + 80);
            helper.assertTrue(guard.getTarget() == husk && husk.getHealth() < huskHealth,
                    "尸壳退出近场判据后，守兵仍能根据受袭还击");
        } finally {
            level.setBlockAndUpdate(wall, lower);
            level.setBlockAndUpdate(wall.above(), upper);
            guard.discard();
            wolf.discard();
            husk.discard();
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "resident_defense_escape")
    public static void trapped_adult_fights_back_but_child_avoids_combat(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        // 在地面以上摆放，确保原地近身时无可用的地面撤离路线。
        BlockPos feet = helper.absolutePos(BlockPos.ZERO).atY(260);
        var adult = defender(level, feet, ResidentJob.NONE, ResidentDuty.CITIZEN);
        var child = defender(level, feet.south(3), ResidentJob.CHILD, ResidentDuty.CITIZEN);
        var husk = EntityType.HUSK.create(level);
        helper.assertTrue(husk != null, "尸壳已创建");
        place(husk, feet.east());
        try {
            helper.assertTrue(level.addFreshEntity(adult) && level.addFreshEntity(child)
                    && level.addFreshEntity(husk), "平民、儿童和尸壳均在场");
            helper.assertTrue(husk.doHurtTarget(adult), "成年平民真实受袭");
            float huskHealth = husk.getHealth();
            adult.behaviourGoal().decide(level, null, level.getGameTime());
            helper.assertTrue(husk.getHealth() < huskHealth && husk.getLastHurtByMob() == adult
                    && !adult.hasSimTask(), "被困成人只近身还击");

            place(husk, feet.south(3).east());
            helper.assertTrue(husk.doHurtTarget(child), "儿童真实受袭");
            huskHealth = husk.getHealth();
            child.behaviourGoal().decide(level, null, level.getGameTime());
            helper.assertTrue(child.getTarget() == null && husk.getHealth() == huskHealth,
                    "被困儿童也只避险");
        } finally {
            adult.discard();
            child.discard();
            husk.discard();
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "resident_defense_equipment")
    public static void guard_kit_is_stable_and_retirement_removes_issued_gear(GameTestHelper helper) {
        var resident = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), helper.getLevel());
        var restored = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), helper.getLevel());
        try {
            double civilian = resident.getAttributeValue(Attributes.ATTACK_DAMAGE);
            resident.setDuty(ResidentDuty.SOLDIER);
            var sword = resident.getMainHandItem();
            var armor = resident.getItemBySlot(EquipmentSlot.CHEST);
            double soldier = resident.getAttributeValue(Attributes.ATTACK_DAMAGE);
            helper.assertTrue(sword.is(Items.IRON_SWORD) && armor.is(Items.LEATHER_CHESTPLATE)
                    && soldier > civilian, "入伍拿到原版武器、护甲与训练加成");
            resident.setDuty(ResidentDuty.SOLDIER);
            helper.assertTrue(resident.getMainHandItem() == sword && resident.getItemBySlot(EquipmentSlot.CHEST) == armor
                    && resident.getAttributeValue(Attributes.ATTACK_DAMAGE) == soldier, "刷新岗位时不重置装备和叠加战力");

            CompoundTag saved = new CompoundTag();
            resident.addAdditionalSaveData(saved);
            restored.readAdditionalSaveData(saved);
            helper.assertTrue(restored.getMainHandItem().is(Items.IRON_SWORD)
                    && restored.getAttributeValue(Attributes.ATTACK_DAMAGE) == soldier, "重新读档仍有武器与训练加成");

            var personal = new ItemStack(Items.IRON_CHESTPLATE);
            restored.setItemSlot(EquipmentSlot.CHEST, personal);
            restored.setDuty(ResidentDuty.CITIZEN);
            helper.assertTrue(restored.getMainHandItem().isEmpty() && restored.getItemBySlot(EquipmentSlot.CHEST) == personal
                    && restored.getAttributeValue(Attributes.ATTACK_DAMAGE) == civilian, "退伍回收军发武器和加成，保留私装");
        } finally {
            resident.discard();
            restored.discard();
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "resident_defense_death", timeoutTicks = 120)
    public static void native_hit_books_only_the_claimed_guard_once(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        ServerLevel level = SandboxLevelFixture.get(server);
        helper.assertTrue(level != null, "沙盘维度已准备");
        var sim = SimHost.startEmpty(server);
        helper.assertTrue(sim != null, "模拟名册已准备");
        int center = 256 + 5;
        int chunk = center >> 4;
        boolean forced = level.setChunkForced(chunk, chunk, true);

        try {
            level.getChunk(chunk, chunk);
            int polity = sim.foundPolity("守军试验国", 0xff884433);
            City city = sim.city(sim.foundCityForce(polity, center, center, 20, "守军试验城"));
            Resident person = sim.residentsOf(city.id).getFirst();
            person.duty = ResidentDuty.SOLDIER;
            city.troops = 2;
            int before = sim.residentCount();
            var book = ResidentDeaths.get(server);
            var earlier = book.get(person.id);

            var guard = makeGuard(level, city, person, center + 0.5);
            var duplicate = makeGuard(level, city, person, center + 2.5);
            var attacker = EntityType.HUSK.create(level);
            helper.assertTrue(attacker != null, "尸壳已创建");
            attacker.setPos(center + 1.5, 155, center + 0.5);
            try {
                helper.assertTrue(level.addFreshEntity(guard) && level.addFreshEntity(duplicate)
                        && level.addFreshEntity(attacker), "对战真身均在场");
                var nearby = sim.nearby();
                int entityId = guard.getId();
                helper.assertTrue(nearby.trackResident(person, city, entityId, guard.getX(), guard.getY(), guard.getZ(), 0),
                        "守兵认领当前名册居民");
                guard.bindPosition(person, () -> true, () -> nearby.releaseResident(person.id, entityId));

                helper.assertTrue(attacker.doHurtTarget(duplicate) && duplicate.isDeadOrDying(), "尸壳真实打死同号副本");
                helper.assertTrue(sim.resident(person.id) == person && sim.residentCount() == before
                        && city.troops == 2 && book.get(person.id) == earlier, "同号副本不能改动名册、驻军或死因");

                helper.assertTrue(attacker.doHurtTarget(guard) && guard.isDeadOrDying(), "尸壳真实打死认领的守兵");
                helper.assertTrue(sim.resident(person.id) == null && sim.residentCount() == before - 1 && city.troops == 1,
                        "认领守兵只扣本人和一份驻军");
                var death = book.get(person.id);
                helper.assertTrue(death != null && "mob_attack".equals(death.cause())
                        && attacker.getName().getString().equals(death.killer()) && "SOLDIER".equals(death.duty()),
                        "从原版命中写入死因、凶手和驻军身份");
            } finally {
                guard.discard();
                duplicate.discard();
                attacker.discard();
            }
        } finally {
            if (forced) level.setChunkForced(chunk, chunk, false);
            SimHost.startEmpty(server);
        }
        helper.succeed();
    }

    private static HumanResident makeGuard(ServerLevel level, City city, Resident person, double x) {
        var body = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        body.setResidentId(person.id);
        body.setCityId(city.id);
        body.setDuty(person.duty);
        body.setPos(x, 155, city.z + 0.5);
        body.setHealth(1.0f);
        return body;
    }

    private static HumanResident defender(ServerLevel level, BlockPos feet, ResidentJob job, ResidentDuty duty) {
        var body = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        body.setOutfit(job, 1);
        body.setDuty(duty);
        body.setCityId(1);
        place(body, feet);
        return body;
    }

    private static void place(Entity body, BlockPos feet) {
        body.setPos(feet.getX() + 0.5, feet.getY(), feet.getZ() + 0.5);
        body.setNoGravity(true);
    }
}
