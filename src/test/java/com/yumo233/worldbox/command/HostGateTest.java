package com.yumo233.worldbox.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 房主判定（M6-3）：纯函数，只有「权限够不够 + 是不是第一个 op」两个输入。 */
class HostGateTest {

    @Test
    void first_op_at_op_level_is_host() {
        assertTrue(HostGate.isHost(2, true));
        assertTrue(HostGate.isHost(4, true));
    }

    @Test
    void op_without_being_first_is_not_host() {
        assertFalse(HostGate.isHost(2, false));
        assertFalse(HostGate.isHost(4, false));
    }

    @Test
    void non_op_is_never_host() {
        assertFalse(HostGate.isHost(0, true));
        assertFalse(HostGate.isHost(1, true));
        assertFalse(HostGate.isHost(0, false));
    }

    @Test
    void can_control_time_matches_host() {
        for (int level = 0; level <= 4; level++) {
            for (boolean first : new boolean[]{true, false}) {
                assertEquals(HostGate.isHost(level, first), HostGate.canControlTime(level, first));
            }
        }
    }

    @Test
    void god_tag_bypasses_op_and_first_op_requirements() {
        assertTrue(HostGate.isHost(0, false, true));
        assertFalse(HostGate.isHost(0, false, false));
        assertTrue(HostGate.isHost(2, true, false));
    }

    @Test
    void deny_message_is_fixed() {
        assertEquals("只有房主或上帝能用这个", HostGate.DENY_MESSAGE);
    }
}
