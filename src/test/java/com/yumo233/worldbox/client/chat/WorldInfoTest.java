package com.yumo233.worldbox.client.chat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.yumoai.ChatTurn;
import com.yumo233.yumoai.PhotoAim;

/**
 * {@link WorldInfo} 的排版与取点（Item 191，G191-05）。
 *
 * <p>两条主线：普通轮与拍照轮各自该出现什么、不该出现什么；{@code pickAim} 的四种取点情况
 * （近景真方块 / 沙盘平面格 / 光标指着的城或军队 / 什么都没打到）。全是纯函数，不碰客户端。</p>
 */
class WorldInfoTest {

    @Test
    void chatTurnReadsLikeAWorldSnapshot() {
        String text = info(null).text(ChatTurn.chat("现在啥情况"));

        assertTrue(text.startsWith(WorldInfo.HEADER_CHAT), text);
        assertTrue(text.contains("- 天数：第 138 天"), text);
        assertTrue(text.contains("- 速度：2 倍速"), text);
        assertTrue(text.contains("- 视角：沙盘视角"), text);
        assertTrue(text.contains("- 光标世界点：沙盘平面格 (120, -30)，地表 y=64"), text);
        assertTrue(text.contains("- 光标命中：军队#7（北国）"), text);
        assertTrue(text.contains("- 当前选中：城「甲城」（北国）"), text);
        assertTrue(text.contains("- 我的政体：#1「南国」"), text);
    }

    /**
     * 普通轮不能出现拍照轮的痕迹：yumoai 的 {@code PHOTO_TURN_HEADER}（「本轮是拍照轮」）
     * 只在拍照轮加，来源再写一遍就是同一句出现两次；「取景」也只属于拍照轮。
     */
    @Test
    void chatTurnNeverMentionsPhotoTurnOrViewfinder() {
        String text = info(null).text(ChatTurn.chat("现在啥情况"));

        assertFalse(text.contains("本轮是拍照轮"), text);
        assertFalse(text.contains("- 取景："), text);
        assertFalse(text.contains("- 最近一次拍照对准："), "没拍过就不该有这一行：" + text);
    }

    @Test
    void photoTurnCarriesTheViewfinderPoint() {
        String text = info(null).text(
                ChatTurn.photo(PhotoAim.block(130, 71, -22), ""));

        assertTrue(text.startsWith(WorldInfo.HEADER_PHOTO), text);
        assertTrue(text.contains("- 取景：方块坐标 (130, 71, -22)"), text);
        assertFalse(text.contains("本轮是拍照轮"), "这句归 yumoai 的 PHOTO_TURN_HEADER，来源别重复：" + text);
        assertFalse(text.contains("- 最近一次拍照对准："), "拍照轮本身就有取景行，别再补一行：" + text);
        // 拍照轮该有的世界读数一行不少
        assertTrue(text.contains("- 天数：第 138 天"), text);
        assertTrue(text.contains("- 速度：2 倍速"), text);
        assertTrue(text.contains("- 视角：沙盘视角"), text);
    }

    @Test
    void photoTurnWithoutPointSaysSoInsteadOfInventingZero() {
        String text = info(null).text(ChatTurn.photo(PhotoAim.none(), ""));

        assertTrue(text.contains("- 取景：没打到地面"), text);
        assertFalse(text.contains("(0, 0"), "没有点就不许编 (0, 0)：" + text);
    }

    /** 拍照轮补一句「取景处是谁」：城名 + 归属国 + cityId，模型不用猜图上那座城叫啥。 */
    @Test
    void photoTurnSaysWhoOwnsTheAimPoint() {
        WorldInfo info = new WorldInfo(138L, 2, WorldView.SANDBOX, true, 130, 64, -22, false,
                "无", "无", "#1「南国」", PhotoAim.block(130, 71, -22), "", "城「赤岸城」（北国，#10）");

        String text = info.text(ChatTurn.photo(PhotoAim.block(130, 71, -22), ""));

        assertTrue(text.contains("- 取景处：城「赤岸城」（北国，#10）"), text);
        assertTrue(text.contains("- 取景：方块坐标 (130, 71, -22)"), text);
    }

    /** 拍完照追问时也带上 whoAt；没有文案就不写这行。 */
    @Test
    void chatTurnAfterAPhotoAlsoRemembersWhoWasThere() {
        WorldInfo withWho = new WorldInfo(138L, 2, WorldView.SANDBOX, true, 5, 64, -7, false,
                "无", "无", "#1「南国」", PhotoAim.flat(5, 64, -7), "", "水面");

        String text = withWho.text(ChatTurn.chat("我在看哪"));
        assertTrue(text.contains("- 最近一次拍照对准处：水面"), text);
        assertFalse(info(PhotoAim.flat(5, 64, -7)).text(ChatTurn.chat("我在看哪"))
                .contains("最近一次拍照对准处"), "没算到 whoAt 时不写空行");
    }

