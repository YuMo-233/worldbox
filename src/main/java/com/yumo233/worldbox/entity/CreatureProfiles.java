package com.yumo233.worldbox.entity;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.SimRules;

import net.minecraft.resources.ResourceLocation;

/**
 * 物种 → 外观 / 属性的一张表（写法照 {@code RaceProfile}）。
 *
 * <p>加物种时只改这张表 + {@link CreatureEntityTypes} 的一条注册，实体类型、属性、渲染器
 * 三处都是遍历这张表，不会漏改。数值来源仍是 {@link CreatureSpecies}，这里只把
 * 「格/秒」换算成实体的 {@code MOVEMENT_SPEED}（格/tick）。</p>
 *
 * <p><b>外观只用原版模型</b>（ADR 0024 的 ① 档）：羊走 {@code ModelLayers.SHEEP}、
 * 狼走 {@code ModelLayers.WOLF}、强盗走人形链 {@code ModelLayers.PLAYER}。
 * 这里不引用、也不需要任何外部外观模组。</p>
 *
 * @param key          物种键（与 {@link CreatureSpecies#key()} 同一个字面量）
 * @param entityId     实体注册 id（不带命名空间）
 * @param maxHealth    血量基准
 * @param movementSpeed 移动速度属性基准（格/tick），由物种表的「格/天」按每秒 20 tick 换算
 * @param attackDamage 攻击力基准（伤害结算在模拟层，这里只是把属性面留好）
 * @param width        碰撞箱宽
 * @param height       碰撞箱高
 * @param trackingRange 客户端追踪距离（区块）
 * @param modelLayer   原版模型层名称（{@code sheep} / {@code wolf} / {@code player}）
 * @param texture      原版实体贴图
 */
public record CreatureProfiles(
        String key,
        String entityId,
        float maxHealth,
        float movementSpeed,
        float attackDamage,
        float width,
        float height,
        int trackingRange,
        String modelLayer,
        ResourceLocation texture) {

    /** 每 tick 移动格数 = 物种表里的「格/秒」/ 每秒钟的 tick 数，与模拟层用同一个除数。 */
    private static float ticksPerSecond() {
        return (float) SimRules.CREATURE_TICKS_PER_SECOND;
    }

    /** 羊：原版羊模型 + 原版羊贴图。 */
    public static final CreatureProfiles SHEEP = new CreatureProfiles(
            CreatureSpecies.SHEEP.key(),
            CreatureSpecies.SHEEP.entityId(),
            CreatureSpecies.SHEEP.maxHealth(),
            (float) (CreatureSpecies.SHEEP.moveSpeed() / ticksPerSecond()),
            0.0F,
            0.9F,
            1.3F,
            10,
            "sheep",
            ResourceLocation.withDefaultNamespace("textures/entity/sheep/sheep.png"));

    /** 狼：原版狼模型 + 原版狼贴图。 */
    public static final CreatureProfiles WOLF = new CreatureProfiles(
            CreatureSpecies.WOLF.key(),
            CreatureSpecies.WOLF.entityId(),
            CreatureSpecies.WOLF.maxHealth(),
            (float) (CreatureSpecies.WOLF.moveSpeed() / ticksPerSecond()),
            3.0F,
            0.6F,
            0.85F,
            10,
            "wolf",
            ResourceLocation.withDefaultNamespace("textures/entity/wolf/wolf.png"));

    /** 强盗：复用居民那条人形链（宽臂玩家模型 + 默认皮），不穿盔甲。 */
    public static final CreatureProfiles BANDIT = new CreatureProfiles(
            CreatureSpecies.BANDIT.key(),
            CreatureSpecies.BANDIT.entityId(),
            CreatureSpecies.BANDIT.maxHealth(),
            (float) (CreatureSpecies.BANDIT.moveSpeed() / ticksPerSecond()),
            3.0F,
            0.6F,
            1.8F,
            10,
            "player",
            ResourceLocation.withDefaultNamespace("textures/entity/player/wide/steve.png"));

    /** 蝗虫：复用四足模型层，贴原版鸡的贴图（小节肢）。 */
    public static final CreatureProfiles LOCUST = new CreatureProfiles(
            CreatureSpecies.LOCUST.key(),
            CreatureSpecies.LOCUST.entityId(),
            CreatureSpecies.LOCUST.maxHealth(),
            (float) (CreatureSpecies.LOCUST.moveSpeed() / ticksPerSecond()),
            0.0F,
            0.5F,
            0.5F,
            8,
            "sheep",
            ResourceLocation.withDefaultNamespace("textures/entity/chicken/chicken.png"));

    /** 鼠：复用四足模型层，贴原版兔的贴图（棕色小兽）。 */
    public static final CreatureProfiles RAT = new CreatureProfiles(
            CreatureSpecies.RAT.key(),
            CreatureSpecies.RAT.entityId(),
            CreatureSpecies.RAT.maxHealth(),
            (float) (CreatureSpecies.RAT.moveSpeed() / ticksPerSecond()),
            1.0F,
            0.5F,
            0.4F,
            8,
            "wolf",
            ResourceLocation.withDefaultNamespace("textures/entity/rabbit/rabbit.png"));

    /** 野猪：复用四足模型层，贴原版猪的贴图（粉红壮实）。 */
    public static final CreatureProfiles BOAR = new CreatureProfiles(
            CreatureSpecies.BOAR.key(),
            CreatureSpecies.BOAR.entityId(),
            CreatureSpecies.BOAR.maxHealth(),
            (float) (CreatureSpecies.BOAR.moveSpeed() / ticksPerSecond()),
            3.0F,
            0.9F,
            0.9F,
            10,
            "wolf",
            ResourceLocation.withDefaultNamespace("textures/entity/pig/pig.png"));

    /** 表本体。 */
    public static final List<CreatureProfiles> ALL = List.of(SHEEP, WOLF, BANDIT, LOCUST, RAT, BOAR);

    private static final Map<String, CreatureProfiles> BY_KEY;

    static {
        Map<String, CreatureProfiles> map = new LinkedHashMap<>();
        for (CreatureProfiles profile : ALL) {
            map.put(profile.key(), profile);
        }
        BY_KEY = Map.copyOf(map);
    }

    /** 按物种键查表；未知键落回羊，不让属性注册或渲染炸掉。 */
    public static CreatureProfiles byKey(String key) {
        CreatureProfiles profile = key == null ? null : BY_KEY.get(key);
        return profile != null ? profile : SHEEP;
    }
}
