package com.yumo233.worldbox.client.ui;

import com.sighs.apricityui.ApricityUI;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.loader.ClientLoader;

import net.minecraft.client.Minecraft;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 沙盘 HUD 的 AUI 实现（工单 §2）：顶部状态条 + 左上角选中面板都由 HTML/CSS 排版，
 * 数值由 sim 快照驱动；图标是 Twemoji 风格的 PNG，不用 emoji 字符。
 *
 * <p>两份页面都是<b>非 persistent 平面文档</b>（{@link Document#create}）：AUI 只在
 * {@code Minecraft.screen == null} 时把它们画到游戏画面上，所以打开背包 / 暂停菜单时
 * HUD 自动隐起、也不挡鼠标（工单 §2 最后一条）。页面默认不拦鼠标事件
 * （不写 {@code aui-mouse-events} meta），世界里的左键点选照样能点到城。</p>
 */
public final class AuiHud {

    private static final String STATUS_PATH = "worldbox/hud/status.html";
    private static final String SELECTION_PATH = "worldbox/hud/selection.html";

    private static Document statusDoc;
    private static Document selectionDoc;
    private static String statusKey = "";
    private static String selectionKey = "";
    private static int lastKind = Integer.MIN_VALUE;
    private static boolean oldPanelYielded;
    private static long statusGeneration = -1L;
    private static long selectionGeneration = -1L;
    private static int retryCooldown;
    private static boolean bootstrapped;
    private static boolean warned;
    private static boolean announced;

    private AuiHud() {}

    /** 释放页面 / 图标 / 种族数据，并让 AUI 重扫资源。每个进程只干一次。 */
    public static void bootstrap() {
        if (bootstrapped) {
            return;
        }
        bootstrapped = true;
        if (HudResources.ensureExtracted()) {
            ClientLoader.reloadResources();
        }
        RaceProfiles.reload();
    }

    /** 页面文档可用（创建出来了并且还活着）。 */
    public static boolean available() {
        return statusDoc != null && statusDoc.isActive();
    }

    /** 每客户端 tick 调一次：没在沙盘或 HUD 关掉就把文档拆了。 */
    public static void tick() {
        bootstrap();
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            remove("不在沙盘维度");
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || !snapshot.hud()) {
            remove(snapshot == null ? "还没收到快照" : "HUD 被关掉了");
            return;
        }
        if (!ensureDocuments()) {
            return;
        }
        updateStatus(snapshot);
        updateSelection(minecraft, snapshot);
    }

    /** 拆掉文档（离开沙盘 / 关 HUD）。下次进沙盘会重新创建。 */
    public static void dispose() {
        remove("外部调用");
    }

    private static void remove(String reason) {
        // item 97/98 的两块浮层也一起拆（它们各管各的文档，但生命周期跟 HUD 绑死）
        EventLogPanel.detach();
        SelectionPanel.detach();
        if (statusDoc == null && selectionDoc == null) {
            return;
        }
        WorldBoxMod.LOGGER.info("worldbox AUI HUD 已拆掉：{}", reason);
        ApricityUI.removeDocument(STATUS_PATH);
        ApricityUI.removeDocument(SELECTION_PATH);
        statusDoc = null;
        selectionDoc = null;
        statusKey = "";
        selectionKey = "";
        lastKind = Integer.MIN_VALUE;
    }

    private static boolean ensureDocuments() {
        boolean statusAlive = statusDoc != null && statusDoc.isActive();
        boolean selectionAlive = selectionDoc != null && selectionDoc.isActive();
        if (statusAlive && selectionAlive) {
            return true;
        }
        if (retryCooldown > 0) {
            retryCooldown--;
            return false;
        }
        if (statusAlive || selectionAlive) {
            // 只剩一份了：两份一起清掉重建，省的 ID 缓存对不上
            remove("只剩一份文档，一起重建");
        }
        statusDoc = Document.create(STATUS_PATH);
        selectionDoc = Document.create(SELECTION_PATH);
        if (statusDoc == null || selectionDoc == null) {
            // 页面没释放出来（模板缺失）：退纯文字，过 5 秒再试一次
            statusDoc = null;
            selectionDoc = null;
            retryCooldown = 100;
            if (!warned) {
                warned = true;
                WorldBoxMod.LOGGER.warn("worldbox HUD 页面没建出来（{} / {}），退回纯文字版本", STATUS_PATH,
                        SELECTION_PATH);
            }
            return false;
        }
        statusKey = "";
        selectionKey = "";
        statusGeneration = -1L;
        selectionGeneration = -1L;
        lastKind = Integer.MIN_VALUE;
        if (!announced) {
            announced = true;
            WorldBoxMod.LOGGER.info("worldbox AUI HUD 页面已就绪: {} / {}（视口 {}x{}）", STATUS_PATH,
                    SELECTION_PATH, statusDoc.getViewportSize().width(), statusDoc.getViewportSize().height());
        }
        return true;
    }

    private static void updateStatus(SimSnapshot snapshot) {
        int cities = snapshot.cities().size();
        int armies = snapshot.armies().size();
        boolean paused = snapshot.speed() == 0;
        String speed = paused ? "已暂停" : "x" + snapshot.speed();
        String countdown = paused ? "--" : String.format("%.1fs", SimClientState.countdownMillis() / 1000.0);
        long generation = statusDoc.getRefreshGeneration();
        if (generation != statusGeneration) {
            // 文档被资源重载刷新过，DOM 是新的一张白纸
            statusGeneration = generation;
            statusKey = "";
        }
        String key = snapshot.day() + "|" + speed + "|" + cities + "|" + armies + "|" + countdown;
        if (key.equals(statusKey)) {
            return;
        }
        statusKey = key;
        setText(statusDoc, "day", Long.toString(snapshot.day()));
        setText(statusDoc, "speed", speed);
        setText(statusDoc, "cities", cities + " 座");
        setText(statusDoc, "armies", armies + " 支");
        setText(statusDoc, "countdown", countdown);
    }

    private static void updateSelection(Minecraft minecraft, SimSnapshot snapshot) {
        int kind = SimClientState.selectedKind();
        int id = SimClientState.selectedId();
        StringBuilder key = new StringBuilder().append(kind).append('|').append(id);

        String title;
        if (kind == SimSnapshot.SELECT_CITY) {
            SimSnapshot.CityInfo city = snapshot.city(id);
            if (city == null) {
                title = "城市 #" + id + "（已不存在）";
            } else {
                title = "城市 #" + city.id() + " " + city.name();
            }
        } else if (kind == SimSnapshot.SELECT_ARMY) {
            title = "军队 #" + id;
        } else {
            title = "未选中";
        }

        if (kind == SimSnapshot.SELECT_CITY) {
            SimSnapshot.CityInfo city = snapshot.city(id);
            key.append('|').append(city == null ? "" : city.name())
                    .append('|').append(city == null ? 0 : city.population());
        } else if (kind == SimSnapshot.SELECT_ARMY) {
            SimSnapshot.ArmyInfo army = snapshot.army(id);
            key.append('|').append(army == null ? -1 : army.strength());
        }

        long generation = selectionDoc == null ? -1L : selectionDoc.getRefreshGeneration();
        if (generation != selectionGeneration) {
            selectionGeneration = generation;
            selectionKey = "";
            lastKind = Integer.MIN_VALUE;
            oldPanelYielded = false;
        }
        // item 98 收口：右上角新面板在场时，左上角这套旧面板让位，同一时刻只留一套。
        // 新面板被 /worldbox ui panel off 关掉、或者没选中，旧面板恢复原样（工单 G163）。
        setOldPanelYielded(snapshot.panel()
                && (kind == SimSnapshot.SELECT_CITY || kind == SimSnapshot.SELECT_ARMY));
        boolean geometryChanged = kind != lastKind;
        if (!geometryChanged && key.toString().equals(selectionKey)) {
            return;
        }
        selectionKey = key.toString();

        if (selectionDoc == null) {
            return;
        }
        setText(selectionDoc, "title", title);
        if (geometryChanged) {
            lastKind = kind;
            showRows(selectionDoc, kind);
        }

        if (kind == SimSnapshot.SELECT_CITY) {
            SimSnapshot.CityInfo city = snapshot.city(id);
            if (city == null) {
                setText(selectionDoc, "polity", "-");
                setText(selectionDoc, "population", "-");
                setText(selectionDoc, "food", "-");
                setText(selectionDoc, "troops", "-");
                setText(selectionDoc, "happiness", "-");
                setText(selectionDoc, "tech", "-");
                setText(selectionDoc, "tier", "-");
                setText(selectionDoc, "walls", "-");
                setText(selectionDoc, "territory", "-");
                setText(selectionDoc, "position", "-");
                return;
            }
            setText(selectionDoc, "polity", polityName(snapshot, city.polityId()));
            setText(selectionDoc, "population", Integer.toString(city.population()));
            setText(selectionDoc, "food", Integer.toString(city.food()));
            setText(selectionDoc, "troops", Integer.toString(city.troops()));
            setText(selectionDoc, "happiness", Integer.toString(city.happiness()));
            setText(selectionDoc, "tech", Integer.toString(city.tech()));
            setText(selectionDoc, "tier", Integer.toString(city.tier()));
            setText(selectionDoc, "walls", Integer.toString(city.walls()));
            setText(selectionDoc, "territory", Integer.toString(city.territoryRadius()));
            setText(selectionDoc, "position", city.x() + ", " + city.z());
        } else if (kind == SimSnapshot.SELECT_ARMY) {
            SimSnapshot.ArmyInfo army = snapshot.army(id);
            if (army == null) {
                setText(selectionDoc, "polity", "-");
                setText(selectionDoc, "troops", "-");
                setText(selectionDoc, "home", "-");
                setText(selectionDoc, "target", "-");
                setText(selectionDoc, "marching", "-");
                setText(selectionDoc, "position", "-");
                return;
            }
            setText(selectionDoc, "polity", polityName(snapshot, army.polityId()));
            setText(selectionDoc, "troops", Integer.toString(army.strength()));
            setText(selectionDoc, "home", cityName(snapshot, army.homeCityId()));
            setText(selectionDoc, "target",
                    army.marching() && army.targetCityId() != 0 ? cityName(snapshot, army.targetCityId()) : "无");
            setText(selectionDoc, "marching", army.marching() ? "是" : "否");
            setText(selectionDoc, "position", army.x() + ", " + army.z());
        } else {
            setText(selectionDoc, "polity", "-");
            setText(selectionDoc, "troops", "-");
            setText(selectionDoc, "position", "-");
        }
    }

    /** 选城时只留城那几行，选军队时只留军队那几行（`wb-city` / `wb-army` 两个类）。 */
    private static void showRows(Document document, int kind) {
        toggleRows(document, "wb-city", kind == SimSnapshot.SELECT_CITY);
        toggleRows(document, "wb-army", kind == SimSnapshot.SELECT_ARMY);
    }

    /**
     * 旧左上角面板整体让位 / 恢复：只改 {@code #panel} 根元素的 {@code wb-hidden}，
     * 不动里面任何数值，所以新面板一关、选中一撤，旧面板立刻原样回来。
     */
    private static void setOldPanelYielded(boolean yielded) {
        if (yielded == oldPanelYielded) {
            return;
        }
        oldPanelYielded = yielded;
        if (selectionDoc == null) {
            return;
        }
        Element panel = selectionDoc.getElementById("panel");
        if (panel == null) {
            return;
        }
        if (yielded) {
            panel.getClassList().add("wb-hidden");
        } else {
            panel.getClassList().remove("wb-hidden");
        }
    }

    private static void toggleRows(Document document, String className, boolean visible) {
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

    private static String polityName(SimSnapshot snapshot, int polityId) {
        SimSnapshot.PolityInfo polity = snapshot.polity(polityId);
        return polity == null ? "无" : polity.name();
    }

    private static String cityName(SimSnapshot snapshot, int cityId) {
        if (cityId == 0) {
            return "无";
        }
        SimSnapshot.CityInfo city = snapshot.city(cityId);
        return city == null ? "#" + cityId : city.name();
    }
}