package com.yumo233.worldbox.gametest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SimSaveRecovery;
import com.yumo233.worldbox.sandbox.SimSavedData;

/**
 * 坏档救援的端到端门禁：真服务端、真世界目录、真存档文件。
 *
 * <p>单测 {@code SimSaveRecoveryTest} 只钉住「复制 + 文案」这一层；这里补的是接进真世界之后还成立：
 * {@link SimSavedData#salvage} 自己算出来的路径确实是 {@code <world>/data/worldbox_sim.dat}，
 * 备份真的落在同一个 data 目录里，且原档没被动过。</p>
 *
 * <p><b>为什么不上「重启服务器后自动备份」</b>：GameTest 起不到第二次服务器（一台服务器只读一次档），
 * 所以这里用「往真档位写垃圾 → 调同一条救援入口」走完同一条代码路径。加载期那次调用由
 * {@link SimSavedData#get} 触发，同一份实现，不写第二遍。</p>
 *
 * <p>这两条用例都会动 data 目录，各自独占 batch，免得并行互踩。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class SimSaveRecoveryGameTest {

    /** 解不出来的字节（版本号故意写成离谱值）。 */
    private static final byte[] JUNK = {'w', 'o', 'r', 'l', 'd', 'b', 'o', 'x', 0, 0, 0, 99};

    /** W1：真世界目录里的坏档被备份到同目录，原档原样还在。 */
    @GameTest(template = "empty", timeoutTicks = 200, batch = "sim_save_recovery_backup")
    public static void backupLandsBesideTheRealSave(GameTestHelper helper) throws IOException {
        MinecraftServer server = helper.getLevel().getServer();
        Path file = SimSaveRecovery.dataFile(server.getWorldPath(LevelResource.ROOT));
        Files.createDirectories(file.getParent());
        // 记下原档内容，测完还原；同时记下开跑前已有的备份，测完只删这次新建的那个，不碰别人的东西。
        byte[] original = Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
        List<String> preExistingBackupNames;
        try (var listing = Files.list(file.getParent())) {
            preExistingBackupNames = listing
                    .filter(p -> p.getFileName().toString().startsWith(
                            SimSaveRecovery.DATA_FILE_NAME + SimSaveRecovery.BAD_INFIX))
                    .map(p -> p.getFileName().toString())
                    .toList();
        }
        Files.write(file, JUNK);

        String notice = SimSavedData.salvage(server);

        Path backup;
        try (var listing = Files.list(file.getParent())) {
            backup = listing
                    .filter(p -> p.getFileName().toString().startsWith(
                            SimSaveRecovery.DATA_FILE_NAME + SimSaveRecovery.BAD_INFIX))
                    // 只认本次新建的那一条：data 目录里可能躺着别的用例（Item 433 坏档救援）留下的旧备份，
                    // 直接 findFirst() 会抓到旧备份，断言偶发红。详见 Item 441。
                    .filter(p -> !preExistingBackupNames.contains(p.getFileName().toString()))
                    .findFirst()
                    .orElse(null);
        }
        if (backup == null) {
            throw new AssertionError("data 目录里必须出现 worldbox_sim.dat.bad-* 备份，实际提示：" + notice);
        }
        if (!Arrays.equals(JUNK, Files.readAllBytes(backup))) {
            throw new AssertionError("备份必须是原档的逐字节副本：" + backup);
        }
        if (!notice.contains(backup.getFileName().toString())) {
            throw new AssertionError("提示里必须写出备份文件名，实际：" + notice);
        }
        if (!Arrays.equals(JUNK, Files.readAllBytes(file))) {
            throw new AssertionError("原档不许被改名 / 删除 / 改写：" + file);
        }

        // 还原：本条用例的目的是验证救援这条路径，世界档位必须回到进来时的样子。
        if (original == null) {
            Files.deleteIfExists(file);
        } else {
            Files.write(file, original);
        }
        if (Files.exists(file)) {
            try (var listing = Files.list(file.getParent())) {
                for (Path p : listing
                        .filter(q -> q.getFileName().toString().startsWith(
                                SimSaveRecovery.DATA_FILE_NAME + SimSaveRecovery.BAD_INFIX))
                        .toList()) {
                    if (!preExistingBackupNames.contains(p.getFileName().toString())) {
                        Files.deleteIfExists(p);
                    }
                }
            }
        }
        helper.succeed();
    }

    /** W2：解析失败就是「没有内存档」，且解垃圾字节不抛异常。 */
    @GameTest(template = "empty", timeoutTicks = 200, batch = "sim_save_recovery_decode")
    public static void junkBytesDecodeToNothing(GameTestHelper helper) {
        if (SimSavedData.decodeOrNull(JUNK) != null) {
            throw new AssertionError("垃圾字节必须解成 null（当没有存档）");
        }
        if (SimSavedData.decodeOrNull(new byte[0]) != null) {
            throw new AssertionError("空字节同样当没有存档");
        }
        helper.succeed();
    }
}
