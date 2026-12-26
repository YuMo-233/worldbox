package com.yumo233.worldbox.build;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;

public record BiomeTagProfile(String biomeId, Set<Tag> tags, BiomeStyleBucket bucket) {

    public enum Tag {
        COLD("is_cold"), TEMPERATE("is_temperate"), HOT("is_hot"),
        WET("is_wet"), DRY("is_dry"), SNOWY("is_snowy"), SANDY("is_sandy"),
        OCEAN("is_ocean"), DEEP_OCEAN("is_deep_ocean"), SHALLOW_OCEAN("is_shallow_ocean"),
        RIVER("is_river"), BEACH("is_beach"),
        MOUNTAIN("is_mountain"), HILL("is_hill"),
        FOREST("is_forest"), JUNGLE("is_jungle"), TAIGA("is_taiga"),
        SAVANNA("is_savanna"), BADLANDS("is_badlands"), DESERT("is_desert"),
        PLAINS("is_plains"), SWAMP("is_swamp"), MUSHROOM("is_mushroom"),
        OVERWORLD("is_overworld");

        final String path;

        Tag(String path) {
            this.path = path;
        }

        TagKey<Biome> c() {
            return TagKey.create(Registries.BIOME, net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("c", path));
        }

        TagKey<Biome> mc() {
            return TagKey.create(Registries.BIOME, net.minecraft.resources.ResourceLocation.withDefaultNamespace(path));
        }
    }

    private static final List<Tag> ALL = List.of(Tag.values());

    public static BiomeTagProfile of(RegistryAccess registryAccess, Holder<Biome> biome) {
        Set<Tag> present = EnumSet.noneOf(Tag.class);
        String id = biome.unwrapKey().map(k -> k.location().toString()).orElse("unknown");
        try {
            var registry = registryAccess.registryOrThrow(Registries.BIOME);
            for (Tag tag : ALL) {
                if (hasTag(registry, biome, tag)) {
                    present.add(tag);
                }
            }
        } catch (RuntimeException e) {
            // registry 不可用（极端测试环境）：不抛，退回默认桶，保证建城不崩。
        }
        return new BiomeTagProfile(id, present, BiomeStyleBucket.classify(present));
    }

    private static boolean hasTag(net.minecraft.core.Registry<Biome> registry, Holder<Biome> biome, Tag tag) {
        HolderSet.Named<Biome> cSet = registry.getTag(tag.c()).orElse(null);
        if (cSet != null && cSet.contains(biome)) {
            return true;
        }
        HolderSet.Named<Biome> mcSet = registry.getTag(tag.mc()).orElse(null);
        return mcSet != null && mcSet.contains(biome);
    }

    public boolean is(BiomeStyleBucket bucket) {
        return this.bucket == bucket;
    }
}
