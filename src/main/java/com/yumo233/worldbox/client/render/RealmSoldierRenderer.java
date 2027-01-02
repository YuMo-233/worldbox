package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.entity.RealmSoldier;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class RealmSoldierRenderer extends HumanoidMobRenderer<RealmSoldier, PlayerModel<RealmSoldier>> {
    private static final ResourceLocation SKIN =
            ResourceLocation.withDefaultNamespace("textures/entity/player/wide/steve.png");

    private RealmSoldierRenderer(EntityRendererProvider.Context context) {
        super(context, new PlayerModel<>(context.bakeLayer(ModelLayers.PLAYER), false), 0.45f);
        addLayer(new HumanoidArmorLayer<>(this,
                new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_INNER_ARMOR)),
                new HumanoidModel<>(context.bakeLayer(ModelLayers.PLAYER_OUTER_ARMOR)), context.getModelManager()));
    }

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(RealmSoldier.TYPE.get(), RealmSoldierRenderer::new);
    }

    @Override
    public ResourceLocation getTextureLocation(RealmSoldier soldier) {
        return SKIN;
    }

    @Override
    protected boolean shouldShowName(RealmSoldier soldier) {
        return soldier.unitCount() > 1 && entityRenderDispatcher.distanceToSqr(soldier) <= 32.0 * 32.0;
    }
}
