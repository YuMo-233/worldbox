package com.yumo233.worldbox.worldgen;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.mojang.datafixers.util.Pair;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;

/**
 * 沙盘群系源（Item 446）：原版主世界那套 multi-noise 气候参数原样拿来，只留 平原/森林/沙漠。
 *
 * <p>为什么走代码而不是数据包参数表 JSON：1.21 的
 * {@code data/minecraft/worldgen/multi_noise_biome_source_parameter_list/overworld.json}
 * 只有一行 {@code {"preset": "minecraft:overworld"}}，真正的参数点写死在
 * {@code MultiNoiseBiomeSourceParameterList.Preset#generateOverworldBiomes} 里，数据包
 * 自定义不了参数，只能在这层用代码过滤。</p>
 *
 * <p>贴片半径靠气候噪声的空间频率控制（参数点不变）：{@code noise_settings/sandbox.json}
 * 里温度/湿度噪声 {@code xz_scale} 0.25→1.25（×5），气候值随坐标走快 5 倍、跑同样的
 * 参数距离只要 1/5 横移，贴片半径跟着缩到 1/5。</p>
 */
public final class SandboxBiomeSources {

    /** 沙盘只保留这 3 种群系。 */
    private static final Set<ResourceKey<Biome>> KEEP = Set.of(Biomes.PLAINS, Biomes.FOREST, Biomes.DESERT);

    private SandboxBiomeSources() {
    }

    /**
     * 建一份只含 平原/森林/沙漠 的 multi-noise 群系源。
     *
     * @param registries 注册表访问（两个调用点都拿得到）
     * @return 过滤后的 multi-noise 群系源
     */
    public static MultiNoiseBiomeSource create(RegistryAccess registries) {
        Registry<Biome> biomeRegistry = registries.registryOrThrow(Registries.BIOME);
        // Preset#generateOverworldBiomes 与 SourceProvider#apply 都是包私有的；
        // knownPresets() 是公开静态方法，直接给出主世界的参数点表（键为 Preset）。
        Climate.ParameterList<ResourceKey<Biome>> vanilla =
                MultiNoiseBiomeSourceParameterList.knownPresets().get(MultiNoiseBiomeSourceParameterList.Preset.OVERWORLD);
        List<Pair<Climate.ParameterPoint, Holder<Biome>>> kept = new ArrayList<>();
        for (Pair<Climate.ParameterPoint, ResourceKey<Biome>> pair : vanilla.values()) {
            Optional<Holder.Reference<Biome>> holder = biomeRegistry.getHolder(pair.getSecond());
            if (holder.isEmpty() || !KEEP.contains(pair.getSecond())) {
                continue;
            }
            kept.add(Pair.of(pair.getFirst(), holder.get()));
        }
        return MultiNoiseBiomeSource.createFromList(new Climate.ParameterList<>(kept));
    }
}
