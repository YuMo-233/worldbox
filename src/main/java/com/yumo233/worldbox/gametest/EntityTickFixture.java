package com.yumo233.worldbox.gametest;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;

/** 强载后等原版开始运行实体，再生成测试对象。等待不占用追赶、攻击和交仓的时限。 */
public final class EntityTickFixture {
    private EntityTickFixture() {}

    public static void ready(GameTestHelper helper, ServerLevel level, BlockPos pos, Runnable cleanup, Runnable start) {
        waitForTick(helper, level, pos, cleanup, start, 1000);
    }

    private static void waitForTick(GameTestHelper helper, ServerLevel level, BlockPos pos, Runnable cleanup,
                                    Runnable start, int left) {
        helper.runAfterDelay(1, () -> {
            if (level.isPositionEntityTicking(pos)) {
                start.run();
            } else if (left > 0) {
                waitForTick(helper, level, pos, cleanup, start, left - 1);
            } else {
                cleanup.run();
                helper.fail("未能激活原版实体区段 " + pos + " 允许生成=" + level.isNaturalSpawningAllowed(pos));
            }
        });
    }
}
