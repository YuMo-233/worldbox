package com.yumo233.worldbox.net;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.MailType;

/**
 * 信件类型的 ordinal 顺序（G302 的一部分）。
 *
 * <p>存档按 ordinal 写一个字节，所以顺序只能往后加：不能插队、不能改名、不能删。这条测试刻意
 * <b>不碰</b> {@code DiplomacyActionPayload} / {@code DiplomacyViewPayload} —— 那两个 record 实现
 * {@code CustomPacketPayload}，单测源集看不到 {@code net.minecraft}（见 build.gradle 的说明），
 * 引用它们的字段与工厂会让 javac 去解析那个接口而编译失败。带 payload 的断言都在
 * {@code DiplomacyPayloadGameTest} 里跑。</p>
 */
class DiplomacyPayloadTest {

    @Test
    void mailTypeOrdinalOrderIsFrozen() {
        String[] expected = {
                "DECLARE_WAR", "PEACE", "ALLIANCE", "BREAK_ALLIANCE", "BETRAY", "VASSAL", "THREAT",
        };
        MailType[] all = MailType.values();
        assertEquals(expected.length, all.length, "MailType 的数量变了就得写迁移，不能顺手加/删");
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], all[i].name(), "第 " + i + " 个 MailType 必须是 " + expected[i]);
            assertEquals(i, MailType.valueOf(expected[i]).ordinal());
        }
    }
}
