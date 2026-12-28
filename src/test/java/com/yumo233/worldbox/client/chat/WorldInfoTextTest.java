package com.yumo233.worldbox.client.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
 * {@link WorldInfoText}：来源里「纯文字」的那一半（Item 191，G191-05）。
 *
 * <p>为什么不直接测 {@code WorldInfoSource}：来源类的方法签名里带着 {@code Minecraft} 与屏幕射线，
 * 单测源集没有 Minecraft，一碰就 {@code NoClassDefFoundError}（参见 {@code ToolRegistryTest} 的说明）。
 * 所以把文案与称谓下沉到本类，来源那边只剩线程和快照的接线，由云端场景 G191-07 兜底。</p>
 */
class WorldInfoTextTest {

    @Test
    void registrationIdIsStable() {
        // 跨仓约定：云端场景按这个 id 找注册日志，登出按它注销。改了就是改了注册键。
        // （真注册那一头由云端场景 G191-07 断言日志；这里不碰 WorldInfoSource，免得加载客户端栈。）
        assertEquals("worldbox.world", WorldInfoText.SOURCE_ID);
    }

    /** 不在沙盘 / 还没收到第一帧 sim 数据：本轮干脆不贡献，别让模型读到一段空壳。 */
    @Test
    void noSnapshotContributesNothing() {
        assertNull(WorldInfoText.textFor(null, ChatTurn.chat("现在啥情况")));
    }

    @Test
    void chatTurnGetsTheWorldReadoutOnly() {
        String text = WorldInfoText.textFor(info(), ChatTurn.chat("现在啥情况"));

        assertTrue(text.startsWith(WorldInfo.HEADER_CHAT), text);
        assertTrue(text.contains("- 天数：第 138 天"), text);
        assertTrue(text.contains("- 光标世界点：沙盘平面格 (120, -30)，地表 y=64"), text);
        assertTrue(text.contains("- 当前选中：城「甲城」（北国）"), text);
        assertTrue(text.contains("- 我的政体：#1「南国」"), text);
    }

    @Test
    void photoTurnCarriesTheAimCoordinates() {
        String text = WorldInfoText.textFor(info(), ChatTurn.photo(PhotoAim.block(-12, 68, 340), ""));

        assertTrue(text.startsWith(WorldInfo.HEADER_PHOTO), text);
        assertTrue(text.contains("- 取景：方块坐标 (-12, 68, 340)"), text);
    }

    @Test
    void describesSelectionInPlainWords() {
        SimSnapshot snapshot = snapshot(SimSnapshot.SELECT_CITY, 1);

        assertEquals("城「甲城」（北国） · 城 #1", WorldInfoText.describe(snapshot, SimSnapshot.SELECT_CITY, 1));
        assertEquals("军队#7（北国）", WorldInfoText.describe(snapshot, SimSnapshot.SELECT_ARMY, 7));
        assertEquals(WorldInfo.NONE, WorldInfoText.describe(snapshot, SimSnapshot.SELECT_NONE, 0));
        assertEquals(WorldInfo.NONE, WorldInfoText.describe(snapshot, SimSnapshot.SELECT_CITY, 999));
        assertEquals(WorldInfo.NONE, WorldInfoText.describe(null, SimSnapshot.SELECT_CITY, 1));
    }

    @Test
    void selfPolityIsNoneBeforeSittingDown() {
        assertEquals(WorldInfo.NONE, WorldInfoText.describeSelf(snapshot(SimSnapshot.SELECT_CITY, 1), 0));
        assertEquals("#9「北国」", WorldInfoText.describeSelf(snapshot(SimSnapshot.SELECT_CITY, 1), 9));
        // 政体查不到时别写 null：占位一个「?」
        assertEquals("#42「?」", WorldInfoText.describeSelf(null, 42));
    }

    private static WorldInfo info() {
        return new WorldInfo(138L, 2, WorldView.SANDBOX, true, 120, 64, -30, false,
                "军队#7（北国）", "城「甲城」（北国）", "#1「南国」", null);
    }

    private static SimSnapshot snapshot(int selectedKind, int selectedId) {
        List<PolityInfo> polities = List.of(new PolityInfo(9, "北国", 0xFF00FF00, 1, 1, 10));
        List<CityInfo> cities = List.of(
                new CityInfo(1, 9, "甲城", 100, 200, 50, 10, 60, 1, 0, 30, 4, 60));
        List<ArmyInfo> armies = List.of(new ArmyInfo(7, 9, 1, 110, 210, 40, 0, false));
        return new SimSnapshot(138L, 2, 1024, 1234L, selectedKind, selectedId,
                true, true, true, false, true, true, true, true, 4,
                polities, cities, armies, List.of(), SimSnapshot.PHASE_RUNNING,
                List.of(), List.of(), List.of());
    }
}
