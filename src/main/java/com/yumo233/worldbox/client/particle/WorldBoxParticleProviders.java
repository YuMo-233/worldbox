package com.yumo233.worldbox.client.particle;

import com.yumo233.worldbox.particle.WorldBoxParticles;

import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;

/**
 * 把两个战斗粒子的客户端 Provider 挂到粒子引擎上（Item 372 P1）。
 *
 * <p>只走 mod 总线（{@link RegisterParticleProvidersEvent} 是 IModBusEvent），由客户端模组
 * 构造函数调 {@link #register(IEventBus)} 挂上。</p>
 */
public final class WorldBoxParticleProviders {

    private WorldBoxParticleProviders() {
    }

    public static void register(IEventBus modEventBus) {
        modEventBus.addListener(WorldBoxParticleProviders::onRegisterProviders);
    }

    private static void onRegisterProviders(RegisterParticleProvidersEvent event) {
        event.registerSpriteSet(WorldBoxParticles.DUST.get(), DustParticle.Provider::new);
        event.registerSpriteSet(WorldBoxParticles.DEBRIS.get(), DebrisParticle.Provider::new);
    }
}