    /** 拍完照再追问「我在看哪」：照片不进聊天历史，只有这一行能答上来。 */
    @Test
    void chatTurnAfterAPhotoRemembersTheLastAim() {
        String text = info(PhotoAim.flat(5, 64, -7)).text(ChatTurn.chat("我在看哪"));

        assertTrue(text.contains("- 最近一次拍照对准：沙盘平面格 (5, -7)，地表 y=64"), text);
        assertFalse(text.contains("- 取景："), text);
    }

    @Test
    void speedAndDayFallBackHonestly() {
        WorldInfo paused = new WorldInfo(-1L, 0, WorldView.ORTHO, false, 0, 0, 0, true,
                null, "", "   ", null);
        assertEquals("未知", paused.dayText());
        assertEquals("已暂停", paused.speedText());
        assertEquals("没打到地面（光标对着天空或沙盘外面）", paused.pointText());
        assertEquals(WorldInfo.NONE, paused.hit(), "null 命中要变成「无」");
        assertEquals(WorldInfo.NONE, paused.selected(), "空白选中要变成「无」");
        assertEquals(WorldInfo.NONE, paused.polity(), "空白政体要变成「无」");
        assertEquals(WorldView.SANDBOX, new WorldInfo(1L, 1, null, false, 0, 0, 0, true,
                null, null, null, null).view(), "view 缺省落沙盘视角");
        assertEquals("1 倍速", new WorldInfo(1L, 1, WorldView.SANDBOX, false, 0, 0, 0, true,
                null, null, null, null).speedText());
    }

    // ------------------------------------------------------------------ 取点

    /** 近景 3D 且准星真打到方块：方块坐标优先，连屏幕射线都不看。 */
    @Test
    void picksTheBlockUnderTheCrosshairInNearView() {
        boolean[] askedTerrain = {false};
        PhotoAim aim = WorldInfo.pickAim(WorldView.NEAR, PhotoAim.block(10, 20, 30),
                new int[]{5, -7}, null, (x, z) -> {
                    askedTerrain[0] = true;
                    return 71;
                });

        assertTrue(aim.hasPoint(), "应当给点");
        assertTrue(aim.blockCoordinates(), "近景方块坐标要标成方块");
        assertEquals("方块坐标 (10, 20, 30)", aim.text());
        assertFalse(askedTerrain[0], "命中方块时不该再去查地表高度");
    }

    /** 俯瞰段：屏幕射线打到的沙盘平面格，y 取那个格子的地表高度。 */
    @Test
    void fallsBackToTheFlatGridUnderTheCursor() {
        int[] seen = {-1, -1};
        PhotoAim aim = WorldInfo.pickAim(WorldView.SANDBOX, null, new int[]{5, -7}, new int[]{99, 99},
                (x, z) -> {
                    seen[0] = x;
                    seen[1] = z;
                    return 71;
                });

        assertEquals(5, seen[0], "地表高度要按点的 x 查");
        assertEquals(-7, seen[1], "地表高度要按点的 z 查");
        assertTrue(aim.hasPoint());
        assertFalse(aim.blockCoordinates(), "平面格不是方块坐标");
        assertEquals("沙盘平面格 (5, -7)，地表 y=71", aim.text());
    }

    /** 俯瞰段连地面都没打到、但光标指着城/军队：用那个实体的格子。 */
    @Test
    void fallsBackToTheCityOrArmyUnderTheCursor() {
        PhotoAim aim = WorldInfo.pickAim(WorldView.ORTHO, PhotoAim.block(1, 2, 3), null,
                new int[]{33, -44}, (x, z) -> -5);

        assertTrue(aim.hasPoint());
        assertEquals(33, aim.x());
        assertEquals(0, aim.y(), "地表高度为负时夹到 0，别给 y=-5");
        assertEquals(-44, aim.z());
        assertEquals("沙盘平面格 (33, -44)，地表 y=0", aim.text());
    }

    /** 近景但准星没打到方块：退回平面格，不能因为「在近景」就硬给方块坐标。 */
    @Test
    void nearViewWithoutBlockStillFallsBackToFlat() {
        PhotoAim aim = WorldInfo.pickAim(WorldView.NEAR, null, new int[]{8, 9}, null, (x, z) -> 64);

        assertTrue(aim.hasPoint());
        assertFalse(aim.blockCoordinates());
        assertEquals("沙盘平面格 (8, 9)，地表 y=64", aim.text());
    }

    /** 什么都没打到：如实说没打到，绝不拿 (0, 0) 兜底。 */
    @Test
    void neverInventsAZeroPoint() {
        PhotoAim aim = WorldInfo.pickAim(WorldView.SANDBOX, null, null, null, (x, z) -> 64);

        assertFalse(aim.hasPoint(), "没打到就没有点");
        assertEquals("没打到地面", aim.text());
    }

    private static WorldInfo info(PhotoAim lastAim) {
        return new WorldInfo(138L, 2, WorldView.SANDBOX, true, 120, 64, -30, false,
                "军队#7（北国）", "城「甲城」（北国）", "#1「南国」", lastAim);
    }
}
