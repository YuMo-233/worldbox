package com.yumo233.worldbox.particle;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.Registries;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * 战斗氛围粒子的类型注册（Item 372 P1）。
 *
 * <p>只注册类型；具体长什么样、怎么飞，是客户端
 * {@code com.yumo233.worldbox.client.particle} 里的事。两个类型：
 * {@link #DUST} 扬尘（体积大、被风吹、上涌），{@link #DEBRIS} 飞沙走石（小、带重力）。</p>
 */
public final class WorldBoxParticles {

    public static final DeferredRegister<ParticleType<?>> PARTICLE_TYPES =
            DeferredRegister.create(Registries.PARTICLE_TYPE, WorldBoxMod.MODID);

    /** 交战扬尘。 */
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> DUST =
            PARTICLE_TYPES.register("dust", () -> new SimpleParticleType(false));

    /** 飞沙走石（砂砾）。 */
    public static final DeferredHolder<ParticleType<?>, SimpleParticleType> DEBRIS =
            PARTICLE_TYPES.register("debris", () -> new SimpleParticleType(false));

    private WorldBoxParticles() {
    }
}
