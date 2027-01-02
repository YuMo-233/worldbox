package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.RaceProfile;
import com.yumo233.worldbox.sim.ResidentNameplate;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.resources.ResourceLocation;

/**
 * 居民实体渲染器（Item 110 B1 + B3）：原版人形模型，皮肤 / 盔甲按属主玩家走。
 *
 * <p>一个种族一个实例，由 {@link ResidentEntityRenderers} 在
 * {@code EntityRenderersEvent.RegisterRenderers} 里按 {@link RaceProfile} 表批量注册；
 * 模型层（{@code player} / {@code zombie} / {@code skeleton}）也在那里从表里取，
 * 所以这里没有 {@code if (race ...)} 分支。</p>
 *
 * <p>B3 加的两件事：</p>
 * <ul>
 *   <li>人类居民穿<b>属主玩家</b>的皮肤（G211-7）：贴图走 {@link ResidentSkin}，跟纸片层同一处来源；</li>
 *   <li>{@link HumanoidArmorLayer}（G211-8）：让 {@code item replace entity ... armor.head} 装上的东西
 *       能被看见。内层 / 外层模型层名从 {@link RaceProfile#armorInner()} / {@link RaceProfile#armorOuter()}
 *       取，加种族不用改这里。</li>
 * </ul>
 */
public class ResidentMobRenderer extends LivingEntityRenderer<AbstractResident, HumanoidModel<AbstractResident>> {

    private final RaceProfile profile;
    private final HumanoidModel<AbstractResident> regular;
    private final HumanoidModel<AbstractResident> slim;

    public ResidentMobRenderer(EntityRendererProvider.Context context, RaceProfile profile) {
        super(context,
                profile.usesPlayerSkin() ? new ResidentPlayerModel(context.bakeLayer(ModelLayers.PLAYER), false)
                        : new ResidentHumanoidModel(
                        context.bakeLayer(new ModelLayerLocation(
                                ResourceLocation.withDefaultNamespace(profile.modelLayer()), "main")),
                        profile.zombieArms()),
                0.5F);
        this.profile = profile;
        regular = getModel();
        slim = profile.usesPlayerSkin() ? new ResidentPlayerModel(context.bakeLayer(ModelLayers.PLAYER_SLIM), true) : regular;

        if (profile.usesPlayerSkin()) {
            addLayer(new ResidentAppearanceLayer(this));
            addLayer(new ResidentOutfitLayer(this));
        }
        this.addLayer(new HumanoidArmorLayer<>(this,
                new HumanoidModel<>(context.bakeLayer(armorLayer(profile.armorInner(), false))),
                new HumanoidModel<>(context.bakeLayer(armorLayer(profile.armorOuter(), true))),
                context.getModelManager()));
        addLayer(new ResidentHeldItemLayer(this, context));
    }

    /**
     * 种族键 → 原版盔甲模型层。原版按「哪套模型」分了三套人形盔甲模型，名字和
     * {@link RaceProfile#modelLayer()} 同一套字面量；未知名字落玩家那套（都是人形，能套上）。
     *
     * @param outer true 取外层（头 / 身 / 手臂），false 取内层（腿 / 脚）
     */
    private static ModelLayerLocation armorLayer(String model, boolean outer) {
        return switch (model) {
            case "zombie" -> outer ? ModelLayers.ZOMBIE_OUTER_ARMOR : ModelLayers.ZOMBIE_INNER_ARMOR;
            case "skeleton" -> outer ? ModelLayers.SKELETON_OUTER_ARMOR : ModelLayers.SKELETON_INNER_ARMOR;
            default -> outer ? ModelLayers.PLAYER_OUTER_ARMOR : ModelLayers.PLAYER_INNER_ARMOR;
        };
    }

    @Override
    public boolean shouldRender(AbstractResident entity, Frustum frustum, double x, double y, double z) {
        // 俯视近景时按水平距离判定；视锥仍使用实体实际位置。
        double distanceY = ViewPhase.near(Minecraft.getInstance()) ? entity.getY() : y;
        return super.shouldRender(entity, frustum, x, distanceY, z);
    }

    @Override
    protected void scale(AbstractResident entity, PoseStack pose, float partial) {
        super.scale(entity, pose, partial);
        if (!ResidentWorkPose.isBlocked(entity)) {
            // 模型坐标向下为正。腿向前折时按膝下投影下降，脚跟保留两像素厚度。
            float sleep = entity.sleepWeight(entity.tickCount + partial);
            if (sleep > 0) pose.translate(0, (1 - Math.cos(1.53 * sleep)) * 0.625, 0);
        }
    }

    @Override
    public void render(AbstractResident entity, float yaw, float partial, PoseStack pose, MultiBufferSource buffers, int light) {
        model = profile.usesPlayerSkin() && ResidentSkin.forResident(entity.getOwnerUuid(), entity.getResidentId()).slim()
                ? slim : regular;
        super.render(entity, yaw, partial, pose, buffers, light);
    }

    /**
     * 贴图：人类居民用属主玩家皮肤（G211-7），其余种族用表里的原版贴图。
     *
     * <p>皮肤取不到（离线 UUID / 本地缓存还没加载完）时 {@link ResidentSkin} 回默认皮，
     * 下一帧缓存到位自然换成真皮肤，不会出现「实体一片白」。</p>
     */
    @Override
    public ResourceLocation getTextureLocation(AbstractResident entity) {
        if (this.profile.usesPlayerSkin()) {
            return ResidentSkin.forResident(entity.getOwnerUuid(), entity.getResidentId()).texture();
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
