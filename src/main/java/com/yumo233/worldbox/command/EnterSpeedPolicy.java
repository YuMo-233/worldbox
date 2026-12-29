package com.yumo233.worldbox.command;

import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.sim.SimControl;

/**
 * {@code /worldbox enter} 进沙盘时给模拟核心定速度的口径（Item 323）。
 *
 * <p>进沙盘这一步本身不碰游戏状态：模拟核心默认从暂停（speed 0）起步，玩家在沙盘里看到
 * 的就是一张不动的地图。这里给一个确定的策略：</p>
 *
 * <ul>
 *   <li>当前已有非零速度（玩家之前手动调过）→ 原样保留，绝不覆盖；
 *   <li>正式对局保留零速，包括手动暂停、选点和终局。
 *   <li>其余（无对局的空闲沙盘）→ 落到默认速度。
 * </ul>
 *
 * <p>纯 Java、不引任何 Minecraft 类，方便直接单测。</p>
 */
public final class EnterSpeedPolicy {

    private EnterSpeedPolicy() {
    }

    static int resolveSpeed(int current, GamePhase phase, int defaultSpeed) {
        return resolveSpeed(current, phase != GamePhase.IDLE, defaultSpeed);
    }

    /**
     * 算进沙盘后模拟核心应当落定的速度。
     *
     * @param current      进沙盘前模拟核心的速度
     * @param pausedByGame 当前零速是否由对局控制，包括手动暂停
     * @param defaultSpeed 没有任何前提时给的默认速度（非 0）
     * @return 应当写回 {@link SimControl#setSpeed(int)} 的速度；调用方自己判断要不要真写
     */
    public static int resolveSpeed(int current, boolean pausedByGame, int defaultSpeed) {
        if (current > 0) {
            return current;
        }
        if (pausedByGame) {
            // 对局自己要暂停时间，下个 tick 会压回 0，这里不要写一个会被立刻覆盖的值。
            return 0;
        }
        return defaultSpeed > 0 ? defaultSpeed : 1;
    }

    /**
     * 速度的回执文案，与 {@code /worldbox speed} 同一套读法：多少毫秒过一天、多少 tick 一天。
     *
     * @param speed 要描述的速度，0 表示暂停
     */
    public static String describe(int speed) {
        if (speed == 0) {
            return "速度 0：时间暂停（用 /worldbox time jump <n>d 或 /worldbox sim tick <n> 手动推）";
        }
        return "速度 " + speed + "：每 " + SimControl.speedPeriodMillis(speed) + " ms 过一天（每 "
                + (SimControl.TICKS_PER_DAY_AT_1X / speed) + " tick 一天）";
    }
}
