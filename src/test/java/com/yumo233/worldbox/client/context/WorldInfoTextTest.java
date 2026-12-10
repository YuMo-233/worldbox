package com.yumo233.worldbox.client.context;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.ui.ScreenProjector;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.yumoai.PhotoAim;

/**
 * 世界信息源的文本与取景坐标（item 191，G191-05）。
 *
 * <p>被测的是 {@link WorldInfoText}——世界信息那几行字与「快门坐标怎么挑」的纯逻辑，
 * 一条 {@code net.minecraft} 都不引用，所以这个测试不用起客户端，跟 {@link ScreenProjector} 一个路数。
 * 剩下要活的 Minecraft 的部分（{@link WorldInfoSource#aimForPhoto()} 的相机、鼠标、准星，tick 缓存，
 * 注册与撤销）由云端场景 {@code ci/visual/scenario/worldbox/context-source.sh} 真机跑。
 * 注册 id 也在那儿断言（客户端日志「世界信息源已注册：id=worldbox.world」）。</p>
 *
 * <p>四条主线：普通对话轮报什么、拍照轮报什么、两者都和参谋局势文本不重复、快门坐标怎么挑。</p>
 */
class WorldInfoTextTest {

    // ================================================================ 普通对话轮

    @Test
    void chatTurnReportsCursorPointViewAndSelection() {
        String text = WorldInfoText.text(false, CameraView.SANDBOX, PhotoAim.none(),
                PhotoAim.flat(12, 64, -40), "城「甲」（青国）", "城「甲」（青国）", "#1「青国」");

        assertTrue(text.startsWith(WorldInfoText.CHAT_HEADER), text);
        assertTrue(text.contains("- 光标世界点：沙盘平面格 (12, -40)，地表 y=64"), text);
        assertTrue(text.contains("- 视角：沙盘视角"), text);
        assertTrue(text.contains("- 光标命中：城「甲」（青国）"), text);
        assertTrue(text.contains("- 当前选中：城「甲」（青国）"), text);
        assertTrue(text.contains("- 我的政体：#1「青国」"), text);
        assertFalse(text.contains("取景坐标"), "普通轮不该出现取景坐标：" + text);
    }

    @Test
    void chatTurnSaysNothingAboutPhotoRound() {
        String text = WorldInfoText.text(false, CameraView.ORTHO, PhotoAim.none(),
                PhotoAim.none(), "无", "无", "无");

        assertFalse(text.contains("本轮是拍照轮"), text);
        assertFalse(text.contains("拍照"), "普通轮不该提拍照：" + text);
        assertTrue(text.contains("- 光标世界点：没打到地面（镜头对着天空或地图外）"), text);
        assertTrue(text.contains("- 视角：正交视角"), text);
    }

    @Test
    void chatTurnDoesNotRepeatDayAndSpeed() {
        // 天数和速度归参谋局势文本（AdvisorContext 首行，金测锁死）。这份再写一遍就是同一句进两遍系统提示词。
        String text = WorldInfoText.text(false, CameraView.SANDBOX, PhotoAim.none(),
                PhotoAim.flat(0, 64, 0), "无", "无", "无");

        assertFalse(text.contains("第 "), "别重复天数：" + text);
        assertFalse(text.contains("天，速度"), "别重复速度：" + text);
        assertFalse(text.contains("倍速"), "别重复速度：" + text);
        assertFalse(text.contains("阶段"), "阶段也归参谋：" + text);
    }

    @Test
    void blankFieldsFallBackToNone() {
        String text = WorldInfoText.text(false, null, PhotoAim.none(), PhotoAim.none(), null, " ", "");

        assertTrue(text.contains("- 视角：沙盘视角"), "view 为 null 时回落沙盘段：" + text);
        assertTrue(text.contains("- 光标命中：无"), text);
        assertTrue(text.contains("- 当前选中：无"), text);
        assertTrue(text.contains("- 我的政体：无"), text);
    }

    // ================================================================ 拍照轮

