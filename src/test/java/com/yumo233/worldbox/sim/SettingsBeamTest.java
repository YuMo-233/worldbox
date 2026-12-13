package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSyncService;

/**
 * {@code /worldbox ui territory beam on|off} 的服务端状态（G109）。
 *
 * <p>命令节点本身要在游戏里才注册得起来，这里测的是它背后那份状态：
 * 默认开着、能读回文本、能被 {@code setFlag("beam", ...)} 和 {@code setTerritoryBeam} 改。</p>
 */
class SettingsBeamTest {

    @Test
    void beamDefaultsToOnAndTextReadsBack() {
        SimSyncService.Settings settings = new SimSyncService.Settings();
        assertTrue(settings.territoryBeam, "光束默认开（原版远景就有光柱）");
        assertEquals("on", settings.beamText());
    }

    @Test
    void beamCanBeTurnedOffAndBackOn() {
        SimSyncService.Settings settings = new SimSyncService.Settings();
        settings.setTerritoryBeam(false);
        assertEquals("off", settings.beamText());
        assertFalse(settings.flag("beam"));
        settings.setTerritoryBeam(true);
        assertEquals("on", settings.beamText());
        assertTrue(settings.flag("beam"));

        // 走通用的 flag 开关也要能改（/worldbox ui beam on|off 那条通用路径）
        settings.setFlag("beam", false);
        assertFalse(settings.territoryBeam);
        assertEquals("off", settings.beamText());
        settings.setFlag("beam", true);
        assertEquals("on", settings.beamText());
    }
}
