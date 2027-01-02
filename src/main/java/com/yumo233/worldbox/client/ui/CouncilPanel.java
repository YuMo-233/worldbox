package com.yumo233.worldbox.client.ui;

import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.yumo233.worldbox.advisor.AdvisorClient;
import com.yumo233.worldbox.advisor.FieldBrief;
import com.yumo233.worldbox.advisor.ReliefWatch;
import com.yumo233.worldbox.advisor.TrialModel;
import com.yumo233.worldbox.net.RealmQuestionClient;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.RealmQuestion;
import com.yumo233.yumoai.ui.PlanDetailScreen;
import com.yumo233.yumoai.ui.TextWrap;
import com.yumo233.yumoai.ui.YumoAiUi;
import net.minecraft.client.Minecraft;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import java.util.List;

/** 只在沙盘的 V 键窗口内挂接奏报。翻阅只读快照，不会消耗模型请求或动用军队。 */
public final class CouncilPanel {
    private static final String[] TOPICS = {"overview", "supply", "defense", "pending"};
    private static final int QUESTIONS_PAGE = 3;
    private static final int MODEL_STATUS_REFRESH_TICKS = 20;
    private static final String[] STOCK_RESOURCES = {"wood", "stone", "coal", "iron", "diamond"};
    private static CouncilPanel open;

    private final Document doc;
    private final Element panel;
    private final Element log;
    private final Element[] tabs = new Element[TOPICS.length];
    private int page = -1;
    private CouncilLayout layout;
    private int nextRefresh;
    private int nextModelStatusRefresh;
    private String previousKey = "";
    private ReliefWatch.Route shownRoute;
    private ReliefWatch.Route keptRoute;
    private List<PendingRow> shownQuestions;

    /** 明确指令未经过模型，不会触发历史轮数变化。 */
    public static void showOrders() {
        if (open != null) YumoAiUi.refreshChat();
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
        doc.body.getClassList().add("wb-chamber");
        Element title = doc.querySelector(".ya-title");
        if (title != null) title.setTextContent(tr("chat"));
        Element field = doc.getElementById("ya-input");
        if (field != null) field.setAttribute("placeholder", tr("prompt"));
        if (doc.getElementById("wb-trial-model-status") == null) {
            Element modelStatus = panel.insertBefore(doc.createElement("div"), log);
            modelStatus.setAttribute("id", "wb-trial-model-status");
            modelStatus.getClassList().add("wb-off");
        }
        Element side = doc.getElementById("wb-side");
        if (side == null) {
            // 作为同级元素插入，不移动聊天树，避免打断焦点、流式消息和计划卡绑定。
            side = doc.body.insertBefore(doc.createElement("div"), parent);
            side.setAttribute("id", "wb-side");
            Element heading = add(side, "div", "wb-heading");
            icon(heading, "crown");
            add(heading, "span", "wb-title").setTextContent(tr("title"));
            Element nav = add(side, "div", "wb-tabs");
            for (int i = 0; i < tabs.length; i++) {
                int slot = i;
                Element tab = add(nav, "button", "wb-tab-" + TOPICS[i]);
                tab.setAttribute("class", "wb-topic");
                tab.addEventListener("click", e -> {
                    e.preventDefault();
                    if (open != null && open.doc == doc) open.switchPage(slot);
                });
            }
            Element sheet = add(side, "div", "wb-brief");
            add(sheet, "div", "wb-scope");
            Element facts = add(sheet, "div", "wb-facts");
            for (int i = 0; i < 3; i++) {
                Element cell = add(facts, "div", "wb-stat-" + i);
                cell.setAttribute("class", "wb-stat");
                icon(cell, new String[]{"population", "food", "troops"}[i]);
                add(cell, "span", "wb-caption-" + i);
                add(cell, "span", "wb-value-" + i);
            }
            Element stock = add(sheet, "div", "wb-city-stock");
            stock.getClassList().add("wb-off");
            add(stock, "div", "wb-stock-title").setTextContent(tr("stock"));
            Element stockItems = add(stock, "div", "wb-stock-items");
            for (String resource : STOCK_RESOURCES) {
                Element item = add(stockItems, "span", "wb-stock-" + resource);
                item.getClassList().add("wb-stock-item");
                add(item, "span", "wb-stock-label-" + resource).setTextContent(tr("stock." + resource));
                add(item, "span", "wb-stock-value-" + resource).getClassList().add("wb-stock-value");
            }
            add(sheet, "div", "wb-verdict");
            Element actions = add(sheet, "div", "wb-response");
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
            Element questions = add(side, "div", "wb-questions");
            add(questions, "div", "wb-question-receipt");
            add(questions, "div", "wb-question-list");
        }
        for (int i = 0; i < tabs.length; i++) {
            tabs[i] = doc.getElementById("wb-tab-" + TOPICS[i]);
            tabs[i].setTextContent(i == QUESTIONS_PAGE ? "待决" : tr(TOPICS[i]));
        }
        // 聊天文档可能重用，清除上次关窗时的选中标记。
        for (Element tab : tabs) tab.getClassList().remove("wb-current");
        switchPage(RealmQuestionClient.questions().isEmpty() ? 0 : QUESTIONS_PAGE);
    }

