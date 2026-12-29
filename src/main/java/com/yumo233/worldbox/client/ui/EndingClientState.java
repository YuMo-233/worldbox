package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.yumo233.worldbox.net.SimSnapshot;

/** 结算和成就来自同一份棋盘快照。预览独立显示，正式结果在后台继续更新。 */
public final class EndingClientState {

    private record Result(EndingData ending, List<AchievementInfo> achievements) {
        Result {
            achievements = achievements == null ? List.of() : List.copyOf(achievements);
        }
    }

    private static final Result EMPTY = new Result(null, List.of());
    private static volatile Result live = EMPTY;
    private static volatile Result preview;

    private EndingClientState() {}

    private static Result visible() {
        Result current = preview;
        return current != null ? current : live;
    }

    public static EndingData ending() {
        return visible().ending();
    }

    public static boolean hasEnding() {
        return ending() != null;
    }

    public static List<AchievementInfo> achievements() {
        return visible().achievements();
    }

    public static boolean isPreview() {
        return preview != null;
    }

    /** 名册里这一项的状态；没收到就当「未达成」，不编天数。 */
    public static AchievementInfo find(String id) {
        for (AchievementInfo info : achievements()) {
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
        for (AchievementInfo info : achievements()) {
            if (info != null && info.unlocked() && AchievementCatalog.known(info.id())) {
                ids.add(info.id());
            }
        }
        return ids;
    }

    /** 名册里已达成几项。 */
    public static int unlockedCount() {
        int count = 0;
        for (AchievementCatalog.Entry entry : AchievementCatalog.entries()) {
            if (unlocked(entry.id())) {
                count++;
            }
        }
        return count;
    }

    static void accept(SimSnapshot snapshot) {
        var unlocks = snapshot.achievements().stream()
                .map(a -> new AchievementInfo(a.id(), a.unlocked(), a.unlockedDay())).toList();
        accept(EndingData.from(snapshot.ending()), unlocks);
    }

    public static void accept(EndingData data, List<AchievementInfo> unlocks) {
        live = new Result(data, unlocks);
    }

    public static void applyPreview(EndingData data, List<AchievementInfo> unlocks) {
        preview = new Result(data, unlocks);
    }

    public static void clearPreview() {
        preview = null;
    }

    public static void reset() {
        live = EMPTY;
        preview = null;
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
