package com.yumo233.worldbox.net;

import java.io.IOException;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufInputStream;
import io.netty.buffer.ByteBufOutputStream;
import io.netty.buffer.Unpooled;
import net.minecraft.network.codec.StreamCodec;

/**
 * v11 快照的 {@link StreamCodec} 适配层：把 {@link ByteBuf} 接到 {@link SimSnapshot} 里那份
 * 唯一的格式核心（{@code writeTo} / {@code readFrom}）上。
 *
 * <p>为什么单开一个类、不写进 {@link SimSnapshot}：单测源集只看得见 JUnit，看不见
 * {@code net.minecraft} 与 {@code io.netty}（见 build.gradle 的 test 依赖注释与
 * DiplomacyPayloadGameTest 抬头）。码元一旦挂到快照类上，所有单测在类初始化就炸。</p>
 *
 * <p>这里只有「怎么接」，没有「写什么」—— 字段顺序、版本号、校验混算全在 SimSnapshot 里那一份，
 * 不许在这边再抄一份逐字段读写。</p>
 */
public final class SimSnapshotStreamCodec {

    /** 线上格式的唯一入口。 */
    public static final StreamCodec<ByteBuf, SimSnapshot> STREAM_CODEC =
            StreamCodec.of(SimSnapshotStreamCodec::write, SimSnapshotStreamCodec::read);

    private SimSnapshotStreamCodec() {
    }

    /**
     * 把快照编成一段字节。
     *
     * <p>存在的理由：{@link SimSnapshotPayload} 按「变长长度前缀 + 裸字节」的线格式发包（长度前缀
     * 让收包侧先判大小再解，坏包能就地丢掉而不是把连接踢了），所以发送前要先拿到一段字节；
     * 这段字节必须由码元产出，不能再走另一份手写实现。</p>
     */
    public static byte[] toBytes(SimSnapshot snapshot) {
        ByteBuf buf = Unpooled.buffer(256 + snapshot.cities().size() * 40);
        try {
            STREAM_CODEC.encode(buf, snapshot);
            int length = buf.writerIndex();
            if (length > SimSnapshot.MAX_BYTES) {
                throw new IllegalStateException("worldbox 快照过大: " + length + " 字节");
            }
            byte[] data = new byte[length];
            buf.getBytes(0, data);
            return data;
        } finally {
            buf.release();
        }
    }

    /** {@link #toBytes} 的逆：解包失败抛 {@link IllegalArgumentException}，调用方决定是踢包还是踢人。 */
    public static SimSnapshot fromBytes(byte[] data) {
        ByteBuf buf = Unpooled.wrappedBuffer(data);
        try {
            return STREAM_CODEC.decode(buf);
        } finally {
            buf.release();
        }
    }

    private static void write(ByteBuf buf, SimSnapshot snapshot) {
        try {
            snapshot.writeTo(new ByteBufOutputStream(buf));
        } catch (IOException e) {
            throw new IllegalStateException("worldbox 快照编码失败", e);
        }
    }

    private static SimSnapshot read(ByteBuf buf) {
        try {
            return SimSnapshot.readFrom(new ByteBufInputStream(buf));
        } catch (IOException e) {
            throw new IllegalArgumentException("worldbox 快照被截断", e);
        } catch (IndexOutOfBoundsException e) {
            // ByteBuf 读越界是 IndexOutOfBoundsException，对外统一成「被截断」，和 byte[] 那条路一致
            throw new IllegalArgumentException("worldbox 快照被截断", e);
        }
    }
}
