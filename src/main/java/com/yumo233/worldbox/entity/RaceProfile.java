package com.yumo233.worldbox.entity;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.resources.ResourceLocation;

/**
 * 种族 → 外形 / 基础属性的一张表（Item 110 B1）。
 *
 * <p>一个居民实体只认这一张表：{@link #key()} 是模拟层用的种族字符串（和
 * {@code SimHost.AI_RACES} 同一套字面量：{@code human} / {@code zombie} /
 * {@code skeleton}），其余字段分成三组用途——</p>
 * <ul>
 *   <li>尺寸 / 追踪距离：{@link ResidentEntityTypes} 建 {@code EntityType} 时读；</li>
 *   <li>血量 / 速度 / 攻击：{@link ResidentAttributes} 建 {@code AttributeSupplier} 时读；</li>
 *   <li>模型层 / 贴图 / 手臂姿态：{@link com.yumo233.worldbox.client.render.ResidentEntityRenderers} 建渲染器时读。</li>
 * </ul>
 *
 * <p>为什么做成表而不是 {@code if (race.equals("zombie")) ...}：加第四种族（掠夺者，见方案文档 §3.4）
 * 时只在这里加一行、在 {@link ResidentEntityTypes} 加一条注册，渲染和属性两边都是遍历表，
 * 不会漏改；漏改会表现成「新种族没贴图 / 没血量」这种只在运行时才炸的错。</p>
 *
 * <p>B1 只用原版三套人形模型：僵尸走 {@code ModelLayers.ZOMBIE}、骷髅走
 * {@code ModelLayers.SKELETON}、人类走 {@code ModelLayers.PLAYER}（宽臂 Steve，不像素风皮肤，
 * 那是 B2 的事）。掠夺者的 {@code IllagerModel} 不是 {@code HumanoidModel} 的子类，
 * 套不进这条渲染链，按方案文档 §3.4 另排一期。</p>
 *
 * @param key           种族键，落盘到实体的 {@code raceKey} 字段，全小写
 * @param entityId      实体注册 id（不带命名空间），全小写下划线
 * @param maxHealth     最大血量基准，原版僵尸 / 骷髅 / 村民都是 20
 * @param movementSpeed 移动速度属性基准（原版僵尸 0.23、骷髅 0.25、玩家 0.1）
 * @param attackDamage  攻击力属性基准，B1 没人调 {@code attack}，只是把属性面留好
 * @param width         碰撞箱宽
 * @param height        碰撞箱高
 * @param trackingRange 客户端追踪距离（区块），原版僵尸是 8，这里统一 10 方便远处也能看见
 * @param modelLayer    原版模型层路径（{@code player} / {@code zombie} / {@code skeleton}）
 * @param texture       原版实体贴图
 * @param zombieArms    是否套 {@code AnimationUtils.animateZombieArms} 的前伸手臂姿态
 * @param armorInner    内层盔甲模型层（脚/腿/身体），取值同 {@code modelLayer} 那三个字面量
 * @param armorOuter    外层盔甲模型层（头），原版人形盔甲分内外两层，头盔画在外层
 */
public record RaceProfile(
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
        boolean zombieArms,
        String armorInner,
        String armorOuter) {

    /** 人类居民：玩家宽臂模型 + Steve 贴图，站姿正常。 */
    public static final RaceProfile HUMAN = new RaceProfile(
            "human",
            "human_resident",
            20.0F,
            0.1F,
            1.0F,
            0.6F,
            1.8F,
            10,
            "player",
            ResourceLocation.withDefaultNamespace("textures/entity/player/wide/steve.png"),
            false,
            "player",
            "player");

    /** 僵尸居民：僵尸模型 + 僵尸贴图，手臂前伸。 */
    public static final RaceProfile ZOMBIE = new RaceProfile(
            "zombie",
            "zombie_resident",
            20.0F,
            0.23F,
            3.0F,
            0.6F,
            1.95F,
            10,
            "zombie",
            ResourceLocation.withDefaultNamespace("textures/entity/zombie/zombie.png"),
            true,
            "zombie",
            "zombie");

    /** 骷髅居民：骷髅模型 + 骷髅贴图，站姿正常（原版骷髅不伸胳膊）。 */
    public static final RaceProfile SKELETON = new RaceProfile(
            "skeleton",
            "skeleton_resident",
            20.0F,
            0.25F,
            2.0F,
            0.6F,
            1.99F,
            10,
            "skeleton",
            ResourceLocation.withDefaultNamespace("textures/entity/skeleton/skeleton.png"),
            false,
            "skeleton",
            "skeleton");

    /** 表本体。加种族 = 在上面加一个常量 + 在这里追加一项 + 在 ResidentEntityTypes 加一条注册。 */
    public static final List<RaceProfile> ALL = List.of(HUMAN, ZOMBIE, SKELETON);

    private static final Map<String, RaceProfile> BY_KEY;

    static {
        Map<String, RaceProfile> map = new LinkedHashMap<>();
        for (RaceProfile profile : ALL) {
            map.put(profile.key(), profile);
        }
        BY_KEY = Map.copyOf(map);
    }

    /** 按种族键查表；未知键（手改档 / 老版本存档）落回人类，不让渲染或属性注册炸掉。 */
    public static RaceProfile byKey(String key) {
        RaceProfile profile = BY_KEY.get(key);
        return profile != null ? profile : HUMAN;
    }

    /**
     * 这个种族的人是否穿「属主玩家的皮肤」（G211-7）。
     *
     * <p>只有人类居民这么做；僵尸 / 骷髅套玩家皮肤会变成花脸（僵尸皮是变体贴图，人脸贴图
     * 在它们身上对不上 UV），所以仍是各自的原版贴图。</p>
     */
    public boolean usesPlayerSkin() {
        return "player".equals(this.modelLayer);
    }

}
