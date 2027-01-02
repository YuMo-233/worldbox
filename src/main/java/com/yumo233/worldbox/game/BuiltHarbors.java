package com.yumo233.worldbox.game;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityPlots;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;

/** 只认本城规划中已经在世界落成的栈桥。 */
final class BuiltHarbors {
    private BuiltHarbors() {}

    static boolean usable(ServerLevel level, int cityId, int x, int z, int waterX, int waterZ) {
        var plan = CityBuilder.planOf(level.getServer(), cityId);
        if (plan == null) return false;
        int dx = waterX - x;
        int dz = waterZ - z;
        for (var dock : plan.annexes()) {
            if (dock.kind() != CityPlots.AnnexKind.DOCK || dock.minX() + dock.size() / 2 != x
                    || dock.minZ() + dock.size() / 2 != z) continue;
            int y = dock.floorY();
            for (int step = 0; step <= 6; step++) {
                int px = x + dx * step;
                int pz = z + dz * step;
                var planned = plan.at(px, y, pz);
                var chunk = level.getChunkSource().getChunkNow(px >> 4, pz >> 4);
                if (planned == null || chunk == null) break;
                var placed = chunk.getBlockState(new BlockPos(px, y, pz));
                if (step >= 4 && planned.is(Blocks.OAK_SLAB) && placed.is(Blocks.OAK_SLAB)) return true;
                if (!planned.is(Blocks.OAK_PLANKS) || !placed.is(Blocks.OAK_PLANKS)) break;
            }
        }
        return false;
    }
}
