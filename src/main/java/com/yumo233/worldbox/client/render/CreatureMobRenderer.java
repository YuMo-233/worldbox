package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.entity.CreatureEntity;
import com.yumo233.worldbox.entity.CreatureProfiles;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.resources.ResourceLocation;

/**
 * 野兽渲染器（ADR 0024 的 ① 档：<b>只用原版模型</b>）。
 *
 * <p>一个物种一个实例，由 {@link CreatureEntityRenderers} 在
 * {@code EntityRenderersEvent.RegisterRenderers} 里按 {@link CreatureProfiles} 表批量注册；
 * 模型层（{@code sheep} / {@code wolf} / {@code player}）也在那里从表里取，
 * 所以这里没有 {@code if (species ...)} 分支。</p>
 *
 * <p><b>不引用任何外部外观模组</b>：贴图是原版资源，模型层是原版 {@code ModelLayers}，
 * 所以把任何第三方外观模组整个删掉，野兽的行为、数量、寿命、袭城、与城市的交互都一点不变，
 * 只是外观换成原版——这本来就是「一开始就没有引用它」的自然结果。</p>
 */
public class CreatureMobRenderer extends MobRenderer<CreatureEntity, EntityModel<CreatureEntity>> {

    private final CreatureProfiles profile;

    public CreatureMobRenderer(EntityRendererProvider.Context context,
                               EntityModel<CreatureEntity> model,
                               CreatureProfiles profile) {
        super(context, model, 0.4F);
        this.profile = profile;
    }

    /** 贴图直接用表里那张原版贴图，不按状态 / 阵营换。 */
    @Override
    public ResourceLocation getTextureLocation(CreatureEntity entity) {
        return this.profile.texture();
    }
}
