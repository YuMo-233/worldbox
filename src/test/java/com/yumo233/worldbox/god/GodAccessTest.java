package com.yumo233.worldbox.god;

import static org.junit.jupiter.api.Assertions.assertFalse;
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
}
