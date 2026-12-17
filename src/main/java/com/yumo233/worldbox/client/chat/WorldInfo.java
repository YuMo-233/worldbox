package com.yumo233.worldbox.client.chat;

import java.util.function.IntBinaryOperator;

import com.yumo233.yumoai.ChatTurn;
import com.yumo233.yumoai.PhotoAim;

/**
 * 一次「世界读数」快照：沙盘此刻在说的事，外加最近一次拍照对准的点（Item 191）。
 *
 * <p>为什么单独拆一个 record：读数由客户端每 tick 现抓（{@link WorldInfoSource}），
 * 而排版是纯字符串活。把排版放在这个 record 上，{@code textFor} 就只是「读一份快照、
 * 交给 text()」——单测不用开客户端、不用碰 {@code net.minecraft} 就能盖住普通轮与拍照轮
 * 两套文案。</p>
 *
 * <p>字段口径沿用 Item 121 的拍照上下文：天数 / 速度 / 视角 / 光标世界点 / 光标命中 /
 * 当前选中 / 我的政体；多出来的是 {@link #lastAim()}——拍完照之后照片不进聊天历史，
 * 玩家追一句「我在看哪」时，只有这行能告诉他刚才对准的是哪儿。</p>
 *
 * @param day              沙盘天数（{@code SimSnapshot.day()}）
 * @param speed            模拟倍速，0 = 已暂停
 * @param view             视角档位
 * @param hasPoint         光标是否打到了地面
 * @param x                光标世界点的 x（方块坐标时是方块 x）
 * @param y                光标世界点的 y
 * @param z                光标世界点的 z
 * @param blockCoordinates 光标打的是真方块坐标（近景 3D）而不是沙盘平面格
 * @param hit              光标命中的城 / 军队（没有就「无」）
 * @param selected         当前选中的城 / 军队（没有就「无」）
 * @param polity           我的政体（没有就「无」）
 * @param lastAim          最近一次拍照对准的点，没拍过就是 {@code null}
 * @param aimWho           光标世界点那一格的 whoAt 文案（Item 373：是谁的城 / 无主格 / 水面 / 山），没有空串
 * @param lastAimWho       最近一次拍照对准那一格的 whoAt 文案，没有空串
 */
