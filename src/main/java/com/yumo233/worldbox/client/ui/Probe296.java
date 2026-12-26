package com.yumo233.worldbox.client.ui;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.sighs.apricityui.init.Element;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

import com.yumo233.worldbox.client.pixel.CreaturePixelLayer;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.client.render.CreatureRenderSuppression;

/**
 * item 296 的读数探针：{@code /worldbox probe296 <panel|select|log|filter|click|camera>}。
 *
 * <p>画面门禁不许看图猜，只能读数：面板上那三行折算有没有字、日志每行带没带城名国名、
 * 点一行镜头动没动、野兽色点画了几个 —— 全在这里打成一行行 {@code [probe296] ...}，
 * 场景脚本 grep 这些行，门禁脚本判读数。命中华东照抄既有探针的写法：
 * 一行一个键值，键名写死，值不做二次加工。</p>
 */
public final class Probe296 {

    private Probe296() {}

    /** {@code /worldbox probe296 ...} 这一支。 */
    public static LiteralArgumentBuilder<CommandSourceStack> build() {
        return Commands.literal("probe296")
                .then(Commands.literal("panel").executes(context -> {
                    panel(context.getSource());
                    return 1;
                }))
                // 只认 id：选城 / 选军由快照自己认（不把 SELECT_* 的数值写进场景脚本）
                .then(Commands.literal("select")
                        .then(Commands.argument("id", IntegerArgumentType.integer())
                                .executes(context -> {
                                    select(context.getSource(),
                                            IntegerArgumentType.getInteger(context, "id"));
                                    return 1;
                                })))
                .then(Commands.literal("log").executes(context -> {
                    log(context.getSource());
                    return 1;
                }))
                .then(Commands.literal("filter")
                        .then(Commands.argument("which", StringArgumentType.word())
                                .then(Commands.argument("on", IntegerArgumentType.integer())
                                        .executes(context -> {
                                            filter(context.getSource(),
                                                    StringArgumentType.getString(context, "which"),
                                                    IntegerArgumentType.getInteger(context, "on") != 0);
                                            return 1;
                                        }))))
                .then(Commands.literal("tier")
                        .then(Commands.argument("preset", StringArgumentType.word())
                                .executes(context -> {
                                    tier(context.getSource(),
                                            StringArgumentType.getString(context, "preset"));
                                    return 1;
                                })))
                .then(Commands.literal("click")
                        .then(Commands.argument("row", IntegerArgumentType.integer())
                                .executes(context -> {
                                    click(context.getSource(),
                                            IntegerArgumentType.getInteger(context, "row"));
                                    return 1;
                                })))
                .then(Commands.literal("clickcity").executes(context -> {
                    clickCity(context.getSource());
                    return 1;
                }))
                .then(Commands.literal("badges").executes(context -> {
                    badges(context.getSource());
                    return 1;
                }))
                // 让生产路径真挤起来：只注入份数，纹章点由渲染路径自己发布
                .then(Commands.literal("crowd")
                        .then(Commands.argument("copies", IntegerArgumentType.integer(1))
                                .executes(context -> {
                                    crowd(context.getSource(),
                                            IntegerArgumentType.getInteger(context, "copies"));
                                    return 1;
                                })))
                .then(Commands.literal("camera").executes(context -> {
                    camera(context.getSource());
                    return 1;
                }))
                .then(Commands.literal("creatures").executes(context -> {
                    creatures(context.getSource());
                    return 1;
                }))
                // Item 548：画面门禁 off 帧开关。0 = 不画生物/居民（只影响客户端渲染，模拟状态
                // 一动不动），1 = 正常画。同机位「有 / 无」两张图做差，才是真·渲染差分。
                .then(Commands.literal("rendercreatures")
                        .then(Commands.argument("on", IntegerArgumentType.integer())
                                .executes(context -> {
                                    renderCreatures(context.getSource(),
                                            IntegerArgumentType.getInteger(context, "on") != 0);
                                    return 1;
                                })))
                // Item 548 场景隔离：按实体类型 id 隐藏（逗号分隔；空串 = 清空）。门禁 on 帧只留目标物种。
                .then(Commands.literal("renderhide")
                        .then(Commands.argument("ids", StringArgumentType.greedyString())
                                .executes(context -> {
                                    renderHide(context.getSource(),
                                            StringArgumentType.getString(context, "ids"));
                                    return 1;
                                })))
                // Item 525：名字样式规则自检（固定样例，不吃世界种子的随机名字）
                .then(Commands.literal("style").executes(context -> {
                    style(context.getSource());
                    return 1;
                }));
    }

