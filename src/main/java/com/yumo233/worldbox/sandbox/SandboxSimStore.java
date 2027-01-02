package com.yumo233.worldbox.sandbox;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;

import com.yumo233.worldbox.WorldBoxMod;

import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.SimStore;

/**
 * {@link SimStore} 的 sandbox 侧实现（ADR 0027 第 2 节 sandbox 行）。
 *
 * <p>端口只认「一份字节」，存档的数据结构与编解码全在这一侧：读出来先
 * {@code SimStateRecord#encode()} 成字节，写回去先 {@code SimStateRecord#decode(byte[])}
 * 成记录再交给 {@link SimSavedData}。sim 因此不必认得存档长什么样。</p>
 */
public final class SandboxSimStore implements SimStore {

    private final MinecraftServer server;

    public SandboxSimStore(MinecraftServer server) {
        this.server = server;
    }

    @Override
    public byte[] load() {
        SimStateRecord state = SimSavedData.get(this.server).state();
        return state == null ? null : state.encode();
    }

    @Override
    public void save(byte[] data) {
        if (data == null) {
            clear();
            return;
        }
        SimSavedData.get(this.server).setState(SimStateRecord.decode(data));
        // Item 433 S7：同一次落盘再写一份带 CRC 的原子副本；主存档读不出来时靠它回滚。
        try {
            AtomicSave.write(SimSaveRecovery.mirrorFile(this.server.getWorldPath(LevelResource.ROOT)), data);
        } catch (IOException | RuntimeException e) {
            WorldBoxMod.LOGGER.warn("[worldbox] 模拟状态原子副本未更新，主存档已标记待保存", e);
        }
    }

    @Override
    public boolean hasState() {
        return SimSavedData.get(this.server).hasState();
    }

    @Override
    public boolean hasUnreadableState() {
        SimSavedData data = SimSavedData.get(server);
        return data.corrupt() && !data.hasState();
    }

    @Override
    public void clear() {
        SimSavedData.get(this.server).clear();
        deleteMirror();
    }

    /** 清档时把原子副本也删掉，免得下一次读档把旧局当「可回滚的上一份好档」翻出来。 */
    private void deleteMirror() {
        try {
            Path mirror = SimSaveRecovery.mirrorFile(this.server.getWorldPath(LevelResource.ROOT));
            Files.deleteIfExists(mirror);
            Files.deleteIfExists(AtomicSave.backupOf(mirror));
        } catch (IOException | RuntimeException e) {
            WorldBoxMod.LOGGER.warn("[worldbox] 删除模拟状态原子副本失败", e);
        }
    }
}
