package com.yumo233.worldbox.client.ui;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.element.Img;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.layout.Size;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.neoforged.fml.loading.FMLPaths;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.client.setup.SetupClientState;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.SimRules;

/** 共用一张可拖动面板。明确点选优先于悬停，移动鼠标不改变点选。 */
public final class SelectionPanel {

    private static final String PATH = "worldbox/hud/panel.html";

    private static Document doc;
    private static String lastKey = "";
    private static String lastLabelsKey = "";
    private static long generation = -1L;
    private static int retryCooldown;
    private static boolean warned;
    private static int lastKind = Integer.MIN_VALUE;
    private static int lastSelectedId = Integer.MIN_VALUE;

    /** 引导行当前显隐；{@code null} = 这张文档还没写过。 */
    private static Boolean hintVisible;

    // ---- Item 411：主次分层（常态默认收起核心 ≤5 行 + 可点「+N」展开；展开态只在会话内记） ----
    /** 会话内的展开记忆：{@code false} = 默认收起（核心 ≤5 行），{@code true} = 点过「+N」展开过。 */
    private static boolean foldExpanded;

    // ---- Item 372 评论 e4958：顶端把手拖动（状态机在下面，纯数学在 SelectionDrag） ----
    /** 拖动把手元素 id（panel.html 的 {@code #sel-handle}：选中信息面板顶端那一条）。 */
    public static final String HANDLE_ID = "sel-handle";
    /** 拖过之后记住的位置（GUI 像素左上角）；{@code null} = 还没拖过，走 hud.css 的默认锚点。 */
    private static double[] customPos;
    private static boolean dragging;
    private static double grabDx;
    private static double grabDy;
    private static boolean stateLoaded;
    /** 上一次写进 inline style 的位置：值没变就不重复写，省得每 tick 触发重排。 */
    private static double appliedPosX = Double.NaN;
    private static double appliedPosY = Double.NaN;

    private SelectionPanel() {}

