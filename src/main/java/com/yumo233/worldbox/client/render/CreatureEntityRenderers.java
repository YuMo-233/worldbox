package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.entity.CreatureEntity;
import com.yumo233.worldbox.entity.CreatureEntityTypes;
import com.yumo233.worldbox.entity.CreatureProfiles;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.world.entity.EntityType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/** 按原版图层取得整套骨架，未知类型在注册时报告。 */
public final class CreatureEntityRenderers {
    private CreatureEntityRenderers() {}

    public static void register(IEventBus modEventBus) {
        modEventBus.addListener(CreatureEntityRenderers::onRegisterRenderers);
    }

    private static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        for (CreatureProfiles profile : CreatureProfiles.ALL) {
            EntityType<? extends CreatureEntity> type = CreatureEntityTypes.typeFor(profile.key());
            if (profile == CreatureProfiles.BANDIT) {
                event.registerEntityRenderer(type, BanditRenderer::new);
            } else {
                event.registerEntityRenderer(type,
                        context -> new CreatureMobRenderer(context, buildModel(context, profile), profile));
            }
            WorldBoxMod.LOGGER.debug("[item211] creature renderer registered: {} -> {} ({})",
                    type.toShortString(), profile.texture(), profile.modelLayer());
        }
    }

    private static EntityModel<CreatureEntity> buildModel(EntityRendererProvider.Context context, CreatureProfiles profile) {
        return switch (profile.modelLayer()) {
            case "player" -> new PlayerModel<>(context.bakeLayer(ModelLayers.PLAYER), false);
            case "pig" -> new WildlifeModel.Boar(context.bakeLayer(ModelLayers.PIG));
            case "sheep" -> new CreatureQuadrupedModel(context.bakeLayer(ModelLayers.SHEEP));
            case "wolf" -> new WildlifeModel.Wolf(context.bakeLayer(ModelLayers.WOLF));
            case "rabbit" -> new WildlifeModel.Rat(context.bakeLayer(ModelLayers.RABBIT));
            case "bee" -> new WildlifeModel.Locust(context.bakeLayer(ModelLayers.BEE));
            default -> throw new IllegalArgumentException("没有为物种配置骨架 " + profile.key());
        };
    }
}
