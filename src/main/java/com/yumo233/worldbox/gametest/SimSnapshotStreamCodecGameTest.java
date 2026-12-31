package com.yumo233.worldbox.gametest;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshotPayload;
import com.yumo233.worldbox.net.SimSnapshotStreamCodec;
import com.yumo233.worldbox.sim.ResidentJob;

/**
 * 快照 {@code StreamCodec} 的真类路径往返（G179）。
 *
 * <p>为什么放在 GameTest 而不是单测：{@code STREAM_CODEC} 是 {@code StreamCodec<ByteBuf, ...>}，
 * 跑它得看见 {@code net.minecraft} 与 {@code io.netty}，而本仓库的单测源集只有 JUnit
 * （moddev 的 unitTest 模式会跟 yumoai 撞导出包，见 build.gradle 注释）。这里借真服务端进程的
 * 类路径跑，不碰 {@code SimHost}、不开客户端。</p>
 *
 * <p>v15 金样分别经过码元和 {@code SimSnapshot.decode} 往返，并验证居民职业与
 * {@link SimSnapshotPayload} 的长度前缀。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class SimSnapshotStreamCodecGameTest {

    /** 带一个王国及幼儿的 v15 字节样例。 */
    private static final byte[] V15_BYTES = {
            0x57, 0x42, 0x53, 0x31, 0x0F,                 // MAGIC + VERSION = 15
            0x03, 0x02,                                   // day = 3, speed = 2
            (byte) 0x80, 0x08,                            // size = 1024
            (byte) 0xAC, 0x02,                            // nextTickInMillis = 300
            0x00, 0x00, 0x00,                             // 没选中、开关全关
            0x07,                                         // marchSpeed = 7
            0x01,                                         // polities = 1
            0x01,                                         // id = 1
            0x03, (byte) 0xE5, (byte) 0xB2, (byte) 0xA9,  // name = "岩"
            (byte) 0xFF, 0x11, 0x22, 0x33,                // colorArgb = 0xFF112233
            0x02, 0x03, 0x04,                             // capitalCityId / cityCount / totalTroops
            0x05, 0x68, 0x75, 0x6D, 0x61, 0x6E,          // race = "human"（空串会被构造器回填）
            0x00,                                         // playerUuid = ""
            0x00, 0x00, 0x00, 0x00,                       // 盟友空 / allianceLevel / vassalOf / allianceId
            0x00, 0x00, 0x00, 0x00,                       // cities / armies / events / stances
            0x00, 0x00, 0x01,                             // wars / alliances / residents
            0x01, 0x01, 0x10,                             // id / cityId / CHILD + CITIZEN
            0x3F, (byte) 0x80, 0x00, 0x00,                 // x = 1
            0x40, 0x00, 0x00, 0x00,                        // z = 2
            0x01, 0x01, 0x78,                             // godRecents = ["x"]
            0x00,                                         // creatures（v12：野兽位置表，空表）
            0x00,                                         // 没有终局（hasEnding = false）
            0x00                                          // 成就 0 条（还没打任何成就）
    };

    @GameTest(template = "empty", timeoutTicks = 200, batch = "g179")
    public static void snapshot_stream_codec_round_trip(GameTestHelper helper) {
        // 1) 码元解金样：字段要落对
        SimSnapshot viaStream = SimSnapshotStreamCodec.STREAM_CODEC.decode(Unpooled.wrappedBuffer(V15_BYTES));
        check(viaStream.day() == 3L, "day 解错：" + viaStream.day());
        check(viaStream.size() == 1024, "size 解错：" + viaStream.size());
        check(viaStream.marchSpeed() == 7, "marchSpeed 解错：" + viaStream.marchSpeed());
        check(viaStream.polities().size() == 1, "王国数解错：" + viaStream.polities().size());
        check("岩".equals(viaStream.polities().get(0).name()),
                "王国名字解错：" + viaStream.polities().get(0).name());
        check(viaStream.polities().get(0).colorArgb() == 0xFF112233,
                "王国颜色解错：" + Integer.toHexString(viaStream.polities().get(0).colorArgb()));
        check(viaStream.residents().size() == 1, "居民数解错：" + viaStream.residents().size());
        check(viaStream.residents().getFirst().job() == ResidentJob.CHILD, "幼儿职业解错");

        // 2) 码元把同一段字节编回去：与金样逐字节相同
        ByteBuf out = Unpooled.buffer();
        SimSnapshotStreamCodec.STREAM_CODEC.encode(out, viaStream);
        byte[] reencoded = new byte[out.readableBytes()];
        out.readBytes(reencoded);
        out.release();
        check(sameBytes(V15_BYTES, reencoded),
                "码元编回去与 v15 字节不一致：" + hex(reencoded));

        // 3) 码元与 byte[] 那条路必须同源：decode→encode 也等于金样
        check(sameBytes(V15_BYTES, SimSnapshot.decode(V15_BYTES).encode()),
                "byte[] 路径编回去与 v15 字节不一致");
        check(sameBytes(V15_BYTES, SimSnapshotStreamCodec.toBytes(viaStream)),
                "toBytes 与 v15 字节不一致");
        check(sameBytes(V15_BYTES, SimSnapshotStreamCodec.fromBytes(V15_BYTES).encode()),
                "fromBytes 走回来与 v15 字节不一致");

        // 4) 包的线格式还是「varint 长度 + 裸字节」，没被码元改成裸流
        RegistryFriendlyByteBuf buf =
                new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        SimSnapshotPayload.STREAM_CODEC.encode(buf, new SimSnapshotPayload(V15_BYTES));
        byte[] wire = new byte[buf.readableBytes()];
        buf.getBytes(buf.readerIndex(), wire);
        check(wire.length == V15_BYTES.length + 1, "包的线长度多了或少了字节：" + wire.length);
        check(wire[0] == (byte) V15_BYTES.length, "长度前缀不对：" + wire[0]);
        byte[] body = new byte[V15_BYTES.length];
        System.arraycopy(wire, 1, body, 0, body.length);
        check(sameBytes(V15_BYTES, body), "包体与 v15 字节不一致：" + hex(body));
        SimSnapshotPayload back = SimSnapshotPayload.STREAM_CODEC.decode(buf);
        check(sameBytes(V15_BYTES, back.data()), "包解回来的字节与发出去的不一致");
        check(sameBytes(V15_BYTES, SimSnapshotStreamCodec.fromBytes(back.data()).encode()),
                "收包侧解出来的快照编回去与 v15 字节不一致");

        System.out.println("[snapshot-codec] snapshot_stream_codec_round_trip ok");
        helper.succeed();
    }

    private static boolean sameBytes(byte[] expected, byte[] actual) {
        if (expected.length != actual.length) {
            return false;
        }
        for (int i = 0; i < expected.length; i++) {
            if (expected[i] != actual[i]) {
                return false;
            }
        }
        return true;
    }

    private static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder(data.length * 2);
        for (byte b : data) {
            sb.append(String.format("%02X", b));
        }
        return sb.toString();
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
