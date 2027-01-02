package com.yumo233.worldbox.build;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import org.junit.jupiter.api.Test;

class CityBuildSavedDataTest {
    @Test
    void loadsOldCityWithoutPopulationOrExpansionTags() throws ReflectiveOperationException {
        var city = cityTag(7);
        long position = BlockPos.asLong(50, 71, 80);
        city.putLongArray("p", new long[] {position});
        city.putIntArray("o", new int[] {9});

        var snapshot = load(cities(city)).cities().iterator().next();

        assertEquals(7, snapshot.cityId());
        assertArrayEquals(new long[] {position}, snapshot.positions());
        assertArrayEquals(new int[] {9}, snapshot.originals());
        assertArrayEquals(new int[0], snapshot.placed());
        assertEquals(-1, snapshot.wood());
        assertEquals(-1, snapshot.stone());
        assertEquals(Long.MIN_VALUE, snapshot.collectionDay());
        assertEquals(0, snapshot.settledPopulation());
        assertEquals(List.of(), FarmPlots.decode(snapshot.plots()));
    }

    @Test
    void restoresSettledPopulationAndExpansionPlotsFromSavedCity() throws ReflectiveOperationException {
        var farm = new CityLayout.FarmSlot(-1, 91, 102, 13, 7, 77, new BlockPos(97, 65, 96));
        var data = new CityBuildSavedData();
        data.put(new CityBuildSavedData.CitySnapshot(7, 50, 80, 0, new int[] {71},
                new long[0], new int[0], new int[0], 12, 8, 4L, 1, 0, 24,
                FarmPlots.encode(List.of(farm)), new long[] { BlockPos.asLong(50, 73, 81) }));

        var snapshot = load(data.save(new CompoundTag(), null)).cities().iterator().next();

        assertEquals(24, snapshot.settledPopulation());
        org.junit.jupiter.api.Assertions.assertArrayEquals(new long[] { BlockPos.asLong(50, 73, 81) }, snapshot.paidHomes());
        assertEquals(List.of(farm), FarmPlots.decode(snapshot.plots()));
    }

    @Test
    void treatsNegativePopulationAndMalformedPlotDataAsAbsent() throws ReflectiveOperationException {
        var city = cityTag(7);
        city.putInt("settledPopulation", -24);
        city.putLongArray("plots", new long[] {-1, BlockPos.asLong(91, 77, 102)});

        var snapshot = load(cities(city)).cities().iterator().next();

        assertEquals(0, snapshot.settledPopulation());
        assertEquals(List.of(), FarmPlots.decode(snapshot.plots()));
    }

    @Test
    void skipsCitiesWithInvalidTerrainOrLedgerWhilePreservingTheNextCity() throws ReflectiveOperationException {
        var negativeHalf = cityTag(1);
        negativeHalf.putInt("half", -1);
        var overflowingHalf = cityTag(2);
        overflowingHalf.putInt("half", Integer.MAX_VALUE);
        var undersizedGrid = cityTag(3);
        undersizedGrid.putInt("half", 1);
        var unpairedPosition = cityTag(4);
        unpairedPosition.putLongArray("p", new long[] {BlockPos.asLong(50, 71, 80)});
        var valid = cityTag(5);
        valid.putInt("half", 1);
        valid.putIntArray("h", new int[] {70, 71, 72, 70, 71, 72, 70, 71, 72});

        var restored = load(cities(negativeHalf, overflowingHalf, undersizedGrid, unpairedPosition, valid));

        assertEquals(List.of(5), restored.cities().stream().map(CityBuildSavedData.CitySnapshot::cityId).toList());
    }

    private static CompoundTag cityTag(int id) {
        var city = new CompoundTag();
        city.putInt("id", id);
        city.putInt("ox", 50);
        city.putInt("oz", 80);
        city.putInt("half", 0);
        city.putIntArray("h", new int[] {71});
        return city;
    }

    private static CompoundTag cities(CompoundTag... entries) {
        var list = new ListTag();
        list.addAll(List.of(entries));
        var tag = new CompoundTag();
        tag.put("cities", list);
        return tag;
    }

    private static CityBuildSavedData load(CompoundTag tag) throws ReflectiveOperationException {
        // SavedData 的工厂也调用这个私有入口。
        var method = CityBuildSavedData.class.getDeclaredMethod("load", CompoundTag.class, HolderLookup.Provider.class);
        method.setAccessible(true);
        return (CityBuildSavedData) method.invoke(null, tag, null);
    }
}
