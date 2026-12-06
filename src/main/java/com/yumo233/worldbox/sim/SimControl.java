package com.yumo233.worldbox.sim;

import java.util.List;

/**
 * 对模拟核心下指令。契约 §「SimControl」定稿。
 *
 * <p>所有方法都必须在服务端主线程调用（指令、{@code ServerTickEvent.Post}）。
 * 参数不合法时抛 {@link IllegalArgumentException}，调用方（指令层）负责翻成人话。</p>
 */
public interface SimControl {

    /**
     * 建一个王国。
     *
     * @param name     王国名
     * @param colorArgb 主色（打包好的颜色值）
     * @return 新王国 id
     */
    int foundPolity(String name, int colorArgb);

    /**
     * 在 (x,z) 建一座城，归属 {@code polityId}。位置必须是合法陆地（不在水里、棋盘内）。
     *
     * @param population 初始人口，至少 1
     * @param name       城名
     * @return 新城 id
     * @throws IllegalArgumentException 位置非法（水 / 出界 / 离别的城太近 / 王国不存在）
     */
    int foundCity(int polityId, int x, int z, int population, String name);

    /** 让这座城下次满足条件时分出一座新城（v0 主要走自动分城，这个是给玩家指令用的开关）。 */
    void orderExpand(int cityId);

    /**
     * 改这座城的城策（征兵 / 扩张 / 守城）。只换一个枚举，系数全在 {@link SimRules}；
     * 驻军会立刻按新系数重算一次，其余状态不动。
     *
     * @throws IllegalArgumentException 城不存在
     */
    void setCityPolicy(int cityId, CityPolicy policy);

    /** 这座城的驻军全体变成一支军队，向目标城行军，到了就打。 */
    void orderAttack(int cityId, int targetCityId);

    /**
     * 从城里抽兵单独成军（不带目标，原地待命）。v0 调试用，M3 的「派兵」也走它。
     *
     * @return 新军队 id
     */
    int spawnArmy(int cityId, int strength);

    /**
     * 设速度档位，只接受 0 / 1 / 2 / 4 / 8（0 = 暂停）。
     *
     * @throws IllegalArgumentException 其它值
     */
    void setSpeed(int speed);

    /**
     * 改新城之间的最小间距（格）。契约默认 100，允许范围 20~500。
     *
     * @throws IllegalArgumentException 超出范围
     */
    void setSettleMinDistance(int blocks);

    /** 取走积累的城市生长事件，取完即清。连调两次第二次必空。 */
    List<CityGrowth> drainGrowth();

    /** 取走积累的战斗结果，取完即清。连调两次第二次必空。 */
    List<Battle> drainBattles();

    // ---------------------------------------------------------------- M6 加的三个口子
    // 契约 §四.1 明确只允许加这三个方法，不改 sim 既有的数学。

    /**
     * 把一份存档快照整体灌回模拟核心：清掉当前所有王国/城/军队/关系，再按快照原样建回来。
     * 灌完后 {@code nextCityId} / {@code nextArmyId} / {@code nextPolityId} 用快照里的值，
     * 这样恢复后再 {@link #foundCity} 得到的新 id 不会撞车。
     *
     * <p>{@code state} 里的 {@code dataVersion} 必须是模拟核心认得的版本（模拟核心只认
     * {@link com.yumo233.worldbox.net.SimStateRecord#DATA_VERSION}），不认就整份丢弃（调用方负责）。
     * 必须在服务端主线程调用。{@code null} 当空局处理。
     */
    void restoreState(com.yumo233.worldbox.net.SimStateRecord state);

    /**
     * 把当前模拟核心清成「空局」：一个王国都没有、一座城都没有，day 归零，速度归零，
     * 但地形和种子保留（地形是高度图算出来的，重算必然一样，不必丢）。
     * 供 {@code /worldbox setup start} 清掉自动开局，和存档读档失败后的兜底。
     */
    void resetToEmpty();

    /**
     * 把当前模拟核心导出成一份可落盘的快照。
     * 导出的对象是<b>当前值</b>（不是构造时的参数）：day/speed/人口/城墙都会跟着跑到现在。
     * 必须在服务端主线程调用。
     */
    com.yumo233.worldbox.net.SimStateRecord currentState();
}
