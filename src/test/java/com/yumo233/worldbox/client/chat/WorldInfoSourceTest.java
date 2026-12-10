package com.yumo233.worldbox.client.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.yumoai.ChatTurn;
import com.yumo233.yumoai.PhotoAim;

/**
 * {@link WorldInfoSource} 的对外行为（Item 191，G191-05）。
 *
 * <p>盖三件事：注册 id 是否还是 {@code worldbox.world}；普通轮 / 拍照轮（带坐标）两套文本
 * 从这里出去是什么样；拿不到快照（不在沙盘、还没收到第一帧 sim）时<b>不贡献</b>而不是抛异常。
 * 探针本身（{@code Minecraft}、屏幕射线）起客户端才有得测，归云端场景 G191-07。</p>
 */
class WorldInfoSourceTest {

    @Test
    void registrationIdIsStable() {
        assertEquals("worldbox.world", WorldInfoSource.ID,
                "登出按 id 注销、云端场景按 id 找日志，改了就是跨仓破坏");
    }

    /**
     * 不在沙盘 / 没快照：本轮干脆不贡献，别让模型读到一段空壳。
     *
     * <p>{@code capture(Minecraft)} 在这里调不了——单测源集没有 Minecraft（参见
     * {@code ToolRegistryTest} 的同类说明）；它返回 null 的那两支由云端场景兜底。</p>
     */
    @Test
    void noSnapshotContributesNothing() {
        assertNull(WorldInfoSource.textFor(null, ChatTurn.chat("现在啥情况")));
    }

    /** 普通轮：世界读数照写，但一个字都不许提照片。 */
    @Test
    void chatTurnGetsTheWorldReadoutOnly() {
        String text = WorldInfoSource.textFor(info(), ChatTurn.chat("现在啥情况"));

        assertTrue(text.startsWith(WorldInfo.HEADER_CHAT), text);
        assertTrue(text.contains("- 天数：第 138 天"), text);
        assertTrue(text.contains("- 光标世界点：沙盘平面格 (120, -30)，地表 y=64"), text);
        assertTrue(text.contains("- 当前选中：城「甲城」（北国）"), text);
        assertFalse(text.contains("本轮是拍照轮"), text);
        assertFalse(text.contains("- 取景："), text);
    }

    /** 拍照轮：多一行「取景」，写的正是快门那一刻的坐标。 */
    @Test
    void photoTurnCarriesTheAimCoordinates() {
        String text = WorldInfoSource.textFor(info(),
                ChatTurn.photo(PhotoAim.block(-12, 68, 340), ""));

        assertTrue(text.startsWith(WorldInfo.HEADER_PHOTO), text);
        assertTrue(text.contains("- 取景：方块坐标 (-12, 68, 340)"), text);
        assertTrue(text.contains("- 天数：第 138 天"), text);
    }

    /** 城 / 军队 / 没有：三种选中描述都照 Item 121 的老口径。 */
    @Test
    void describesSelectionInPlainWords() {
        SimSnapshot snapshot = snapshot();

        assertEquals("城「甲城」（北国）", WorldInfoSource.describe(snapshot, SimSnapshot.SELECT_CITY, 1));
        assertEquals("军队#7（北国）", WorldInfoSource.describe(snapshot, SimSnapshot.SELECT_ARMY, 7));
        assertEquals(WorldInfo.NONE, WorldInfoSource.describe(snapshot, SimSnapshot.SELECT_NONE, 0));
        assertEquals(WorldInfo.NONE, WorldInfoSource.describe(null, SimSnapshot.SELECT_CITY, 1));
        assertEquals(WorldInfo.NONE, WorldInfoSource.describe(snapshot, SimSnapshot.SELECT_CITY, 404),
                "找不到的 id 要说「无」，不能编一座城");
        assertEquals(WorldInfo.NONE, WorldInfoSource.describeCandidate(snapshot, null));
    }

    /** 自己还没落座（沙盘旁观）：政体一栏写「无」，别写 #0。 */
    @Test
    void selfPolityIsNoneBeforeSittingDown() {
        assertEquals(WorldInfo.NONE, WorldInfoSource.describeSelf(snapshot()));
    }

    private static WorldInfo info() {
        return new WorldInfo(138L, 2, WorldView.SANDBOX, true, 120, 64, -30, false,
                WorldInfo.NONE, "城「甲城」（北国）", WorldInfo.NONE, null);
    }

    private static SimSnapshot snapshot() {
        return new SimSnapshot(138L, 2, 1024, 1234L, SimSnapshot.SELECT_NONE, 0,
                true, true, true, false, true, true, true, true, 4,
                List.of(new PolityInfo(9, "北国", 0xFF00FF00, 1, 1, 10)),
                List.of(new CityInfo(1, 9, "甲城", 100, 200, 50, 10, 60, 1, 0, 30, 4, 60)),
                List.of(new ArmyInfo(7, 9, 1, 110, 210, 40, 0, false)),
                List.of(), SimSnapshot.PHASE_RUNNING, List.of(), List.of(), List.of());
    }
}
