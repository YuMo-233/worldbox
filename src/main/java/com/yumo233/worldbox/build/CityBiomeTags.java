package com.yumo233.worldbox.build;

import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;

/**
 * Item 530：城市 → 所在群系 → 群系标签 → 风格桶 的查询链路。
 *
 * <p>郁酱口径补的链路：任务前提「城市/房屋代码未引用 biome」在 528 后已部分过时
 * （528 按 biome key 挑了 birch/jungle 模板），本类把它升级为<b>标签级</b>链路——
 * 不再逐个群系适配，而是查群系的 biome tag 组合归入风格桶，模组群系挂上这些 tag 即自动纳入。
 *
 * <p>画像只依赖群系本身，故按群系持有者缓存，同城/跨城复用，避免每 tick 重复查 tag。
 */
public final class CityBiomeTags {

    private static final ConcurrentHashMap<Holder<Biome>, BiomeTagProfile> CACHE = new ConcurrentHashMap<>();

    private CityBiomeTags() {
    }

    /** 查某群系的标签画像（带缓存）。 */
    public static BiomeTagProfile of(Holder<Biome> biome, net.minecraft.core.RegistryAccess registryAccess) {
        return CACHE.computeIfAbsent(biome, b -> BiomeTagProfile.of(registryAccess, b));
    }

    /** 调试/日志用：把画像渲染成一行可读文本（群系 id + 命中桶 + 钉定模板）。 */
    public static String describe(BiomeTagProfile profile) {
        String template = profile.bucket().templateId();
        return profile.biomeId() + " → 桶 " + profile.bucket().name()
                + "（" + profile.bucket().displayName() + "，模板 "
                + (template == null ? "tier默认" : template) + "）";
    }
}