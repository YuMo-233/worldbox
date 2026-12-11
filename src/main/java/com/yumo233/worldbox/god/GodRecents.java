package com.yumo233.worldbox.god;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 3D 快捷栏的「最近用过的能力」顺序（LRU），外加「一次都没用过时的确定性初填」。
 *
 * <p><b>纯 Java</b>：不 import 任何 {@code net.minecraft}，服务端（{@code GameSavedData} 存档）、
 * 客户端（画快捷栏）与 JUnit 共用这一份口径。</p>
 *
 * <p><b>顺序口径</b>：列表<b>第 0 位是最新用过的</b>，往后越旧；长度上限 {@link #SLOTS}。
 * 新用一个能力就把它挪到最前面，同 id 只留一份；第 10 个把最旧那个（末尾）挤掉。
 * 这样快捷栏第 1 格永远是「上一次用的」，符合「最近用过」的直觉。</p>
 *
 * <p><b>初填为什么不能用 {@code Math.random()} / {@code Collections.shuffle}（无种）</b>：
 * 同一份存档重放必须得到同一排按钮，否则「读档后栏位全变」比空着还难用。所以初填是
 * {@code (世界种子, 取第几格)} 的纯哈希 —— 跟 {@code ResidentNames} / {@code ResidentPlacement}
 * 同一套「确定性伪随机」做法，落盘里一行随机数都不存。</p>
 */
public final class GodRecents {

    /** 3D 快捷栏有几格（主人定的：跟原版快捷栏一样 9 格）。 */
    public static final int SLOTS = 9;

    /** 初填时用来区分「同一种子下的第几次抽取」的盐，改它等于换一排按钮，别动。 */
    private static final long FILL_SALT = 0x5DEE_CE66_1F3B_8A11L;

    private GodRecents() {}

    /** 所有能力协议值，按枚举声明顺序（初填与上限都按它算，保证跨端一致）。 */
    public static List<String> allIds() {
        List<String> ids = new ArrayList<>(GodActionKind.values().length);
        for (GodActionKind kind : GodActionKind.values()) {
            ids.add(kind.id());
        }
        return ids;
    }

    /**
     * 记一次使用：挪到最前面、去重、截到 {@link #SLOTS}。
     *
     * @param current 现有顺序（第 0 位最新）；可以传 {@code null}
     * @param id      刚用过的协议值；{@code null} / 不认识的值原样返回不改
     * @return 新列表（不可变）
     */
    public static List<String> touch(List<String> current, String id) {
        if (id == null || GodActionKind.fromId(id) == null) {
            return copy(current);
        }
        List<String> next = new ArrayList<>(SLOTS);
        next.add(id);
        for (String existing : copy(current)) {
            if (next.size() >= SLOTS) {
                break;
            }
            // 旧列表里可能有这一版已经删掉的能力 / 空串：顺手清掉，别让它占着一格
            if (existing == null || existing.isEmpty() || existing.equals(id)
                    || GodActionKind.fromId(existing) == null) {
                continue;
            }
            next.add(existing);
        }
        return List.copyOf(next);
    }

    /**
     * 存档里读出来是空的（老档 / 新世界）时给一排按钮：按世界种子确定性抽 {@link #SLOTS} 种。
     *
     * <p>能力总数不足 {@link #SLOTS} 时全部填上（按枚举顺序），不去重也就不可能重复。</p>
     *
     * @param worldSeed 世界种子（{@code server.overworld().getSeed()}）
     * @return 不可变列表，长度 = {@code min(SLOTS, 能力总数)}
     */
    public static List<String> initialFill(long worldSeed) {
        List<String> pool = allIds();
        int want = Math.min(SLOTS, pool.size());
        List<String> picked = new ArrayList<>(want);
        // 洗牌而不是「逐个取模」：取模会在池小的时候反复撞同一个位置，洗牌保证不重复。
        long state = mix(worldSeed ^ FILL_SALT, pool.size());
        while (picked.size() < want && !pool.isEmpty()) {
            state = mix(state, picked.size());
            int index = (int) Math.floorMod(state, pool.size());
            picked.add(pool.remove(index));
        }
        return List.copyOf(picked);
    }

    /**
     * 读档 / 开局时该用哪一排：存档里非空就照存档，空的才确定性初填。
     *
     * @param saved     存档里读出来的顺序（可能是空列表）
     * @param worldSeed 世界种子
     */
    public static List<String> orInitial(List<String> saved, long worldSeed) {
        List<String> clean = sanitize(saved);
        return clean.isEmpty() ? initialFill(worldSeed) : clean;
    }

    /**
     * 清洗：丢掉不认识的值与重复项、截到 {@link #SLOTS}（老版本 / 手改存档 / 能力被删掉时兜底）。
     */
    public static List<String> sanitize(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        List<String> out = new ArrayList<>(SLOTS);
        for (String id : raw) {
            if (out.size() >= SLOTS) {
                break;
            }
            if (id != null && GodActionKind.fromId(id) != null && !out.contains(id)) {
                out.add(id);
            }
        }
        return List.copyOf(out);
    }

    /** 一行给日志 / 门禁看的读数。 */
    public static String describe(List<String> recents) {
        List<String> clean = copy(recents);
        return String.format(Locale.ROOT, "n=%d slots=%d ids=%s", clean.size(), SLOTS,
                clean.isEmpty() ? "-" : String.join(",", clean));
    }

    private static List<String> copy(List<String> raw) {
        return raw == null || raw.isEmpty() ? List.of() : List.copyOf(raw);
    }

    /** splitmix64 一步：确定性、跨端一致、不依赖 {@code java.util.Random} 的版本细节。 */
    private static long mix(long value, long salt) {
        long z = value + 0x9E37_79B9_7F4A_7C15L * (salt + 1);
        z = (z ^ (z >>> 30)) * 0xBF58_476D_1CE4_E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D0_49BB_1331_11EBL;
        return z ^ (z >>> 31);
    }
}