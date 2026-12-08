package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.RaceProfile;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.resources.ResourceLocation;

/**
 * 居民实体渲染器（Item 110 B1）：直接复用原版人形模型 + 原版贴图。
 *
 * <p>一个种族一个实例，由 {@link ResidentEntityRenderers} 在
 * {@code EntityRenderersEvent.RegisterRenderers} 里按 {@link RaceProfile} 表批量注册；
 * 模型层（{@code player} / {@code zombie} / {@code skeleton}）也在那里从表里取，
 * 所以这里没有 {@code if (race ...)} 分支。</p>
 *
 * <p>B3 要加的盔甲 / 手持物层位置在构造器末尾留了注释：{@code HumanoidArmorLayer} 与
 * {@code ItemInHandLayer} 都只是 {@code addLayer(...)}，不影响现有渲染。</p>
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

        // B3（盔甲 / 手持物）从这里加层：
        // this.addLayer(new HumanoidArmorLayer<>(this,
        //         new HumanoidModel<>(context.bakeLayer(innerArmorLayer)), new HumanoidModel<>(...outer...),
        //         context.getModelManager()));
        // this.addLayer(new ItemInHandLayer<>(this, context.getItemInHandRenderer()));
    }

    @Override
    public ResourceLocation getTextureLocation(AbstractResident entity) {
        return this.profile.texture();
    }
}
