package dev.descent;

import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.tags.FluidTags;

final class Ground {
    // 取样点只依赖服务端发来的首张高度图。第二局须独立找到相同的解。
    static Map<String, int[]> sites(SandboxHeightmap m) {
        var result = new LinkedHashMap<String, int[]>();
        int n = m.size(), mid = n / 2;
        for (String kind : new String[]{"dry", "water", "slope"}) {
            int tx = kind.equals("water") ? n / 10 : kind.equals("slope") ? 3 * n / 4 : mid + 16;
            long best = Long.MAX_VALUE;
            int[] chosen = null;
            for (int z = 24; z < n - 24; z += 3) {
                for (int x = 24; x < n - 24; x += 3) {
                    int y = m.topSolidAt(x, z), sea = m.seaLevel();
                    if (Math.hypot(x - mid, z - mid) < 8) continue;
                    long distance = (long) (x - tx) * (x - tx) + (long) (z - mid) * (z - mid);
                    if (distance >= best || y > sea + 26) continue;
                    if (kind.equals("water") ? y >= sea - 2 : y < sea + 1) continue;
                    if (kind.equals("slope") && m.colorAt(x, z) != TerrainPalette.GRASS) continue;
                    boolean close = false;
                    for (int[] p : result.values()) {
                        if (Math.hypot(x - p[0], z - p[1]) < n / 4.0) close = true;
                    }
                    if (close) continue;
                    int min = y, max = y;
                    for (int dz = -3; dz <= 3; dz++) {
                        for (int dx = -3; dx <= 3; dx++) {
                            int h = m.topSolidAt(x + dx, z + dz);
                            min = Math.min(min, h);
                            max = Math.max(max, h);
                        }
                    }
                    boolean match = switch (kind) {
                        case "water" -> max <= sea - 2;
                        case "slope" -> min >= sea && max - min >= 2;
                        default -> min >= sea && max - min <= 1;
                    };
                    if (match) {
                        chosen = new int[]{x, z, y, min, max};
                        best = distance;
                    }
                }
            }
            if (chosen != null) result.put(kind, chosen);
        }
        return result;
    }

    // 不请求或生成新区块。区段编译是必要条件，像素证据由门禁另核。
    static int sample(Minecraft mc, SandboxHeightmap map, int x, int z, Map<String, Object> out) {
        int sea = map.seaLevel();
        int top = Math.max(map.topSolidAt(x, z), sea - 1);
        var level = mc.level;
        var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        out.put("loaded", chunk != null);
        if (chunk == null) return top;
        top = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
        BlockPos pos = new BlockPos(x, top, z);
        var state = chunk.getBlockState(pos);
        out.put("block", BuiltInRegistries.BLOCK.getKey(state.getBlock()).toString());
        out.put("fluid", state.getFluidState().is(FluidTags.WATER));
        out.put("solid", state.isSolidRender(level, pos));
        out.put("top", top);
        out.put("compiled", mc.levelRenderer.isSectionCompiled(pos));
        int lo = top, hi = top;
        for (int dz = -3; dz <= 3; dz++) {
            for (int dx = -3; dx <= 3; dx++) {
                int a = x + dx, b = z + dz;
                var nearby = level.getChunkSource().getChunkNow(a >> 4, b >> 4);
                if (nearby == null) return top;
                int h = nearby.getHeight(Heightmap.Types.WORLD_SURFACE, a & 15, b & 15);
                lo = Math.min(h, lo);
                hi = Math.max(h, hi);
            }
        }
        out.put("relief", hi - lo);
        return top;
    }
}
