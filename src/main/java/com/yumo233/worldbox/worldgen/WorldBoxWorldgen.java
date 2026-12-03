package com.yumo233.worldbox.worldgen;

import com.mojang.serialization.MapCodec;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.chunk.ChunkGenerator;

import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import com.yumo233.worldbox.WorldBoxMod;

/**
 * 注册沙盘区块生成器 {@code worldbox:sandbox}。
 *
 * <p>维度本体（{@code worldbox:sandbox}）是数据包注册的，但生成器必须有个注册键才能在
 * {@code dimension/sandbox.json} 里被 {@code "type"} 引用到；它继承原版
 * {@code NoiseBasedChunkGenerator}，地形用的还是原版噪声。</p>
 */
public final class WorldBoxWorldgen {
    public static final DeferredRegister<MapCodec<? extends ChunkGenerator>> CHUNK_GENERATORS =
            DeferredRegister.create(Registries.CHUNK_GENERATOR, WorldBoxMod.MODID);

    /** {@code worldbox:sandbox} —— 沙盘用的区块生成器。 */
    public static final DeferredHolder<MapCodec<? extends ChunkGenerator>, MapCodec<SandboxChunkGenerator>> SANDBOX =
            CHUNK_GENERATORS.register("sandbox", () -> SandboxChunkGenerator.CODEC);

    private WorldBoxWorldgen() {}
}
