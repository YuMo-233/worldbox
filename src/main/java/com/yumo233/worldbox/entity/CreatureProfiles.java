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
 * <p><b>外观分两档，由 {@code billboard} 字段决定</b>（Item 548 第二轮，郁酱 2026-12-24 拍板）：</p>
 * <ul>
 *   <li><b>有原版模型的物种</b>（羊 / 狼 / 强盗）：保持 3D，模型层与贴图<b>必须同源配对</b>。
 *       羊走 {@code ModelLayers.SHEEP}、狼走 {@code ModelLayers.WOLF}、强盗走人形链
 *       {@code ModelLayers.PLAYER}。配对表由 {@code CreatureRenderDisciplineTest} 钉死。</li>
 *   <li><b>没有原版模型的物种</b>（蝗虫 / 鼠 / 野猪）：{@code billboard=true}，走
 *       {@code CreatureBillboardRenderer} —— 一张永远朝向玩家的平面 sprite，贴本模组自己的
 *       emoji 贴图（🦗 / 🐀 / 🐗，见 {@code NOTICE-noto-emoji.md}）。这类物种没有模型层，
 *       {@code modelLayer} 为 {@code null}，贴图命名空间是 {@code worldbox}。</li>
 * </ul>
 *
 * <p>原版没有对应模型的生物，用 emoji billboard 代替（而不是硬套一个不相干的原版模型层）：
 * 硬套正是 548 第一轮「羊层配鸡皮 → 镂空 / 缺体块」的根因；emoji 平面贴图没有 UV 布局问题，
 * 一眼能看出是什么生物。</p>
 *
 * @param key          物种键（与 {@link CreatureSpecies#key()} 同一个字面量）
 * @param entityId     实体注册 id（不带命名空间）
 * @param maxHealth    血量基准
 * @param movementSpeed 移动速度属性基准（格/tick），由物种表的「格/天」按每秒 20 tick 换算
 * @param attackDamage 攻击力基准（伤害结算在模拟层，这里只是把属性面留好）
 * @param width        碰撞箱宽
 * @param height       碰撞箱高
 * @param trackingRange 客户端追踪距离（区块）
 * @param modelLayer   原版模型层名称（{@code sheep} / {@code wolf} / {@code player}）；
 *                     billboard 物种没有模型层，这里是 {@code null}
 * @param texture      实体贴图。3D 物种必须是<b>与 {@code modelLayer} 同源配对</b>的原版贴图
 *                     （Item 548 第一轮口径，配对表由 {@code CreatureRenderDisciplineTest} 钉死）；
 *                     billboard 物种是本模组 {@code worldbox} 命名空间下的 emoji PNG。
 * @param billboard    是否走 emoji billboard 渲染（true = 平面 sprite 永远朝向玩家；false = 原版 3D 模型）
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
        ResourceLocation texture,
        boolean billboard) {

    /** 每 tick 移动格数 = 物种表里的「格/秒」/ 每秒钟的 tick 数，与模拟层用同一个除数。 */
    private static float ticksPerSecond() {
        return (float) SimRules.CREATURE_TICKS_PER_SECOND;
    }

    /** 羊：原版羊模型 + 原版羊贴图（3D，有原版模型）。 */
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
            ResourceLocation.withDefaultNamespace("textures/entity/sheep/sheep.png"),
            false);

    /** 狼：原版狼模型 + 原版狼贴图（3D，有原版模型）。 */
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
            ResourceLocation.withDefaultNamespace("textures/entity/wolf/wolf.png"),
            false);

    /** 强盗：复用居民那条人形链（宽臂玩家模型 + 默认皮），不穿盔甲（3D，有原版模型）。 */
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
            ResourceLocation.withDefaultNamespace("textures/entity/player/wide/steve.png"),
            false);

    /** 蝗虫：原版没有对应模型 → emoji billboard（🦗）。 */
    public static final CreatureProfiles LOCUST = new CreatureProfiles(
            CreatureSpecies.LOCUST.key(),
            CreatureSpecies.LOCUST.entityId(),
            CreatureSpecies.LOCUST.maxHealth(),
            (float) (CreatureSpecies.LOCUST.moveSpeed() / ticksPerSecond()),
            0.0F,
            0.5F,
            0.5F,
            8,
            null,
            ResourceLocation.fromNamespaceAndPath("worldbox", "textures/entity/creature/locust.png"),
            true);

    /** 鼠：原版没有对应模型 → emoji billboard（🐀）。 */
    public static final CreatureProfiles RAT = new CreatureProfiles(
            CreatureSpecies.RAT.key(),
            CreatureSpecies.RAT.entityId(),
            CreatureSpecies.RAT.maxHealth(),
            (float) (CreatureSpecies.RAT.moveSpeed() / ticksPerSecond()),
            1.0F,
            0.5F,
            0.4F,
            8,
            null,
            ResourceLocation.fromNamespaceAndPath("worldbox", "textures/entity/creature/rat.png"),
            true);

    /** 野猪：原版没有对应模型 → emoji billboard（🐗）。 */
    public static final CreatureProfiles BOAR = new CreatureProfiles(
            CreatureSpecies.BOAR.key(),
            CreatureSpecies.BOAR.entityId(),
            CreatureSpecies.BOAR.maxHealth(),
            (float) (CreatureSpecies.BOAR.moveSpeed() / ticksPerSecond()),
            3.0F,
            0.9F,
            0.9F,
            10,
            null,
            ResourceLocation.fromNamespaceAndPath("worldbox", "textures/entity/creature/boar.png"),
            true);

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
