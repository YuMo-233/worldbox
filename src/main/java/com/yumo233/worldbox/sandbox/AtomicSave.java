package com.yumo233.worldbox.sandbox;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.zip.CRC32;

/**
 * 存档文件的原子写 + 校验 + 回滚（纯 {@code java.nio}，不引用 {@code net.minecraft}，单测能直接跑）。
 *
 * ‹h2>为什么需要它‹/h2>‹p>原版存档走 {@code DimensionDataStorage} 的非原子写（直接截断再写），
 * 崩在写入中途就可能留下半个文件；{@code SimSaveRecovery} 只解决「读不出来就备份 + 提示」，
 * 没解决「读不出来时从哪份好的副本恢复」。这里把两者补齐：每次落盘同时保留上一份完好副本，
 * 主档读不出（字节被截断 / CRC 对不上）就自动回滚到上一份，并如实告诉调用方「回滚过」。‹/p>
 *
 * ‹h2>文件格式‹/h2>‹p>{@code int 魔数 | int 载荷长度 | long CRC32 | 载荷字节}。魔数防「整份换成别的东西」，
 * CRC 防「写了一半」。‹/p>
 */
public final class AtomicSave {

    /** 文件头魔数 {@code WBX1}。 */
    private static final int MAGIC = 0x5742_5831;
    private static final int HEADER_BYTES = 16;

    /** 读取结果。{@code rolledBack} 为 {@code true} 表示主档校验不过，用的是上一份好档。 */
    public record Read(byte[] data, boolean rolledBack) {
    }

    private AtomicSave() {
    }

    /** {@code ‹目标文件>.bak}，存上一份写成功的内容。 */
    public static Path backupOf(Path target) {
        Path absolute = target.toAbsolutePath();
        return absolute.resolveSibling(absolute.getFileName().toString() + BACKUP_SUFFIX);
    }

    public static final String BACKUP_SUFFIX = ".bak";

    /**
    * 原子写：先写 {@code .tmp} 并强制刷盘，再把上一份好档挪成 {@code .bak}，
    * 最后 {@code ATOMIC_MOVE} 替换主档（文件系统不支持原子移动时退回普通移动）。
    */
    public static void write(Path target, byte[] payload) throws IOException {
        writeInternal(target, payload, true, AtomicSave::atomicReplace);
    }

    private static void atomicReplace(Path temp, Path target) throws IOException {
        Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    static void writeInternal(Path target, byte[] payload, boolean rotateBackup, Replace replace) throws IOException {
        if (payload == null) {
            throw new IOException("AtomicSave 不允许写空载荷");
        }
        Path absolute = target.toAbsolutePath();
        Files.createDirectories(absolute.getParent());
        Path temp = absolute.resolveSibling(absolute.getFileName().toString() + ".tmp");
        byte[] envelope = envelope(payload);
        try (FileChannel channel = FileChannel.open(temp,
                StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer buffer = ByteBuffer.wrap(envelope);
            while (buffer.hasRemaining()) {
                channel.write(buffer);
            }
            channel.force(true);
        }
        if (rotateBackup && Files.isRegularFile(absolute)) {
            Files.copy(absolute, backupOf(absolute), StandardCopyOption.REPLACE_EXISTING);
        }
        try {
            try {
                retryReplace(temp, absolute, replace);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, absolute, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException failure) {
            try {
                Files.deleteIfExists(temp);
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    /** 读主档，主档读不出就回滚到 {@code .bak} 并把校验通过的那份移回主档位。 */
    public static Read readChecked(Path target) throws IOException {
        Path absolute = target.toAbsolutePath();
        IOException primaryFailure = null;
        if (Files.isRegularFile(absolute)) {
            try {
                return new Read(unwrap(Files.readAllBytes(absolute)), false);
            } catch (IOException e) {
                primaryFailure = e;
            }
        } else {
            primaryFailure = new IOException("主档不在盘上：" + absolute);
        }
        Path backup = backupOf(absolute);
        if (Files.isRegularFile(backup)) {
            byte[] restored = unwrap(Files.readAllBytes(backup));
            // 把校验通过的那份移回主档位，之后主备同一份（rotateBackup=false 以免把坏主档留成 .bak）
            writeInternal(absolute, restored, false, AtomicSave::atomicReplace);
            return new Read(restored, true);
        }
        throw primaryFailure;
    }

    @FunctionalInterface
    interface Replace { void run(Path temp, Path target) throws IOException; }

    // Windows 上目标文件被短暂占用时仍坚持原子替换。只重试移动，不重复轮换备份。
    private static void retryReplace(Path temp, Path target, Replace replace) throws IOException {
        for (int attempt = 0; ; attempt++) {
            try {
                replace.run(temp, target);
                return;
            } catch (AccessDeniedException denied) {
                if (attempt >= 3) throw denied;
                try {
                    Thread.sleep(1L << attempt);
                } catch (InterruptedException stopped) {
                    Thread.currentThread().interrupt();
                    denied.addSuppressed(stopped);
                    throw denied;
                }
            }
        }
    }

    public static byte[] read(Path target) throws IOException {
        return readChecked(target).data();
    }

    private static byte[] envelope(byte[] payload) {
        byte[] out = new byte[HEADER_BYTES + payload.length];
        ByteBuffer buffer = ByteBuffer.wrap(out);
        buffer.putInt(MAGIC);
        buffer.putInt(payload.length);
        buffer.putLong(crc32(payload));
        buffer.put(payload);
        return out;
    }

    private static byte[] unwrap(byte[] file) throws IOException {
        if (file.length < HEADER_BYTES) {
            throw new IOException("文件头不完整（" + file.length + " 字节），写了一半");
        }
        ByteBuffer buffer = ByteBuffer.wrap(file);
        int magic = buffer.getInt();
        int length = buffer.getInt();
        long crc = buffer.getLong();
        if (magic != MAGIC) {
            throw new IOException("文件头魔数不对（0x" + Integer.toHexString(magic) + "），不是本模组写的");
        }
        if (length < 0 || length != file.length - HEADER_BYTES) {
            throw new IOException("长度字段和文件实际大小对不上（声明 " + length + "，实际 "
                    + (file.length - HEADER_BYTES) + "）");
        }
        byte[] payload = new byte[length];
        buffer.get(payload);
        if (crc32(payload) != crc) {
            throw new IOException("CRC 校验不过（" + crc + " vs " + crc32(payload) + "），内容被改过或写坏了");
        }
        return payload;
    }

    private static long crc32(byte[] data) {
        CRC32 crc = new CRC32();
        crc.update(data);
        return crc.getValue();
    }
}
