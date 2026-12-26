package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.RaceProfile;
import com.yumo233.worldbox.sim.ResidentNameplate;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.resources.ResourceLocation;

/**
 * 居民实体渲染器（Item 110 B1 + B3）：原版人形模型，皮肤 / 盔甲按属主玩家走。
 *
 * <p>一个种族一个实例，由 {@link ResidentEntityRenderers} 在
 * {@code EntityRenderersEvent.RegisterRenderers} 里按 {@link RaceProfile} 表批量注册；
 * 模型层（{@code player} / {@code player_slim} / {@code zombie} / {@code skeleton}）也在那里从表里取，
 * 所以这里没有 {@code if (race ...)} 分支。</p>
 *
 * <p>本类只做调研报告定下的三件事：<b>选模型层 + 给贴图 + 注册</b>。不写任何 UV 数值、
 * 不手抄任何 {@code PoseStack} 变换、不自写 {@code renderToBuffer}——模型长什么样、贴图怎么贴、
 * 怎么动，全由原版 {@code PlayerModel} / {@code HumanoidModel} 负责。
 * {@code src/test/java/.../ResidentRenderDisciplineTest.java} 拿源码核对这三条，防退化。</p>
 *
 * <p>B3 加的两件事：</p>
 * <ul>
 *   <li>人类居民穿<b>属主玩家</b>的皮肤（G211-7）：贴图走 {@link ResidentSkin}，与像素点层同一处来源；</li>
 *   <li>{@link HumanoidArmorLayer}（G211-8）：让 {@code item replace entity ... armor.head} 装上的东西
 *       能被看见。内层 / 外层模型层名从 {@link RaceProfile#armorInner()} / {@link RaceProfile#armorOuter()}
 *       取，加种族不用改这里。</li>
 * </ul>
 *
 * <p>Steve / Alex 体型（526 返工）：皮肤来自属主玩家，细臂（Alex）皮肤要配细臂几何，粗臂（Steve）
 * 皮肤配粗臂几何——两套原版模型层的手臂盒宽差 1 格，贴图布局也跟着不同，配错就取到相邻像素，
 * 肩口看着「该是袖子却露肉色」。原版 {@code PlayerRenderer} 就是按 {@code slim} 在构造时各烤一套
 * （{@code PLAYER} / {@code PLAYER_SLIM}），这里照它的形状做：人类种族多带一个细臂孪生实例，
 * 渲染按皮肤 {@code slim} 逐实体分流，两条路径都还是原版 {@code LivingEntityRenderer} 的流程。</p>
 */
public class ResidentMobRenderer extends LivingEntityRenderer<AbstractResident, HumanoidModel<AbstractResident>> {

    private final RaceProfile profile;
    private final boolean slim;

    /**
     * 细臂（Alex）分支的孪生实例：只在粗臂实例上非空（{@code slim} 为 false），且只给人类种族建
     * ——僵尸 / 骷髅不用玩家皮肤，没有粗细之分。细臂实例的 {@code slimTwin} 恒为 null，
     * 所以 {@link #render} 的分流不会自递归。
     */
    private final ResidentMobRenderer slimTwin;

    /** 注册入口：建粗臂实例；人类种族顺带把细臂孪生实例一起烤好。 */
    public ResidentMobRenderer(EntityRendererProvider.Context context, RaceProfile profile) {
        this(context, profile, false);
    }

    private ResidentMobRenderer(EntityRendererProvider.Context context, RaceProfile profile, boolean slim) {
        super(context,
                new ResidentHumanoidModel(context.bakeLayer(bodyLayer(profile, slim)), profile.zombieArms()),
                0.5F);
        this.profile = profile;
        this.slim = slim;
        this.slimTwin = profile.usesPlayerSkin() && !slim ? new ResidentMobRenderer(context, profile, true) : null;

        this.addLayer(new HumanoidArmorLayer<>(this,
                new HumanoidModel<>(context.bakeLayer(armorLayer(profile.armorInner(), false, slim))),
                new HumanoidModel<>(context.bakeLayer(armorLayer(profile.armorOuter(), true, slim))),
                context.getModelManager()));
    }

    /**
     * 身体模型层：人类居民按皮肤体型选原版玩家的粗臂层或细臂层，其余种族取表里的原版层。
     *
     * <p>只用原版 {@code ModelLayers} 常量，不写 {@code texOffs} / {@code addBox} 这类几何数值。</p>
     */
    private static ModelLayerLocation bodyLayer(RaceProfile profile, boolean slim) {
        if (profile.usesPlayerSkin()) {
            return slim ? ModelLayers.PLAYER_SLIM : ModelLayers.PLAYER;
        }
        return new ModelLayerLocation(ResourceLocation.withDefaultNamespace(profile.modelLayer()), "main");
    }

