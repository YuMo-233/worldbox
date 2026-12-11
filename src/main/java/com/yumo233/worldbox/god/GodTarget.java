package com.yumo233.worldbox.god;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SandboxSim;

/**
 * 上帝面板「进攻」按钮的选目标逻辑（纯函数，不碰 Minecraft）。
 *
 * <p>单独一个类是<b>为了单测</b>：单测源集的 classpath 上没有 {@code net.minecraft}
 * （见 {@code build.gradle} 与 {@code DiplomacyPanelBudget} 的注释），
 * {@link GodActionService} 引用了 MC 类型，直接从测试里调它会在类初始化时就炸。
 * 把这条纯数学拔出来，测试才能钉住「点进攻到底打谁」。</p>
 *
 * <p><b>为什么是「最近的别国城」</b>：面板上「进攻」只有一格，多一次目标选择就要多一套选中态，
 * 而「打最近的邻居」是这张地图上唯一不需要解释的选择。要精确指定目标仍走
 * {@code /worldbox order attack <城号> <目标城号>}（参数一个没少）。</p>
 */
public final class GodTarget {

    private GodTarget() {}

    /**
     * 离 {@code city} 最近的、不属于同一个王国的城。
     *
     * <p>平局按城市 id 升序取第一个 —— 规则必须是确定性的，否则同一张地图两次点会得到
     * 两个不同的目标，没法复现、也没法在云端断言。</p>
     *
     * @return 没有符合条件的城时返回 {@code null}
     */
    public static City nearestForeignCity(SandboxSim sim, City city) {
        if (sim == null || city == null) {
            return null;
        }
        City best = null;
        double bestSq = Double.MAX_VALUE;
        for (City candidate : sim.cities()) {
            if (candidate.id == city.id || candidate.polityId == city.polityId) {
                continue; // 自己、以及同国的城都不是目标
            }
            double dx = candidate.x - city.x;
            double dz = candidate.z - city.z;
            double distSq = dx * dx + dz * dz;
            if (distSq < bestSq) {
                bestSq = distSq;
                best = candidate;
            }
        }
        return best;
    }
}