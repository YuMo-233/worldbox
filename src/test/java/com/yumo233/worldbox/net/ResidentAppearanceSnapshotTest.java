package com.yumo233.worldbox.net;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Arrays;
import java.util.List;

import com.yumo233.worldbox.sim.ResidentAppearance;
import com.yumo233.worldbox.sim.ResidentAppearance.HairColor;
import com.yumo233.worldbox.sim.ResidentAppearance.HairStyle;
import com.yumo233.worldbox.sim.ResidentJob;
import org.junit.jupiter.api.Test;

class ResidentAppearanceSnapshotTest {
    @Test
    void optionalAppearanceTablePreservesOldSnapshotAndTracksInheritableTraits() {
        int id = 37;
        var founder = ResidentAppearance.founder(id);
        var inherited = ResidentAppearance.of(HairStyle.LONG, HairColor.COPPER);
        if (founder == inherited) inherited = ResidentAppearance.of(HairStyle.SWEPT, HairColor.COPPER);
        var first = new SimSnapshot.ResidentInfo(id, 1, (byte) 0, 3f, 4f, ResidentJob.CHILD);
        var second = new SimSnapshot.ResidentInfo(4, 1, (byte) 0, 5f, 6f, ResidentJob.FARMER);
        var changed = new SimSnapshot.ResidentInfo(id, 1, (byte) 0, 3f, 4f, ResidentJob.CHILD, inherited);
        var stock = new SimSnapshot.CityStock(2, 3, 5, 0, 1);
        var base = new SimSnapshot(7L, 1, 512, 10L, SimSnapshot.SELECT_CITY, 1, true, true, true, true,
                List.of(), List.of(new SimSnapshot.CityInfo(1, 2, "河谷镇", 3, 4, 5, 6, 7, 8, 9, 1, 0, 0)),
                List.of()).withSelectedCityStock(stock);
        var wildlife = List.of(new SimSnapshot.CreatureInfo(true, 23f, 32f));
        var previous = base.withSamplesAndCountdown(List.of(first, second), wildlife, 10L);
        var current = base.withSamplesAndCountdown(List.of(changed, second), wildlife, 10L);

        byte[] oldLayout = previous.encode();
        var decodedOld = SimSnapshot.decode(oldLayout);
        assertSame(founder, decodedOld.residents().getFirst().appearance());
        assertArrayEquals(oldLayout, decodedOld.encode());
        assertNotEquals(previous.signature(), current.signature());

        byte[] encoded = current.encode();
        var decoded = SimSnapshot.decode(encoded);
        assertEquals(current.residents(), decoded.residents());
        assertEquals(wildlife, decoded.creatures());
        assertEquals(stock, decoded.selectedCityStock(1));
        assertArrayEquals(encoded, decoded.encode());
        assertThrows(IllegalArgumentException.class, () -> SimSnapshot.decode(Arrays.copyOf(encoded, encoded.length - 1)));

        encoded[encoded.length - 2] = (byte) 255;
        assertSame(founder, SimSnapshot.decode(encoded).residents().getFirst().appearance());
    }
}