    /** 每客户端 tick 调一次（由 {@link SandboxHud#onClientTick} 驱动）。 */
    public static void tick() {
        AuiHud.bootstrap();
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            InspectionCard.reset();
            detach();
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || !snapshot.hud() || !snapshot.panel() || EndingPanel.available()) {
            detach();
            return;
        }
        int kind = SimClientState.selectedKind();
        int id = SimClientState.selectedId();
        boolean strategic = kind == SimSnapshot.SELECT_CITY || kind == SimSnapshot.SELECT_ARMY;
        var individual = strategic ? null : IndividualSelection.details(minecraft);
        InspectionCard card = null;
        if (strategic || individual != null) {
            SelectionHintState.markSelected();
            if (individual != null) card = InspectionCard.individual(individual, snapshot);
        } else if (ViewPhase.overview(minecraft) || SetupClientState.selecting()) {
            card = InspectionCard.hover(minecraft, dragging);
        } else if (!SelectionHintState.shouldShow(false)) {
            detach();
            return;
        }
        if (!ensureDocument()) {
            return;
        }
        applySavedPosition();
        update(snapshot, kind, id, card);
    }

    /** 面板文档活着没（调试 / 截图脚本读它）。 */
    public static boolean available() {
        return doc != null && doc.isActive();
    }

    static boolean contains(double x, double y) {
        var box = rootBox();
        return box != null && x >= box.x && x < box.x + box.width && y >= box.y && y < box.y + box.height;
    }

    public static Element.DOMRect rootBox() {
        if (doc == null || !doc.isActive()) {
            return null;
        }
        Element root = doc.getElementById("selpanel");
        if (root == null || root.getClassList().contains("wb-hidden")) {
            return null;
        }
        Element.DOMRect box = root.getBoundingClientRect();
        // 文档建出来了但还没布过局、或被 CSS 藏着时根矩形是 (0,0,0,0) —— 当作「不在屏上」；
        // 否则让位算式会把零尺寸的「弹窗」当真占位，白白把旁边的块挤走。
        return box == null || box.width <= 0.5 || box.height <= 0.5 ? null : box;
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
        lastCard = null;
        dragging = false;
        appliedPosX = Double.NaN;
        appliedPosY = Double.NaN;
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
        lastCard = null;
        appliedPosX = Double.NaN;
        appliedPosY = Double.NaN;
        return true;
    }

    private static void update(SimSnapshot snapshot, int kind, int id, InspectionCard card) {
        long refresh = doc.getRefreshGeneration();
        if (refresh != generation) {
            generation = refresh; // 资源重载后 DOM 是新的一张白纸
            lastKey = "";
            lastLabelsKey = "";
            lastKind = Integer.MIN_VALUE;
            hintVisible = null;
            lastCard = null;
        }
        applyLabels();
        boolean strategic = kind == SimSnapshot.SELECT_CITY || kind == SimSnapshot.SELECT_ARMY;
        showHint(!strategic && card == null);
        if (!strategic) {
            if (kind != lastKind) {
                showRows(kind);
                resetDetailScroll();
                lastKind = kind;
                lastKey = "";
            }
            if (!java.util.Objects.equals(card, lastCard)) {
                if (lastCard == null || card == null || lastCard.individual() != card.individual()) resetDetailScroll();
                renderCard(card);
            }
            return;
        }
        if (lastCard != null) renderCard(null);

        boolean geometryChanged = kind != lastKind;
        if (geometryChanged || id != lastSelectedId) {
            resetDetailScroll();
            lastSelectedId = id;
        }
        StringBuilder key = new StringBuilder().append(kind).append(':').append(id);
        if (kind == SimSnapshot.SELECT_CITY) {
            SimSnapshot.CityInfo city = snapshot.city(id);
            key.append('|').append(city == null ? -1 : city.population())
                    .append('|').append(city == null ? -1 : city.food())
                    .append('|').append(city == null ? -1 : city.troops())
                    .append('|').append(city == null ? -1 : city.walls())
                    .append('|').append(city == null ? -1 : city.tier())
                    .append('|').append(city == null ? -1 : city.happiness())
                    .append('|').append(city == null ? -1 : city.tech())
                    .append('|').append(city == null ? -1 : city.territoryRadius());
            key.append('|').append(polityLevel(snapshot, city == null ? 0 : city.polityId()));
            // 来袭军也进 key：换了一支军队来打 / 它涨了兵 / 换了盟级，战报都得重算
            SimSnapshot.ArmyInfo incoming = city == null ? null : incomingArmy(snapshot, city);
            key.append('|').append(incoming == null ? -1 : incoming.id())
                    .append('|').append(incoming == null ? -1 : incoming.strength())
                    .append('|').append(incoming == null ? -1 : polityLevel(snapshot, incoming.polityId()));
        } else {
            SimSnapshot.ArmyInfo army = snapshot.army(id);
            key.append('|').append(army == null ? -1 : army.strength())
                    .append('|').append(army == null ? -1 : army.polityId())
                    .append('|').append(army == null ? -1 : army.x())
                    .append('|').append(army == null ? -1 : army.z())
                    .append('|').append(army == null ? 0 : army.targetCityId())
                    .append('|').append(snapshot.marchSpeed())
                    .append('|').append(polityLevel(snapshot, army == null ? 0 : army.polityId()));
            // 目标城的守方数值也进 key：城补了墙 / 换了城策 / 换了盟级，折算跟着变
            SimSnapshot.CityInfo target = army == null || army.targetCityId() <= 0
                    ? null : snapshot.city(army.targetCityId());
            key.append('|').append(target == null ? -1 : target.id())
                    .append('|').append(target == null ? -1 : target.troops())
                    .append('|').append(target == null ? -1 : target.walls())
                    .append('|').append(target == null ? -1 : target.policy())
                    .append('|').append(target == null ? -1 : target.tier())
                    .append('|').append(target == null ? -1 : polityLevel(snapshot, target.polityId()));
        }
        if (geometryChanged) {
            lastKind = kind;
            showRows(kind);
        }
        if (geometryChanged || !key.toString().equals(lastKey)) {
            lastKey = key.toString();
            applyValues(snapshot, kind, id);
            applyBattle(snapshot, kind, id);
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
        setText(doc, "lb-happiness", tr("worldbox.panel.happiness"));
        setText(doc, "lb-tech", tr("worldbox.panel.tech"));
        setText(doc, "lb-tier", tr("worldbox.panel.tier"));
        setText(doc, "lb-territory", tr("worldbox.panel.territory"));
        setText(doc, "lb-apolity", tr("worldbox.panel.polity"));
        setText(doc, "lb-astrength", tr("worldbox.panel.strength"));
        setText(doc, "lb-home", tr("worldbox.panel.home"));
        setText(doc, "lb-target", tr("worldbox.panel.target"));
        setText(doc, "lb-march", tr("worldbox.panel.march"));
        setText(doc, "lb-attack", tr("worldbox.panel.fold"));
        setText(doc, "lb-factors", tr("worldbox.panel.factors"));
        setText(doc, "lb-report", tr("worldbox.panel.report"));
    }

    /** 选城只留城那几行，选军队只留军队那几行。 */
    private static InspectionCard lastCard;

    private static void renderCard(InspectionCard card) {
        lastCard = card;
        setText(doc, "sel-title", card == null ? tr("worldbox.panel.title") : card.title());
        for (int i = 0; i < InspectionCard.MAX_ROWS; i++) {
            var row = doc.getElementById("inspect-" + i);
            if (row == null) continue;
            if (card == null || i >= card.rows().size()) {
                row.getClassList().add("wb-hidden");
                continue;
            }
            row.getClassList().remove("wb-hidden");
            setText(doc, "inspect-label-" + i, card.rows().get(i).label());
            setText(doc, "inspect-value-" + i, card.rows().get(i).value());
        }
    }

    private static void showRows(int kind) {
        toggleClass(doc, "wb-selx", kind == SimSnapshot.SELECT_CITY || kind == SimSnapshot.SELECT_ARMY);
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
            setText(doc, "sel-happiness", Integer.toString(city.happiness()));
            setText(doc, "sel-tech", Integer.toString(city.tech()));
            setText(doc, "sel-tier", Integer.toString(city.tier()));
            setText(doc, "sel-territory", Integer.toString(city.territoryRadius()));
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
        setText(doc, "sel-happiness", "-");
        setText(doc, "sel-tech", "-");
        setText(doc, "sel-tier", "-");
        setText(doc, "sel-territory", "-");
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

    /**
     * 攻 / 防折算、倍率明细、人话战报（item 296）。
     *
     * <p>算式与 {@code SandboxSim#resolveBattle} 一模一样，只是不掷 jitter，所以给的是区间：
     * 面板上写的是「按这套乘数能打出多少」，而不是假装知道这一场掷出了几。
     * 选城时若真有一支军队指着它，就两侧都给；选军队时若定了目标城，也给两侧。</p>
     */
    private static void applyBattle(SimSnapshot snapshot, int kind, int id) {
        BattleFolding.Fold attack = null;
        BattleFolding.Fold defense = null;
        // 这支军队到底点没点目标城：只给攻方一侧时靠它区分「还没挑城」和「挑了自家城」
        boolean targetPicked = false;
        if (kind == SimSnapshot.SELECT_CITY) {
            SimSnapshot.CityInfo city = snapshot.city(id);
            if (city != null) {
                defense = BattleFolding.defense(city, allianceLevelOf(snapshot, city.polityId()));
                SimSnapshot.ArmyInfo incoming = incomingArmy(snapshot, city);
                if (incoming != null) {
                    attack = BattleFolding.attack(incoming, armyLabel(snapshot, incoming),
                            allianceLevelOf(snapshot, incoming.polityId()));
                }
            }
        } else if (kind == SimSnapshot.SELECT_ARMY) {
            SimSnapshot.ArmyInfo army = snapshot.army(id);
            if (army != null) {
                attack = BattleFolding.attack(army, armyLabel(snapshot, army),
                        allianceLevelOf(snapshot, army.polityId()));
                SimSnapshot.CityInfo target = army.targetCityId() > 0
                        ? snapshot.city(army.targetCityId()) : null;
                targetPicked = target != null;
                // 打自己人（同王国）不算攻防对战，不给守方折算
                if (target != null && target.polityId() != army.polityId()) {
                    defense = BattleFolding.defense(target,
                            allianceLevelOf(snapshot, target.polityId()));
                }
            }
        }
        setText(doc, "sel-attack", foldText(attack, defense));
        setText(doc, "sel-factors", attack != null ? BattleFolding.factors(attack)
                : defense == null ? "-" : BattleFolding.factors(defense));
        setText(doc, "sel-report", BattleFolding.report(attack, defense, targetPicked));
    }

    private static String foldText(BattleFolding.Fold attack, BattleFolding.Fold defense) {
        if (attack != null && defense != null) {
            return BattleFolding.brief("worldbox.panel.side_attack", attack) + " / "
                    + BattleFolding.brief("worldbox.panel.side_defense", defense);
        }
        if (attack != null) {
            return BattleFolding.brief("worldbox.panel.side_attack", attack);
        }
        if (defense != null) {
            return BattleFolding.brief("worldbox.panel.side_defense", defense);
        }
        return "-";
    }

    private static int allianceLevelOf(SimSnapshot snapshot, int polityId) {
        SimSnapshot.PolityInfo polity = snapshot.polity(polityId);
        return polity == null ? 0 : polity.allianceLevel();
    }

    /** 指着这座城的<b>敌军</b>（同王国的增援不算来袭）。 */
    private static SimSnapshot.ArmyInfo incomingArmy(SimSnapshot snapshot, SimSnapshot.CityInfo city) {
        if (city == null) {
            return null;
        }
        for (SimSnapshot.ArmyInfo army : snapshot.armies()) {
            if (army.targetCityId() == city.id() && army.polityId() != city.polityId()) {
                return army;
            }
        }
        return null;
    }

    private static String armyLabel(SimSnapshot snapshot, SimSnapshot.ArmyInfo army) {
        SimSnapshot.CityInfo home = army.homeCityId() > 0 ? snapshot.city(army.homeCityId()) : null;
        SimSnapshot.PolityInfo polity = snapshot.polity(army.polityId());
        String owner = polity == null ? tr("worldbox.panel.none") : polity.name();
        return home == null ? owner : owner + "·" + home.name();
    }

    /** 探针：那三行折算现在写着什么（{@code 折算|明细|战报}）。 */
    public static String probeBattle() {
        return readText("sel-attack") + "|" + readText("sel-factors") + "|" + readText("sel-report");
    }

    private static String readText(String id) {
        Element element = doc == null ? null : doc.getElementById(id);
        return element == null ? "" : element.getTextContent();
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

    // ------------------------------------------------------------------
    // 面板滚动（item 258：四行决策指标落在折线以下，只能滚出来）
    // ------------------------------------------------------------------

    /** 四行决策指标的行 id，顺序跟面板里的行序一致。 */
    private static final String[] DECISION_ROWS = {
            "sel-row-happiness", "sel-row-tech", "sel-row-tier", "sel-row-territory"};

    private static void resetDetailScroll() {
        Element details = doc.getElementById("sel-details");
        if (details != null) details.setScrollTop(0);
    }

    /** 从当前显示的组测量滚轮步长，选中军队时城行隐藏。 */
    private static double rowStep() {
        String first = lastKind == SimSnapshot.SELECT_ARMY ? "sel-row-apolity" : "sel-row-city";
        Element row = doc == null ? null : doc.getElementById(first);
        Element.DOMRect rect = row == null ? null : row.getBoundingClientRect();
        return rect == null || rect.height <= 0 ? 18.0d : rect.height;
    }

    /** 滚动值夹到 [0, scrollHeight - clientHeight]，跟 AUI 自己夹的口径一致。 */
    private static double clampScroll(Element panel, double value) {
        double limit = Math.max(0.0d, panel.scrollHeight - panel.getClientHeight());
        return Math.max(0.0d, Math.min(limit, value));
    }

    /**
     * 滚轮翻面板：光标落在 {@code #selpanel} 上才翻，返回 {@code true} 让调用方吃掉这一下。
     *
     * <p>为什么要有：预算给的面板高（{@code --wb-ov-h}）只装得下 4 条行（缩放 1 放大档 20px/行），
     * 城行却有 11 条，加在末尾的四行决策指标在折线以下。HUD 平面文档刻意不写
     * {@code aui-mouse-events}（见 {@link AuiHud} 类头：写了世界里的左键点选就废了），
     * AUI 自己不会给这张页面派滚轮，所以滚轮只能由这里接管。</p>
     */
    public static boolean scrollWheel(double guiX, double guiY, double delta) {
        if (doc == null || !doc.isActive()) {
            return false;
        }
        Element panel = doc.getElementById("selpanel");
        Element.DOMRect rect = panel == null ? null : panel.getBoundingClientRect();
        if (rect == null || rect.width <= 0 || rect.height <= 0) {
            return false;
        }
        if (guiX < rect.x || guiX > rect.x + rect.width || guiY < rect.y || guiY > rect.y + rect.height) {
            return false;
        }
        // delta < 0 = 滚轮往下拨（方向约定见 SandboxCameraController#onMouseScrolling）；
        // 往下拨要露出下面的行 = scrollTop 变大，所以减。
        Element details = doc.getElementById("sel-details");
        if (details == null) return false;
        details.setScrollTop(clampScroll(details, details.getTargetScrollTop() - delta * rowStep()));
        return true;
    }

    /**
     * {@code /worldbox ui panelscroll}：调试探针（云端拍图 / 判据用）。
     *
     * <p>把 {@code #selpanel} 滚到底，把面板包围盒、滚动量、四行决策指标（标签 / 数值 / 行首图标 /
     * 加载结果）一行一个打成 {@code PANEL-*} 日志。滚的走的是页面自己的滚动容器，
     * 立即通路与拖滚动条到底同一条（{@code commitImmediateScroll}）。</p>
     */
    public static void scrollToEndDebug() {
        if (doc == null || !doc.isActive()) {
            WorldBoxMod.LOGGER.info("[worldbox] PANEL-SCROLL available=no");
            return;
        }
        Element panel = doc.getElementById("sel-details");
        if (panel == null) {
            WorldBoxMod.LOGGER.info("[worldbox] PANEL-SCROLL available=no panel=null");
            return;
        }
        double limit = clampScroll(panel, Double.MAX_VALUE);
        double before = panel.getScrollTop();
        panel.setScrollTop(limit);
        panel.scrollTop = limit;
        panel.targetScrollTop = limit;
        doc.commitImmediateScroll(panel, 0, limit - before);
        Element.DOMRect box = panel.getBoundingClientRect();
        WorldBoxMod.LOGGER.info("[worldbox] PANEL-SCROLL available=yes x={} y={} w={} h={} rowStep={}"
                + " contentH={} clientH={} limit={} scrollTop={}",
                num(box.x), num(box.y), num(box.width), num(box.height), num(rowStep()),
                num(panel.scrollHeight), num(panel.getClientHeight()), num(limit), num(panel.getScrollTop()));
        for (String id : DECISION_ROWS) {
            String suffix = id.substring("sel-row-".length());
            Element row = doc.getElementById(id);
            Element label = doc.getElementById("lb-" + suffix);
            Element value = doc.getElementById("sel-" + suffix);
            Element.DOMRect r = row == null ? null : row.getBoundingClientRect();
            String text = value == null ? "" : value.getTextContent();
            WorldBoxMod.LOGGER.info("[worldbox] PANEL-ROW id={} label={} value={} x={} y={} w={} h={} inside={}",
                    id,
                    label == null ? "-" : label.getTextContent(),
                    blankAsDash(text),
                    r == null ? "-" : num(r.x), r == null ? "-" : num(r.y),
                    r == null ? "-" : num(r.width), r == null ? "-" : num(r.height),
                    inside(r, box) ? "yes" : "no");
            Element icon = null;
            if (row != null) {
                for (Element child : row.getElementsByTagName("img")) {
                    icon = child;
                    break;
                }
            }
            Element.DOMRect ir = icon == null ? null : icon.getBoundingClientRect();
            Img img = icon instanceof Img ? (Img) icon : null;
            boolean loaded = img != null && img.getNaturalWidth() > 0 && img.getNaturalHeight() > 0;
            WorldBoxMod.LOGGER.info("[worldbox] PANEL-ICON row={} src={} loaded={} natural={}x{} x={} y={} w={} h={} inside={}",
                    id,
                    icon == null ? "-" : String.valueOf(icon.getAttribute("src")),
                    loaded ? "yes" : "no",
                    img == null ? 0 : img.getNaturalWidth(), img == null ? 0 : img.getNaturalHeight(),
                    ir == null ? "-" : num(ir.x), ir == null ? "-" : num(ir.y),
                    ir == null ? "-" : num(ir.width), ir == null ? "-" : num(ir.height),
                    inside(ir, box) ? "yes" : "no");
        }
    }

    /** 这个矩形整个落在面板包围盒里（折线以下画不出来的行 inside=no）。 */
    private static boolean inside(Element.DOMRect rect, Element.DOMRect box) {
        return rect != null && rect.width > 0 && rect.height > 0
                && rect.x >= box.x - 0.5d && rect.x + rect.width <= box.x + box.width + 0.5d
                && rect.y >= box.y - 0.5d && rect.y + rect.height <= box.y + box.height + 0.5d;
    }

    private static String num(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    private static String blankAsDash(String text) {
        if (text == null) {
            return "-";
        }
        String trimmed = text.trim();
        return trimmed.isEmpty() ? "-" : trimmed;
    }

    // ---------------------------------------------------------------- Item 372 评论 e4958：拖动把手

    /** 按住选中面板顶端把手（GUI 坐标）：命中就开始拖。返回 {@code true} 表示这一下被把手吃掉。 */
    public static boolean beginDrag(double guiX, double guiY) {
        if (doc == null || !doc.isActive()) {
            return false;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.screen != null) {
            return false;
        }
        Element handle = doc.getElementById(HANDLE_ID);
        Element.DOMRect head = handle == null ? null : handle.getBoundingClientRect();
        if (!hit(head, guiX, guiY)) {
            return false;
        }
        Element panel = doc.getElementById("selpanel");
        Element.DOMRect rect = panel == null ? null : panel.getBoundingClientRect();
        if (rect == null || rect.width <= 0.5 || rect.height <= 0.5) {
            return false;
        }
        grabDx = guiX - rect.x;
        grabDy = guiY - rect.y;
        dragging = true;
        return true;
    }

    /** 现在是不是正在拖（输入层每帧问它要不要跟手 / 要不要吞松手）。 */
    public static boolean isDragging() {
        return dragging;
    }

    /** 拖动中每帧调一次：面板左上角 = 指针 − 抓点偏移，按视口夹边。 */
    public static boolean moveDrag(double guiX, double guiY) {
        if (!dragging || doc == null || !doc.isActive()) {
            return false;
        }
        Element panel = doc.getElementById("selpanel");
        Element.DOMRect rect = panel == null ? null : panel.getBoundingClientRect();
        if (panel == null || rect == null || rect.width <= 0.5 || rect.height <= 0.5) {
            return false;
        }
        double[] view = viewport();
        double[] next = SelectionDrag.follow(guiX, guiY, grabDx, grabDy, rect.width, rect.height, view[0], view[1]);
        customPos = next;
        applyPosition(panel, next[0], next[1]);
        return true;
    }

    /** 松手：结束拖动 + 落盘记住。返回之前是不是在拖（给输入层决定要不要吞这一下）。 */
    public static boolean endDrag() {
        if (!dragging) {
            return false;
        }
        dragging = false;
        savePosition();
        return true;
    }

    /** 云端脚本 / 探针：走跟真鼠标同一条状态机（按下 → 4 步移动 → 松手落盘），返回一行读数。 */
    public static String debugDrag(double guiX, double guiY, double dx, double dy) {
        Element.DOMRect before = rootBox();
        if (!beginDrag(guiX, guiY)) {
            return String.format(Locale.ROOT, "seldrag miss 按下=(%.1f,%.1f) 框前=%s 存=%s",
                    guiX, guiY, rectText(before), positionText());
        }
        int steps = 4;
        for (int i = 1; i <= steps; i++) {
            moveDrag(guiX + dx * i / steps, guiY + dy * i / steps);
        }
        endDrag();
        Element.DOMRect after = rootBox();
        return String.format(Locale.ROOT, "seldrag hit 按下=(%.1f,%.1f) 位移=(%.1f,%.1f) 框前=%s 框后=%s 存=%s",
                guiX, guiY, dx, dy, rectText(before), rectText(after), positionText());
    }

    private static String rectText(Element.DOMRect rect) {
        return rect == null ? "null"
                : String.format(Locale.ROOT, "(%.1f,%.1f,%.1fx%.1f)", rect.x, rect.y, rect.width, rect.height);
    }

    private static String positionText() {
        return customPos == null ? "none" : SelectionDrag.format(customPos[0], customPos[1]);
    }

    /** 视口 GUI 尺寸；拿不到窗口时给个不夹边的大数。 */
    private static double[] viewport() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.getWindow() == null) {
            return new double[] {Double.MAX_VALUE, Double.MAX_VALUE};
        }
        return new double[] {
                AuiHud.toLayout(minecraft.getWindow().getGuiScaledWidth()),
                AuiHud.toLayout(minecraft.getWindow().getGuiScaledHeight())
        };
    }

    /** 把记住的位置写进 inline style；每 tick 调一次，视口变了自动重新夹边。 */
    private static void applySavedPosition() {
        if (doc == null || !doc.isActive()) {
            return;
        }
        if (!stateLoaded) {
            stateLoaded = true;
            customPos = loadPosition();
        }
        if (customPos == null) {
            return;
        }
        Element panel = doc.getElementById("selpanel");
        if (panel == null) {
            return;
        }
        Element.DOMRect rect = panel.getBoundingClientRect();
        if (rect.width <= 0.5 || rect.height <= 0.5) {
            return;
        }
        double[] view = viewport();
        if (view[0] <= 0 || view[1] <= 0 || rect.width > view[0] || rect.height > view[1]) {
            return;
        }
        // 夹边只决定这一帧画在哪儿，别覆盖记住的位置：下次视口大了还能回到原位。
        double x = SelectionDrag.clampX(customPos[0], rect.width, view[0]);
        double y = SelectionDrag.clampY(customPos[1], rect.height, view[1]);
        applyPosition(panel, x, y);
    }

    private static void applyPosition(Element panel, double x, double y) {
        if (x == appliedPosX && y == appliedPosY) {
            return;
        }
        appliedPosX = x;
        appliedPosY = y;
        panel.setInlineStyleProperty("left", SelectionDrag.css(x));
        panel.setInlineStyleProperty("top", SelectionDrag.css(y));
        panel.setInlineStyleProperty("right", "auto");
    }

    private static Path positionFile() {
        return FMLPaths.GAMEDIR.get().resolve("apricity").resolve("worldbox").resolve(SelectionDrag.FILE);
    }

    private static double[] loadPosition() {
        try {
            Path file = positionFile();
            if (!Files.isRegularFile(file)) {
                return null;
            }
            return SelectionDrag.parse(Files.readString(file));
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static void savePosition() {
        if (customPos == null) {
            return;
        }
        try {
            Path file = positionFile();
            Files.createDirectories(file.getParent());
            Files.writeString(file, SelectionDrag.format(customPos[0], customPos[1]));
        } catch (IOException | RuntimeException e) {
            // 落盘失败不影响这一次拖动，下次重开回到默认锚点而已。
        }
    }

    private static boolean hit(Element.DOMRect rect, double guiX, double guiY) {
        return rect != null && rect.width > 0 && rect.height > 0
                && guiX >= rect.x && guiX <= rect.x + rect.width
                && guiY >= rect.y && guiY <= rect.y + rect.height;
    }

    private static String tr(String key, Object... args) {
        return Component.translatable(key, args).getString();
    }

    // ---------------------------------------------------------------- Item 411：主次分层（可点「+N」）

    /** 这张面板这次会话里是不是被点开过（展开态）。 */
    public static boolean isFoldExpanded() {
        return foldExpanded;
    }

    /** 「+N」按钮文案：收起态写「+N」（被折掉的行数），展开态写「收起」。 */
    public static String foldBadgeLabel(int hidden, boolean expanded) {
        return expanded ? tr("worldbox.panel.fold_less") : "+" + Math.max(0, hidden);
    }

    /** 数某组行有多少条（「+N」按钮自己带同类 class，要跳过）。 */
    private static int countRows(String className) {
        if (doc == null || !doc.isActive()) {
            return 0;
        }
        int total = 0;
        for (Element element : doc.getElementsByClassName(className)) {
            if (element.getClassList().contains("wb-sel-more")) {
                continue;
            }
            total++;
        }
        return total;
    }

    /** 数某组里挂了 wb-folded 的行（真实 DOM 状态，不信理论值）。 */
    private static int countFolded(String className) {
        if (doc == null || !doc.isActive()) {
            return 0;
        }
        int folded = 0;
        for (Element element : doc.getElementsByClassName(className)) {
            if (!element.getClassList().contains("wb-sel-more")
                    && element.getClassList().contains("wb-folded")) {
                folded++;
            }
        }
        return folded;
    }

    /** 当前选中类型在屏上可见的行数（城 / 军组里没被折的 + 折算组没被折的；没选中 = 0）。 */
    public static int foldVisibleRows() {
        if (doc == null || !doc.isActive()) {
            return 0;
        }
        int extraVisible = countRows("wb-selx") - countFolded("wb-selx");
        if (lastKind == SimSnapshot.SELECT_CITY) {
            return countRows("wb-selcity") - countFolded("wb-selcity") + extraVisible;
        }
        if (lastKind == SimSnapshot.SELECT_ARMY) {
            return countRows("wb-selarmy") - countFolded("wb-selarmy") + extraVisible;
        }
        return 0;
    }

    /** 当前选中类型对应哪一枚「+N」按钮（跟 showRows 挂的组 class 同源）。 */
    private static String foldBadgeId() {
        if (lastKind == SimSnapshot.SELECT_CITY) {
            return "sel-more-city";
        }
        if (lastKind == SimSnapshot.SELECT_ARMY) {
            return "sel-more-army";
        }
        return null;
    }

    /**
     * 点「+N」按钮：落在按钮包围盒里就切换展开 / 收起并返回 {@code true}（输入层吃掉这一下，
     * 不再传给拖动把手 / 世界选城）。命中区由 CSS 定死 ≥24×24（{@code .wb-sel-more}）。
     */
    public static boolean handleFoldClick(double guiX, double guiY) {
        if (doc == null || !doc.isActive()) {
            return false;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.screen != null) {
            return false;
        }
        String id = foldBadgeId();
        if (id == null) {
            return false;
        }
        Element badge = doc.getElementById(id);
        if (badge == null || badge.getClassList().contains("wb-hidden")) {
            return false;
        }
        if (!hit(rootBox(), guiX, guiY) || !hit(badge.getBoundingClientRect(), guiX, guiY)) {
            return false;
        }
        foldExpanded = !foldExpanded;
        resetDetailScroll();
        AuiHud.refreshFold();
        return true;
    }

    /** 云端场景 / 调试：按按钮真实包围盒中心走一遍 {@link #handleFoldClick}（跟鼠标点击同一条路）。 */
    public static void debugFoldClick() {
        String id = doc == null || !doc.isActive() ? null : foldBadgeId();
        Element badge = id == null ? null : doc.getElementById(id);
        Element.DOMRect rect = badge == null ? null : badge.getBoundingClientRect();
        boolean hitOk = false;
        String where = "none";
        if (rect != null && rect.width > 0 && rect.height > 0) {
            where = String.format(Locale.ROOT, "%.1f,%.1f %.1fx%.1f",
                    rect.x + rect.width / 2, rect.y + rect.height / 2, rect.width, rect.height);
            hitOk = handleFoldClick(rect.x + rect.width / 2, rect.y + rect.height / 2);
        }
        WorldBoxMod.LOGGER.info("[worldbox] panel fold click badge={} at={} hit={} expanded={}",
                id == null ? "-" : id, where, hitOk ? "yes" : "no", foldExpanded ? "yes" : "no");
    }

    /**
     * {@code /worldbox ui panelfold}：把折叠态与真实行数打成 {@code [worldbox] panel fold ...} 一行。
     * 云端判据读 {@code collapsed=} / {@code folded_*} / {@code visible_rows=} / {@code button=}。
     */
    public static void probeFold() {
        if (doc == null || !doc.isActive()) {
            WorldBoxMod.LOGGER.info("[worldbox] panel fold available=no collapsed={}",
                    foldExpanded ? "false" : "true");
            return;
        }
        boolean small = doc.body != null && doc.body.getClassList().contains("wb-small-view");
        int rowsCity = countRows("wb-selcity");
        int rowsArmy = countRows("wb-selarmy");
        int rowsExtra = countRows("wb-selx");
        int foldedCity = countFolded("wb-selcity");
        int foldedArmy = countFolded("wb-selarmy");
        int foldedExtra = countFolded("wb-selx");
        int visible = foldVisibleRows();
        String id = foldBadgeId();
        Element badge = id == null ? null : doc.getElementById(id);
        Element.DOMRect br = badge == null ? null : badge.getBoundingClientRect();
        String badgeText = badge == null ? "-" : badge.getTextContent();
        Element panel = doc.getElementById("selpanel");
        Element.DOMRect pb = panel == null ? null : panel.getBoundingClientRect();
        Element details = doc.getElementById("sel-details");
        double contentH = details == null ? 0.0d : details.scrollHeight;
        double clientH = details == null ? 0.0d : details.getClientHeight();
        // Item 411 验收补丁：语义断言看最后一行的真实矩形是否真的落在面板与视口里，
        // 不再只数 wb-folded（max-height 裁切时类名口径会假绿）。
        String lastRowId = "sel-row-report";
        Element lastRow = doc.getElementById(lastRowId);
        Element.DOMRect lr = lastRow == null ? null : lastRow.getBoundingClientRect();
        Size vp = doc.getViewportSize();
        double vpW = vp == null ? 0.0d : vp.width();
        double vpH = vp == null ? 0.0d : vp.height();
        boolean lastInside = lr != null && pb != null && inside(lr, pb) && details != null
                && inside(lr, details.getBoundingClientRect());
        boolean lastBottomOk = lr != null && lr.height > 0 && lr.y >= -0.5d
                && lr.y + lr.height <= vpH + 0.5d
                && lr.x >= -0.5d && lr.x + lr.width <= vpW + 0.5d;
        WorldBoxMod.LOGGER.info(
                "[worldbox] panel fold collapsed={} small={} expanded={} kind={} rows_city={} rows_army={} "
                        + "rows_extra={} folded_city={} folded_army={} folded_extra={} visible_rows={} "
                        + "total_rows={} badge={} badge_text={} button={}x{} "
                        + "panel={}x{} content_h={} client_h={} last_row={} last_inside={} "
                        + "last_bottom={} viewport_h={} last_bottom_ok={}",
                foldExpanded ? "false" : "true", small ? "yes" : "no", foldExpanded ? "yes" : "no",
                lastKind == SimSnapshot.SELECT_CITY ? "city"
                        : lastKind == SimSnapshot.SELECT_ARMY ? "army" : "none",
                rowsCity, rowsArmy, rowsExtra, foldedCity, foldedArmy, foldedExtra, visible,
                rowsCity + rowsArmy + rowsExtra, id == null ? "-" : id, badgeText,
                br == null ? "0.0" : String.format(Locale.ROOT, "%.1f", br.width),
                br == null ? "0.0" : String.format(Locale.ROOT, "%.1f", br.height),
                pb == null ? "0.0" : num(pb.width), pb == null ? "0.0" : num(pb.height),
                num(contentH), num(clientH), lastRowId, lastInside ? "yes" : "no",
                lr == null ? "0.0" : num(lr.y + lr.height), num(vpH), lastBottomOk ? "yes" : "no");
    }
}
