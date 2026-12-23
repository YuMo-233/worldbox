package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.BuildGrowth;
import com.yumo233.worldbox.build.CityMaterial;
import com.yumo233.worldbox.plan.CityPlan;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * Item 527 续：路网层级可读的静态底线。
 *
 * <p>tier1 的四级路面（主路 / 街巷 / 环城 / 巷）材质必须互不相同——
 * 上一版 tier1 主路和环路都是砾石，俯视图里路网读不出层级；
 * 这里钉死四级分色，谁再撞色这里就红。账本侧同理：RoadCell 的 kind
 * 必须原样进出编解码，沙盘道路图标全靠它分材质。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class CityRoadTierGameTest {
    private static final String TEMPLATE = "empty";

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public void tier1_road_materials_all_distinct(GameTestHelper helper) {
        CityMaterial.Palette tier1 = CityMaterial.of(1);
        BlockState road = tier1.road();
        BlockState street = tier1.street();
        BlockState ring = tier1.ring();
        BlockState alley = tier1.alley();
        distinct(helper, "主路/街巷", road, street);
        distinct(helper, "主路/环路", road, ring);
        distinct(helper, "主路/巷", road, alley);
        distinct(helper, "街巷/环路", street, ring);
        distinct(helper, "街巷/巷", street, alley);
        distinct(helper, "环路/巷", ring, alley);
        helper.succeed();
    }

    @GameTest(template = TEMPLATE, timeoutTicks = 200)
    public void road_cell_kind_survives_ledger_round_trip(GameTestHelper helper) {
        java.util.List<BuildGrowth.RoadCell> roads = java.util.List.of(
                new BuildGrowth.RoadCell(2, 4, 64, CityPlan.ROAD_MAIN),
                new BuildGrowth.RoadCell(6, 8, 64, CityPlan.ROAD_RING),
                new BuildGrowth.RoadCell(10, 12, 65, CityPlan.ROAD_STREET),
                new BuildGrowth.RoadCell(14, 16, 66, 3));
        BuildGrowth.City city = new BuildGrowth.City(
                7, 100, -50, 1, 32, 100, 90,
                roads.size(), roads.size(), 0, 0, 0, 0,
                java.util.List.of(), java.util.List.of(), roads);
        BuildGrowth.Report report = new BuildGrowth.Report(1L, 2000L, java.util.List.of(city));
        BuildGrowth.Report back = BuildGrowth.decode(BuildGrowth.encode(report));
        if (back == null || back.cities().isEmpty()) {
            helper.fail("账本包解不开");
            return;
        }
        if (!roads.equals(back.cities().get(0).roads())) {
            helper.fail("RoadCell（含 kind）往返不一致：" + back.cities().get(0).roads());
            return;
        }
        helper.succeed();
    }

    private static void distinct(GameTestHelper helper, String what, BlockState a, BlockState b) {
        if (a.equals(b)) {
            helper.fail("tier1 " + what + " 同材质（" + a.getBlock() + "），路网层级不可读");
        }
    }
}
