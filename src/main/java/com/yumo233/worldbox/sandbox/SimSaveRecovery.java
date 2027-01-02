package com.yumo233.worldbox.sandbox;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * 坏档救援：把读不出来的模拟存档原样留一份，再给操作者一句人话。
 *
 * <h2>为什么要有这一层</h2>
 * <p>模拟存档读取失败时，留一份原样副本，便于后续找回进度。</p>
 *
 * <p>所以这里只做两件事，且都在<b>覆盖之前</b>做完：</p>
 * <ol>
 *   <li>把 {@code data/worldbox_sim.dat} <b>复制</b>成同目录的 {@code worldbox_sim.dat.bad-<时间戳>}
 *       （只复制，绝不改名、绝不写、绝不删原档：万一后面还想抢救，原档必须还在原来的位置）；</li>
 *   <li>拼一句中文提示，交回给调用方去发（日志 + 在线广播 / 下次登录补发）。</li>
 * </ol>
 *
 * <p>这一层不引用任何 {@code net.minecraft} 类型，所以能被 JUnit 直接跑（测试源集看不到 MC）。</p>
 */
public final class SimSaveRecovery {

    /** 存档文件名（和 {@link SimSavedData#NAME} 一致，这里再抄一份是为了不反向依赖存档类）。 */
    public static final String DATA_FILE_NAME = "worldbox_sim.dat";

    /** 备份文件名的中间段：{@code worldbox_sim.dat.bad-20260101-120000}。 */
    public static final String BAD_INFIX = ".bad-";

    /** 原子副本文件名（Item 433 S7）：每次落盘都会写一份 CRC 校验过的 {@code worldbox_sim.state}。 */
    public static final String MIRROR_FILE_NAME = "worldbox_sim.state";

    private static final DateTimeFormatter STAMP =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC);

    private SimSaveRecovery() {
    }

    /** 一次救援的结果。{@code backup} 为 null 表示没能备份（原档不存在 / 复制失败），原因在 {@code detail}。 */
    public record Recovery(boolean copied, Path backup, String detail, String notice) {
    }

    /** 世界根目录下的存档文件：{@code <world>/data/worldbox_sim.dat}。 */
    public static Path dataFile(Path worldRoot) {
        return worldRoot.resolve("data").resolve(DATA_FILE_NAME);
    }

    /** 世界根目录下的原子副本：{@code <world>/data/worldbox_sim.state}。 */
    public static Path mirrorFile(Path worldRoot) {
        return worldRoot.resolve("data").resolve(MIRROR_FILE_NAME);
    }

    static boolean hasSavedFiles(Path worldRoot) {
        Path mirror = mirrorFile(worldRoot);
        return !isMissing(dataFile(worldRoot)) || !isMissing(mirror) || !isMissing(AtomicSave.backupOf(mirror));
    }

    static boolean isMissing(Path file) {
        return Files.notExists(file, LinkOption.NOFOLLOW_LINKS);
    }

    /** UTC 时间戳 {@code yyyyMMdd-HHmmss}；同一秒内重复救援由 {@link #uniqueBackup} 兜。 */
    public static String stamp(long epochMillis) {
        return STAMP.format(Instant.ofEpochMilli(epochMillis));
    }

    /**
     * 救援：备份坏档并给出提示。原档读不到（不存在）也算一种结果，不抛异常。
     *
     * @param source 盘上的存档文件
     * @param stamp  备份名里的时间戳（{@link #stamp(long)}）
     */
    public static Recovery recover(Path source, String stamp) {
        if (source == null) {
            return new Recovery(false, null, "没有拿到存档路径", notice(false, null, null));
        }
        if (!Files.isRegularFile(source)) {
            return new Recovery(false, null, "原档不在盘上：" + source, notice(false, null, null));
        }
        try {
            Path backup = uniqueBackup(source, stamp);
            Files.copy(source, backup, StandardCopyOption.COPY_ATTRIBUTES);
            return new Recovery(true, backup, "已备份", notice(true, backup, null));
        } catch (Exception e) {
            return new Recovery(false, null, String.valueOf(e), notice(false, null, e));
        }
    }

    /** {@code <原文件名>.bad-<stamp>}；同一秒撞名就往后加 {@code -2}、{@code -3}，绝不覆盖既有备份。 */
    public static Path uniqueBackup(Path source, String stamp) {
        Path dir = source.toAbsolutePath().getParent();
        String leaf = source.getFileName().toString();
        Path candidate = dir.resolve(leaf + BAD_INFIX + stamp);
        int n = 2;
        while (Files.exists(candidate)) {
            candidate = dir.resolve(leaf + BAD_INFIX + stamp + "-" + n);
            n++;
        }
        return candidate;
    }

    /**
     * 说明读取失败、备份位置和原档处理结果。
     *
     * <p>备份没成功时不许假装成功——要明确说备份失败并让人自己去拷，否则等于把唯一的线索也弄丢。
     */
    public static String notice(boolean copied, Path backup, Exception failure) {
        String head = "[worldbox] 模拟存档损坏，读不出来";
        String tail = "保留原档";
        if (copied && backup != null) {
            return head + "；旧档已备份到 data/" + backup.getFileName() + "；" + tail + "。";
        }
        String reason = failure == null ? "" : "（" + failure.getMessage() + "）";
        return head + "；但备份失败" + reason + "，请立刻手动复制 data/" + DATA_FILE_NAME
                + " 留底；" + tail + "。";
    }
}
