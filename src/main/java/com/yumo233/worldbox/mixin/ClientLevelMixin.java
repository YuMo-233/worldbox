package com.yumo233.worldbox.mixin;

import java.util.function.Supplier;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.Holder;
import net.minecraft.core.RegistryAccess;
import net.minecraft.resources.ResourceKey;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.WritableLevelData;
import org.spongepowered.asm.mixin.Mixin;

/** 只替换客户端沙盘的太阳角度。原版天空、雾和光照贴图从同一角度取值，时钟照常走。 */
@Mixin(ClientLevel.class)
public abstract class ClientLevelMixin extends Level {
    protected ClientLevelMixin(WritableLevelData data, ResourceKey<Level> key, RegistryAccess registries,
                               Holder<DimensionType> type, Supplier<ProfilerFiller> profiler, boolean client,
                               boolean debug, long seed, int updates) {
        super(data, key, registries, type, profiler, client, debug, seed, updates);
    }

    @Override
    public float getTimeOfDay(float partialTick) {
        if (SandboxDimension.isSandbox(this) && !Config.SANDBOX_DAYLIGHT_CYCLE.get()) {
            return dimensionType().timeOfDay(6000L);
        }
        return super.getTimeOfDay(partialTick);
    }
}
