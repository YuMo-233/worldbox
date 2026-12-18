package com.yumo233.worldbox.sim.internal;

/**
 * 一条「城市长大了」的事件，队列在 {@link SimControl#drainGrowth()} 里，取走即清。
 * 契约 §「CityGrowth」定稿。M3 用它决定什么时候加盖房子。
 *
 * @param cityId     哪座城
 * @param popBefore  变化前人口
 * @param popAfter   变化后人口
 * @param tierBefore 变化前等级
 * @param tierAfter  变化后等级
 */
public record CityGrowth(int cityId, int popBefore, int popAfter, int tierBefore, int tierAfter) {

    /** 只升级了等级、人口没动形式上的事件。 */
    public boolean tierChanged() {
        return tierAfter != tierBefore;
    }

    /** 一行文字描述，给调试指令与日志用。 */
    public String describe() {
        return "生长 城#" + cityId + " 人口 " + popBefore + "→" + popAfter
                + " 等级 " + tierBefore + "→" + tierAfter;
    }
}
