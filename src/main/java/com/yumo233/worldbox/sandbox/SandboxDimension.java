package com.yumo233.worldbox.sandbox;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;

import com.yumo233.worldbox.WorldBoxMod;

/**
 * 沙盘维度的标识常量：{@code worldbox:sandbox}。
 *
 * <p>维度本身是数据包注册的（{@code data/worldbox/dimension/sandbox.json}、
 * {@code data/worldbox/dimension_type/sandbox.json}），这里只放一个能在代码里到处引用的键。</p>
 */
public final class SandboxDimension {
    /** 维度 id：{@code worldbox:sandbox}。 */
    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "sandbox");

    /** 维度键，给 {@code MinecraftServer#getLevel} 用。 */
    public static final ResourceKey<Level> KEY = ResourceKey.create(Registries.DIMENSION, ID);

    private SandboxDimension() {}

    /** 这个 level 是不是沙盘。 */
    public static boolean isSandbox(LevelAccessor level) {
        return level instanceof Level lvl && KEY.equals(lvl.dimension());
    }
}
