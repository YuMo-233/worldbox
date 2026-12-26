package com.yumo233.worldbox.worldgen;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import com.mojang.datafixers.util.Pair;

import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Climate;
import net.minecraft.world.level.biome.MultiNoiseBiomeSource;
import net.minecraft.world.level.biome.MultiNoiseBiomeSourceParameterList;

/**
 * 沙盘群系源（Item 446，Item 690 放开）：原版主世界那套 multi-noise 气候参数原样拿来，
 * 全量保留原版主世界群系。
 *
 * <p>为什么走代码而不是数据包参数表 JSON：1.21 的
 * {@code data/minecraft/worldgen/multi_noise_biome_source_parameter_list/overworld.json}
 * 只有一行 {@code {"preset": "minecraft:overworld"}}，真正的参数点写死在
 * {@code MultiNoiseBiomeSourceParameterList.Preset#generateOverworldBiomes} 里，数据包
 * 自定义不了参数，只能在这层用代码取参数点表。</p>
 *
 * <p>Item 690（郁酱拍板）：删掉只留 平原/森林/沙漠 的 KEEP 过滤，群系源直接用原版完整
 * 参数点表（{@code Preset.OVERWORLD} 全量），原版所有群系都能生成；贴片半径不再靠拉高气候
 * 噪声频率压缩，{@code noise_settings/sandbox.json} 的温度/湿度 {@code xz_scale} 还原回原版
 * 0.25，群系贴片恢复原版尺度。</p>
 */
public final class SandboxBiomeSources {

    private SandboxBiomeSources() {
    }

    /**
     * 建一份全量原版主世界的 multi-noise 群系源（不再过滤群系）。
     *
     * @param registries 注册表访问（两个调用点都拿得到）
     * @return 原版完整参数点表构建的 multi-noise 群系源
     */
    public static MultiNoiseBiomeSource create(RegistryAccess registries) {
        Registry<Biome> biomeRegistry = registries.registryOrThrow(Registries.BIOME);
        // Preset#generateOverworldBiomes 与 SourceProvider#apply 都是包私有的；
        // knownPresets() 是公开静态方法，直接给出主世界的参数点表（键为 Preset）。
        Climate.ParameterList<ResourceKey<Biome>> vanilla =
                MultiNoiseBiomeSourceParameterList.knownPresets().get(MultiNoiseBiomeSourceParameterList.Preset.OVERWORLD);
        List<Pair<Climate.ParameterPoint, Holder<Biome>>> points = new ArrayList<>();
        for (Pair<Climate.ParameterPoint, ResourceKey<Biome>> pair : vanilla.values()) {
            Optional<Holder.Reference<Biome>> holder = biomeRegistry.getHolder(pair.getSecond());
            if (holder.isEmpty()) {
                continue;
            }
            points.add(Pair.of(pair.getFirst(), holder.get()));
        }
        return MultiNoiseBiomeSource.createFromList(new Climate.ParameterList<>(points));
    }
}
