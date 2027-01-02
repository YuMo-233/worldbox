package com.yumo233.worldbox.sandbox;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 存档原子写的纯逻辑单测（{@link AtomicSave} 不引用 {@code net.minecraft}，能在单测源集里跑）。
 *
 * <p>钉死四件事：写下去能原样读回；每写一次都留一份上一份好档；主档被截断 / 被改坏时自动回滚；
 * 主备都不可用时如实抛错，不许假装读成功。</p>
 */
class AtomicSaveTest {

    private static final byte[] ONE = {'w', 'o', 'r', 'l', 'd', 'b', 'o', 'x', 1};
    private static final byte[] TWO = {'w', 'o', 'r', 'l', 'd', 'b', 'o', 'x', 2, 2};

    @Test
    void transientDenialRetriesOnlyTheMove(@TempDir Path dir) throws IOException {
        int[] calls = {0};
        Path file = dir.resolve("worldbox_sim.state");
        AtomicSave.write(file, ONE);
        AtomicSave.writeInternal(file, TWO, true, (temp, target) -> {
            if (++calls[0] < 3) throw new AccessDeniedException("busy");
            Files.move(temp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        });
        assertEquals(3, calls[0]);
        assertArrayEquals(TWO, AtomicSave.read(file));
        assertArrayEquals(ONE, AtomicSave.read(AtomicSave.backupOf(file)));
    }

    @Test
    void persistentDenialLeavesPreviousCopyReadable(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("worldbox_sim.state");
        AtomicSave.write(file, ONE);
        int[] calls = {0};
        assertThrows(AccessDeniedException.class, () -> AtomicSave.writeInternal(file, TWO, true, (temp, target) -> {
            calls[0]++;
            throw new AccessDeniedException(file.toString());
        }));
        assertEquals(4, calls[0]);
        assertFalse(Files.exists(dir.resolve("worldbox_sim.state.tmp")));
        assertArrayEquals(ONE, AtomicSave.read(file));
    }

    @Test
    void writeThenReadGivesTheSameBytes(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("data").resolve("worldbox_sim.state");
        AtomicSave.write(file, ONE);

        AtomicSave.Read read = AtomicSave.readChecked(file);
        assertArrayEquals(ONE, read.data());
        assertFalse(read.rolledBack(), "主档好好的时候不该回滚");
        assertTrue(Files.isRegularFile(file), "主档必须落在给定路径上");
    }

    @Test
    void everyWriteKeepsThePreviousGoodCopy(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("worldbox_sim.state");
        AtomicSave.write(file, ONE);
        AtomicSave.write(file, TWO);

        Path backup = AtomicSave.backupOf(file);
        assertTrue(Files.isRegularFile(backup), "第二次写之后应留一份 .bak");
        byte[] backed = AtomicSave.read(backup);
        assertArrayEquals(ONE, backed, "备份必须是上一份写成功的内容");
        assertArrayEquals(TWO, AtomicSave.read(file));
    }

    @Test
    void truncatedPrimaryRollsBackToTheLastGoodCopy(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("worldbox_sim.state");
        AtomicSave.write(file, ONE);
        AtomicSave.write(file, TWO);
        byte[] whole = Files.readAllBytes(file);
        // 模拟「写到一半被断电」：主档只剩前 8 个字节
        Files.write(file, Arrays.copyOf(whole, 8));

        AtomicSave.Read read = AtomicSave.readChecked(file);
        assertTrue(read.rolledBack(), "主档写了一半就必须走回滚");
        assertArrayEquals(ONE, read.data(), "回滚拿到的是上一份好档");
        // 回滚后主档被修好，再读一次不再回滚
        AtomicSave.Read again = AtomicSave.readChecked(file);
        assertFalse(again.rolledBack());
        assertArrayEquals(ONE, again.data());
    }

    @Test
    void crcMismatchIsDetected(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("worldbox_sim.state");
        AtomicSave.write(file, ONE);
        AtomicSave.write(file, TWO);
        byte[] tampered = Files.readAllBytes(file);
        tampered[tampered.length - 1] ^= 0x7F;
        Files.write(file, tampered);

        AtomicSave.Read read = AtomicSave.readChecked(file);
        assertTrue(read.rolledBack(), "CRC 对不上必须判成坏档");
        assertArrayEquals(ONE, read.data(), "改坏的必须是主档，回滚拿到上一份好档");
    }

    @Test
    void crcMismatchWithNoBackupIsAnHonestError(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("worldbox_sim.state");
        AtomicSave.write(file, ONE);
        byte[] tampered = Files.readAllBytes(file);
        tampered[tampered.length - 1] ^= 0x7F;
        Files.write(file, tampered);

        assertThrows(IOException.class, () -> AtomicSave.readChecked(file),
                "没有可回滚的备份时必须抛错，不能假装读到了");
    }

    @Test
    void noUsableCopyIsAnHonestError(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("worldbox_sim.state");
        assertThrows(IOException.class, () -> AtomicSave.readChecked(file), "主档不存在就该抛");

        Files.write(file, new byte[] {'j', 'u', 'n', 'k'});
        assertThrows(IOException.class, () -> AtomicSave.readChecked(file), "不是本模组写的文件不该被当成存档");
    }
}
