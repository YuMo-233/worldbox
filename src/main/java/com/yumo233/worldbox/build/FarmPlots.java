package com.yumo233.worldbox.build;

import com.yumo233.worldbox.sim.CivicBook;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;

/** 只保存自治扩田的选址。基础田随城区重新规划，旧田仍须经规划器复核。 */
final class FarmPlots {
    private FarmPlots() {}

    static long[] encode(List<CityLayout.FarmSlot> fields) {
        var plots = fields.stream().filter(f -> f.index() < 0).toList();
        long[] data = new long[plots.size() * 3];
        int cursor = 0;
        for (var field : plots) {
            data[cursor++] = field.index();
            data[cursor++] = BlockPos.asLong(field.minX(), field.cropY(), field.minZ());
            data[cursor++] = field.waterSource().asLong();
        }
        return data;
    }

    static List<CityLayout.FarmSlot> decode(long[] data) {
        if (data.length % 3 != 0 || data.length > CivicBook.MAX_EXTRA_FIELDS * 3) return List.of();
        var fields = new ArrayList<CityLayout.FarmSlot>();
        for (int i = 0; i < data.length; i += 3) {
            if (data[i] >= 0 || data[i] < -CivicBook.MAX_EXTRA_FIELDS) return List.of();
            var corner = BlockPos.of(data[i + 1]);
            fields.add(new CityLayout.FarmSlot((int) data[i], corner.getX(), corner.getZ(), 13, 7,
                    corner.getY(), BlockPos.of(data[i + 2])));
        }
        return List.copyOf(fields);
    }
}
