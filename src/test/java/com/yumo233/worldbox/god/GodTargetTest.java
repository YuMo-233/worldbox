package com.yumo233.worldbox.god;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.sim.SimTerrain;

/**
 * 上帝面板「进攻」按钮选目标的纯逻辑（{@link GodTarget}）。
 *
 * <p>为什么值得单独测：面板只有一格「进攻」，目标由这条规则自己算 —— 算错了玩家点下去
 * 会打错国家，界面上看不出来。规则必须确定（同平局取同一座），否则云端断言没法复现。</p>
 *
 * <p>全部不碰 Minecraft：地形换成「处处都是陆地」的假实现（{@link SimTerrain}），
 * 于是「建城会不会被地形拒」不掺进来，只测选目标这一件事。</p>
 */
@DisplayName("上帝面板：进攻按钮选目标（最近的别国城）")
class GodTargetTest {

    private static final int SIZE = 512;

    /** 处处是陆地：建城规则里那条「要空地」永远满足，测试只关心距离与国别。 */
    private static final SimTerrain ALL_LAND = (x, z) -> true;

    private SandboxSim sim;
    private int red;
    private int blue;
    private int green;

    @BeforeEach
    void setUp() {
        sim = new SandboxSim(20261211L, SIZE, ALL_LAND);
        // 新城间距下限是 16（SandboxSim.setSettleMinDistance 的硬校验），取最小值让建城最宽松；
        // 下面的坐标都按 ≥40 格摆，跨王国也满足这条。
        sim.setSettleMinDistance(16);
        red = sim.foundPolity("赤", 0xFFFF5555);
        blue = sim.foundPolity("蓝", 0xFF5555FF);
        green = sim.foundPolity("绿", 0xFF55FF55);
    }

    @Test
    @DisplayName("选最近的别国城，不选同国的城（哪怕同国的更近）")
    void picksNearestForeignNotNearestSamePolity() {
        int home = sim.foundCity(red, 100, 100, 20, "赤城");
        // 同国且更近（40 格），必须在选目标时被排除
        sim.foundCity(red, 140, 100, 20, "赤二城");
        // 别国：一个 80 格、一个 200 格，要选 80 那个
        int nearForeign = sim.foundCity(blue, 180, 100, 20, "近蓝城");
        sim.foundCity(green, 300, 100, 20, "远绿城");

        City city = sim.city(home);
        City target = GodTarget.nearestForeignCity(sim, city);
        assertNotNull(target, "周围有别国城时必须挑出一座");
        assertEquals(nearForeign, target.id, "应该选 80 格外的蓝城，不是 200 格外的绿城、也不是自己人");
        assertEquals(blue, target.polityId, "目标必须是别国的城");
    }

    @Test
    @DisplayName("自己绝不算目标")
    void selfIsNeverTheTarget() {
        int home = sim.foundCity(red, 100, 100, 20, "赤城");
        City city = sim.city(home);
        assertNull(GodTarget.nearestForeignCity(sim, city), "全图只有自己一座城时没有目标");
    }

    @Test
    @DisplayName("周围没有别国城 → null（面板要回一句「没人可打」，不能乱打）")
    void noForeignCityMeansNoTarget() {
        int home = sim.foundCity(red, 100, 100, 20, "赤城");
        sim.foundCity(red, 150, 100, 20, "赤二城");
        sim.foundCity(red, 100, 200, 20, "赤三城");
        assertNull(GodTarget.nearestForeignCity(sim, sim.city(home)), "同国的城再近也不算目标");
    }

    @Test
    @DisplayName("空地图 / 空入参不炸")
    void degenerateInputsReturnNull() {
        assertNull(GodTarget.nearestForeignCity(sim, null), "没给城应该 null");
        assertNull(GodTarget.nearestForeignCity(null, null), "没给模拟核心应该 null");
        int home = sim.foundCity(red, 100, 100, 20, "赤城");
        assertNull(GodTarget.nearestForeignCity(null, sim.city(home)), "模拟核心丢了应该 null");
    }

    @Test
    @DisplayName("等距平局也有确定结果（两次调用必须同一个目标）")
    void tiesAreDeterministic() {
        int home = sim.foundCity(red, 100, 100, 20, "赤城");
        // 两座别国城与赤城等距（都 40 格，一左一右）
        int leftForeign = sim.foundCity(blue, 60, 100, 20, "左蓝城");
        int rightForeign = sim.foundCity(green, 140, 100, 20, "右绿城");

        City first = GodTarget.nearestForeignCity(sim, sim.city(home));
        City second = GodTarget.nearestForeignCity(sim, sim.city(home));
        assertNotNull(first);
        assertSame(first, second, "同一张地图两次调用必须落到同一个对象上（平局按遍历序，遍历序确定）");
        assertTrue(first.id == leftForeign || first.id == rightForeign,
                "等距时只能在这两座别国城里选一座，实得 " + first.id);
    }
}