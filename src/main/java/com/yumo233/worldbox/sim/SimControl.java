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

    /** 这座城的驻军全体变成一支军队，向目标城行军，到了就打。 */
    void orderAttack(int cityId, int targetCityId);

    /**
     * 从城里抽兵单独成军（不带目标，原地待命）。v0 调试用，M3 的「派兵」也走它。
     *
     * @return 新军队 id
     */
    int spawnArmy(int cityId, int strength);

    /**
     * 设速度档位，只接受 0 / 1 / 2 / 4。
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
}
