package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.ui.NameplateTextLayout.Entry;
import com.yumo233.worldbox.client.ui.NameplateTextLayout.FontMetrics;
import com.yumo233.worldbox.client.ui.NameplateTextLayout.Layout;

/**
 * G263：军牌画出来的是<b>兵力数</b>，不是城牌的人口数。
 *
 * <p>这里不碰 MC 渲染：真正画字的那一段是 {@code NameplateOverlay#draw} 的军牌分支，
 * 它只认 {@link NameplateTextLayout#countText} 这一条缝（量宽、留位、画字全吃它）。
 * 所以纯单测把「会画哪个字 + 会画在哪个位置」这条链验掉：假兵力 {@code 1234} 时，
 * 文字取的是兵力（字含 {@code "1234"}）、牌面也给这条数字留出了位置。</p>
 */
class Item256ArmyTroopCountTest {

    /** 王国色：绿。 */
    private static final int KINGDOM = 0xFF00FF00;

    /** 假兵力：四位，和工单里给的例子一致。 */
    private static final int FAKE_TROOPS = 1234;

    private static int digits(int number) {
        return Integer.toString(number).length();
    }

    /**
     * 一块军牌（GUI 像素口径）：军旗在左、军名 + 兵力，与渲染器喂 Entry 的方式一致。
     * 兵力位宽按「每数字 9 字体像素」算，和 {@code Font#width} 的量宽口径一致。
     */
    private static Entry army(int guiScale, String name, int troops) {
        FontMetrics metrics = new FontMetrics(name.length() * 9, 0, digits(troops) * 9, 0);
        int plateWidth = NameplateTextLayout.bannerWidth(metrics, NameplateRenderer.KIND_ARMY);
        return new Entry(NameplateRenderer.KIND_ARMY, name, 0, troops, "", false, KINGDOM, plateWidth,
                0.0, 0.0,
                plateWidth * NameplateLayout.SCREEN_SCALE / guiScale,
                NameplateTextLayout.PLATE_H * NameplateLayout.SCREEN_SCALE / guiScale);
    }

    @Test
    void countTextTakesTroopsForArmy() {
        String text = NameplateTextLayout.countText(NameplateRenderer.KIND_ARMY, 0, FAKE_TROOPS);
        assertTrue(text.contains("1234"), "军牌画的是兵力数：" + text);
    }

    @Test
    void troopCountStillUsesPopulationForCity() {
        String text = NameplateTextLayout.countText(NameplateRenderer.KIND_CITY, FAKE_TROOPS, 0);
        assertTrue(text.contains("1234"), "城牌画的是人口数，不受兵力影响：" + text);
    }

    @Test
    void armyPlateLeavesRoomForTheTroopCount() {
        Entry entry = army(2, "军队 3", FAKE_TROOPS);
        FontMetrics metrics = new FontMetrics("军队 3".length() * 9, 0, digits(FAKE_TROOPS) * 9, 0);
        Layout layout = NameplateTextLayout.layout(entry, 2, metrics, 4096, 2160);

        assertNotNull(layout, "军名 + 四位兵力应该摆得下");
        assertTrue(layout.popX() > 0, "兵力数字要画在牌面上（popX > 0）");
        // 兵力贴右端：它的右沿对齐文字边界，不越出牌底、不与军名打架
        assertTrue(layout.popX() + metrics.troops() * layout.nameDevicePerFontPixel() <= layout.right(),
                "兵力数字必须落在牌面内");
        assertTrue(layout.rowBottom() <= layout.bottom(), "文字不许溢出牌底");
    }
}
