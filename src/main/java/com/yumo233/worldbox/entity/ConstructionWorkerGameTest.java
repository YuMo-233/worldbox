package com.yumo233.worldbox.entity;

import java.util.List;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class ConstructionWorkerGameTest {
    private ConstructionWorkerGameTest() {}

    @GameTest(template = "empty", timeoutTicks = 100, batch = "housing_worker")
    public static void walking_and_fallback_leave_the_construction_destination_in_place(GameTestHelper helper) {
        HumanResident worker = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), helper.getLevel());
        BlockPos feet = helper.absolutePos(new BlockPos(1, 1, 1));
        worker.setSimDestination(3.5d, 4.5d, List.of(), 1.0d);
        worker.setConstructionHeldState(Blocks.OAK_PLANKS.defaultBlockState());
        worker.setConstructionDestination(feet);

        worker.setSimDestination(6.5d, 7.5d, List.of(), 1.0d);
        worker.clearSimDestination();
        worker.setFallbackTargetIfIdle(8.5d, 9.5d);
        helper.assertTrue(worker.simTargetX() == feet.getX() + 0.5d && worker.simTargetZ() == feet.getZ() + 0.5d,
                "工人的施工路线应优先于闲逛和名册放置点");
        worker.endTrip();
        helper.assertTrue(worker.hasSimTask(), "到场后仍应保留施工任务");

        worker.interruptConstruction();
        helper.assertTrue(!worker.canWorkConstruction() && worker.getConstructionHeldState().isAir(),
                "险情中应放下施工物品，暂时不接新任务");
        worker.setSimDestination(6.5d, 7.5d, List.of(), 1.0d);
        helper.assertTrue(worker.simTargetX() == 6.5d && worker.simTargetZ() == 7.5d, "工人应能转为逃跑路线");
        helper.succeed();
    }
}
