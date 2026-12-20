package com.yumo233.worldbox.god;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 工单 A 的规则单测：开卡只认本局房主、关卡维持 op≥2、两边都不沾就没权限。
 *
 * <p>直接测 {@link GodAccess} 的纯判定（测试源集里没有 MC），三情形一条不漏。</p>
 */
class GodAccessTest {

    @Test
    void cardOnOnlyTheHostOfThisRoundMayUseGodTools() {
        assertTrue(GodAccess.allowed(true, true, false), "开卡后房主不需要 op");
        assertTrue(GodAccess.allowed(true, true, true), "房主同时是 op 也行");
        assertFalse(GodAccess.allowed(true, false, true), "开卡后别的 op 不算");
        assertFalse(GodAccess.allowed(true, false, false), "开卡后普通玩家不算");
    }

    @Test
    void cardOffKeepsTheOldPermissionTwoGate() {
        assertTrue(GodAccess.allowed(false, false, true), "关卡 op≥2 照旧");
        assertTrue(GodAccess.allowed(false, true, true), "关卡房主够 op 也行");
        assertFalse(GodAccess.allowed(false, true, false), "关卡房主没有 op 也不行");
        assertFalse(GodAccess.allowed(false, false, false), "关卡普通玩家不行");
    }

    @Test
    void cardIsTheOnlySwitch() {
        // 卡从关到开，同一个「非房主的 op」立刻失权 —— 规则卡一热生效就靠这一条。
        boolean opButNotHost = false;
        assertTrue(GodAccess.allowed(false, opButNotHost, true), "关卡时这个 op 照旧有权限");
        assertFalse(GodAccess.allowed(true, opButNotHost, true), "开卡后同一个 op 立刻失权");
    }

    /**
     * Item 314：被拒时回哪句话。开卡后被拒只能是因为「不是房主」，
     * 必须说「只有房主能动这个世界」；关卡时维持老文案不动。
     */
    @Test
    void denialNamesTheHostWhenTheCardIsOn() {
        // 「含 op」不是参数：op 只在卡关着时才进判定，这里钉的就是「开卡后 op 不影响文案」。
        assertEquals("只有房主能动这个世界", GodAccess.denyMessage(true, false), "开卡 + 非房主");
        assertEquals(GodTools.DENY_MESSAGE, GodAccess.denyMessage(false, false), "关卡 + 没 op：老文案");
        assertEquals(GodTools.DENY_MESSAGE, GodAccess.denyMessage(false, true), "关卡 + 房主没 op：老文案");
    }

    /**
     * Item 494：开放清单的动作级闸门。卡开着时房主恒可；非房主只对「开放过」的动作放行，
     * 没开放的动作照旧被挡（op 也不顶用）。
     */
    @Test
    void sharedWhitelistGatesEachActionForNonHost() {
        assertTrue(GodAccess.allowed(true, false, false, true), "开放过的动作，非房主该放行");
        assertFalse(GodAccess.allowed(true, false, false, false), "没开放的动作，非房主不该放行");
        assertTrue(GodAccess.allowed(true, true, false, false), "房主对任何动作恒可，哪怕没开放");
        assertFalse(GodAccess.allowed(true, false, true, false), "卡开着时 op 也不顶用，开放才算");
        assertFalse(GodAccess.allowed(false, false, false, true), "卡关着维持老规矩：非房主没 op 不算");
    }

    /**
     * Item 494：被拒文案要能区分「清单非空却没开放这一项」与「清单本来就空」。
     * 前者说「房主没把这个动作开放给你」，后者维持「只有房主能动这个世界」。
     */
    @Test
    void denialSeparatesNotSharedFromHostOnly() {
        assertEquals(GodTools.NOT_SHARED_MESSAGE, GodAccess.denyMessage(true, false, true),
                "清单非空却没开放这一项：说房主没开放");
        assertEquals("只有房主能动这个世界", GodAccess.denyMessage(true, false, false),
                "清单本来就空：维持只有房主能动");
        assertEquals(GodTools.DENY_MESSAGE, GodAccess.denyMessage(false, false, true),
                "卡关着：维持老文案");
    }
}
