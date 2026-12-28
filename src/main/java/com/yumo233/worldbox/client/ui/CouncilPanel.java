package com.yumo233.worldbox.client.ui;

import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.yumo233.worldbox.advisor.AdvisorClient;
import com.yumo233.worldbox.advisor.FieldBrief;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.yumoai.YumoAi;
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

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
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
            Element sheet = panel.insertBefore(doc.createElement("div"), log);
            sheet.setAttribute("id", "wb-brief");
            for (String id : new String[]{"wb-verdict", "wb-evidence"}) {
                sheet.appendChild(doc.createElement("div")).setAttribute("id", id);
            }
        }
        for (int i = 0; i < tabs.length; i++) {
            tabs[i] = doc.getElementById("wb-tab-" + TOPICS[i]);
            tabs[i].setTextContent(tr(TOPICS[i]));
        }
        // 聊天文档可能重用，清除上次关窗时的选中标记。
        for (Element tab : tabs) tab.getClassList().remove("wb-current");
        turns = YumoAi.historyTurns();
        switchPage(YumoAiUi.draftPhotoCount() > 0 || turns > 0 || YumoAiUi.isBusy() || log.querySelector(".ya-error") != null ? CHAT : 0);
    }

    private void switchPage(int index) {
        if (page == index) return;
        if (page >= 0) tabs[page].getClassList().remove("wb-current");
        page = index;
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
            if (!actual.isBlank() && ("开始执行计划了。".equals(status.getTextContent())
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
        String key = (snapshot == null ? "-" : String.valueOf(snapshot.day())) + "/" + self + "/" + focus;
        if (key.equals(previousKey) && snapshot == lastSnapshot) return;
        lastSnapshot = snapshot;
        previousKey = key;
        String scope = city != null ? city.name() + " #" + city.id() : tr(self > 0 ? "realm" : "world");
        text("wb-scope", snapshot == null ? scope : tr("date", scope, snapshot.day()));
        text("wb-facts", snapshot == null ? "" : facts(snapshot, self, city));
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

    private static String facts(SimSnapshot snapshot, int self, SimSnapshot.CityInfo focus) {
        long population = 0, food = 0, garrison = 0;
        for (SimSnapshot.CityInfo c : snapshot.cities()) {
            if (focus == null ? self > 0 && c.polityId() != self : focus.id() != c.id()) continue;
            population += c.population();
            food += c.food();
            garrison += c.troops();
        }
        return tr("facts", population, food, garrison);
    }

    private void text(String id, String content) {
        Element node = doc.getElementById(id);
        if (node != null && !content.equals(node.getTextContent())) node.setTextContent(content);
    }

    private static String tr(String key, Object... args) {
        return HudText.tr("worldbox.council." + key, args);
    }
}
