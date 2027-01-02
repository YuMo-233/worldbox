package com.yumo233.worldbox.entity;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** 与自然三晚观察分批，隔离验证有落差的实门。 */
@GameTestHolder("living_family")
@PrefixGameTestTemplate(false)
public final class HouseholdDoorGameTest {
    @GameTest(template = "empty", batch = "living_family_door_steps", timeoutTicks = 1500)
    public static void household_walks_up_steps_and_back(GameTestHelper helper) {
        ResidentWorksitesGameTest.walkDoor(helper, true);
    }
}
