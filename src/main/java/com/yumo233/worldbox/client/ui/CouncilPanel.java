package com.yumo233.worldbox.client.ui;

import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.yumo233.worldbox.advisor.AdvisorClient;
import com.yumo233.worldbox.advisor.FieldBrief;
import com.yumo233.worldbox.advisor.ReliefWatch;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.yumoai.YumoAi;
import com.yumo233.yumoai.ui.PlanDetailScreen;
import com.yumo233.yumoai.ui.TextWrap;
import com.yumo233.yumoai.ui.YumoAiUi;
import net.minecraft.client.Minecraft;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** 只在沙盘的 V 键窗口内挂接奏报。翻阅只读快照，不会消耗模型请求或动用军队。 */
public final class CouncilPanel {
    private static final String[] TOPICS = {"overview", "supply", "defense", "chat"};
    private static final int CHAT = 3;
    private static CouncilPanel open;

    private final Document doc;
    private final Element panel;
    private final Element log;
    private final Element[] tabs = new Element[TOPICS.length];
    private int page = -1;
    private int turns = -1;
    private boolean wasBusy;
    private boolean hadError;
    private int nextRefresh;
    private String previousKey = "";
    private ReliefWatch.Route shownRoute;
    private ReliefWatch.Route keptRoute;

    /** 明确指令未经过模型，不会触发历史轮数变化。 */
    public static void showOrders() {
        if (open != null) open.switchPage(CHAT);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.screen instanceof PlanDetailScreen detail && mc.level != null && SandboxDimension.isSandbox(mc.level)) {
            open = null;
            Document doc = detail.getLinkedDocument();
            String message = AdvisorClient.planStatus();
            if (doc != null && !message.isBlank()) {
                Element result = doc.getElementById("ya-detail-status");
                if (result != null && !message.equals(result.getTextContent())) {
                    result.setTextContent(message);
                    boolean refused = message.startsWith("未") || message.contains("失败") || message.contains("结果未知");
                    if (refused) result.getClassList().add("wb-rejected");
                    else result.getClassList().remove("wb-rejected");
                }
            }
            return;
        }
        if (!(mc.screen instanceof YumoAiUi.ChatScreen screen) || mc.level == null
                || !SandboxDimension.isSandbox(mc.level)) {
            open = null;
            return;
        }
        Document doc = screen.getLinkedDocument();
        if (doc == null) return;
        Element log = doc.getElementById("ya-log");
        if (log == null || !(log.getParentNode() instanceof Element parent)) return;
        if (open == null || open.log != log) open = new CouncilPanel(doc, parent, log);
        open.refresh();
    }

    private CouncilPanel(Document doc, Element parent, Element log) {
        this.doc = doc;
        this.panel = parent;
        this.log = log;
        panel.getClassList().add("wb-council");
        Element title = doc.querySelector(".ya-title");
        if (title != null) {
            title.setTextContent(tr("title"));
            Element head = doc.querySelector(".ya-header");
            if (head != null && doc.getElementById("wb-scope") == null) {
                Element scope = head.insertBefore(doc.createElement("span"), doc.getElementById("ya-close"));
                scope.setAttribute("id", "wb-scope");
            }
        }
        Element field = doc.getElementById("ya-input");
        if (field != null) field.setAttribute("placeholder", tr("prompt"));
        Element nav = doc.getElementById("wb-tabs");
        if (nav == null) {
            nav = panel.insertBefore(doc.createElement("div"), log);
            nav.setAttribute("id", "wb-tabs");
            for (int i = 0; i < tabs.length; i++) {
                int slot = i;
                Element tab = nav.appendChild(doc.createElement("button"));
                tab.setAttribute("class", "wb-topic");
                tab.setAttribute("id", "wb-tab-" + TOPICS[i]);
                tab.addEventListener("click", e -> {
                    e.preventDefault();
                    if (open != null && open.doc == doc) open.switchPage(slot);
                });
            }
            Element facts = panel.insertBefore(doc.createElement("div"), log);
            facts.setAttribute("id", "wb-facts");
            for (int i = 0; i < 3; i++) {
                Element cell = facts.appendChild(doc.createElement("div"));
                cell.setAttribute("class", "wb-stat");
                cell.appendChild(doc.createElement("span")).setAttribute("id", "wb-caption-" + i);
                cell.appendChild(doc.createElement("span")).setAttribute("id", "wb-value-" + i);
            }
            Element sheet = panel.insertBefore(doc.createElement("div"), log);
            sheet.setAttribute("id", "wb-brief");
            // 问策模块会直接改卡片的内联 display。单独控制外层，保留原卡片状态。
            Element card = doc.getElementById("ya-plan");
            if (card != null && card.getParentNode() instanceof Element parentNode) {
                Element slot = parentNode.insertBefore(doc.createElement("div"), card);
                slot.setAttribute("id", "wb-plan-slot");
                slot.appendChild(card);
            }
            sheet.appendChild(doc.createElement("div")).setAttribute("id", "wb-verdict");
            Element actions = sheet.appendChild(doc.createElement("div"));
            actions.setAttribute("id", "wb-response");
            for (String action : new String[]{"relief", "continue", "locateCity", "locateArmy"}) {
                Element button = actions.appendChild(doc.createElement("button"));
                button.setAttribute("id", "wb-" + action);
                button.setTextContent(tr(action));
                button.addEventListener("click", e -> {
                    e.preventDefault();
                    if (open != null && open.doc == doc) open.respond(action);
                });
            }
            sheet.appendChild(doc.createElement("div")).setAttribute("id", "wb-evidence");
        }
        for (int i = 0; i < tabs.length; i++) {
            tabs[i] = doc.getElementById("wb-tab-" + TOPICS[i]);
            tabs[i].setTextContent(tr(TOPICS[i]));
        }
        // 聊天文档可能重用，清除上次关窗时的选中标记。
        for (Element tab : tabs) tab.getClassList().remove("wb-current");
        turns = YumoAi.historyTurns();
        switchPage(YumoAiUi.draftPhotoCount() > 0 || turns > 0 || YumoAiUi.isBusy() || AdvisorClient.hasReliefPlan()
                || log.querySelector(".ya-error") != null ? CHAT : 0);
    }

    private void switchPage(int index) {
        if (page == index) return;
        if (page >= 0) tabs[page].getClassList().remove("wb-current");
        page = index;
        doc.getElementById("wb-brief").setScrollTop(0);
        tabs[page].getClassList().add("wb-current");
        if (page == CHAT) {
            panel.getClassList().remove("wb-reading");
            YumoAiUi.refreshChat();
        } else {
            panel.getClassList().add("wb-reading");
        }
        previousKey = "";
        nextRefresh = 0;
    }

    private void refresh() {
        boolean busy = YumoAiUi.isBusy();
        Element status = doc.getElementById("ya-status");
        if (status != null && !busy) {
            String actual = AdvisorClient.planStatus();
            if (!actual.isBlank() && ("已确认，等待处理结果。".equals(status.getTextContent())
                    || !lastReceipt.isEmpty() && lastReceipt.equals(status.getTextContent()))) {
                text("ya-status", actual);
                lastReceipt = actual;
            }
        }
        int count = YumoAi.historyTurns();
        boolean error = log.querySelector(".ya-error") != null;
        if ((busy && !wasBusy) || count != turns || (error && !hadError)) switchPage(CHAT);
        wasBusy = busy;
        hadError = error;
        turns = count;
        if (nextRefresh-- > 0) return;
        nextRefresh = 5;
        Element empty = log.querySelector(".ya-empty");
        if (empty != null && !tr("empty").equals(empty.getTextContent())) empty.setTextContent(tr("empty"));
        SimSnapshot snapshot = SimClientState.snapshot();
        int self = AdvisorClient.selfPolityId();
        int focus = SimClientState.selectedKind() == SimSnapshot.SELECT_CITY ? SimClientState.selectedId() : 0;
        SimSnapshot.CityInfo city = snapshot == null || focus <= 0 ? null : snapshot.city(focus);
        int armyId = SimClientState.selectedKind() == SimSnapshot.SELECT_ARMY ? SimClientState.selectedId() : 0;
        SimSnapshot.ArmyInfo army = snapshot == null || armyId <= 0 ? null : snapshot.army(armyId);
        var site = SimClientState.markedSite();
        var report = page == 2 ? AdvisorClient.reliefReport() : null;
        String key = briefWidth() + "/" + self + "/" + focus + "/" + armyId + "/" + site + "/" + report;
        if (key.equals(previousKey) && snapshot == lastSnapshot) return;
        lastSnapshot = snapshot;
        previousKey = key;
        var alerts = AdvisorClient.alerts();
        String defense = alerts.isEmpty() ? tr("defense") : tr("urgent", alerts.size());
        if (!defense.equals(tabs[2].getTextContent())) tabs[2].setTextContent(defense);
        shownRoute = report == null ? null : report.route();
        visible("wb-response", report != null);
        if (report != null && snapshot != null) {
            visible("wb-relief", report.canReturn());
            visible("wb-continue", report.canReturn());
            visible("wb-locateCity", report.canLocateCity());
            visible("wb-locateArmy", report.canLocateUnit());
            text("wb-scope", tr("date", tr("defense"), snapshot.day()));
            facts(snapshot, self, snapshot.city(shownRoute.city()));
            text("wb-verdict", report.headline());
            String kept = keptRoute == shownRoute && report.canReturn() ? tr("kept") + "\n" : "";
            text("wb-evidence", kept + report.unit() + "\n" + report.news() + alerts.stream()
                    .filter(a -> a.cityId() != shownRoute.city() || a.opponentPolityId() != shownRoute.foe())
                    .map(a -> "\n" + a.message() + " " + a.advice()).collect(java.util.stream.Collectors.joining()));
            return;
        }
        if (page == 2 && !alerts.isEmpty()) {
            text("wb-scope", tr("realm"));
            facts(snapshot, self, null);
            var first = alerts.getFirst();
            text("wb-verdict", first.message());
            text("wb-evidence", first.advice() + alerts.stream().skip(1)
                    .map(a -> "\n" + a.message() + " " + a.advice()).collect(java.util.stream.Collectors.joining()));
            return;
        }
        if (site != null && (page == 0 || page == CHAT)) {
            text("wb-scope", tr("point", site.x(), site.z()));
            percent(0, tr("irrigation"), site.foodGain());
            percent(1, tr("woods"), site.resources().woodlandPercent());
            percent(2, tr("ore"), site.resources().mineralPercent());
            if (page != CHAT) {
                text("wb-verdict", siteBrief(site));
                text("wb-evidence", tr(site.water() ? "shore" : "colony"));
            }
            return;
        }
        if (army != null && page != 1) {
            armyBrief(snapshot, army, self);
            return;
        }
        String scope = city != null ? city.name() + " #" + city.id() : tr(self > 0 ? "realm" : "world");
        text("wb-scope", snapshot == null ? scope : tr("date", scope, snapshot.day()));
        facts(snapshot, self, city);
        if (page == CHAT) return;
        String topic = city != null && page == 0 ? "city" : TOPICS[page];
        String brief = FieldBrief.describe(snapshot, self, topic, city == null ? 0 : city.id());
        if (snapshot != null) brief = brief.replace("快照第 " + snapshot.day() + " 天。", "");
        int split = brief.indexOf('。');
        text("wb-verdict", split > 0 ? brief.substring(0, split) : brief);
        text("wb-evidence", split > 0 ? brief.substring(split + 1).strip() : "");
    }

    private SimSnapshot lastSnapshot;
    private String lastReceipt = "";

    private void armyBrief(SimSnapshot snapshot, SimSnapshot.ArmyInfo army, int self) {
        text("wb-scope", tr("date", tr("unit", army.id()), snapshot.day()));
        metric(0, tr("strength"), army.strength());
        metric(1, "X", army.x());
        metric(2, "Z", army.z());
        if (page == CHAT) return;
        SimSnapshot.CityInfo home = snapshot.city(army.homeCityId());
        SimSnapshot.CityInfo target = snapshot.city(army.targetCityId());
        if (army.targetCityId() == 0 && army.marching()) {
            text("wb-verdict", tr("caravan"));
            text("wb-evidence", tr("escort"));
            return;
        }
        text("wb-verdict", !army.marching() ? tr("hold") : target == null ? tr("missing")
                : tr("march", target.name() + " #" + target.id()));
        String origin = home != null && home.polityId() == army.polityId()
                ? home.name() + " #" + home.id() : tr("unknown");
        text("wb-evidence", tr("home", origin) + "　" + (self == army.polityId()
                ? tr("example", army.id(), army.id()) : tr("foreign")));
    }

    static String siteBrief(com.yumo233.worldbox.advisor.CouncilSite site) {
        if (site.water()) return tr("water");
        String result = site.foodGain() > 0 ? tr("gain", site.foodGain()) : tr("dry");
        if (site.resources().wallBonus() > 0) result += tr("timber");
        if (site.resources().techIntervalDays(10) < 10) result += tr("rock");
        return result;
    }

    private void percent(int index, String label, int value) {
        text("wb-caption-" + index, label);
        text("wb-value-" + index, value + "%");
    }

    private void metric(int index, String label, long value) {
        text("wb-caption-" + index, label);
        text("wb-value-" + index, Long.toString(value));
    }

    private void facts(SimSnapshot snapshot, int self, SimSnapshot.CityInfo focus) {
        if (snapshot == null) {
            for (int i = 0; i < 3; i++) {
                text("wb-caption-" + i, "");
                text("wb-value-" + i, "");
            }
            return;
        }
        long population = 0, food = 0, garrison = 0;
        for (SimSnapshot.CityInfo c : snapshot.cities()) {
            if (focus == null ? self > 0 && c.polityId() != self : focus.id() != c.id()) continue;
            population += c.population();
            food += c.food();
            garrison += c.troops();
        }
        metric(0, tr("population"), population);
        metric(1, tr("food"), food);
        metric(2, tr("guard"), garrison);
    }

    private void visible(String id, boolean show) {
        var classes = doc.getElementById(id).getClassList();
        if (show) classes.remove("wb-off");
        else classes.add("wb-off");
    }

    private void respond(String action) {
        var report = AdvisorClient.reliefReport();
        var s = SimClientState.snapshot();
        if (page != 2 || s == null || report == null || shownRoute != report.route()) return;
        var mc = Minecraft.getInstance();
        switch (action) {
            case "relief" -> {
                keptRoute = null;
                AdvisorClient.prepareRelief(shownRoute);
            }
            case "continue" -> {
                if (!report.canReturn()) return;
                AdvisorClient.keepAttack(shownRoute);
                keptRoute = shownRoute;
                previousKey = "";
                nextRefresh = 0;
            }
            case "locateCity" -> {
                var city = s.city(shownRoute.city());
                if (city == null || mc.screen == null) return;
                mc.screen.onClose();
                SandboxInputHandler.select(SimSnapshot.SELECT_CITY, city.id());
                SandboxInputHandler.focusCity(city);
            }
            case "locateArmy" -> {
                var army = s.army(shownRoute.unit());
                if (army == null || army.polityId() != AdvisorClient.selfPolityId() || mc.player == null || mc.screen == null) return;
                mc.screen.onClose();
                SandboxInputHandler.select(SimSnapshot.SELECT_ARMY, army.id());
                mc.player.setPos(army.x() + 0.5, mc.player.getY(), army.z() + 0.5);
            }
        }
    }

    private int briefWidth() {
        return Math.max(0, (int) doc.getElementById("wb-brief").getClientWidth() - 30);
    }

    private void text(String id, String content) {
        Element node = doc.getElementById(id);
        if (("wb-evidence".equals(id) || "wb-verdict".equals(id)) && briefWidth() > 0) {
            boolean bold = "wb-verdict".equals(id);
            content = String.join("\n", TextWrap.wrap(content, briefWidth(), part -> (int) Math.ceil(bold
                    ? SetupPresets.boldWidth(part, 16) : SetupPresets.textWidth(part, 13))));
        }
        if (node != null && !content.equals(node.getTextContent())) node.setTextContent(content);
    }

    private static String tr(String key, Object... args) {
        return HudText.tr("worldbox.council." + key, args);
    }
}
