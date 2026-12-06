package com.yumo233.worldbox.game;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * G128 的单测：指令 {@code /worldbox game place} 与客户端左键点击包必须汇流到同一个服务端入口。
 *
 * <p>两个网络/指令层都只调 {@link PlacementChannels} 做分流；选点阶段走
 * {@link GameService#placePlayer}，其它阶段退回第一批的 {@code SetupService.placeTribe}。
 * 这里把口径钉死：选点阶段就是 GAME 通道、入口方法名就是 GameService.placePlayer。</p>
 */
class PlacementChannelsTest {

    @Test
    void placing_phase_routes_to_game_entry() {
        assertEquals(PlacementChannels.Channel.GAME, PlacementChannels.channelFor(GamePhase.PLACING));
        assertEquals("GameService.placePlayer", PlacementChannels.entryName(PlacementChannels.Channel.GAME));
    }

    @Test
    void non_placing_phases_keep_setup_entry() {
        for (GamePhase phase : new GamePhase[] { GamePhase.IDLE, GamePhase.RUNNING, GamePhase.ENDED }) {
            assertEquals(PlacementChannels.Channel.SETUP, PlacementChannels.channelFor(phase),
                    phase + " 下点击应退回第一批 setup 流程");
            assertEquals("SetupService.placeTribe", PlacementChannels.entryName(PlacementChannels.Channel.SETUP));
        }
    }
}
