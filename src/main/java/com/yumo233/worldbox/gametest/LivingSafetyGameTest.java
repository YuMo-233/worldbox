package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.entity.ResidentDefenseGameTest;
import com.yumo233.worldbox.entity.ResidentInjuryGameTest;
import com.yumo233.worldbox.entity.VanillaThreatGameTest;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** 在独立批次复用正式回归入口，不改变默认测试集合。 */
@GameTestHolder("living_safety")
@PrefixGameTestTemplate(false)
public final class LivingSafetyGameTest {
    @GameTest(template = "empty", batch = "living_plague", timeoutTicks = 1200)
    public static void verify_plague(GameTestHelper helper) {
        com.yumo233.worldbox.entity.ResidentPlagueGameTest.plagueDeathsKeepRosterAndGarrisonInSync(helper);
    }

    @GameTest(template = "empty", batch = "living_home_door", timeoutTicks = 2400)
    public static void verify_home_door(GameTestHelper helper) {
        com.yumo233.worldbox.entity.ResidentWorksitesGameTest
                .resident_walks_through_wooden_door_in_both_directions(helper);
    }

    @GameTest(template = "empty", batch = "living_blocks_automatic_vanilla_spawns_in_sandbox", timeoutTicks = 1200)
    public static void verify_blocks_automatic_vanilla_spawns_in_sandbox(GameTestHelper helper) {
        VanillaThreatGameTest.blocks_automatic_vanilla_spawns_in_sandbox(helper);
    }

    @GameTest(template = "empty", batch = "living_rejects_unprovoked_resident_targets_and_clears_legacy_memory", timeoutTicks = 1200)
    public static void verify_rejects_unprovoked_resident_targets_and_clears_legacy_memory(GameTestHelper helper) {
        VanillaThreatGameTest.rejects_unprovoked_resident_targets_and_clears_legacy_memory(helper);
    }

    @GameTest(template = "empty", batch = "living_fractional_injury_survives_recycling_and_zero_health_never_respawns", timeoutTicks = 1200)
    public static void verify_fractional_injury_survives_recycling_and_zero_health_never_respawns(GameTestHelper helper) {
        ResidentInjuryGameTest.fractional_injury_survives_recycling_and_zero_health_never_respawns(helper);
    }

    @GameTest(template = "empty", batch = "living_guard_intercepts_visible_threat_and_responds_to_real_hit", timeoutTicks = 1200)
    public static void verify_guard_intercepts_visible_threat_and_responds_to_real_hit(GameTestHelper helper) {
        ResidentDefenseGameTest.guard_intercepts_visible_threat_and_responds_to_real_hit(helper);
    }

    @GameTest(template = "empty", batch = "living_trapped_adult_fights_back_but_child_avoids_combat", timeoutTicks = 1200)
    public static void verify_trapped_adult_fights_back_but_child_avoids_combat(GameTestHelper helper) {
        ResidentDefenseGameTest.trapped_adult_fights_back_but_child_avoids_combat(helper);
    }

    @GameTest(template = "empty", batch = "living_guard_kit_is_stable_and_retirement_removes_issued_gear", timeoutTicks = 1200)
    public static void verify_guard_kit_is_stable_and_retirement_removes_issued_gear(GameTestHelper helper) {
        ResidentDefenseGameTest.guard_kit_is_stable_and_retirement_removes_issued_gear(helper);
    }

    @GameTest(template = "empty", batch = "living_native_hit_books_only_the_claimed_guard_once", timeoutTicks = 1200)
    public static void verify_native_hit_books_only_the_claimed_guard_once(GameTestHelper helper) {
        ResidentDefenseGameTest.native_hit_books_only_the_claimed_guard_once(helper);
    }

    @GameTest(template = "empty", batch = "living_open_round_can_resume_after_time_limit", timeoutTicks = 1200)
    public static void verify_open_round_can_resume_after_time_limit(GameTestHelper helper) {
        LivingCivilizationsEndingGameTest.open_round_can_resume_after_time_limit(helper);
    }

    @GameTest(template = "empty", batch = "living_competitive_round_still_settles_at_time_limit", timeoutTicks = 1200)
    public static void verify_competitive_round_still_settles_at_time_limit(GameTestHelper helper) {
        LivingCivilizationsEndingGameTest.competitive_round_still_settles_at_time_limit(helper);
    }

    @GameTest(template = "empty", batch = "living_city_plan_roads_are_connected", timeoutTicks = 1200)
    public static void verify_city_plan_roads_are_connected(GameTestHelper helper) {
        CityPlanGameTest.city_plan_roads_are_connected(helper);
    }

    @GameTest(template = "empty", batch = "living_city_plan_lots_do_not_overlap", timeoutTicks = 1200)
    public static void verify_city_plan_lots_do_not_overlap(GameTestHelper helper) {
        CityPlanGameTest.city_plan_lots_do_not_overlap(helper);
    }

    @GameTest(template = "empty", batch = "living_city_plan_houses_face_adjacent_streets", timeoutTicks = 1200)
    public static void verify_city_plan_houses_face_adjacent_streets(GameTestHelper helper) {
        CityPlanGameTest.city_plan_houses_face_adjacent_streets(helper);
    }

    @GameTest(template = "empty", batch = "living_city_plan_is_byte_identical_when_replanned", timeoutTicks = 1200)
    public static void verify_city_plan_is_byte_identical_when_replanned(GameTestHelper helper) {
        CityPlanGameTest.city_plan_is_byte_identical_when_replanned(helper);
    }

    @GameTest(template = "empty", batch = "living_city_plan_has_no_city_wall_or_reservation", timeoutTicks = 1200)
    public static void verify_city_plan_has_no_city_wall_or_reservation(GameTestHelper helper) {
        CityPlanGameTest.city_plan_has_no_city_wall_or_reservation(helper);
    }

    @GameTest(template = "empty", batch = "living_starter_farms_require_water_and_soil", timeoutTicks = 1200)
    public static void verify_starter_farms_require_water_and_soil(GameTestHelper helper) {
        CityPlanGameTest.starter_farms_require_water_and_soil(helper);
    }

    @GameTest(template = "empty", batch = "living_city_plan_farms_follow_tier", timeoutTicks = 1200)
    public static void verify_city_plan_farms_follow_tier(GameTestHelper helper) {
        CityPlanGameTest.city_plan_farms_follow_tier(helper);
    }

    @GameTest(template = "empty", batch = "living_city_plan_builder_consumes_plan_and_extends_streets", timeoutTicks = 1200)
    public static void verify_city_plan_builder_consumes_plan_and_extends_streets(GameTestHelper helper) {
        CityPlanGameTest.city_plan_builder_consumes_plan_and_extends_streets(helper);
    }

}
