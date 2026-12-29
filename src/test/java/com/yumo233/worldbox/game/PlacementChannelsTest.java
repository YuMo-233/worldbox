package com.yumo233.worldbox.game;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * G128 的单测：指令 {@code /worldbox game place} 与客户端左键点击包必须汇流到同一个服务端入口。
 *
 * <p>多人对局的落点都由 {@link GameService#placePlayer} 校验阶段，
 * 自由沙盘和单人主动重开的旧选点模式保留 {@code SetupService.placeTribe}。</p>
 */
class PlacementChannelsTest {

    @Test
    void all_match_phases_route_to_game_entry() {
        for (GamePhase phase : new GamePhase[] { GamePhase.PLACING, GamePhase.RUNNING, GamePhase.ENDED }) {
            assertEquals(PlacementChannels.Channel.GAME, PlacementChannels.channelFor(phase, true), phase.name());
        }
        assertEquals(PlacementChannels.Channel.GAME, PlacementChannels.channelFor(GamePhase.PLACING, false));
        assertEquals("GameService.placePlayer", PlacementChannels.entryName(PlacementChannels.Channel.GAME));
    }

    @Test
    void noncompetitive_legacy_setup_keeps_its_entry() {
        for (GamePhase phase : new GamePhase[] { GamePhase.IDLE, GamePhase.RUNNING, GamePhase.ENDED }) {
            assertEquals(PlacementChannels.Channel.SETUP, PlacementChannels.channelFor(phase, false), phase.name());
        }
        assertEquals("SetupService.placeTribe", PlacementChannels.entryName(PlacementChannels.Channel.SETUP));
    }
}
