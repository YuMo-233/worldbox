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
    BATTLE,
    /** 野兽死了（被士兵打死 / 被同类吃掉）。ADR 0024 第 3 节。 */
    CREATURE_KILLED,
    /** 野兽咬死了城里的一个居民（带城名与被咬者名字）。 */
    CREATURE_KILLED_RESIDENT,
    /** 强盗袭城开始（带目标城）。 */
    RAID_STARTED,
    /** 强盗袭城结束（带结果：击退 / 被抢）。 */
    RAID_ENDED,
    /** 补种出新野兽（低频，同一天合并成一条，不刷屏）。 */
    CREATURE_SPAWNED,
    /** 强盗袭城预警：城被点了名，队伍还在路上（还没到城下）。 */
    RAID_WARNED,
    /**
     * 天灾：一场火（Item 317）。params 依次是半径、死亡人数、烧掉的可燃方块数。
     *
     * <p>三灾一律追加在末尾 —— 上面的「顺序不能改」对它们同样成立。</p>
     */
    DISASTER_FIRE,
    /** 天灾：一场地震（Item 317）。params 依次是半径、强度、死亡人数、震毁的建筑格数。 */
    DISASTER_QUAKE,
    /** 天灾：瘟疫当天结算（Item 317）。params 依次是当天死亡人数、还在病中的人数。 */
    DISASTER_PLAGUE,
    /** Item 373：战略急报（客户端按 value 排序取点）。params 依次是城名、战略价值、剩余天数。 */
    STRATEGIC_ALERT,
    /** Item 403 Phase 5：玩家圈定一片地。params 依次是 x0、z0、x1、z1。 */
    AREA_SELECTED,
    /** Item 403 Phase 5：长线计划开始。params 依次是标题、总步数。 */
    PLAN_STARTED,
    /** Item 403 Phase 5：长线计划全部办完。params 依次是标题、总步数。 */
    PLAN_COMPLETED,
    /** Item 402：都城陷落（全国幸福波动 + 级联事件）。params 依次是都城名、旧主名、新主名。 */
    CAPITAL_FALL,
    /** Item 431：原版威胁（凋零 / 末影龙 / 敌对怪）杀死了居民。params 依次是威胁语言键、死者名字、城名。 */
    VANILLA_THREAT_KILLED_RESIDENT,
    /** Item 435：环境危害致死（岩浆/火/溺水等）。params 依次是城名、遇难居民名、危害名。 */
    ENVIRONMENT_HAZARD,

    /** Item 493：旱灾。params 依次是半径、死亡人数、粮库损失。 */
    DISASTER_DROUGHT,
    /** Item 493：涝灾。params 依次是半径、死亡人数、冲毁城墙段数。 */
    DISASTER_FLOOD,
    /** Item 493：虫灾。params 依次是半径、死亡人数、落地蝗群只数。 */
    DISASTER_SWARM,
    /** 政令级（Item 538）：改名城。params 依次是旧名、新名。 */
    CITY_RENAMED,
    /** 政令级（Item 538）：改国号。params 依次是旧国号、新国号。 */
    POLITY_RENAMED,
    /** 政令级（Item 538）：迁都。params 依次是旧都城名、新都城名。 */
    CAPITAL_MOVED,
    /** 政令级（Item 538）：弃城。params 依次是弃掉的城名。 */
    CITY_ABANDONED
}
