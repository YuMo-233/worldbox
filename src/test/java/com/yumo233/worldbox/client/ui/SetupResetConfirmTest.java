package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.GameSetupActionPayload;

/**
 * 「清空重来」必须二次确认（Item 328）：点一次什么都不许清，点两次才清一次。
 *
 * <p>这里的 {@link FakeConfig} 代表界面背后那份「清空会丢的东西」（已投名单 + 存档）。
 * 判据只经过确认流程本身，不碰 Minecraft 类型——真正会丢数据的规则必须能纯 JVM 复现，
 * 否则只能等上云才验得了，坏了一直不知道。</p>
 */
class SetupResetConfirmTest {

    /** 假的「会被清空的配置」：只有确认通过才会被清一次。 */
    private static final class FakeConfig {

        private final List<String> placed = new ArrayList<>(List.of("alice", "bob"));
        private String savedWorld = "world.dat";
        private int cleared;

        /** 模拟界面点击 → 走确认闸门 → 确认后才清空。返回是否真的清了。 */
        boolean click(SetupResetConfirm confirm, long nowMillis) {
            if (!confirm.click(nowMillis)) {
                return false;
            }
            placed.clear();
            savedWorld = null;
            cleared++;
            return true;
        }

        boolean intact() {
            return placed.equals(List.of("alice", "bob")) && "world.dat".equals(savedWorld) && cleared == 0;
        }
    }

    @Test
    void firstClickOnlyArmsAndLeavesConfigUntouched() {
        SetupResetConfirm confirm = new SetupResetConfirm();
        FakeConfig config = new FakeConfig();

        assertFalse(config.click(confirm, 1_000L), "第一次点击不该清空");
        assertTrue(config.intact(), "未确认时配置必须一点没变");
        assertEquals(0, config.cleared, "未确认时不许发生清空");
        assertTrue(confirm.armed(1_000L), "第一次点击应该进入待确认状态（按钮变红）");
    }

    @Test
    void secondClickInsideWindowClearsExactlyOnce() {
        SetupResetConfirm confirm = new SetupResetConfirm();
        FakeConfig config = new FakeConfig();

        assertFalse(config.click(confirm, 1_000L));
        assertTrue(config.click(confirm, 1_000L + SetupResetConfirm.CONFIRM_WINDOW_MILLIS),
                "窗口内的第二次点击就是确认");
        assertEquals(1, config.cleared, "确认后应该清空一次");
        assertTrue(config.placed.isEmpty(), "确认后已投名单必须清掉");

        // 清完就回到未确认态：连着点第三下不许再清一次。
        assertFalse(confirm.armed(1_001L), "确认后应该自动解除待确认");
        assertFalse(config.click(confirm, 1_002L), "第三下重新算第一次点击，不许清");
        assertEquals(1, config.cleared, "清空只许发生一次");
    }

    @Test
    void expiredWindowDoesNotConfirmButRearms() {
        SetupResetConfirm confirm = new SetupResetConfirm();
        FakeConfig config = new FakeConfig();

        assertFalse(config.click(confirm, 1_000L));
        long tooLate = 1_000L + SetupResetConfirm.CONFIRM_WINDOW_MILLIS + 1L;
        assertFalse(config.click(confirm, tooLate), "过了窗口再点不许被当成确认");
        assertTrue(config.intact(), "过期点击绝不能清空配置");
        assertEquals(0, config.cleared);
        assertTrue(confirm.armed(tooLate), "过期后再点应该重新开始一次确认");
    }

    @Test
    void cancelDropsPendingConfirm() {
        SetupResetConfirm confirm = new SetupResetConfirm();
        FakeConfig config = new FakeConfig();

        assertFalse(config.click(confirm, 1_000L));
        confirm.cancel();
        assertFalse(confirm.armed(1_000L), "取消后不该还在等确认");
        // 取消后紧跟着的一下必须是「重新开始确认」，不能因为还在窗口内就直接清。
        assertFalse(config.click(confirm, 1_001L));
        assertTrue(config.intact(), "取消之后那一击不许清空");
    }

    @Test
    void serverSideTokenIsTheOneTheScreenSends() {
        // 界面发的 value 和服务端认的串必须是同一份常量，否则「确认了也清不掉」。
        assertEquals(GameSetupActionPayload.RESET_TOKEN, SetupResetConfirm.TOKEN);
        assertFalse(GameSetupActionPayload.RESET_TOKEN.isBlank(), "确认串不能是空的");
    }
}