    private Element add(Element parent, String tag, String id) {
        Element child = parent.appendChild(doc.createElement(tag));
        child.setAttribute("id", id);
        return child;
    }

    private void icon(Element parent, String name) {
        Element image = add(parent, "img", parent.getAttribute("id") + "-icon");
        image.setAttribute("src", "/worldbox/icons/" + name + ".png");
        image.setAttribute("alt", "");
    }

    private void resize() {
        var size = doc.getViewportSize();
        var next = CouncilLayout.fit((int) size.width(), (int) size.height());
        if (next.equals(layout)) return;
        layout = next;
        Element side = doc.getElementById("wb-side");
        doc.body.setInlineStyleProperty("flex-direction", layout.stacked() ? "column" : "row");
        side.setInlineStyleProperty("width", layout.side() + "px");
        side.setInlineStyleProperty("height", layout.sideHeight() + "px");
        panel.setInlineStyleProperty("width", layout.chat() + "px");
        panel.setInlineStyleProperty("height", layout.chatHeight() + "px");
        for (String id : new String[]{"ya-work-panel", "ya-memory-panel"}) {
            Element page = doc.getElementById(id);
            if (page == null) continue;
            page.setInlineStyleProperty("width", layout.chat() + "px");
            page.setInlineStyleProperty("height", layout.chatHeight() + "px");
        }
        previousKey = "";
        nextRefresh = 0;
    }

