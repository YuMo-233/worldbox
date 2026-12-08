package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.RaceProfile;
import com.yumo233.worldbox.entity.ResidentEntityTypes;

import net.minecraft.world.entity.EntityType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

/**
 * 居民渲染器注册（Item 110 B1，方案文档 §3.3 第三步）。
 *
 * <p>由 {@code WorldBoxModClient} 构造器把 mod 事件总线传进来（和 NameplateOverlay /
 * SandboxHud 同一套挂法），在 {@link EntityRenderersEvent.RegisterRenderers} 里
 * 遍历 {@link RaceProfile#ALL} 批量注册——加种族只改表，不会出现「新实体召唤出来是隐形的」。</p>
 */
public final class ResidentEntityRenderers {

    private ResidentEntityRenderers() {}

    public static void register(IEventBus modEventBus) {
        modEventBus.addListener(ResidentEntityRenderers::onRegisterRenderers);
    }

    private static void onRegisterRenderers(EntityRenderersEvent.RegisterRenderers event) {
        for (RaceProfile profile : RaceProfile.ALL) {
            EntityType<? extends AbstractResident> type = ResidentEntityTypes.typeFor(profile.key());
            event.registerEntityRenderer(type, context -> new ResidentMobRenderer(context, profile));
            WorldBoxMod.LOGGER.debug("[item110] resident renderer registered: {} -> {} ({})",
                    type.toShortString(), profile.texture(), profile.modelLayer());
        }
    }
}