    @Test
    void photoTurnReportsBlockCoordinates() {
        String text = WorldInfoText.text(true, CameraView.NEAR, PhotoAim.block(-3, 62, 7),
                PhotoAim.flat(12, 64, -40), "城「甲」（青国）", "城「甲」（青国）", "#1「青国」");

        assertTrue(text.startsWith(WorldInfoText.PHOTO_HEADER), text);
        assertTrue(text.contains("- 取景坐标：方块坐标 (-3, 62, 7)"), text);
        assertTrue(text.contains("- 视角：3D 视角"), text);
        assertTrue(text.contains("- 光标命中：城「甲」（青国）"), text);
        assertFalse(text.contains("光标世界点"), "拍照轮用取景坐标，别同时给两个坐标：" + text);
    }

    @Test
    void photoTurnReportsFlatGridForSandbox() {
        String text = WorldInfoText.text(true, CameraView.SANDBOX, PhotoAim.flat(30, 70, -8),
                PhotoAim.none(), "无", "军队#4（青国）", "无");

        assertTrue(text.contains("- 取景坐标：沙盘平面格 (30, -8)，地表 y=70"), text);
        assertTrue(text.contains("- 当前选中：军队#4（青国）"), text);
        assertTrue(text.contains("- 我的政体：无"), text);
    }

    @Test
    void photoTurnTellsTheModelWhenShotMissedEverything() {
        String text = WorldInfoText.text(true, CameraView.ORTHO, PhotoAim.none(), PhotoAim.none(),
                "无", "无", "无");

        assertTrue(text.contains("- 取景坐标：没打到地面（镜头对着天空或地图外）"), text);
    }

    @Test
    void photoTurnDoesNotRepeatDayAndSpeedEither() {
        String text = WorldInfoText.text(true, CameraView.NEAR, PhotoAim.block(1, 2, 3),
                PhotoAim.none(), "无", "无", "无");

        assertFalse(text.contains("倍速"), text);
        assertFalse(text.contains("天，速度"), text);
    }

    // ================================================================ 快门坐标三分支

    @Test
    void aimTakesCrosshairBlockInNearView() {
        PhotoAim aim = WorldInfoText.aim(CameraView.NEAR, new int[] {5, 6, 7}, null, 0);

        assertTrue(aim.hasPoint());
        assertTrue(aim.blockCoordinates());
        assertEquals("方块坐标 (5, 6, 7)", aim.text());
    }

    @Test
    void aimTakesScreenRayGridOnSandbox() {
        PhotoAim aim = WorldInfoText.aim(CameraView.SANDBOX, null, new int[] {9, -3}, 11);

        assertTrue(aim.hasPoint());
        assertFalse(aim.blockCoordinates());
        assertEquals("沙盘平面格 (9, -3)，地表 y=11", aim.text());
    }

    @Test
    void aimFallsBackToGridWhenNearViewHasNoBlock() {
        // 近景段准星打空（看着天）时还有屏幕射线可打：跟老拍照逻辑一致，先方块后平面格。
        PhotoAim aim = WorldInfoText.aim(CameraView.NEAR, null, new int[] {1, 2}, 8);

        assertTrue(aim.hasPoint());
        assertFalse(aim.blockCoordinates());
        assertEquals("沙盘平面格 (1, 2)，地表 y=8", aim.text());
    }

    @Test
    void aimIsNoneWhenNothingHit() {
        PhotoAim aim = WorldInfoText.aim(CameraView.ORTHO, null, null, 0);

        assertFalse(aim.hasPoint());
        assertEquals("没打到地面", aim.text());
    }

    @Test
    void aimNeverGoesBelowSeaLevel() {
        PhotoAim aim = WorldInfoText.aim(CameraView.SANDBOX, null, new int[] {4, 4}, -12);

        assertEquals("沙盘平面格 (4, 4)，地表 y=0", aim.text());
    }

    // ================================================================ 选中与政体

