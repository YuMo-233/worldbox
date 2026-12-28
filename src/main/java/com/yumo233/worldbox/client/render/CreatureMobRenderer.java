package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.entity.CreatureEntity;
import com.yumo233.worldbox.entity.CreatureProfiles;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.MobRenderer;
import net.minecraft.resources.ResourceLocation;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.RenderLayer;

public final class CreatureMobRenderer extends MobRenderer<CreatureEntity, EntityModel<CreatureEntity>> {
    private final CreatureProfiles profile;

    public CreatureMobRenderer(EntityRendererProvider.Context context, EntityModel<CreatureEntity> model,
                               CreatureProfiles profile) {
        super(context, model, profile.width() * 0.5F);
        this.profile = profile;
        if (profile == CreatureProfiles.SHEEP) {
            addLayer(new Wool(this, context));
        }
    }

    @Override
    public ResourceLocation getTextureLocation(CreatureEntity entity) {
        return profile.texture();
    }

    private static final class Wool extends RenderLayer<CreatureEntity, EntityModel<CreatureEntity>> {
        private static final ResourceLocation FUR = ResourceLocation.withDefaultNamespace("textures/entity/sheep/sheep_fur.png");
        private final CreatureQuadrupedModel fleece;

        Wool(CreatureMobRenderer renderer, EntityRendererProvider.Context context) {
            super(renderer);
            fleece = new CreatureQuadrupedModel(context.bakeLayer(ModelLayers.SHEEP_FUR));
        }

        @Override
        public void render(PoseStack pose, MultiBufferSource buffers, int light, CreatureEntity entity,
                           float stride, float amount, float partial, float age, float yaw, float pitch) {
            coloredCutoutModelCopyLayerRender(getParentModel(), fleece, FUR, pose, buffers, light,
                    entity, stride, amount, age, yaw, pitch, partial, -1);
        }
    }
}
