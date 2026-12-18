package com.yumo233.worldbox.client.ui;

/**
 * HUD 控制条的格子口径：id → 该发哪条指令。纯静态、不碰 Minecraft 类型，单测直接钉死。
 *
 * <p>为什么单独拎出来：点半格要发的是服务端指令（{@code /worldbox speed n}、{@code /worldbox time jump n}），
 * 发错一格玩家看到的就是「点 8× 变成暂停」。云端注入点击到不了的地方（没有界面时的 tap）至少还有这份映射被单测钉住，
 * 命中判定本身在 {@link SetupHitTest} 里同样有单测。</p>
 */
public final class ControlBar {

    /** 直接选档的格子前缀：{@code ctl-speed-4} → 4 倍。 */
    public static final String SPEED_PREFIX = "ctl-speed-";
    /** 老的循环倍速芯片（点一下下一档，保留给老玩家）。 */
    public static final String CHIP_SPEED = "chip-speed";
    /** 快进一年。 */
    public static final String YEAR = "ctl-year";
    /** Item 412：「速度 ▾」展开 / 收起的开关 —— 本地开合，不推指令（命中在 AuiHud.controlTapped 里处理）。 */
    public static final String MENU_TOGGLE = "ctl-speed-toggle";

    private ControlBar() {
    }

    /** {@code ctl-speed-4} → {@code 4}；不是速度档返回 {@code -1}。 */
    public static int speedOf(String id) {
        if (id == null || !id.startsWith(SPEED_PREFIX)) {
            return -1;
        }
        try {
            return Integer.parseInt(id.substring(SPEED_PREFIX.length()));
        } catch (NumberFormatException exception) {
            return -1;
        }
    }

    /** 芯片点一下的下一档：0/暂停 → 1，1/2 → 翻倍，8 回到 1。 */
    public static int nextChipSpeed(int current) {
        return current <= 0 ? 1 : current >= 8 ? 1 : current * 2;
    }

    /**
     * 这一格该发的服务端指令（不带斜杠）；不认识的 id 返回 {@code null}。
     *
     * <p>快进一年发的是天数不是 {@code 1y}：界面口径 1 年 = 360 天（{@link GameDuration#DAYS_PER_YEAR}），
     * 而 {@code /worldbox time jump 1y} 那条老指令按 365 天算，同屏出现两种「一年」会把人绕晕。</p>
     */
    public static String command(String id, int currentSpeed) {
        if (id == null) {
            return null;
        }
        if (CHIP_SPEED.equals(id)) {
            return "worldbox speed " + nextChipSpeed(currentSpeed);
        }
        if (MENU_TOGGLE.equals(id)) {
            // 展开开关本身不发指令；5 档展开后仍按 ctl-speed-<n> 走下面那条。
            return null;
        }
        if (YEAR.equals(id)) {
            return "worldbox time jump " + GameDuration.DAYS_PER_YEAR;
        }
        int speed = speedOf(id);
        return speed < 0 ? null : "worldbox speed " + speed;
    }

    /** 这一格的日志用名：速度格子报目标速度，芯片报下一档，其它原样（{@code null} 说明不认识）。 */
    public static String logName(String id, int currentSpeed) {
        if (CHIP_SPEED.equals(id)) {
            return "倍速芯片点击 当前=" + currentSpeed + " 目标=" + nextChipSpeed(currentSpeed);
        }
        int speed = speedOf(id);
        if (speed >= 0) {
            return "控制条 速度点击 目标=" + speed + " 当前=" + currentSpeed;
        }
        if (YEAR.equals(id)) {
            return "控制条 快进一年 天=" + GameDuration.DAYS_PER_YEAR;
        }
        return null;
    }
}
