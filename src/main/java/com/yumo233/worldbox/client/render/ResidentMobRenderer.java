package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.RaceProfile;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelLayers;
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

    public ResidentMobRenderer(EntityRendererProvider.Context context, RaceProfile profile) {
        super(context,
                new ResidentHumanoidModel(
                        context.bakeLayer(new ModelLayerLocation(
                                ResourceLocation.withDefaultNamespace(profile.modelLayer()), "main")),
                        profile.zombieArms()),
                0.5F);
        this.profile = profile;

        this.addLayer(new HumanoidArmorLayer<>(this,
                new HumanoidModel<>(context.bakeLayer(armorLayer(profile.armorInner(), false))),
                new HumanoidModel<>(context.bakeLayer(armorLayer(profile.armorOuter(), true))),
                context.getModelManager()));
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

    /**
     * 贴图：人类居民用属主玩家皮肤（G211-7），其余种族用表里的原版贴图。
     *
     * <p>皮肤取不到（离线 UUID / 本地缓存还没加载完）时 {@link ResidentSkin} 回默认皮，
     * 下一帧缓存到位自然换成真皮肤，不会出现「实体一片白」。</p>
     */
    @Override
    public ResourceLocation getTextureLocation(AbstractResident entity) {
        if (this.profile.usesPlayerSkin()) {
            return ResidentSkin.texture(entity.getOwnerUuid());
        }
        return this.profile.texture();
    }
}