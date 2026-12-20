package com.yumo233.worldbox.sim;

import java.util.List;
import java.util.Map;

/**
 * 野兽物种表（ADR 0024 第 2 节）。一张表 + 按 key 查，写法照 {@code entity/RaceProfile}，
 * 不许在调用点写 {@code if (key.equals("wolf"))}。
 *
 * <p>常驻物种的定位与它们的角色（强盗是事件型，单列在最后）：</p>
 * <ul>
 *   <li>{@link #SHEEP} —— 草食、无害、会游荡，是「和平期世界里也有活物」的最小证明，也给狼一个正当猎物；</li>
 *   <li>{@link #WOLF} —— 捕食者，猎羊也咬人，会被驻军打死；</li>
 *   <li>{@link #BANDIT} —— <b>不是野兽</b>：它是「袭城」事件型怪物，只由 {@link CreatureRaid} 生成，不常驻、
 *       不吃羊、不补种、不算进常驻种群。它只是复用同一张表和同一条伤害路径。</li>
 * </ul>
 *
 * <p><b>数值全部是我们自定的</b>（调研结论：公开材料没有任何可用数字），校准靠本机与云端实测。</p>
 *
 * @param key       物种键，落盘用；全小写
 * @param entityId  实体注册 id（不带命名空间），全小写下划线
 * @param maxHealth 血量上限
 * @param moveSpeed 移动速度，<b>格/天</b>（模拟层一个 tick 就是一天）；实体层的
 *                  {@code MOVEMENT_SPEED} 由 {@link SimRules#CREATURE_TICKS_PER_SECOND} 换算
 * @param hostile   是否主动攻击（狼、强盗为真；羊为假）
 * @param prey      可捕食的物种键；羊为空表
 * @param raider    是否只由袭城事件生成、不常驻
 * @param eatsCrops 是否吃粮（蝗虫为真：落在城里会啃粮库）
 */
public record CreatureSpecies(
        String key,
        String entityId,
        float maxHealth,
        double moveSpeed,
        boolean hostile,
        List<String> prey,
        boolean raider,
        boolean eatsCrops) {

    /** 羊：草食无害，会游荡；血量低、速度最慢。 */
    public static final CreatureSpecies SHEEP = new CreatureSpecies(
            "sheep", "sheep_creature", 8.0F, 1.2d, false, List.of(), false, false);

    /** 狼：捕食者，猎羊也咬人；血量最高、速度最快。 */
    public static final CreatureSpecies WOLF = new CreatureSpecies(
            "wolf", "wolf_creature", 20.0F, 3.2d, true, List.of("sheep"), false, false);

    /** 强盗：袭城的队伍成员，人形；不常驻、有猎物表（不吃东西）。 */
    public static final CreatureSpecies BANDIT = new CreatureSpecies(
            "bandit", "bandit_creature", 20.0F, 2.5d, true, List.of(), true, false);

    /** 蝗虫：虫灾的载体，落在城里会啃粮库；血量最低、速度最快，不攻击。由虫灾批量落地。 */
    public static final CreatureSpecies LOCUST = new CreatureSpecies(
            "locust", "locust_creature", 4.0F, 3.0d, false, List.of(), false, true);

    /** 鼠：繁殖快的小兽，是野猪的猎物之一；不攻击、不吃粮。 */
    public static final CreatureSpecies RAT = new CreatureSpecies(
            "rat", "rat_creature", 6.0F, 2.8d, false, List.of(), false, false);

    /** 野猪：杂食性捕食者，猎羊也咬人；血量中等、速度中等。 */
    public static final CreatureSpecies BOAR = new CreatureSpecies(
            "boar", "boar_creature", 16.0F, 2.2d, true, List.of("sheep", "rat"), false, false);

    /** 表本体。加物种 = 上面加一个常量 + 这里追加一项 + 实体类型表加一条注册。 */
    public static final List<CreatureSpecies> ALL = List.of(SHEEP, WOLF, BANDIT, LOCUST, RAT, BOAR);

    private static final Map<String, CreatureSpecies> BY_KEY = Map.of(
            SHEEP.key(), SHEEP,
            WOLF.key(), WOLF,
            BANDIT.key(), BANDIT,
            LOCUST.key(), LOCUST,
            RAT.key(), RAT,
            BOAR.key(), BOAR);

    /** 按物种键查表；未知键（手改档 / 老版本存档）落回羊，不让读档或渲染炸掉。 */
    public static CreatureSpecies byKey(String key) {
        CreatureSpecies species = key == null ? null : BY_KEY.get(key);
        return species != null ? species : SHEEP;
    }

    /** 这个物种是不是「常驻野兽」（羊 / 狼 / 野猪 / 鼠 / 蝗）。强盗是事件型，不算常驻种群。 */
    public boolean residentBeast() {
        return !raider;
    }
}