    /**
     * 种族键 → 原版盔甲模型层。原版按「哪套模型」分了三套人形盔甲模型，名字和
     * {@link RaceProfile#modelLayer()} 同一套字面量；细臂玩家走 {@code PLAYER_SLIM_*} 两套，
     * 未知名字落粗臂玩家那套（都是人形，能套上）。
     *
     * @param outer true 取外层（头 / 身 / 手臂），false 取内层（腿 / 脚）
     */
    private static ModelLayerLocation armorLayer(String model, boolean outer, boolean slim) {
        return switch (model) {
            case "zombie" -> outer ? ModelLayers.ZOMBIE_OUTER_ARMOR : ModelLayers.ZOMBIE_INNER_ARMOR;
            case "skeleton" -> outer ? ModelLayers.SKELETON_OUTER_ARMOR : ModelLayers.SKELETON_INNER_ARMOR;
            default -> slim
                    ? (outer ? ModelLayers.PLAYER_SLIM_OUTER_ARMOR : ModelLayers.PLAYER_SLIM_INNER_ARMOR)
                    : (outer ? ModelLayers.PLAYER_OUTER_ARMOR : ModelLayers.PLAYER_INNER_ARMOR);
        };
    }

    /**
     * 逐实体分流：皮肤是细臂（Alex）就走细臂孪生实例，其余走本实例（Steve 粗臂 / 僵尸 / 骷髅）。
     *
     * <p>分流只决定「用哪个原版渲染器」，不改写任何变换：两条路径都还是原版的
     * {@code LivingEntityRenderer#render}，名字牌 / 光照 / 贴图照旧由原版负责。</p>
     */
    @Override
    public void render(AbstractResident entity, float entityYaw, float partialTicks, PoseStack poseStack,
            MultiBufferSource bufferSource, int packedLight) {
        // Item 548：画面门禁 off 帧——客户端「不画生物」开关打开时跳过，模拟状态一动不动。
        if (CreatureRenderSuppression.shouldHide(entity)) {
            return;
        }
        ResidentMobRenderer target = this.slimTwin != null && ResidentSkin.skin(entity.getOwnerUuid()).slim()
                ? this.slimTwin : this;
        target.renderVanilla(entity, entityYaw, partialTicks, poseStack, bufferSource, packedLight);
    }

    /** 走原版 {@code LivingEntityRenderer} 的完整渲染流程（本类不改写几何 / 变换 / UV）。 */
    private void renderVanilla(AbstractResident entity, float entityYaw, float partialTicks, PoseStack poseStack,
            MultiBufferSource bufferSource, int packedLight) {
        super.render(entity, entityYaw, partialTicks, poseStack, bufferSource, packedLight);
    }

    /**
     * 贴图：人类居民用属主玩家皮肤（G211-7），其余种族用表里的原版贴图。
     *
     * <p>皮肤取不到（离线 UUID / 本地缓存还没加载完）时 {@link ResidentSkin} 回默认皮，
     * 下一帧缓存到位自然换成真皮肤，不会出现「实体一片白」。细臂皮肤给的就是皮肤自己那张贴图，
     * 与细臂几何配套；粗臂同理——贴图与模型层始终同一套配对。</p>
     */
    @Override
    public ResourceLocation getTextureLocation(AbstractResident entity) {
        if (this.profile.usesPlayerSkin()) {
            return ResidentSkin.texture(entity.getOwnerUuid());
        }
        return this.profile.texture();
    }

    /**
     * 头顶名牌只有国王 / 首领才挂，内容是 {@link AbstractResident#getName()} 的确定性中文名。
     *
     * <p>为什么必须在这里覆写：{@code LivingEntityRenderer} 覆写了它自己的 {@code shouldShowName(T)}，
     * 判定只看「距相机 64 格内 + 玩家渲染名牌开 + 没隐身」，<b>完全不看 {@code entity.hasCustomName()}</b>，
     * 所以原版机制会让 64 格内每个居民都挂上 {@code getDisplayName()} —— 无居民名时那就是裸翻译键
     * {@code entity.worldbox.human_resident}。{@code AbstractResident#shouldShowName()}（实体层）对这条路径无效，
     * 只有渲染器层的判定才拦得住（2026-12-09 云端 run 48115999260 实测露键，见
     * {@code docs/reports/resident-nameplate.md}）。</p>
     */
    @Override
    protected boolean shouldShowName(AbstractResident entity) {
        return ResidentNameplate.shouldShowName(entity.getDuty()) && super.shouldShowName(entity);
    }
}