public record WorldInfo(long day,
                        int speed,
                        WorldView view,
                        boolean hasPoint,
                        int x,
                        int y,
                        int z,
                        boolean blockCoordinates,
                        String hit,
                        String selected,
                        String polity,
                        PhotoAim lastAim,
                        String aimWho,
                        String lastAimWho) {

    /** 兼容旧调用（Item 191 / 121 的 12 个字段）：不带 whoAt 文案。 */
    public WorldInfo(long day, int speed, WorldView view, boolean hasPoint, int x, int y, int z,
                     boolean blockCoordinates, String hit, String selected, String polity,
                     PhotoAim lastAim) {
        this(day, speed, view, hasPoint, x, y, z, blockCoordinates, hit, selected, polity,
                lastAim, "", "");
    }

    /** 普通轮的小节标题。 */
    static final String HEADER_CHAT = "沙盘世界信息（每轮实时读数）：";

    /**
     * 拍照轮的小节标题。
     *
     * <p>刻意不写「本轮是拍照轮」——那句话 yumoai 的 {@code resolveSystemPrompt} 已经在
     * 拍照轮自己加过了（{@code PHOTO_TURN_HEADER}），这里再写一遍就是同一句出现两次。</p>
     */
    static final String HEADER_PHOTO = "沙盘世界信息（画面就是玩家刚拍的这张截图）：";

    static final String TRAILER_CHAT =
            "这几行每轮都会刷新，可以直接引用上面的天数、速度和坐标；玩家问「我在看哪」，就答上面的「最近一次拍照对准」。";
    static final String TRAILER_PHOTO =
            "照片就是玩家正看着的画面，回答可以引用上面的坐标、天数和速度。";

    /** 没东西可写时的兜底词，跟 Item 121 的选中文案保持一致。 */
    static final String NONE = "无";

    public WorldInfo {
        if (view == null) {
            view = WorldView.SANDBOX;
        }
        hit = blankToNone(hit);
        selected = blankToNone(selected);
        polity = blankToNone(polity);
        aimWho = aimWho == null ? "" : aimWho;
        lastAimWho = lastAimWho == null ? "" : lastAimWho;
    }

    /**
     * 拼给模型看的那一小节。
     *
     * @param turn 本轮：拍照轮会多一行「取景」、少一行「最近一次拍照对准」
     * @return 多行文本，行尾不带换行
     */
    public String text(ChatTurn turn) {
        boolean photo = turn != null && turn.isPhoto();
        StringBuilder out = new StringBuilder(640);
        out.append(photo ? HEADER_PHOTO : HEADER_CHAT).append('\n');
        if (photo) {
            out.append("- 取景：").append(aimText(turn.aim())).append('\n');
            String who = photoAimWho(turn.aim());
            if (!who.isEmpty()) {
                out.append("- 取景处：").append(who).append('\n');
            }
        }
        out.append("- 天数：").append(dayText()).append('\n');
        out.append("- 速度：").append(speedText()).append('\n');
        out.append("- 视角：").append(view.label()).append('\n');
        out.append("- 光标世界点：").append(pointText()).append('\n');
        out.append("- 光标命中：").append(hit).append('\n');
        out.append("- 当前选中：").append(selected).append('\n');
        out.append("- 我的政体：").append(polity).append('\n');
        if (!photo && lastAim != null) {
            out.append("- 最近一次拍照对准：").append(aimText(lastAim)).append('\n');
            if (!lastAimWho.isEmpty()) {
                out.append("- 最近一次拍照对准处：").append(lastAimWho).append('\n');
            }
        }
        out.append(photo ? TRAILER_PHOTO : TRAILER_CHAT);
        return out.toString();
    }

    /** 「第 N 天」；拿不到天数照实说，不编数。 */
    public String dayText() {
        return day >= 0L ? "第 " + day + " 天" : "未知";
    }

    /** 「N 倍速」/「已暂停」。 */
    public String speedText() {
        return speed > 1 ? speed + " 倍速" : (speed == 0 ? "已暂停" : "1 倍速");
    }

    /** 光标世界点的三态文案。 */
    public String pointText() {
        if (!hasPoint) {
            return "没打到地面（光标对着天空或沙盘外面）";
        }
        if (blockCoordinates) {
            return "方块坐标 (" + x + ", " + y + ", " + z + ")";
        }
        return "沙盘平面格 (" + x + ", " + z + ")，地表 y=" + y;
    }

    /**
     * 取景坐标的统一说法，直接借 {@link PhotoAim#text()}——拍照轮的「取景」和普通轮的
     * 「最近一次拍照对准」用同一句话，模型不会看到两种口径。
     */
    static String aimText(PhotoAim aim) {
        return aim == null || !aim.hasPoint() ? "没打到地面" : aim.text();
    }

    /**
     * 拍照轮「取景处是谁」：优先用按下快门那一格（{@code lastAim}）现算好的 whoAt 文案；
     * 对不上时退到当前光标点；都没有就空串（不写这行）。
     */
    String photoAimWho(PhotoAim aim) {
        if (aim == null || !aim.hasPoint()) {
            return "";
        }
        if (lastAim != null && lastAim.hasPoint() && !lastAimWho.isEmpty()
                && lastAim.x() == aim.x() && lastAim.z() == aim.z()) {
            return lastAimWho;
        }
        if (hasPoint && aim.x() == x && aim.z() == z) {
            return aimWho;
        }
        return "";
    }

    /**
     * 按下快门那一刻定取景坐标（照搬 Item 121 的取点分级）。
     *
     * <p>顺序是「近景真方块 &gt; 屏幕射线打到的沙盘平面 &gt; 光标指着的城/军队 &gt; 没打到」。
     * 四级都不中就给 {@link PhotoAim#none()}，<b>绝不拿 0 兜底</b>——(0, 0) 是沙盘里
     * 真实存在的一格，编出来的坐标会让模型一本正经地讲错地方。</p>
     *
     * <p>纯函数，不碰客户端：{@code block} / {@code flat} / {@code entityXZ} 由调用方
     * 各自探一遍再传进来，单测就能把四种情况全摆一遍。</p>
     *
     * @param view      当前视角档位
     * @param block     近景命中的方块（{@code PhotoAim.block(...)}），没命中传 {@code null}
     * @param flat      屏幕射线打到的沙盘平面格 {@code [x, z]}，没打到传 {@code null}
     * @param entityXZ  光标指着的城/军队所在的 {@code [x, z]}，没有传 {@code null}
     * @param surfaceY  (x, z) 处的地表高度查询
     */
    public static PhotoAim pickAim(WorldView view,
                                   PhotoAim block,
                                   int[] flat,
                                   int[] entityXZ,
                                   IntBinaryOperator surfaceY) {
        if (view == WorldView.NEAR && block != null && block.hasPoint()) {
            return block;
        }
        int[] here = flat != null ? flat : entityXZ;
        if (here != null) {
            return PhotoAim.flat(here[0], Math.max(0, surfaceY.applyAsInt(here[0], here[1])), here[1]);
        }
        return PhotoAim.none();
    }

    private static String blankToNone(String raw) {
        return raw == null || raw.isBlank() ? NONE : raw;
    }
}
