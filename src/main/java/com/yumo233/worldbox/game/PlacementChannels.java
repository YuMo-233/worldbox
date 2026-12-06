package com.yumo233.worldbox.game;

/**
 * 「落点」两条入口的汇流规则（G128）。
 *
 * <p>指令 {@code /worldbox game place} 和客户端左键点击包最终都进
 * {@link GameService#placePlayer}，不许各写一套校验。对局选点阶段之外的点击仍退回第一批的
 * {@code /worldbox setup} 流程，老按钮不断。</p>
 *
 * <p>纯 Java、不碰 Minecraft：单测（不起服务端）靠它盯住「两条通道同一个入口」的口径。</p>
 */
public final class PlacementChannels {

    private PlacementChannels() {
    }

    /** 落点请求该交给谁。 */
    public enum Channel {
        /** 对局选点：{@link GameService#placePlayer}。 */
        GAME,
        /** 第一批的 setup 选点：{@code SetupService.placeTribe}。 */
        SETUP
    }

    public static Channel channelFor(GamePhase phase) {
        return phase == GamePhase.PLACING ? Channel.GAME : Channel.SETUP;
    }

    /** 该通道的服务入口方法名；单测/报告用，避免两处各写各的。 */
    public static String entryName(Channel channel) {
        return channel == Channel.GAME ? "GameService.placePlayer" : "SetupService.placeTribe";
    }
}
