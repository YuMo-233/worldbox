package com.yumo233.worldbox.net;

import com.yumo233.worldbox.game.GameState;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class GameMemoryTest {
    @Test void identitySurvivesSaveAndSync() {
        GameState first = new GameState();
        assertNotEquals(first.memoryId(), new GameState().memoryId());
        var tag = first.save(new CompoundTag());
        var loaded = GameState.load(tag);
        assertEquals(first.memoryId(), loaded.memoryId());
        tag.remove("memoryId");
        var wrapper = new CompoundTag();
        wrapper.put("state", tag);
        var legacy = com.yumo233.worldbox.game.GameSavedData.load(wrapper, null);
        assertTrue(legacy.isDirty());
        var migrated = legacy.state();
        assertNotEquals(first.memoryId(), migrated.memoryId());
        assertEquals(migrated.memoryId(), GameState.load(migrated.save(new CompoundTag())).memoryId());
        var payload = new GameUiStatePayload(2, 4, 1, 1, 1, 1, 1, false, true, false,
                List.of(), List.of(), "", first.memoryId());
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            GameUiStatePayload.STREAM_CODEC.encode(buf, payload);
            assertEquals(payload, GameUiStatePayload.STREAM_CODEC.decode(buf));
            assertEquals(0, buf.readableBytes());
        } finally { buf.release(); }
    }
}