    @Test
    void selectionNamesCityWithItsPolity() {
        SimSnapshot snap = snapshot(
                List.of(new PolityInfo(1, "青国", 0xFF00FF00, 1, 1, 10, "human", "self", List.of(), 0)),
                List.of(new CityInfo(7, 1, "甲城", 30, -8, 120, 50, 10, 60, 1, 0, 3, 4, "expand")),
                List.of(new ArmyInfo(4, 1, 7, 33, -8, 90, 0, false)));

        assertEquals("城「甲城」（青国）", WorldInfoText.describeSelection(snap, SimSnapshot.SELECT_CITY, 7));
        assertEquals("军队#4（青国）", WorldInfoText.describeSelection(snap, SimSnapshot.SELECT_ARMY, 4));
        assertEquals("无", WorldInfoText.describeSelection(snap, SimSnapshot.SELECT_CITY, 99));
        assertEquals("无", WorldInfoText.describeSelection(snap, SimSnapshot.SELECT_NONE, 7));
        assertEquals("无", WorldInfoText.describeSelection(null, SimSnapshot.SELECT_CITY, 7));
    }

    @Test
    void hoveredCityBecomesTheCursorHitLine() {
        SimSnapshot snap = snapshot(
                List.of(new PolityInfo(1, "青国", 0xFF00FF00, 1, 1, 10, "human", "self", List.of(), 0)),
                List.of(new CityInfo(7, 1, "甲城", 30, -8, 120, 50, 10, 60, 1, 0, 3, 4, "expand")),
                List.of());

        ScreenProjector.Candidate city =
                new ScreenProjector.Candidate(SimSnapshot.SELECT_CITY, 7, new ScreenProjector.Projected(10, 20, 1, 5));
        ScreenProjector.Candidate missing =
                new ScreenProjector.Candidate(SimSnapshot.SELECT_ARMY, 4, new ScreenProjector.Projected(10, 20, 1, 5));

        assertEquals("城「甲城」（青国）", WorldInfoText.describeCandidate(snap, city));
        assertEquals("无", WorldInfoText.describeCandidate(snap, missing));
        assertEquals("无", WorldInfoText.describeCandidate(snap, null));
    }

    @Test
    void selfPolityIsNamedById() {
        SimSnapshot snap = snapshot(
                List.of(new PolityInfo(1, "青国", 0xFF00FF00, 1, 1, 10, "human", "self", List.of(), 0)),
                List.of(), List.of());

        assertEquals("#1「青国」", WorldInfoText.describeSelf(snap, 1));
        assertEquals("无", WorldInfoText.describeSelf(snap, 0), "还没建国（selfPolityId<=0）");
        assertEquals("#9「?」", WorldInfoText.describeSelf(snap, 9), "快照里没这个政体时别报 NPE");
        assertEquals("无", WorldInfoText.describeSelf(null, 1));
    }

    // ================================================================ 视角段

    @Test
    void cameraViewFollowsTheSameRulesAsBefore() {
        assertEquals(CameraView.NEAR, CameraView.of(false, false, true));
        assertEquals(CameraView.ORTHO, CameraView.of(true, false, true));
        assertEquals(CameraView.SANDBOX, CameraView.of(true, true, true));
        assertEquals(CameraView.SANDBOX, CameraView.of(true, false, false));
        assertEquals("沙盘视角", CameraView.SANDBOX.label());
        assertEquals("正交视角", CameraView.ORTHO.label());
        assertEquals("3D 视角", CameraView.NEAR.label());
    }

    // ================================================================ 夹具

    private static SimSnapshot snapshot(List<PolityInfo> polities, List<CityInfo> cities, List<ArmyInfo> armies) {
        return new SimSnapshot(42L, 2, 1024, 1234L, SimSnapshot.SELECT_NONE, 0,
                true, true, true, false, true, true, true, true, 4,
                polities, cities, armies, List.of(), SimSnapshot.PHASE_RUNNING, List.of(), List.of(), List.of());
    }
}
