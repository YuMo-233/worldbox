package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 终局结算 / 成就的<b>唯一读取点</b>（Item 304 只做界面，字段归 Item 302）。
 *
 * <p>这份状态跟 {@link GameUiClientState} 分开：那边是「每帧一份、发多少收多少」的对局快照，
 * 结算数据一把只在结束时来一次，混在一起会让「有没有结算数据」和「有没有对局快照」互相背锅。
 * 排序 / 截断不在这里做，读的时候问 {@link EndingRows}。</p>
 *
 * <p><b>唯一的注入缝</b>是 {@link #accept}：302 的收包处（或服务端推 payload 的地方）调它一次，
 * 面板下一 tick 就换成真数据。{@link #ending()} 返回 {@code null} 就是「字段还没接进来」，
 * 界面走空态 —— 空态不是异常，是本 Item 的交付形态。</p>
 *
 * <p>{@link #applyPreview} 只给 <b>截图夹具</b>用（{@code /worldbox ending preview ...}），
 * 面板上会挂一枚「预览」角标。预览期间 {@link #accept} 不生效（否则真数据一进来就把
 * 正在拍的那一屏换掉）。302 接完以后，本类的 preview 一段连同夹具类一起删。</p>
 */
public final class EndingClientState {

    private static volatile EndingData ending;
    private static volatile List<AchievementInfo> achievements = List.of();
    private static volatile boolean preview;

    private EndingClientState() {}

    /** 本局结算数据；{@code null} = 字段还没接进来（界面走空态）。 */
    public static EndingData ending() {
        return ending;
    }

    public static boolean hasEnding() {
        return ending != null;
    }

    /** 服务端给的成就状态（可能比名册少，也可能带名册外的 id；界面按 {@link AchievementCatalog} 排）。 */
    public static List<AchievementInfo> achievements() {
        return achievements;
    }

    /** 现在显示的是不是夹具数据（面板角标 + 读数读它）。 */
    public static boolean isPreview() {
        return preview;
    }

    /** 名册里这一项的状态；没收到就当「未达成」，不编天数。 */
    public static AchievementInfo find(String id) {
        for (AchievementInfo info : achievements) {
            if (info != null && info.id() != null && info.id().equals(id)) {
                return info;
            }
        }
        return null;
    }

    /** 名册外 / 没收到的 id 一律算没达成（跟 {@link #unlockedIds()} 同一把尺子）。 */
    public static boolean unlocked(String id) {
        if (!AchievementCatalog.known(id)) {
            return false;
        }
        AchievementInfo info = find(id);
        return info != null && info.unlocked();
    }

    /** 已解锁的成就 id（只留名册里认得的，别的算噪音）。 */
    public static Set<String> unlockedIds() {
        Set<String> ids = new LinkedHashSet<>();
        for (AchievementInfo info : achievements) {
            if (info != null && info.unlocked() && AchievementCatalog.known(info.id())) {
                ids.add(info.id());
            }
        }
        return ids;
    }

    /** 名册里已达成几项（界面写「2/5」）。 */
    public static int unlockedCount() {
        int count = 0;
        for (AchievementCatalog.Entry entry : AchievementCatalog.entries()) {
            if (unlocked(entry.id())) {
                count++;
            }
        }
        return count;
    }

    /**
     * <b>真字段的接入口</b>（Item 302）：收到结算 / 成就就调一次。
     *
     * <p>一次把两样都给，是为了让「结算界面」和「成就列表」永远读同一份快照 —— 分两次注入，
     * 中间那一帧就会出现「结算说天下归一、成就还写着未达成」的自相矛盾。</p>
     *
     * @param data         本局结算；{@code null} 表示服务端说「还没有结算数据」
     * @param unlocks      成就状态；{@code null} 当空表
     */
    public static void accept(EndingData data, List<AchievementInfo> unlocks) {
        if (preview) {
            // 夹具在跑：真数据先放着，别把正在拍的那一屏换掉
            return;
        }
        ending = data;
        achievements = unlocks == null ? List.of() : List.copyOf(unlocks);
    }

    /** 夹具入口：把一份假数据塞进同一条渲染路径（面板会挂「预览」角标）。 */
    public static void applyPreview(EndingData data, List<AchievementInfo> unlocks) {
        preview = true;
        ending = data;
        achievements = unlocks == null ? List.of() : List.copyOf(unlocks);
    }

    /** 退出夹具：回到「字段还没接进来」的空态。 */
    public static void clearPreview() {
        preview = false;
        ending = null;
        achievements = List.of();
    }

    /** 断开连接 / 换存档：全清。 */
    public static void reset() {
        preview = false;
        ending = null;
        achievements = List.of();
    }

    /** 读数用：把名册按「id=已达成/未达成」打成一串（门禁 grep 它）。 */
    public static String describeCatalog() {
        List<String> parts = new ArrayList<>();
        for (AchievementCatalog.Entry entry : AchievementCatalog.entries()) {
            AchievementInfo info = find(entry.id());
            parts.add(entry.id() + "=" + (info != null && info.unlocked() ? "已达成" : "未达成"));
        }
        return String.join("|", parts);
    }
}
