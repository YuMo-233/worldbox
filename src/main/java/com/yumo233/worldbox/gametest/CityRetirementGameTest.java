package com.yumo233.worldbox.gametest;

import java.util.List;

import com.yumo233.worldbox.build.CityBuildSavedData;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("trial_mine")
@PrefixGameTestTemplate(false)
public final class CityRetirementGameTest {
    @GameTest(template = "empty", batch = "city_retirement", timeoutTicks = 80)
    public static void vanished_trial_city_restores_remaining_plots_after_reload(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var level = SandboxLevelFixture.get(server);
        helper.assertTrue(level != null, "沙盘维度应已准备好");
        var sim = new SandboxSim(20261206L, 512);
        sim.setTrialFrontier(true);
        sim.setSpeed(0);
        int owner = sim.foundPolity("清算测试", 0xff228844);
        var first = new BlockPos(200, 150, 200);
        var second = first.offset(1, 0, 0);
        int city = sim.foundCityForce(owner, first.getX(), first.getZ(), 20, "旧址");
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.getChunk((first.getX() >> 4) + dx, (first.getZ() >> 4) + dz);
            }
        }
        var originalFirst = level.getBlockState(first);
        var originalSecond = level.getBlockState(second);
        var built = Blocks.GOLD_BLOCK.defaultBlockState();
        var ledger = CityBuildSavedData.get(server);
        var previous = List.copyOf(ledger.cities());
        try {
            level.setBlock(first, built, Block.UPDATE_CLIENTS);
            level.setBlock(second, built, Block.UPDATE_CLIENTS);
            ledger.clear();
            ledger.put(new CityBuildSavedData.CitySnapshot(city, first.getX() - 1, first.getZ() - 1, 1,
                    new int[9], new long[]{first.asLong(), second.asLong()},
                    new int[]{Block.getId(originalFirst), Block.getId(originalSecond)},
                    new int[]{Block.getId(built), Block.getId(built)}, -1, -1, Long.MIN_VALUE, 0, 0));
            CityBuilder.onLevelReplaced(server, true);
            helper.assertTrue(sim.removePolity(owner), "试炼城应从模拟中消失");

            CityBuilder.setTickBudgetMillisOverride(0);
            CityBuilder.tickProduction(server, level, sim);
            helper.assertTrue(CityBuilder.saveLedgerNow(server), "部分清算后应能保存原址账本");
            var pending = ledger.cities().stream().filter(site -> site.cityId() == city).findFirst().orElseThrow();
            helper.assertTrue(pending.positions().length == 1, "第一帧恢复一格并保留另一格");
            var remaining = BlockPos.of(pending.positions()[0]);
            helper.assertTrue(CityBuilder.ownsBlock(server, remaining) && level.getBlockState(remaining) == built,
                    "未恢复的地块应继续由旧址账本持有");

            CityBuilder.onLevelReplaced(server, true);
            CityBuilder.setTickBudgetMillisOverride(null);
            CityBuilder.tickProduction(server, level, sim);
            CityBuilder.flush(server, 20);
            CityBuilder.tickProduction(server, level, sim);
            CityBuilder.saveLedgerNow(server);
            helper.assertTrue(level.getBlockState(first) == originalFirst && level.getBlockState(second) == originalSecond,
                    "重载后应从余下账本恢复全部原方块");
            helper.assertTrue(ledger.cities().stream().noneMatch(site -> site.cityId() == city)
                    && !CityBuilder.ownsBlock(server, remaining), "恢复完成后应删除账本和占地");
            helper.succeed();
        } finally {
            CityBuilder.setTickBudgetMillisOverride(null);
            level.setBlock(first, originalFirst, Block.UPDATE_CLIENTS);
            level.setBlock(second, originalSecond, Block.UPDATE_CLIENTS);
            ledger.clear();
            previous.forEach(ledger::put);
            CityBuilder.onLevelReplaced(server, true);
        }
    }
}
