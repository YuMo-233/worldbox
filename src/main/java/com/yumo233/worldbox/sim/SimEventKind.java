package com.yumo233.worldbox.sim;

/**
 * 沙盘事件种类（item 97）。
 *
 * <p><b>顺序不能改</b>：网络快照按 {@link Enum#ordinal()} 编码，插在中间会让老客户端读错种类。
 * 要加新种类请一律追加在末尾。</p>
 */
public enum SimEventKind {
    /** 建城（含自动分城分出来的新城）。 */
    CITY_FOUNDED,
    /** 攻城得手，城易主。 */
    CITY_CAPTURED,
    /** 城被毁（v1 还没有毁城机制，先占位，留给生态/灾难）。 */
    CITY_DESTROYED,
    /** 宣战。 */
    WAR_DECLARED,
    /** 战争结束（停战进入 TRUCE，或一方灭国）。 */
    WAR_ENDED,
    /** 建立同盟。 */
    ALLIANCE_FORMED,
    /** 同盟升级。 */
    ALLIANCE_LEVEL_UP,
    /** 灭国：最后一个城被打下，王国整体消失。 */
    POLITY_DESTROYED,
    /** 城市人口跨过 100 / 500 / 1000 这类里程碑。 */
    POPULATION_MILESTONE,
    /** 一场战斗结算完毕（item 104：客户端拿它在战场上撒血迹）。 */
    BATTLE
}
