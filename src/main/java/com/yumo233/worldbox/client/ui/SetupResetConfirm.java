package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.net.GameSetupActionPayload;

/**
 * 「清空重来」的二次确认闸门：点一下只是把按钮变红，再点一下才真的清空。
 *
 * <p>为什么单独拎一个类：真正会丢数据的动作只有这一个，而它的判据必须能纯 JVM 断言——
 * 界面上「点一次不清空、点两次才清空」这条规则不该去起 Minecraft 才能验。所以这里不引任何
 * {@code net.minecraft} 类型（同 {@link PlacementConfirm} 的做法），时间由调用方以毫秒喂进来。</p>
 *
 * <p>为什么用墙钟毫秒而不用 {@code level.getGameTime()}：{@link DiplomacyScreen} 的二次确认跑在
 * 对局进行中，世界时间在走；这个界面常停在暂停态（选点 / 已结束），游戏时间是冻的。若照抄
 * gameTime，窗口永远差 0 毫秒，几十分钟后再点一下会被当成确认而直接清档——正好是要防的那件事。</p>
 */
public final class SetupResetConfirm {

    /** 确认窗口（毫秒）。来源是外交二次确认的 100 tick（20 tps = 5 秒），换成不受暂停影响的时间基准。 */
    public static final long CONFIRM_WINDOW_MILLIS = 5_000L;

    /** 服务端认的确认串，唯一来源在协议层。 */
    public static final String TOKEN = GameSetupActionPayload.RESET_TOKEN;

    private boolean armed;
    private long armedAtMillis;

    /** 是否处在「已点一次、等第二次」的状态（按钮该变红）。 */
    public boolean armed(long nowMillis) {
        return armed && !expired(nowMillis);
    }

    /** 上一次点下的时间戳；没在确认态时无意义。 */
    public long armedAtMillis() {
        return armedAtMillis;
    }

    private boolean expired(long nowMillis) {
        return nowMillis - armedAtMillis > CONFIRM_WINDOW_MILLIS;
    }

    /**
     * 点一下。返回 {@code true} 表示这次是「确认」，调用方可以去真的清空；
     * 返回 {@code false} 表示只是「先点了一下」，什么都不该发生。
     *
     * <p>窗口过期后再点，按「重新开始一次确认」处理，而不是当成确认——宁可多点一次，不许误清。</p>
     */
    public boolean click(long nowMillis) {
        if (armed && !expired(nowMillis)) {
            armed = false;
            return true;
        }
        armed = true;
        armedAtMillis = nowMillis;
        return false;
    }

    /** 取消待确认状态：点了别的按钮、换页、或者窗口已经过期时调用。 */
    public void cancel() {
        armed = false;
        armedAtMillis = 0L;
    }
}
