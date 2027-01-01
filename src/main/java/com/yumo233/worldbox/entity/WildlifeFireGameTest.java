package com.yumo233.worldbox.entity;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class WildlifeFireGameTest {
    @GameTest(template = "empty", batch = "wildlife_fire", timeoutTicks = 100)
    public static void campfire_damage_survives_reactivation_and_death_is_final(GameTestHelper helper) {
        var level = helper.getLevel();
        var sim = new SandboxSim(42L, 512);
        BlockPos fire = helper.absolutePos(BlockPos.ZERO).atY(155);
        var lit = Blocks.CAMPFIRE.defaultBlockState();
        var old = level.getBlockState(fire);
        Creature source = sim.addCreature(CreatureSpecies.WOLF, fire.getX() + 0.5, fire.getZ() + 0.5);
        var wolf = spawn(helper, sim, source, fire);
        try {
            level.setBlock(fire, lit, 2);
            source.health = 7;
            lit.entityInside(level, fire, wolf);
            helper.assertTrue(wolf.getHealth() == 6 && source.health == 6, "营火应从模拟剩余血量扣血");
            wolf.discard();
            helper.assertTrue(sim.creatureById(source.id) == source, "离开视野不能当成死亡");
            wolf = spawn(helper, sim, source, fire);
            helper.assertTrue(wolf.getHealth() == 6, "重新出现的狼不能回满血");
            var unlit = lit.setValue(CampfireBlock.LIT, false);
            level.setBlock(fire, unlit, 2);
            unlit.entityInside(level, fire, wolf);
            helper.assertTrue(source.health == 6, "熄灭的营火不能造成伤害");
            level.setBlock(fire, lit, 2);
            wolf.setHealth(1);
            lit.entityInside(level, fire, wolf);
            helper.assertTrue(!wolf.isAlive() && source.isDead() && sim.creatureById(source.id) == null,
                    "烧死的狼不得留在名册");
            var center = new SimControl.Point(source.x, source.z);
            helper.assertTrue(sim.activeCreatureSpots(List.of(center), 32, 10).isEmpty(), "死亡后不能重新入场");
            helper.assertTrue(sim.recentEvents(10).stream().filter(e -> e.kind() == SimEventKind.CREATURE_KILLED
                    && "worldbox.log.cause.fire".equals(e.params()[1])).count() == 1, "只登记一次火烧死亡");
        } finally {
            wolf.discard();
            level.setBlock(fire, old, 2);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "wildlife_fire", timeoutTicks = 80)
    public static void stale_entity_cannot_kill_a_new_animal_with_the_same_id(GameTestHelper helper) {
        var sim = new SandboxSim(42L, 512);
        BlockPos pos = helper.absolutePos(BlockPos.ZERO).atY(155);
        Creature old = sim.addCreature(CreatureSpecies.WOLF, pos.getX() + 0.5, pos.getZ() + 0.5);
        var wolf = spawn(helper, sim, old, pos);
        try {
            sim.creatures().clear();
            Creature replacement = sim.addCreature(CreatureSpecies.WOLF, old.x, old.z);
            helper.assertTrue(old.id == replacement.id, "重开后测试编号应重用");
            wolf.setHealth(1);
            wolf.hurt(helper.getLevel().damageSources().campfire(), 2);
            helper.assertTrue(!wolf.isAlive() && sim.creatureById(old.id) == replacement
                    && replacement.health == replacement.species.maxHealth(), "旧真身不能影响同编号新动物");
        } finally {
            wolf.discard();
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "wildlife_escape", timeoutTicks = 120)
    public static void wolf_leaves_lit_campfire_and_avoids_it_on_return(GameTestHelper helper) {
        var level = helper.getLevel();
        var sim = new SandboxSim(42L, 512);
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        BlockPos fire = new BlockPos((origin.getX() & ~15) + 8, 155, (origin.getZ() & ~15) + 8);
        Map<BlockPos, BlockState> saved = new LinkedHashMap<>();
        for (BlockPos pos : BlockPos.betweenClosed(fire.offset(-5, -1, -5), fire.offset(5, -1, 5))) {
            saved.put(pos.immutable(), level.getBlockState(pos));
            level.setBlock(pos, Blocks.STONE.defaultBlockState(), 2);
        }
        saved.put(fire, level.getBlockState(fire));
        var lit = Blocks.SOUL_CAMPFIRE.defaultBlockState();
        level.setBlock(fire, lit, 2);
        Creature source = sim.addCreature(CreatureSpecies.WOLF, fire.getX() + 0.5, fire.getZ() + 0.5);
        var wolf = spawn(helper, sim, source, fire);
        try {
            var activation = new EntityActivation(level, sim);
            helper.assertTrue(activation.resume(wolf, source.x, wolf.getY(), source.z) == null, "不能在点燃的营火上恢复");
            level.setBlock(fire, lit.setValue(CampfireBlock.LIT, false), 2);
            helper.assertTrue(activation.resume(wolf, source.x, wolf.getY(), source.z) != null, "熄灭的营火可正常落脚");
            for (int i = 0; i < 5; i++) wolf.tick();
            helper.assertTrue(wolf.blockPosition().equals(fire), "熄灭后不应误触发逃离");
            level.setBlock(fire, lit, 2);
            for (int i = 0; i < 12; i++) wolf.tick();
            helper.assertTrue(wolf.isAlive() && wolf.distanceToSqr(fire.getCenter()) > 0.8, "没有目标也应主动脱险");
            wolf.setPos(fire.getX() - 3.5, fire.getY(), fire.getZ() + 0.5);
            wolf.setDeltaMovement(0, 0, 0);
            wolf.setOnGround(true);
            float health = wolf.getHealth();
            wolf.setSimTarget(fire.getX() + 4.5, fire.getZ() + 0.5);
            for (int i = 0; i < 65; i++) {
                wolf.tick();
                helper.assertTrue(!wolf.getBoundingBox().intersects(new AABB(fire)),
                        "路线不得穿过点燃的灵魂营火");
            }
            helper.assertTrue(wolf.getX() > fire.getX() + 3 && wolf.getHealth() == health, "应绕过营火到达对面");
            wolf.setSimTarget(fire.getX() + 0.5, fire.getZ() + 0.5);
            for (int i = 0; i < 36; i++) wolf.tick();
            helper.assertTrue(wolf.getHealth() == health && !wolf.getBoundingBox().intersects(new AABB(fire)),
                    "目标就在火上时也不能强行踩上去");

            // 营火嵌入地面时，四周的地面比营火顶高 9/16 格。
            for (var side : Direction.Plane.HORIZONTAL) {
                BlockPos rim = fire.relative(side);
                saved.put(rim, level.getBlockState(rim));
                level.setBlock(rim, Blocks.STONE.defaultBlockState(), 2);
            }
            wolf.setSimTarget(Double.NaN, Double.NaN);
            wolf.setPos(fire.getCenter().x, fire.getY() + 7.0 / 16.0, fire.getCenter().z);
            wolf.setDeltaMovement(0, 0, 0);
            wolf.setOnGround(true);
            for (int i = 0; i < 12; i++) wolf.tick();
            helper.assertTrue(wolf.isAlive() && !wolf.getBoundingBox().intersects(new AABB(fire)),
                    "四周略高时也应走出营火");
        } finally {
            wolf.discard();
            saved.forEach((pos, state) -> level.setBlock(pos, state, 2));
        }
        helper.succeed();
    }

    private static WolfCreature spawn(GameTestHelper helper, SandboxSim sim, Creature source, BlockPos fire) {
        var level = helper.getLevel();
        var wolf = new WolfCreature(CreatureEntityTypes.WOLF_CREATURE.get(), level);
        wolf.setCreatureId(source.id);
        wolf.setPos(source.x, fire.getY() + 7.0 / 16.0, source.z);
        wolf.setOnGround(true);
        helper.assertTrue(level.addFreshEntity(wolf) && wolf.claim(sim, source), "狼应成功认领模拟记录");
        return wolf;
    }
}
