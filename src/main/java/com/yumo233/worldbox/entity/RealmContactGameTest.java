package com.yumo233.worldbox.entity;

import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("realm_contact")
@PrefixGameTestTemplate(false)
public final class RealmContactGameTest {
    @GameTest(template = "empty", batch = "realm_contact", timeoutTicks = 250)
    public static void realm_soldiers_need_clear_contact_to_cause_casualties(GameTestHelper helper) {
        helper.runAfterDelay(3, () -> prepareFight(helper));
    }

    private static void prepareFight(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        BlockPos floor = new BlockPos((origin.getX() & ~15) + 8, origin.getY(), (origin.getZ() & ~15) + 8);
        Map<BlockPos, BlockState> original = new LinkedHashMap<>();
        for (int x = -3; x <= 3; x++) {
            for (int z = -2; z <= 2; z++) {
                set(level, original, floor.offset(x, 0, z), Blocks.STONE.defaultBlockState());
                for (int y = 1; y <= 3; y++) {
                    boolean boundary = Math.abs(x) == 3 || Math.abs(z) == 2;
                    BlockState state = boundary || (x == 0 && z != 0) ? Blocks.STONE.defaultBlockState()
                            : x == 0 && y <= 2 ? Blocks.IRON_BARS.defaultBlockState() : Blocks.AIR.defaultBlockState();
                    set(level, original, floor.offset(x, y, z), state);
                }
            }
        }
        double y = floor.getY() + 1.0;
        double z = floor.getZ() + 0.5;
        RealmSoldier left = RealmSoldier.spawn(level, new Vec3(floor.getX() + 0.10, y, z), 1701L, 1, 2);
        RealmSoldier right = RealmSoldier.spawn(level, new Vec3(floor.getX() + 0.90, y, z), 1701L, 2, 1);
        if (left == null || right == null) {
            if (left != null) left.discard();
            if (right != null) right.discard();
            restore(level, original);
            helper.fail("隔墙两侧都需要在可 tick 的实地生成战兵");
            return;
        }
        left.engage(right);
        right.engage(left);
        try {
            helper.assertTrue(left.isWithinMeleeAttackRange(right) && right.isWithinMeleeAttackRange(left),
                    "铁栅栏两侧的战兵都应处于近战距离");
            helper.assertTrue(!right.hurt(level.damageSources().mobAttack(left), 100.0f),
                    "手动发出的同场近战伤害也不能穿过铁栅栏");
        } catch (RuntimeException | AssertionError error) {
            cleanup(level, original, left, right);
            throw error;
        }
        helper.runAfterDelay(55, () -> {
            try {
                helper.assertTrue(left.getHealth() == left.getMaxHealth() && right.getHealth() == right.getMaxHealth(),
                        "两队在近身范围里仍须被铁栅栏挡住");
                helper.assertTrue(left.drainCasualties() == 0 && right.drainCasualties() == 0,
                        "隔墙期间不得产生战损");
                helper.assertTrue(!left.hurt(level.damageSources().fall(), 100.0f), "环境伤害不得计入战场减员");
            } catch (RuntimeException | AssertionError error) {
                cleanup(level, original, left, right);
                throw error;
            }
            level.setBlock(floor.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(floor.above(2), Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            helper.runAfterDelay(145, () -> {
                try {
                    helper.assertTrue(!right.isAlive() && right.unitCount() == 0, "拆墙后，两人队应能实际击败单人队");
                    helper.assertTrue(right.drainCasualties() == 1 && right.drainCasualties() == 0,
                            "死亡后的伤亡应只交付一次");
                } finally {
                    cleanup(level, original, left, right);
                }
                helper.succeed();
            });
        });
    }

    private static void set(ServerLevel level, Map<BlockPos, BlockState> original, BlockPos pos, BlockState state) {
        original.put(pos, level.getBlockState(pos));
        level.setBlock(pos, state, Block.UPDATE_ALL);
    }

    private static void cleanup(ServerLevel level, Map<BlockPos, BlockState> original, RealmSoldier left, RealmSoldier right) {
        left.discard();
        right.discard();
        restore(level, original);
    }

    private static void restore(ServerLevel level, Map<BlockPos, BlockState> original) {
        original.forEach((pos, state) -> level.setBlock(pos, state, Block.UPDATE_ALL));
    }
}
