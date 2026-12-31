package com.yumo233.worldbox.sim;

/**
 * 一支在外行军 / 驻扎的军队。契约 §「军队」定稿。
 *
 * <p>字段含义：</p>
 * <ul>
 *   <li>{@link #id} —— 军队编号，1 起自增，0 表示没有。</li>
 *   <li>{@link #polityId} —— 所属王国。</li>
 *   <li>{@link #homeCityId} —— 出发的城；回家 / 城池易主时要用。</li>
 *   <li>{@link #x} / {@link #z} —— 当前格坐标。v0 行军速度 1~16 格/天（默认 4），所以先用整数格。</li>
 *   <li>{@link #strength} —— 兵力/战力。归零当 tick 消失。</li>
 *   <li>{@link #targetCityId} —— 目标城 id，0 表示没有目标。</li>
 *   <li>{@link #marching} —— 是否还在行军（走到目标就变 false，然后结算战斗）。</li>
 * </ul>
 */
public final class Army {

    public final int id;
    public final int polityId;
    public final int homeCityId;

    public int x;
    public int z;

    public int strength;
    public int targetCityId;
    public boolean marching;
    /** 同国调兵；目标易主时就地待命。 */
    public boolean reinforcing;
    /** 前往空地或返回母城的开拓队，无目标城编号。 */
    public boolean settling;
    /** 空地上的驻守、巡逻或侦察任务。 */
    public FieldOrder fieldOrder;

    public Army(int id, int polityId, int homeCityId, int x, int z, int strength, int targetCityId) {
        this.id = id;
        this.polityId = polityId;
        this.homeCityId = homeCityId;
        this.x = x;
        this.z = z;
        this.strength = Math.max(1, strength);
        this.targetCityId = targetCityId;
        this.marching = targetCityId != 0;
    }

    /** 深拷贝，给 {@link SimView#snapshot()} 用。 */
    public Army(Army other) {
        this.id = other.id;
        this.polityId = other.polityId;
        this.homeCityId = other.homeCityId;
        this.x = other.x;
        this.z = other.z;
        this.strength = other.strength;
        this.targetCityId = other.targetCityId;
        this.marching = other.marching;
        this.reinforcing = other.reinforcing;
        this.settling = other.settling;
        this.fieldOrder = other.fieldOrder;
    }

    /** 一行文字描述，给调试指令、日志、测试断言用。 */
    public String describe() {
        return "军#" + id
                + " 国" + polityId
                + " 家#" + homeCityId
                + " @" + x + "," + z
                + " 兵力" + strength
                + " 目标#" + targetCityId
                + (marching ? " 行军中" : " 已到");
    }

    @Override
    public String toString() {
        return describe();
    }
}
