package com.yumo233.worldbox.god;

import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * 上帝面板上的一个能力（Item 200 第三块）。
 *
 * <p>这个枚举是「面板按钮 → 服务端动作」这条边的<b>唯一清单</b>：页面 {@code god.html} 里的
 * 按钮 id、{@link com.yumo233.worldbox.net.GodActionPayload} 里传的字符串、服务端
 * {@link GodActionService} 的分派、单测的断言，全部读这一份。加一个能力只改这里 + 页面多一个
 * 按钮，别处不会各抄一份清单。</p>
 *
 * <p><b>为什么是字符串 id 而不是 ordinal</b>：id 一旦发到线上就得稳定，插一个新枚举常量不该
 * 让旧客户端点错按钮。{@link #id()} 是协议值，{@link #name()} 是实现细节。</p>
 *
 * <p><b>本类不引用任何 {@code net.minecraft} / AUI 类型</b>：单测源集里没有 MC 也能直接跑
 * （跟 {@link GodAccess} 一样的用意）。</p>
 *
 * <p><b>能做什么由已合并的门槛说了算</b>：这里只列「面板上有哪些入口」，
 * 真正能不能动世界仍然是各服务（{@link SculptService}、{@link SettleService}、
 * {@link OrderService}、{@link DisasterService}）里那条 {@link GodPermissions} 判定。
 * 面板只是入口，不绕过它。</p>
 */
public enum GodActionKind {

    // ---- 捏地形（报告 §4.2 World Shaping 那一类里我们已有的四个） ----
    /** 抬高地形（{@code /worldbox sculpt raise <半径> <量>}）。 */
    SCULPT_RAISE("sculpt.raise", Group.TERRAIN, false),
    /** 降低地形（{@code /worldbox sculpt lower}）。 */
    SCULPT_LOWER("sculpt.lower", Group.TERRAIN, false),
    /** 铲平地形（{@code /worldbox sculpt flatten}）。 */
    SCULPT_FLATTEN("sculpt.flatten", Group.TERRAIN, false),
    /** 撤销上一次捏地形（{@code /worldbox sculpt undo}）。 */
    SCULPT_UNDO("sculpt.undo", Group.TERRAIN, false),

    // ---- 文明（报告 §4.2 Noosphere 里的建城 / 扩张 / 开战） ----
    /** 在你指的地儿放移民建城（{@code /worldbox settle}）。 */
    SETTLE("settle", Group.CIV, false),
    /** 给选中的城下令扩张（{@code /worldbox order expand}）。 */
    ORDER_EXPAND("order.expand", Group.CIV, true),
    /** 给选中的城下令打最近的别国城（{@code /worldbox order attack}）。 */
    ORDER_ATTACK("order.attack", Group.CIV, true),

    // ---- 灾害·地动类（工单 B 已合并的三灾，见 DisasterService） ----
    /** 放火（{@code /worldbox disaster fire}）。 */
    DISASTER_FIRE("disaster.fire", Group.DISASTER, false),
    /** 播瘟疫（{@code /worldbox disaster plague}）。 */
    DISASTER_PLAGUE("disaster.plague", Group.DISASTER, false),
    /** 地震（{@code /worldbox disaster quake}）。 */
    DISASTER_QUAKE("disaster.quake", Group.DISASTER, false),

    // ---- 灾害·气象类（Item 694 补齐剩下的三灾，见 DisasterService） ----
    /** 旱灾（{@code /worldbox disaster drought}）。 */
    DISASTER_DROUGHT("disaster.drought", Group.CALAMITY, false),
    /** 洪灾（{@code /worldbox disaster flood}）。 */
    DISASTER_FLOOD("disaster.flood", Group.CALAMITY, false),
    /** 虫灾（{@code /worldbox disaster swarm}）。 */
    DISASTER_SWARM("disaster.swarm", Group.CALAMITY, false),

    // ---- 旁观视角（{@code /worldbox god on|off}，见 WorldBoxCommands） ----
    /** 切旁观者模式（自由飞）。 */
    VIEW_GOD_ON("view.god_on", Group.VIEW, false),
    /** 退出旁观，回创造模式并落回地面。 */
    VIEW_GOD_OFF("view.god_off", Group.VIEW, false);

    /**
     * 面板上的分类（报告 §8.2 的左侧分类条，落成一行 tab）。
     *
     * <p>Item 694：灾害分两类（地动 / 气象），每类 ≤ 4 个，保证一行装得下。</p>
     */
    public enum Group {
        TERRAIN("terrain"),
        CIV("civ"),
        DISASTER("disaster"),
        /** 气象类灾害：旱 / 涝 / 虫（与 DISASTER 地动类分开，各 ≤ 4 个）。 */
        CALAMITY("calamity"),
        VIEW("view");

        private final String htmlSuffix;

        Group(String htmlSuffix) {
            this.htmlSuffix = htmlSuffix;
        }

        /** 页面里 tab 元素的 id 后缀：{@code god-cat-<这个>}。 */
        public String htmlSuffix() {
            return htmlSuffix;
        }
    }

    private final String id;
    private final Group group;
    private final boolean needsCity;

    GodActionKind(String id, Group group, boolean needsCity) {
        this.id = id;
        this.group = group;
        this.needsCity = needsCity;
    }

    /** 协议值（上线后不许改）。 */
    public String id() {
        return id;
    }

    /**
     * 把房主写的「开放给非房主的动作」解析成集合。逗号 / 中文逗号 / 空白分隔；
     * 每个 token 可以是动作 id（{@code sculpt.raise}）或分类名（{@code terrain}），认不出的忽略。
     */
    public static Set<GodActionKind> parseShare(String raw) {
        Set<GodActionKind> kinds = new LinkedHashSet<>();
        if (raw == null || raw.isBlank()) {
            return kinds;
        }
        for (String token : raw.split("[,，\s]+")) {
            String t = token.trim().toLowerCase(Locale.ROOT);
            if (t.isEmpty()) {
                continue;
            }
            GodActionKind kind = fromId(t);
            if (kind != null) {
                kinds.add(kind);
                continue;
            }
            for (GodActionKind k : values()) {
                if (k.group.htmlSuffix().equals(t)) {
                    kinds.add(k);
                }
            }
        }
        return kinds;
    }

    /**
     * 规范化开放清单：展开分类、按动作 id 去重、逗号连接；有任何认不出的 token 返回 {@code null}。
     * 规则校验与存档都走这一份，存进来的就是「能直接解析」的规范串。
     */
    public static String normalizeShare(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        Set<GodActionKind> kinds = new LinkedHashSet<>();
        for (String token : raw.split("[,，\s]+")) {
            String t = token.trim().toLowerCase(Locale.ROOT);
            if (t.isEmpty()) {
                continue;
            }
            GodActionKind kind = fromId(t);
            if (kind != null) {
                kinds.add(kind);
                continue;
            }
            boolean hit = false;
            for (GodActionKind k : values()) {
                if (k.group.htmlSuffix().equals(t)) {
                    kinds.add(k);
                    hit = true;
                }
            }
            if (!hit) {
                return null;
            }
        }
        return String.join(",", kinds.stream().map(GodActionKind::id).toList());
    }

    /** 可写进规则的全部 token（动作 id + 分类名），校验失败的回话用。 */
    public static String shareHint() {
        Set<String> tokens = new LinkedHashSet<>();
        for (GodActionKind k : values()) {
            tokens.add(k.id());
            tokens.add(k.group.htmlSuffix());
        }
        return String.join("、", tokens);
    }

    /** 捏地形模式 → 对应的上帝动作（{@code SculptService} 权限闸门用）。 */
    public static GodActionKind sculptKind(SculptPlan.Mode mode) {
        if (mode == SculptPlan.Mode.RAISE) {
            return SCULPT_RAISE;
        }
        if (mode == SculptPlan.Mode.LOWER) {
            return SCULPT_LOWER;
        }
        return SCULPT_FLATTEN;
    }

    /** 灾害 → 对应的上帝动作（{@code DisasterService} 权限闸门用）。 */
    public static GodActionKind disasterKind(DisasterKind kind) {
        if (kind == DisasterKind.FIRE) {
            return DISASTER_FIRE;
        }
        if (kind == DisasterKind.PLAGUE) {
            return DISASTER_PLAGUE;
        }
        if (kind == DisasterKind.QUAKE) {
            return DISASTER_QUAKE;
        }
        if (kind == DisasterKind.DROUGHT) {
            return DISASTER_DROUGHT;
        }
        if (kind == DisasterKind.FLOOD) {
            return DISASTER_FLOOD;
        }
        return DISASTER_SWARM;
    }

    /** 属于哪一类（决定点哪个 tab 才看得见）。 */
    public Group group() {
        return group;
    }

    /** 要不要先选中一座城（是的话没选中时按钮置灰）。 */
    public boolean needsCity() {
        return needsCity;
    }

    /**
     * 页面里能力按钮的 id：{@code god-cell-<name 小写下划线换连字符>}。
     *
     * <p>跟常量名绑定（不是跟 {@link #id()} 绑定）：页面里 12 个按钮是静态写死的行池，
     * 名字改了页面也要跟着改，这正是我们想要的「改一处就编译期/页面级联提醒」。</p>
     */
    public String htmlId() {
        return "god-cell-" + name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /**
     * 能力图标名（{@code assets/worldbox/textures/gui/icons/<这个>.png}）：{@code god-<name 小写下划线换连字符>}。
     *
     * <p>高清 Twemoji（CC-BY 4.0），与 {@link #htmlId()} 同一套命名，只是少了 {@code cell} 那一段；
     * 页面里写 {@code /worldbox/icons/<iconName>.png}，两边的对应关系由 {@code GodIconAssetTest} 钉死。</p>
     */
    public String iconName() {
        return "god-" + name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    /** 按协议值找；认不出来返回 {@code null}（服务端会回一行「不认识的动作」，不抛异常）。 */
    public static GodActionKind fromId(String id) {
        if (id == null) {
            return null;
        }
        for (GodActionKind kind : values()) {
            if (kind.id.equals(id)) {
                return kind;
            }
        }
        return null;
    }

    /**
     * 按页面按钮 id（{@link #htmlId()}）找；认不出来返回 {@code null}。
     *
     * <p>客户端命中框日志用的是这个 id（{@code god-hitbox god-cell-sculpt-raise …}），
     * 跟页面上的 DOM id 同一串，云端脚本 {@code grep} 一眼就对得上；点击回来时再翻成枚举。</p>
     */
    public static GodActionKind fromHtmlId(String htmlId) {
        if (htmlId == null) {
            return null;
        }
        for (GodActionKind kind : values()) {
            if (kind.htmlId().equals(htmlId)) {
                return kind;
            }
        }
        return null;
    }
}
