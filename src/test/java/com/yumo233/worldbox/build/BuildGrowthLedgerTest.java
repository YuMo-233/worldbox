package com.yumo233.worldbox.build;

import com.yumo233.worldbox.plan.CityPlan;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Item 527 续：BuildGrowth 账本的 RoadCell 层级（kind）必须原样进出编解码——
 * 远视图沙盘道路图标完全靠它分材质，账本丢一位就会退回「全街道色」。
 *
 * <p>tier1 四级路面材质互不相同的断言放在 {@code CityRoadTierGameTest}：
 * 调色板要加载原版方块，纯单测环境没有 bootstrap。</p>
 */
final class BuildGrowthLedgerTest {

    private BuildGrowthLedgerTest() {
    }

    @Test
    @DisplayName("RoadCell 的 kind 随账本往返不丢：encode → decode 后 x/z/y/kind 全部原样")
    void roadCellKindRoundTrip() {
        List<BuildGrowth.RoadCell> roads = List.of(
                new BuildGrowth.RoadCell(2, 4, 64, CityPlan.ROAD_MAIN),
                new BuildGrowth.RoadCell(6, 8, 64, CityPlan.ROAD_RING),
                new BuildGrowth.RoadCell(10, 12, 65, CityPlan.ROAD_STREET),
                new BuildGrowth.RoadCell(14, 16, 66, 3));
        BuildGrowth.City city = new BuildGrowth.City(
                7, 100, -50, 1, 32, 100, 90,
                roads.size(), roads.size(), 0, 0, 0, 0,
                List.of(), List.of(), roads);
        BuildGrowth.Report report = new BuildGrowth.Report(1L, 2000L, List.of(city));

        byte[] bytes = BuildGrowth.encode(report);
        BuildGrowth.Report back = BuildGrowth.decode(bytes);

        assertNotNull(back, "解码失败：账本包解不开");
        assertEquals(1, back.cities().size());
        assertEquals(roads, back.cities().get(0).roads(), "RoadCell（含 kind）往返不一致");
    }
}