    private void switchPage(int index) {
        if (page == index) return;
        if (page >= 0) tabs[page].getClassList().remove("wb-current");
        page = index;
        boolean pending = page == QUESTIONS_PAGE;
        visible("wb-brief", !pending);
        visible("wb-questions", pending);
        doc.getElementById(pending ? "wb-questions" : "wb-brief").setScrollTop(0);
        tabs[page].getClassList().add("wb-current");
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
        resize();
        SimSnapshot snapshot = SimClientState.snapshot();
        refreshModelStatus(snapshot);
        var questions = RealmQuestionClient.questions();
        text("wb-tab-pending", questions.isEmpty() ? "待决" : "待决 " + questions.size());
        if (page == QUESTIONS_PAGE) refreshQuestions(questions);
        if (nextRefresh-- > 0) return;
        nextRefresh = 5;
        Element empty = log.querySelector(".ya-empty");
        if (empty != null && !tr("empty").equals(empty.getTextContent())) empty.setTextContent(tr("empty"));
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
        if (page == QUESTIONS_PAGE) return;
        shownRoute = report == null ? null : report.route();
        visible("wb-response", report != null && snapshot != null);
        boolean special = site != null && page == 0 || army != null && page != 1 && report == null
                && !(page == 2 && !alerts.isEmpty());
        cityStock(page == 0 && !special && city != null ? snapshot.selectedCityStock(focus) : null);
        visible("wb-facts", snapshot != null || special);
        for (int i = 0; i < 3; i++) visible("wb-stat-" + i + "-icon", !special);
        if (report != null && snapshot != null) {
            visible("wb-relief", report.canReturn());
            visible("wb-continue", report.canReturn());
            visible("wb-locateCity", report.canLocateCity());
            visible("wb-locateArmy", report.canLocateUnit());
            for (int i = 0; i < 3; i++) visible("wb-stat-" + i + "-icon", true);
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
        if (site != null && page == 0) {
            text("wb-scope", tr("point", site.x(), site.z()));
            text("wb-caption-0", tr("irrigation"));
            int distance = site.resources().waterDistance();
            text("wb-value-0", distance < 0 ? "—" : Integer.toString(distance));
            percent(1, tr("woods"), site.resources().woodlandPercent());
            percent(2, tr("ore"), site.resources().mineralPercent());
            text("wb-verdict", siteBrief(site));
            text("wb-evidence", tr(site.water() ? "shore" : "colony"));
            return;
        }
        if (army != null && page != 1) {
            armyBrief(snapshot, army, self);
            return;
        }
        String scope = city != null ? city.name() + " #" + city.id() : tr(self > 0 ? "realm" : "world");
        text("wb-scope", snapshot == null ? scope : tr("date", scope, snapshot.day()));
        facts(snapshot, self, city);
        String topic = city != null && page == 0 ? "city" : TOPICS[page];
        String brief = FieldBrief.describe(snapshot, self, topic, city == null ? 0 : city.id());
        if (snapshot != null) brief = brief.replace("快照第 " + snapshot.day() + " 天。", "");
        int split = brief.indexOf('。');
        text("wb-verdict", split > 0 ? brief.substring(0, split) : brief);
        text("wb-evidence", split > 0 ? brief.substring(split + 1).strip() : "");
    }

    private SimSnapshot lastSnapshot;
    private String lastReceipt = "";

    private void refreshModelStatus(SimSnapshot snapshot) {
        boolean running = snapshot != null && snapshot.phase() == SimSnapshot.PHASE_RUNNING && snapshot.trialTime() >= 0;
        if (!running) {
            nextModelStatusRefresh = 0;
            visible("wb-trial-model-status", false);
            return;
        }
        if (nextModelStatusRefresh-- > 0) return;
        nextModelStatusRefresh = MODEL_STATUS_REFRESH_TICKS - 1;
        String message = TrialModel.status();
        text("wb-trial-model-status", message);
        visible("wb-trial-model-status", !message.isBlank());
    }

    private void refreshQuestions(List<RealmQuestion> questions) {
        String receipt = RealmQuestionView.receipt(RealmQuestionClient.recentReceipt());
        text("wb-question-receipt", receipt.isEmpty() ? "" : "最近回执 · " + receipt);
        visible("wb-question-receipt", !receipt.isEmpty());

        var snapshot = SimClientState.snapshot();
        var rows = questions.stream().map(question -> new PendingRow(question,
                RealmQuestionView.targetCity(snapshot, question) != null,
                RealmQuestionClient.responding(question))).toList();
        if (rows.equals(shownQuestions)) return;
        shownQuestions = rows;
        var list = doc.getElementById("wb-question-list");
        list.setInnerHTML("");
        if (rows.isEmpty()) {
            questionElement(list, "div", "wb-question-empty").setTextContent("暂无待决请示");
            return;
        }
        for (var row : rows) addQuestion(list, row);
    }

    private void addQuestion(Element list, PendingRow row) {
        var question = row.question();
        var entry = questionElement(list, "div", "wb-question-row");
        questionElement(entry, "div", "wb-question-title").setTextContent(RealmQuestionView.title(question));
        questionElement(entry, "div", "wb-question-reason").setTextContent(question.reason());
        String details = RealmQuestionView.expiry(question) + (row.responding() ? " · 正在提交" : "");
        questionElement(entry, "div", "wb-question-meta").setTextContent(details);
        var actions = questionElement(entry, "div", "wb-question-actions");
        for (var action : RealmQuestionView.Action.values()) {
            var button = questionElement(actions, "button", "wb-question-button");
            if (action == RealmQuestionView.Action.ACCEPT) button.getClassList().add("wb-question-danger");
            button.setAttribute("type", "button");
            button.setTextContent(action.labelFor(question));
            boolean enabled = action == RealmQuestionView.Action.LOCATE ? row.locatable() : !row.responding();
            if (!enabled) {
                button.setAttribute("disabled", "disabled");
                continue;
            }
            button.addEventListener("click", e -> {
                e.preventDefault();
                if (open == this && page == QUESTIONS_PAGE) {
                    RealmQuestionView.act(Minecraft.getInstance(), question, action);
                }
            });
        }
    }

    private Element questionElement(Element parent, String tag, String cssClass) {
        var element = parent.appendChild(doc.createElement(tag));
        element.getClassList().add(cssClass);
        return element;
    }

    private record PendingRow(RealmQuestion question, boolean locatable, boolean responding) {}

    private void armyBrief(SimSnapshot snapshot, SimSnapshot.ArmyInfo army, int self) {
        text("wb-scope", tr("date", tr("unit", army.id()), snapshot.day()));
        metric(0, tr("strength"), army.strength());
        metric(1, "X", army.x());
        metric(2, "Z", army.z());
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
        String result = site.resources().waterDistance() > 0 ? tr("gain", site.resources().waterDistance()) : tr("dry");
        if (site.resources().hasAbundantWoodland()) result += tr("timber");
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

    private void cityStock(SimSnapshot.CityStock stock) {
        visible("wb-city-stock", stock != null);
        if (stock == null) return;
        text("wb-stock-value-wood", Integer.toString(stock.wood()));
        text("wb-stock-value-stone", Integer.toString(stock.stone()));
        text("wb-stock-value-coal", Integer.toString(stock.coal()));
        text("wb-stock-value-iron", Integer.toString(stock.iron()));
        text("wb-stock-value-diamond", Integer.toString(stock.diamond()));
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
        int measured = (int) doc.getElementById("wb-brief").getClientWidth();
        return Math.max(80, (measured > 30 ? measured : layout.side()) - 30);
    }

    private String lastEvidence;
    private int evidenceWidth;

    private void evidence(String content) {
        int width = Math.max(1, briefWidth() - 13);
        if (width == evidenceWidth && content.equals(lastEvidence)) return;
        lastEvidence = content;
        evidenceWidth = width;
        Element box = doc.getElementById("wb-evidence");
        StringBuilder rows = new StringBuilder();
        for (String line : CouncilLayout.details(content)) {
            String wrapped = String.join("\n", TextWrap.wrap(line, width,
                    part -> (int) Math.ceil(SetupPresets.textWidth(part, 13))));
            rows.append("<div class=\"wb-detail\">").append(wrapped.replace("&", "&amp;")
                    .replace("<", "&lt;").replace(">", "&gt;")).append("</div>");
        }
        box.setInnerHTML(rows.toString());
        visible("wb-evidence", !rows.isEmpty());
    }

    private void text(String id, String content) {
        if ("wb-evidence".equals(id)) {
            evidence(content);
            return;
        }
        Element node = doc.getElementById(id);
        if ("wb-verdict".equals(id) && briefWidth() > 0) {
            content = String.join("\n", TextWrap.wrap(content, briefWidth(),
                    part -> (int) Math.ceil(SetupPresets.boldWidth(part, 16))));
        }
        if (node != null && !content.equals(node.getTextContent())) node.setTextContent(content);
    }

    private static String tr(String key, Object... args) {
        return HudText.tr("worldbox.council." + key, args);
    }
}