    private static void panel(CommandSourceStack source) {
        SimSnapshot snapshot = SimClientState.snapshot();
        int kind = SimClientState.selectedKind();
        int id = SimClientState.selectedId();
        sim(source, "PANEL kind=" + kind + " id=" + id
                + " city=" + (snapshot == null ? "-" : cityName(snapshot, kind, id))
                + " battle=" + SelectionPanel.probeBattle());
    }

    /**
     * 选中一座城 / 一支军队。{@code id<=0} 时自动挑快照里第一座城。
     *
     * <p>为什么不让调用方传 kind：{@code SELECT_CITY / SELECT_ARMY} 的数值是内部约定，
     * 场景脚本里写死数字，改一次枚举就整条门禁假红。</p>
     */
    private static void select(CommandSourceStack source, int id) {
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            sim(source, "SELECT ok=0 reason=nosnapshot");
            return;
        }
        int kind;
        int target = id;
        if (target > 0 && snapshot.city(target) != null) {
            kind = SimSnapshot.SELECT_CITY;
        } else if (target > 0 && snapshot.army(target) != null) {
            kind = SimSnapshot.SELECT_ARMY;
        } else if (!snapshot.cities().isEmpty()) {
            kind = SimSnapshot.SELECT_CITY;
            target = snapshot.cities().get(0).id();
        } else {
            sim(source, "SELECT ok=0 reason=nocity");
            return;
        }
        SimClientState.setLocalSelection(kind, target);
        sim(source, "SELECT ok=1 kind=" + kind + " id=" + target);
    }

    private static void log(CommandSourceStack source) {
        sim(source, "LOG-FILTER war=" + (EventLogPanel.filterWar() ? 1 : 0)
                + " mine=" + (EventLogPanel.filterMine() ? 1 : 0)
                + " rows=" + EventLogPanel.ROWS);
        for (int i = 0; i < EventLogPanel.ROWS; i++) {
            SimSnapshot.EventInfo event = EventLogPanel.rowEvent(i);
            if (event == null) {
                continue;
            }
            Element.DOMRect rect = EventLogPanel.rowBox(i);
            sim(source, "LOG row=" + i
                    + " x=" + oneDecimal(rect == null ? -1 : rect.x)
                    + " y=" + oneDecimal(rect == null ? -1 : rect.y)
                    + " w=" + oneDecimal(rect == null ? -1 : rect.width)
                    + " h=" + oneDecimal(rect == null ? -1 : rect.height)
                    + " day=" + event.day()
                    + " city=" + (EventLogPanel.rowHasCity(i) ? 1 : 0)
                    + " where=" + EventLogPanel.rowWhereText(i)
                    + " text=" + EventLogPanel.rowText(i));
        }
        Element.DOMRect war = EventLogPanel.chipBox(true);
        Element.DOMRect mine = EventLogPanel.chipBox(false);
        sim(source, "LOG-CHIP war_x=" + oneDecimal(war == null ? -1 : war.x)
                + " war_y=" + oneDecimal(war == null ? -1 : war.y)
                + " mine_x=" + oneDecimal(mine == null ? -1 : mine.x)
                + " mine_y=" + oneDecimal(mine == null ? -1 : mine.y));
        Element.DOMRect root = EventLogPanel.rootBox();
        Element.DOMRect more = EventLogPanel.moreBox();
        sim(source, "LOG-FOLD expanded=" + (EventLogPanel.foldExpanded() ? 1 : 0)
                + " visible=" + EventLogPanel.visibleRowCount()
                + " hidden=" + EventLogPanel.hiddenRowCount()
                + " height=" + oneDecimal(root == null ? -1 : root.height)
                + " more=" + (more == null ? 0 : 1)
                + " more_w=" + oneDecimal(more == null ? -1 : more.width)
                + " more_h=" + oneDecimal(more == null ? -1 : more.height));
        // item 525：当前档位、折叠行、专名下划线
        int shownRows = 0, foldedRows = 0;
        for (int i = 0; i < EventLogPanel.ROWS; i++) {
            if (EventLogPanel.rowFold(i)) {
                foldedRows++;
            } else if (!EventLogPanel.rowText(i).isEmpty()) {
                shownRows++;
            }
        }
        sim(source, "LOG-TIER preset=" + EventLogPanel.tierPresetName()
                + " shown=" + shownRows
                + " folded=" + foldedRows);
        for (int i = 0; i < EventLogPanel.ROWS; i++) {
            if (EventLogPanel.rowFold(i)) {
                long[] range = EventLogPanel.foldRange(i);
                sim(source, "LOG-FOLDROW index=" + i
                        + " dayFrom=" + range[0]
                        + " dayTo=" + range[1]
                        + " count=" + range[2]
                        + " text=" + EventLogPanel.rowText(i));
            } else if (!EventLogPanel.rowText(i).isEmpty()) {
                sim(source, "LOG-STYLE row=" + i
                        + " text=" + EventLogPanel.rowText(i)
                        + " quote=" + EventLogPanel.rowQuoteCount(i)
                        + " underline=" + EventLogPanel.rowUnderlineCount(i)
                        + " bold=" + EventLogPanel.rowBoldCount(i)
                        + " names=" + EventLogPanel.rowNameInfo(i));
            }
        }
    }

    private static void filter(CommandSourceStack source, String which, boolean on) {
        EventLogPanel.setFilter(!"mine".equalsIgnoreCase(which), on);
        sim(source, "LOG-FILTER war=" + (EventLogPanel.filterWar() ? 1 : 0)
                + " mine=" + (EventLogPanel.filterMine() ? 1 : 0));
    }

    /** 切一档（KEY / NORMAL / ALL），和点菜单同一条路；探针 / 场景脚本用它。 */
    private static void tier(CommandSourceStack source, String preset) {
        try {
            EventLogPanel.setTierPreset(preset.toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException e) {
            sim(source, "LOG-TIER ok=0 reason=unknown preset=" + preset);
            return;
        }
        sim(source, "LOG-TIER ok=1 preset=" + EventLogPanel.tierPresetName());
    }

    /**
     * Item 525：名字样式的规则自检 —— 拿两条固定样例（「青禾自治领」带通名「自治领」、
     * 「铁原部」带通名「部」）走生产同一套 {@link EventRichText#runs}，把加粗段数、
     * 下划线段数、「」对数与专名/通名切分一起打出来。样例写死是为了让门禁不吃
     * 世界种子的随机名字，随机名字那条由 {@code log} 的 LOG-STYLE 行覆盖。
     */
    private static void style(CommandSourceStack source) {
        String raw = "青禾自治领与铁原部交战";
        java.util.List<String> names = java.util.List.of("青禾自治领", "铁原部");
        java.util.List<EventRichText.Run> runs = EventRichText.runs(raw, names);
        int bold = 0;
        int underline = 0;
        for (EventRichText.Run run : runs) {
            if (run.bold()) {
                bold++;
            }
            if (run.underline()) {
                underline++;
            }
        }
        String plain = EventRichText.plain(runs);
        int quote = 0;
        for (int i = 0; i < plain.length(); i++) {
            if (plain.charAt(i) == EventRichText.OPEN) {
                quote++;
            }
        }
        StringBuilder nb = new StringBuilder();
        for (String name : names) {
            if (nb.length() > 0) {
                nb.append(";");
            }
            nb.append(name).append(":").append(EntityNames.coreLength(name))
                    .append(":").append(EntityNames.genericLength(name));
        }
        sim(source, "LOG-SYNTH raw=" + raw + " bold=" + bold + " underline=" + underline
                + " quote=" + quote + " names=" + nb + " plain=" + plain);
    }

    /**
     * 点第一行「点得出城」的日志：旷野事件（狼吃羊 / 野兽出现）也带坐标，但那些坐标
     * 上没有城，点了也飞不动 —— 所以先按坐标能不能对上城挑一行，日志里没城事就退回第 0 行
     * （门禁照样判红，不掩盖）。
     */
    private static void clickCity(CommandSourceStack source) {
        int row = 0;
        for (int i = 0; i < EventLogPanel.ROWS; i++) {
            if (EventLogPanel.rowHasCity(i)) {
                row = i;
                break;
            }
        }
        click(source, row);
    }

    private static void click(CommandSourceStack source, int row) {
        double beforeX = cameraX();
        double beforeZ = cameraZ();
        boolean hit = EventLogPanel.clickRow(row);
        SimSnapshot.EventInfo event = EventLogPanel.rowEvent(row);
        sim(source, "LOG-CLICK row=" + row + " hit=" + (hit ? 1 : 0)
                + " event_x=" + (event == null ? Integer.MIN_VALUE : event.x())
                + " event_z=" + (event == null ? Integer.MIN_VALUE : event.z())
                + " before=" + oneDecimal(beforeX) + "," + oneDecimal(beforeZ)
                + " after=" + oneDecimal(cameraX()) + "," + oneDecimal(cameraZ()));
    }

    private static void camera(CommandSourceStack source) {
        sim(source, "CAMERA x=" + oneDecimal(cameraX()) + " y=" + oneDecimal(cameraY())
                + " z=" + oneDecimal(cameraZ()));
    }

    /**
     * 门禁读数：纹章点只读<b>生产发布</b>出来的那一份。
     *
     * <p>挤掉牌这件事由渲染路径自己算（先 {@code probe296 crowd N} 注入份数，渲染路径下一帧
     * 走 avoidOverlaps → badgesForDropped → publishBadges）；探针这里一个点都不往
     * {@link NameplateOverlay} 里塞，所以 {@code PLATE-BADGE-ONE src=live} 只可能是生产线的输出，
     * 合成样本单独走 {@code src=probe}（见下面 SAMPLE 那两行）。</p>
     */
    private static void badges(CommandSourceStack source) {
        int real = NameplateRenderer.lastScreenBoxCount();
        int injected = NameplateRenderer.probeCrowdCopies();
        java.util.List<NameplateOverlay.Badge> list = NameplateOverlay.publishedBadges();
        sim(source, "PLATE-CROWD real=" + real + " injected=" + injected
                + " dropped=" + list.size());
        sim(source, "PLATE-BADGE count=" + list.size());
        for (NameplateOverlay.Badge badge : list) {
            sim(source, "PLATE-BADGE-ONE src=live " + badgeLine(badge));
        }
        // 读完把注入撤掉，画面别一直挂着叠起来的牌
        NameplateRenderer.probeClearCrowd();
        // 固定机位下三块牌未必真撞上：直接让第一座城 / 第一支军走一遍「挤不下」那条分支
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            return;
        }
        if (!snapshot.cities().isEmpty()) {
            SimSnapshot.CityInfo city = snapshot.cities().get(0);
            sim(source, "PLATE-BADGE-SAMPLE src=probe "
                    + badgeLine(NameplateRenderer.probeBadge(SimSnapshot.SELECT_CITY, city.id(), 640, 320)));
        }
        if (!snapshot.armies().isEmpty()) {
            SimSnapshot.ArmyInfo army = snapshot.armies().get(0);
            sim(source, "PLATE-BADGE-SAMPLE src=probe "
                    + badgeLine(NameplateRenderer.probeBadge(SimSnapshot.SELECT_ARMY, army.id(), 700, 360)));
        }
    }

    private static void crowd(CommandSourceStack source, int copies) {
        NameplateRenderer.probeInjectCrowd(copies);
        sim(source, "PLATE-CROWD-INJECT copies=" + NameplateRenderer.probeCrowdCopies()
                + " real=" + NameplateRenderer.lastScreenBoxCount());
    }

    private static String badgeLine(NameplateOverlay.Badge badge) {
        return "x=" + badge.x() + " y=" + badge.y()
                + " color=" + Integer.toHexString(badge.color() & 0xFFFFFF)
                + " label=" + badge.label();
    }

    private static void creatures(CommandSourceStack source) {
        SimSnapshot snapshot = SimClientState.snapshot();
        sim(source, "CREATURE-DOT sheep=" + CreaturePixelLayer.sheepDots()
                + " wolf=" + CreaturePixelLayer.wolfDots()
                + " snapshot_ok=" + (snapshot == null ? 0 : 1));
    }

    private static String cityName(SimSnapshot snapshot, int kind, int id) {
        if (kind == SimSnapshot.SELECT_CITY) {
            SimSnapshot.CityInfo city = snapshot.city(id);
            return city == null ? "-" : city.name();
        }
        if (kind == SimSnapshot.SELECT_ARMY) {
            SimSnapshot.ArmyInfo army = snapshot.army(id);
            return army == null ? "-" : "army" + army.id();
        }
        return "-";
    }

    private static double cameraX() {
        LocalPlayer player = Minecraft.getInstance().player;
        return player == null ? -1 : player.getX();
    }

    private static double cameraY() {
        LocalPlayer player = Minecraft.getInstance().player;
        return player == null ? -1 : player.getY();
    }

    private static double cameraZ() {
        LocalPlayer player = Minecraft.getInstance().player;
        return player == null ? -1 : player.getZ();
    }

    private static String oneDecimal(double value) {
        return String.format(java.util.Locale.ROOT, "%.1f", value);
    }

    private static void sim(CommandSourceStack source, String line) {
        source.sendSuccess(() -> Component.literal("[probe296] " + line), false);
    }

    /**
     * Item 548：翻客户端「不画生物」渲染开关。只改渲染，不改模拟状态 —— 生物 / 居民实体照常
     * tick、照常在世界里，只是这一帧渲染时跳过。门禁靠它拍 off 帧（{@code 0}），拍完翻回 {@code 1}。
     */
    private static void renderCreatures(CommandSourceStack source, boolean render) {
        CreatureRenderSuppression.setHideCreatures(!render);
        sim(source, "RENDER-CREATURES hide=" + (render ? 0 : 1));
    }

    /**
     * Item 548 场景隔离：整组替换「按类型 id 隐藏」的集合。ids 用逗号分隔、空串表示清空。
     * 场景脚本拍某物种前把其余物种 + 居民翻进隐藏集合，on 帧就只剩目标那一团。
     */
    private static void renderHide(CommandSourceStack source, String ids) {
        java.util.List<String> list = new java.util.ArrayList<>();
        if (!ids.trim().equalsIgnoreCase("none")) {
            for (String part : ids.split(",")) {
                String s = part.trim();
                if (!s.isEmpty()) {
                    list.add(s);
                }
            }
        }
        CreatureRenderSuppression.setHiddenTypes(list);
        sim(source, "RENDER-HIDE " + (list.isEmpty() ? "-" : String.join(",", list)));
    }
}
