package com.yumo233.worldbox.game;

/**
 * 「落点」两条入口的汇流规则（G128）。
 *
 * <p>指令 {@code /worldbox game place} 和客户端左键点击包最终都进
 * {@link GameService#placePlayer}。自由沙盘和单人主动重开的旧选点模式沿用 {@code /worldbox setup}。</p>
 *
 * <p>纯 Java、不碰 Minecraft：单测（不起服务端）靠它盯住「两条通道同一个入口」的口径。</p>
 */
public final class PlacementChannels {

    private PlacementChannels() {
    }

    /** 落点请求该交给谁。 */
    public enum Channel {
        /** 正式对局：由 {@link GameService#placePlayer} 校验阶段。 */
        GAME,
        /** 第一批的 setup 选点：{@code SetupService.placeTribe}。 */
        SETUP
    }

    public static Channel channelFor(GamePhase phase, boolean competitiveRound) {
        return phase == GamePhase.PLACING || competitiveRound ? Channel.GAME : Channel.SETUP;
    }

    /** 该通道的服务入口方法名；单测/报告用，避免两处各写各的。 */
    public static String entryName(Channel channel) {
        return channel == Channel.GAME ? "GameService.placePlayer" : "SetupService.placeTribe";
    }
}
