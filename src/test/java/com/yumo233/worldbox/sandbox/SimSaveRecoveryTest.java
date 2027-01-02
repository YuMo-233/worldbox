package com.yumo233.worldbox.sandbox;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * 坏档救援的纯逻辑单测（{@link SimSaveRecovery} 不引用 {@code net.minecraft}，所以能在单测源集里跑）。
 *
 * <p>钉死两件事，它们是这次修复的全部内容：</p>
 * <ol>
 *   <li><b>坏档必须留底</b>：解析失败之后，盘上那份原始字节得在 {@code worldbox_sim.dat.bad-<时间戳>}
 *       里原样躺着，且原档本身一个字节都不许动（改名 / 删除都算违规——玩家可能还想抢救）。</li>
 *   <li><b>不许静默</b>：给操作者的话里必须同时出现「损坏」「备份」「新建世界」，
 *       不能只记一句『已丢弃』就接着开新局。</li>
 * </ol>
 * <p>端到端（真存档文件 + 真 server 路径）由 {@code SimSaveRecoveryGameTest} 补。</p>
 */
class SimSaveRecoveryTest {

    /** 一份看起来像存档、其实解不出来的字节（版本号故意写成离谱值）。 */
    private static final byte[] JUNK = {'w', 'o', 'r', 'l', 'd', 'b', 'o', 'x', 0, 0, 0, 99};

    private static Path writeJunk(Path worldRoot) throws IOException {
        Path file = SimSaveRecovery.dataFile(worldRoot);
        Files.createDirectories(file.getParent());
        Files.write(file, JUNK);
        return file;
    }

    /** W1：救援之后备份存在、内容等于原档、原档还在原位且没被改过。 */
    @Test
    void recoverKeepsTheBrokenFileAndCopiesIt(@TempDir Path worldRoot) throws IOException {
        Path original = writeJunk(worldRoot);

        SimSaveRecovery.Recovery recovery = SimSaveRecovery.recover(original, "20260101-000000");

        assertTrue(recovery.copied(), "坏档必须被复制留底，实际：" + recovery.detail());
        Path backup = recovery.backup();
        assertNotNull(backup);
        assertEquals("worldbox_sim.dat.bad-20260101-000000", backup.getFileName().toString());
        assertEquals(original.toAbsolutePath().getParent(), backup.toAbsolutePath().getParent(),
                "备份必须和原档同目录（玩家要能一眼找到）");
        assertArrayEquals(JUNK, Files.readAllBytes(backup), "备份内容必须和原档逐字节相同");
        assertTrue(Files.isRegularFile(original), "原档不许被改名或删除");
        assertArrayEquals(JUNK, Files.readAllBytes(original), "原档内容不许被改动");
    }

    @Test
    void distinguishesFreshWorldFromUnreadableSaveOrMirror(@TempDir Path worldRoot) throws IOException {
        assertFalse(SimSaveRecovery.hasSavedFiles(worldRoot));

        Path primary = writeJunk(worldRoot);
        assertTrue(SimSaveRecovery.hasSavedFiles(worldRoot));
        Files.delete(primary);

        Path mirror = SimSaveRecovery.mirrorFile(worldRoot);
        Files.write(mirror, JUNK);
        assertTrue(SimSaveRecovery.hasSavedFiles(worldRoot));
        Files.move(mirror, AtomicSave.backupOf(mirror));
        assertTrue(SimSaveRecovery.hasSavedFiles(worldRoot));
    }

    /** 同一秒里连续坏两次也不许覆盖既有备份。 */
    @Test
    void secondRecoveryInTheSameSecondDoesNotOverwriteTheFirst(@TempDir Path worldRoot)
            throws IOException {
        Path original = writeJunk(worldRoot);
        Path first = SimSaveRecovery.recover(original, "20260101-000000").backup();
        Path second = SimSaveRecovery.recover(original, "20260101-000000").backup();

        assertNotNull(first);
        assertNotNull(second);
        assertFalse(first.equals(second), "第二份备份不许写回同一个文件名");
        assertTrue(Files.isRegularFile(first) && Files.isRegularFile(second));
    }

    /** 原档压根不在盘上：不抛异常，明确报告没备份成。 */
    @Test
    void missingFileIsReportedNotThrown(@TempDir Path worldRoot) {
        SimSaveRecovery.Recovery recovery =
                SimSaveRecovery.recover(SimSaveRecovery.dataFile(worldRoot), "20260101-000000");

        assertFalse(recovery.copied());
        assertTrue(recovery.notice().contains("备份失败"), "没备份成就要直说，别假装成功");
    }

    /** W2：提示要解释读取失败、备份位置和原档处理结果。 */
    @Test
    void noticeSaysWhatHappenedWhereItWentAndWhatHappensNext(@TempDir Path worldRoot)
            throws IOException {
        Path original = writeJunk(worldRoot);
        SimSaveRecovery.Recovery recovery = SimSaveRecovery.recover(original, "20260101-000000");
        String notice = recovery.notice();

        assertTrue(notice.contains("损坏"), "要说明档案损坏，实际：" + notice);
        assertTrue(notice.contains("备份"), "要说明已经备份，实际：" + notice);
        assertTrue(notice.contains(recovery.backup().getFileName().toString()),
                "要给出备份文件名，玩家才找得回来，实际：" + notice);
        assertTrue(notice.contains("保留原档"), "要说明原档仍在原位，实际：" + notice);
    }

    /** 时间戳是 UTC 的 yyyyMMdd-HHmmss（文件名里不许出现冒号等 Windows 非法字符）。 */
    @Test
    void stampIsFilenameSafe() {
        String stamp = SimSaveRecovery.stamp(0L);
        assertEquals("19700101-000000", stamp);
        for (char c : stamp.toCharArray()) {
            assertTrue(Character.isDigit(c) || c == '-', "文件名只能有数字和短横线，实际：" + stamp);
        }
    }

    /** 救援只在 data/ 目录里留东西，不往世界根目录乱丢。 */
    @Test
    void recoveryOnlyLeavesFilesBesideTheSave(@TempDir Path worldRoot) throws IOException {
        Path original = writeJunk(worldRoot);
        SimSaveRecovery.recover(original, "20260101-000000");

        try (Stream<Path> inData = Files.list(worldRoot.resolve("data"))) {
            List<String> names = inData.map(p -> p.getFileName().toString()).sorted().toList();
            assertEquals(List.of("worldbox_sim.dat", "worldbox_sim.dat.bad-20260101-000000"), names);
        }
        try (Stream<Path> inRoot = Files.list(worldRoot)) {
            assertEquals(List.of("data"), inRoot.map(p -> p.getFileName().toString()).toList());
        }
    }
}
