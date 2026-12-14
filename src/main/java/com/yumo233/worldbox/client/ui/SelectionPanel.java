package com.yumo233.worldbox.client.ui;

import java.util.List;

import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.SimRules;

/**
 * 右上角的选中信息面板（item 98）：纯读的 AUI 平面文档，不拦鼠标、不抢焦点，
 * 数字全部来自服务端快照 —— 不为这块面板去改模拟逻辑（缺的东西都在快照里补过了：
 * 同盟等级 v4、行军速度 v4）。
 *
 * <p>选城显示：城市名 / 所属政体 / 人口·容量 / 驻军 / 城墙 / 粮食 / 联盟等级；
 * 选军队显示：所属政体 / 兵力 / 来源城 / 目标城（没有目标显示「驻扎」）/ 每步行进格数。
 * 没选中就不画，只留一次例外：本次进沙盘还没选过东西时，标题下面露一行上手引导。
 * {@code /worldbox ui panel off} 可以整个关掉。</p>
 */
public final class SelectionPanel {

    private static final String PATH = "worldbox/hud/panel.html";

    private static Document doc;
    private static String lastKey = "";
    private static String lastLabelsKey = "";
    private static long generation = -1L;
    private static int retryCooldown;
    private static boolean warned;
    private static int lastKind = Integer.MIN_VALUE;

    /** 引导行当前显隐；{@code null} = 这张文档还没写过。 */
    private static Boolean hintVisible;

    private SelectionPanel() {}

