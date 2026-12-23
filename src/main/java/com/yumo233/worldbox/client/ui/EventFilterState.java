package com.yumo233.worldbox.client.ui;

import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

import com.yumo233.worldbox.sim.SimEventKind;

/**
 * 档位选择状态（item 525 D 方案一期）。纯类：只装「当前选了哪一档」和自定义集合，
 * 不碰 UI，所以单测能直接跑（本仓规矩：构建与测试只在云端跑）。
 *
 * <p>三条默认决策（写在方案里，实现时照做）：</p>
 * <ol>
 *   <li>三档预设（要事 / 常规 / 全部）是「一键复位」：点一个预设，就回到该档的默认可见集合，
 *       之前在高级里做的任何自定义都丢掉——自定义只活在「高级…」里。</li>
 *   <li>「高级…」一期是灰色占位：只提供状态机和持久化，不开放 UI（理由见报告）。</li>
 *   <li>档位状态由面板侧持有并持久化，不侵入模拟侧（EventLog 环形缓冲区一字不改）。</li>
 * </ol>
 */
public final class EventFilterState {

    /** 三档预设。 */
    private EventTier.Preset preset = EventTier.Preset.KEY;

    /** 当前是否处于「自定义」态（只有点了高级才会置位，一期 UI 不开放）。 */
    private boolean custom;

    /** 自定义可见集合：空 = 自定义态下什么都显示（用户取消选择）。 */
    private final Set<SimEventKind> customKinds = EnumSet.noneOf(SimEventKind.class);

    /** 当前预设。 */
    public EventTier.Preset preset() {
        return preset;
    }

    /** 是否处于自定义态。 */
    public boolean custom() {
        return custom;
    }

    /**
     * 这一类事件当前要不要显示。自定义态看集合，预设态看档位表——都只问 EventTier。
     */
    public boolean accepts(SimEventKind kind) {
        if (custom) {
            return customKinds.contains(kind);
        }
        return preset.shows(kind);
    }

    /**
     * 切到一个预设。按默认决策 1，这是「一键复位」：自定义态和自定义集合一起清空。
     */
    public void select(EventTier.Preset next) {
        preset = next == null ? EventTier.Preset.KEY : next;
        custom = false;
        customKinds.clear();
    }

    /** 进入自定义态，并写入这一批可见集合。 */
    public void customize(Set<SimEventKind> kinds) {
        custom = true;
        customKinds.clear();
        if (kinds != null) {
            customKinds.addAll(kinds);
        }
    }

    /** 当前可见集合（预设态下是该档的显示集合，自定义态下是用户选的集合）。 */
    public Set<SimEventKind> visible() {
        if (custom) {
            return Collections.unmodifiableSet(customKinds);
        }
        EnumSet<SimEventKind> out = EnumSet.noneOf(SimEventKind.class);
        for (SimEventKind kind : SimEventKind.values()) {
            if (preset.shows(kind)) {
                out.add(kind);
            }
        }
        return out;
    }

    /** 折起来（不显示）的集合：当前可见集合的补集。 */
    public Set<SimEventKind> folded() {
        EnumSet<SimEventKind> out = EnumSet.allOf(SimEventKind.class);
        out.removeAll(visible());
        return out;
    }

    /**
     * 持久化文本。一行多个字段，沿用仓库里探针/持久化文件的「字段=值」风格，
     * 面板读不进来就回落默认档。
     */
    public String toText() {
        StringBuilder sb = new StringBuilder();
        sb.append("preset=").append(preset.name());
        sb.append(" custom=").append(custom ? "1" : "0");
        if (custom && !customKinds.isEmpty()) {
            sb.append(" kinds=");
            int i = 0;
            for (SimEventKind kind : customKinds) {
                if (i > 0) {
                    sb.append(",");
                }
                sb.append(kind.name());
                i++;
            }
        }
        return sb.toString();
    }

    /** 从持久化文本恢复；读不出预设就回落要事档（默认档）。 */
    public static EventFilterState fromText(String text) {
        EventFilterState state = new EventFilterState();
        if (text == null || text.isEmpty()) {
            return state;
        }
        for (String token : text.split("\s+")) {
            if (!token.contains("=")) {
                continue;
            }
            int eq = token.indexOf("=");
            String key = token.substring(0, eq);
            String value = token.substring(eq + 1);
            if (key.equals("preset")) {
                try {
                    state.preset = EventTier.Preset.valueOf(value);
                } catch (IllegalArgumentException ignored) {
                    // 文件里是旧版或写坏了，回落默认档，不炸面板。
                }
            } else if (key.equals("custom")) {
                state.custom = !value.equals("0");
            } else if (key.equals("kinds") && state.custom) {
                for (String kind : value.split(",")) {
                    try {
                        state.customKinds.add(SimEventKind.valueOf(kind.trim()));
                    } catch (IllegalArgumentException ignored) {
                        // 同一个：忽略写坏的条目。
                    }
                }
            }
        }
        return state;
    }
}