    /** 每客户端 tick 调一次（由 {@link SandboxHud#onClientTick} 驱动）。 */
    public static void tick() {
        AuiHud.bootstrap();
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            detach();
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || !snapshot.panel()) {
            detach();
            return;
        }
        int kind = SimClientState.selectedKind();
        int id = SimClientState.selectedId();
        boolean hasSelection = kind == SimSnapshot.SELECT_CITY || kind == SimSnapshot.SELECT_ARMY;
        if (hasSelection) {
            SelectionHintState.markSelected();
        }
        boolean hint = SelectionHintState.shouldShow(hasSelection);
        // 没选中、引导也给过了：整块不画，跟 item 98 原来的行为一致。
        if (!hasSelection && !hint) {
            detach();
            return;
        }
        if (!ensureDocument()) {
            return;
        }
        showHint(hint);
        update(snapshot, kind, id);
    }

    /** 面板文档活着没（调试 / 截图脚本读它）。 */
    public static boolean available() {
        return doc != null && doc.isActive();
    }

    /** 拆掉文档。{@link AuiHud#remove(String)} 也会调它。 */
    public static void detach() {
        if (doc != null) {
            ApricityUI.removeDocument(PATH);
        }
        doc = null;
        lastKey = "";
        lastLabelsKey = "";
        lastKind = Integer.MIN_VALUE;
        generation = -1L;
        hintVisible = null;
    }

    private static boolean ensureDocument() {
        if (doc != null && doc.isActive()) {
            return true;
        }
        if (retryCooldown > 0) {
            retryCooldown--;
            return false;
        }
        doc = Document.create(PATH);
        if (doc == null) {
            doc = null;
            retryCooldown = 100;
            if (!warned) {
                warned = true;
                WorldBoxMod.LOGGER.warn("worldbox 选中信息页面没建出来（{}），面板先不显示", PATH);
            }
            return false;
        }
        lastKey = "";
        lastLabelsKey = "";
        lastKind = Integer.MIN_VALUE;
        generation = -1L;
        hintVisible = null;
        return true;
    }

    private static void update(SimSnapshot snapshot, int kind, int id) {
        long refresh = doc.getRefreshGeneration();
        if (refresh != generation) {
            generation = refresh; // 资源重载后 DOM 是新的一张白纸
            lastKey = "";
            lastLabelsKey = "";
            lastKind = Integer.MIN_VALUE;
            hintVisible = null;
        }
        applyLabels();
        if (kind != SimSnapshot.SELECT_CITY && kind != SimSnapshot.SELECT_ARMY) {
            showRows(kind); // 没选中：两组明细行都藏掉，面板只留标题和那行上手引导
            lastKind = kind;
            return;
        }

        boolean geometryChanged = kind != lastKind;
        StringBuilder key = new StringBuilder().append(kind).append(':').append(id);
        if (kind == SimSnapshot.SELECT_CITY) {
            SimSnapshot.CityInfo city = snapshot.city(id);
            key.append('|').append(city == null ? -1 : city.population())
                    .append('|').append(city == null ? -1 : city.food())
                    .append('|').append(city == null ? -1 : city.troops())
                    .append('|').append(city == null ? -1 : city.walls())
                    .append('|').append(city == null ? -1 : city.tier());
            key.append('|').append(polityLevel(snapshot, city == null ? 0 : city.polityId()));
        } else {
            SimSnapshot.ArmyInfo army = snapshot.army(id);
            key.append('|').append(army == null ? -1 : army.strength())
                    .append('|').append(army == null ? -1 : army.polityId())
                    .append('|').append(army == null ? -1 : army.x())
                    .append('|').append(army == null ? -1 : army.z())
                    .append('|').append(army == null ? 0 : army.targetCityId())
                    .append('|').append(snapshot.marchSpeed());
        }
        if (geometryChanged) {
            lastKind = kind;
            showRows(kind);
        }
        if (geometryChanged || !key.toString().equals(lastKey)) {
            lastKey = key.toString();
            applyValues(snapshot, kind, id);
        }
    }

    /** 标签文案跟着语言文件走（只在文档换 / 语言换的时候写一遍）。 */
    private static void applyLabels() {
        String labelsKey = Component.translatable("worldbox.panel.title").getString();
        if (labelsKey.equals(lastLabelsKey)) {
            return;
        }
        lastLabelsKey = labelsKey;
        setText(doc, "sel-title", tr("worldbox.panel.title"));
        setText(doc, "lb-city", tr("worldbox.panel.city"));
        setText(doc, "lb-polity", tr("worldbox.panel.polity"));
        setText(doc, "lb-pop", tr("worldbox.panel.population"));
        setText(doc, "lb-troops", tr("worldbox.panel.troops"));
        setText(doc, "lb-walls", tr("worldbox.panel.walls"));
        setText(doc, "lb-food", tr("worldbox.panel.food"));
        setText(doc, "lb-alliance", tr("worldbox.panel.alliance"));
        setText(doc, "lb-apolity", tr("worldbox.panel.polity"));
        setText(doc, "lb-astrength", tr("worldbox.panel.strength"));
        setText(doc, "lb-home", tr("worldbox.panel.home"));
        setText(doc, "lb-target", tr("worldbox.panel.target"));
        setText(doc, "lb-march", tr("worldbox.panel.march"));
    }

    /** 选城只留城那几行，选军队只留军队那几行。 */
    private static void showRows(int kind) {
        toggleClass(doc, "wb-selcity", kind == SimSnapshot.SELECT_CITY);
        toggleClass(doc, "wb-selarmy", kind == SimSnapshot.SELECT_ARMY);
    }

    /**
     * 引导行的显隐，跟数值一样只在状态真变了的时候写一次 DOM。
     *
     * <p>{@code null} = 这张文档还没写过：文档刚建出来、或资源重载换了新 DOM 时
     * 缓存是空的，必须重新写一遍。</p>
     */
    private static void showHint(boolean visible) {
        if (hintVisible != null && hintVisible == visible) {
            return;
        }
        hintVisible = visible;
        toggleClass(doc, "wb-selhint", visible);
    }

    private static void applyValues(SimSnapshot snapshot, int kind, int id) {
        if (kind == SimSnapshot.SELECT_CITY) {
            SimSnapshot.CityInfo city = snapshot.city(id);
            if (city == null) {
                clearCityValues();
                return;
            }
            int capacity = SimRules.capacityFor(1.0d);
            setText(doc, "sel-city", "#" + city.id() + " " + city.name());
            setText(doc, "sel-polity", polityName(snapshot, city.polityId()));
            setText(doc, "sel-pop", city.population() + " / " + capacity);
            setText(doc, "sel-troops", Integer.toString(city.troops()));
            setText(doc, "sel-walls", Integer.toString(city.walls()));
            setText(doc, "sel-food", Integer.toString(city.food()));
            setText(doc, "sel-alliance", allianceText(snapshot, city.polityId()));
            clearArmyValues();
        } else {
            SimSnapshot.ArmyInfo army = snapshot.army(id);
            if (army == null) {
                clearArmyValues();
                return;
            }
            setText(doc, "sel-apolity", polityName(snapshot, army.polityId()));
            setText(doc, "sel-astrength", Integer.toString(army.strength()));
            setText(doc, "sel-home", cityName(snapshot, army.homeCityId()));
            if (army.marching() && army.targetCityId() != 0) {
                setText(doc, "sel-target", cityName(snapshot, army.targetCityId()));
            } else {
                setText(doc, "sel-target", tr("worldbox.panel.garrison"));
            }
            setText(doc, "sel-march", tr("worldbox.panel.march_value", snapshot.marchSpeed()));
            clearCityValues();
        }
    }

    private static void clearCityValues() {
        setText(doc, "sel-city", "-");
        setText(doc, "sel-polity", "-");
        setText(doc, "sel-pop", "-");
        setText(doc, "sel-troops", "-");
        setText(doc, "sel-walls", "-");
        setText(doc, "sel-food", "-");
        setText(doc, "sel-alliance", "-");
    }

    private static void clearArmyValues() {
        setText(doc, "sel-apolity", "-");
        setText(doc, "sel-astrength", "-");
        setText(doc, "sel-home", "-");
        setText(doc, "sel-target", "-");
        setText(doc, "sel-march", "-");
    }

    private static String allianceText(SimSnapshot snapshot, int polityId) {
        SimSnapshot.PolityInfo polity = snapshot.polity(polityId);
        if (polity == null || polity.allianceLevel() <= 0) {
            return tr("worldbox.panel.none");
        }
        return tr("worldbox.panel.alliance_level", polity.allianceLevel());
    }

    private static String polityName(SimSnapshot snapshot, int polityId) {
        SimSnapshot.PolityInfo polity = snapshot.polity(polityId);
        return polity == null ? tr("worldbox.panel.none") : polity.name();
    }

    private static String cityName(SimSnapshot snapshot, int cityId) {
        if (cityId == 0) {
            return tr("worldbox.panel.none");
        }
        SimSnapshot.CityInfo city = snapshot.city(cityId);
        return city == null ? "#" + cityId : city.name();
    }

    private static int polityLevel(SimSnapshot snapshot, int polityId) {
        SimSnapshot.PolityInfo polity = snapshot.polity(polityId);
        return polity == null ? 0 : polity.allianceLevel();
    }

    private static void toggleClass(Document document, String className, boolean visible) {
        for (Element element : document.getElementsByClassName(className)) {
            if (element == null) {
                continue;
            }
            if (visible) {
                element.getClassList().remove("wb-hidden");
            } else {
                element.getClassList().add("wb-hidden");
            }
        }
    }

    private static void setText(Document document, String id, String value) {
        Element element = document.getElementById(id);
        if (element == null) {
            return;
        }
        String text = value == null || value.isEmpty() ? "-" : value;
        if (!text.equals(element.getTextContent())) {
            element.setTextContent(text);
        }
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }
}