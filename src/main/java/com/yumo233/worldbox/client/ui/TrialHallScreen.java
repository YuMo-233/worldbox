package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

import com.sighs.apricityui.event.KeyEvent;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.screen.ApricityScreen;
import com.yumo233.worldbox.client.GameSetupKeys;
import com.yumo233.worldbox.client.setup.PlacementInjectHook;
import com.yumo233.worldbox.net.TrialAction;
import com.yumo233.worldbox.net.TrialClient;
import com.yumo233.worldbox.net.TrialView;
import com.yumo233.worldbox.net.TrialView.Phase;
import com.yumo233.worldbox.net.TrialView.Player;
import com.yumo233.worldbox.net.TrialView.Role;
import com.yumo233.worldbox.net.TrialView.Start;

/** 复用外交册的侧栏和缩放，身份、选点与准备一律以服务端回包为准。 */
public final class TrialHallScreen extends ApricityScreen {
    private static final org.slf4j.Logger LOGGER = com.mojang.logging.LogUtils.getLogger();
    private static final int ROWS = 6;
    private final Map<Element, Runnable> actions = new LinkedHashMap<>();
    private Object bridge;
    private String lastBoxes = "";
    private Document doc;
    private TrialView view;
    private String tab = "";
    private TrialPanelBounds bounds;
    private int chartWidth;
    private UUID selectedPlayer;
    private Start preview;
    private int rosterPage;
    private boolean confirmCancel;
    private boolean rebuild;
    private String localMessage = "";
    private String nation = "";
    private String capital = "";
    private int flag;
    private boolean editingProfile;

    public TrialHallScreen(TrialView view) {
        super("worldbox/hud/trial.html");
        setPauseGame(false);
        setShowDefaultBackground(false);
        this.view = view;
        readProfile(self());
        preview = self() == null ? null : start(self().startId());
        currentRequester().ifPresent(player -> selectedPlayer = player.id());
    }

    public long roundId() { return view.roundId(); }

    public void update(TrialView current) {
        if (view.equals(current)) return;
        Player previous = self();
        view = current;
        Player local = self();
        localMessage = "";
        if (!participant(local)) {
            if (tab.equals("profile")) tab = "";
            if (participant(previous) || preview != null && !current.starts().contains(preview)) preview = null;
            readProfile(local);
        } else {
            if (!participant(previous)) tab = "profile";
            String previousStart = previous == null ? null : previous.startId();
            if (!Objects.equals(previousStart, local.startId()) || preview != null && !current.starts().contains(preview)) {
                preview = start(local.startId());
            }
            if (!editingProfile || draftMatches(local)) readProfile(local);
        }
        if (!editable()) confirmCancel = false;
        if (local != null && target() == null) currentRequester().ifPresent(player -> selectPlayer(player.id()));
        rebuild = true;
    }

    @Override
    public void init() {
        HudResources.ensureExtracted();
        super.init();
        if (bridge == null) bridge = AiscaffoldBridge.install("准备大厅", this::handleClick);
        bounds = null;
        refresh();
    }

    @Override
    public void tick() {
        super.tick();
        refresh();
    }

    @Override
    public void removed() {
        AiscaffoldBridge.uninstall(bridge);
        bridge = null;
        PlacementInjectHook.install();
        super.removed();
    }

    private List<SetupHitTest.Box> hitBoxes() {
        List<SetupHitTest.Box> boxes = new ArrayList<>();
        var panel = el("trial").getBoundingClientRect();
        if (panel == null) return boxes;
        for (Element node : actions.keySet()) {
            if (!node.isVisible) continue;
            var rect = node.getBoundingClientRect();
            if (rect == null) continue;
            var box = new SetupHitTest.Box(node.getAttribute("id"), rect.x, rect.y, rect.width, rect.height)
                    .clippedTo(panel.x, panel.y, panel.width, panel.height);
            if (box != null) boxes.add(box.toGui(doc.getViewport().renderScale()));
        }
        return boxes;
    }

    private boolean handleClick(double x, double y, int button) {
        if (button != 0 || doc == null) return false;
        String id = SetupHitTest.hit(hitBoxes(), x, y);
        if (id == null) return false;
        activate(el(id));
        return true;
    }

    private void refresh() {
        Document linked = getLinkedDocument();
        if (linked == null || linked.body == null) return;
        if (doc != linked) {
            doc = linked;
            doc.body.addEventListener("click", event -> {
                if (event.target instanceof Element target) activate(target);
            });
            doc.body.addEventListener("keydown", event -> {
                if (event instanceof KeyEvent key && event.target instanceof Element target
                        && "button".equals(target.getAttribute("role"))
                        && (SetupEnter.isEnter(key.key) || key.keyCode == 32)) {
                    event.preventDefault();
                    activate(target);
                }
            });
            doc.body.addEventListener("input", event -> {
                if (event.target != el("nation") && event.target != el("capital")) return;
                nation = el("nation").getValue();
                capital = el("capital").getValue();
                editingProfile = true;
                rebuild = true;
            });
            bounds = null;
            rebuild = true;
        }
        var window = minecraft.getWindow();
        doc.setViewportZoom(com.yumo233.yumoai.ui.AuiGuiScale.hudZoom(
                (int) Math.round(window.getGuiScale()), window.getScreenHeight()));
        var viewport = doc.getViewportSize();
        var next = TrialPanelBounds.centered((int) Math.round(viewport.width()), (int) Math.round(viewport.height()));
        if (!next.equals(bounds)) {
            bounds = next;
            var panel = el("trial");
            panel.setInlineStyleProperty("right", "auto");
            panel.setInlineStyleProperty("margin-left", "0px");
            panel.setInlineStyleProperty("left", bounds.left() + "px");
            panel.setInlineStyleProperty("top", bounds.top() + "px");
            panel.setInlineStyleProperty("width", bounds.width() + "px");
            panel.setInlineStyleProperty("height", bounds.height() + "px");
            panel.setInlineStyleProperty("max-height", bounds.height() + "px");
        }
        if (tab.equals("atlas")) {
            var chart = el("chart").getBoundingClientRect();
            int width = chart == null ? 0 : (int) chart.width;
            if (width > 0 && width != chartWidth) {
                chartWidth = width;
                rebuild = true;
            }
        }
        if (rebuild) paint();
        if (bridge != null) {
            String boxes = SetupHitTest.describe("trial-hitbox", hitBoxes());
            if (!boxes.equals(lastBoxes)) {
                lastBoxes = boxes;
                LOGGER.info(boxes);
            }
        }
    }

    private void activate(Element target) {
        for (Element node = target; node != null; node = node.parentElement) {
            Runnable action = actions.get(node);
            if (action == null) continue;
            if (node != el("cancel-trial")) confirmCancel = false;
            localMessage = "";
            action.run();
            rebuild = true;
            return;
        }
    }

    private Element el(String id) { return doc.getElementById(id); }

    private void show(String id, boolean visible) {
        el(id).setInlineStyleProperty("display", visible ? "flex" : "none");
    }

    private void text(String id, String value) {
        if (!value.equals(el(id).getTextContent())) el(id).setTextContent(value);
    }

    private void button(String id, String label, boolean enabled, boolean selected, Runnable action) {
        Element node = el(id);
        text(id, label);
        node.setDisabled(!enabled);
        node.setClassName("wb-btn" + (selected ? " wb-btn-on" : enabled ? "" : " wb-btn-off"));
        node.setAttribute("aria-disabled", Boolean.toString(!enabled));
        if (enabled) actions.put(node, action);
    }

    private void choice(Element row, boolean selected, Runnable action) {
        row.setClassName(selected ? "wb-letter-choice wb-picked" : "wb-letter-choice");
        row.setAttribute("aria-pressed", Boolean.toString(selected));
        if (action != null) actions.put(row, action);
    }

    private void paint() {
        rebuild = false;
        actions.clear();
        Player local = self();
        boolean playing = participant(local);
        boolean watching = local != null && local.role() == Role.SPECTATOR;
        boolean enabled = editable() && local != null;
        String headline = switch (view.phase()) {
            case ROLES -> "选择身份";
            case CAPITALS -> "选择首都";
            case COUNTDOWN -> view.countdownSeconds() + " 秒后开局";
            case STARTING -> "正在落定首都";
            case STARTED -> "已开局";
            case CLOSED -> "大厅已关闭";
        };
        int ready = 0;
        int fighters = 0;
        for (Player player : view.players()) {
            if (participant(player)) fighters++;
            if (player.ready()) ready++;
        }
        if (fighters == 0 && view.phase() == Phase.CAPITALS) {
            headline = view.aiNeighbors() > 0 ? "等待开局" : "等待参战玩家";
        }
        text("phase", headline);
        text("count", view.players().size() + " 人在场");
        text("progress", fighters == 0 ? "无真人参战" : "就绪 " + ready + "/" + fighters);
        var reopen = GameSetupKeys.openSetup;
        text("lobby-keys", reopen == null ? "Esc 关闭"
                : "Esc 关闭 · " + reopen.getTranslatedKeyMessage().getString() + " 重开");
        text("seats", "真人 " + fighters + "/" + view.participantLimit() + (view.phase() == Phase.ROLES
                ? " · AI 预选 " + view.requestedAiNeighbors() + " · 真人优先"
                : " · AI 名额 " + view.aiNeighbors() + "/" + view.requestedAiNeighbors() + " · 真人优先"));
        text("message", statusMessage());
        show("message", !statusMessage().isBlank());
        show("identities", tab.isEmpty());
        show("guide", playing || watching || statusMessage().isBlank());
        show("identity", !tab.isEmpty());
        button("identity", playing ? "参战" : watching ? "旁观" : "选身份", !tab.isEmpty(), false, () -> tab = "");
        boolean seatsOpen = fighters < view.participantLimit();
        text("fighter", playing ? "参战 · 已选" : seatsOpen ? "参战" : "参战名额已满");
        text("observer", watching ? "旁观 · 已选" : "旁观");
        choice(el("role-participate"), playing, tab.isEmpty() && enabled && !playing && seatsOpen
                ? () -> send(TrialAction.chooseRole(roundId(), Role.PARTICIPANT)) : null);
        choice(el("role-spectate"), watching, tab.isEmpty() && enabled && !watching
                ? () -> send(TrialAction.chooseRole(roundId(), Role.SPECTATOR)) : null);
        text("guide", watching ? spectatorGuide(fighters) : !playing ? "沙盘暂停，请选择身份。"
                : !draftMatches(local) || flag == 0 ? "请先保存国家资料。"
                : !selecting() ? "等待其他玩家选择身份。" : local.startId() == null ? "请在候选点中确认首都。"
                : "首都已选 · " + siteLabel(local.startId()) + (local.ready() ? " · 已准备" : " · 可以准备"));
        button("close", "关闭", true, false, this::onClose);
        show("cancel-trial", isHost());
        button("cancel-trial", confirmCancel ? "确认取消" : "取消开局", isHost() && editable(), confirmCancel, this::cancelTrial);
        show("ready", playing);
        boolean prepared = playing && local.ready();
        boolean canReady = enabled && playing && (prepared || selecting() && local.startId() != null
                && local.flagColor() != 0 && draftMatches(local));
        button("ready", prepared ? "取消准备" : "准备", canReady, canReady,
                () -> send(TrialAction.setReady(roundId(), !prepared)));
        Player request = currentRequester().orElse(null);
        show("incoming-swap", request != null);
        if (request != null) button("incoming-swap", request.playerName() + " 请求换位", true, true, () -> {
            tab = "roster";
            selectPlayer(request.id());
        });
        show("profile", playing);
        section("profile", "国家资料", playing);
        section("atlas", "候选点", true);
        section("roster", "玩家名单", true);
        switch (tab) {
            case "profile" -> paintProfile();
            case "atlas" -> paintAtlas();
            case "roster" -> paintRoster(local);
        }
    }

    private String spectatorGuide(int fighters) {
        return switch (view.phase()) {
            case ROLES -> "旁观中，等待其他玩家选择身份。";
            case CAPITALS -> fighters > 0 ? "旁观中，等待参战玩家准备。"
                    : view.aiNeighbors() > 0 ? "AI 王国即将开局。" : "请至少一人选择参战。";
            default -> "旁观中，等待进入沙盘。";
        };
    }

    private void section(String id, String label, boolean enabled) {
        boolean open = tab.equals(id);
        show(id + "-sheet", open);
        button(id, label, enabled, open, () -> tab = open ? "" : id);
    }

    // 复用列表节点，回包或输入时保留滚动位置和焦点。
    private List<Element> rows(String parentId, int count, String tag, String prefix) {
        Element parent = el(parentId);
        while (parent.children.size() > count) parent.removeChild(parent.children.getLast());
        for (int index = parent.children.size(); index < count; index++) {
            Element row = parent.appendChild(doc.createElement(tag));
            row.setAttribute("id", prefix + index);
        }
        return parent.children;
    }

    private void field(String id, String value) {
        Element input = el(id);
        if (!value.equals(input.getValue())) input.setValue(value);
        input.setDisabled(!editable());
    }

    private void paintProfile() {
        field("nation", nation);
        field("capital", capital);
        var tiles = rows("flags", view.flagColors().size(), "button", "flag-");
        for (int i = 0; i < tiles.size(); i++) {
            int color = view.flagColors().get(i);
            Element tile = tiles.get(i);
            boolean taken = colorTaken(color);
            boolean enabled = editable() && !taken;
            tile.setClassName("wb-btn");
            tile.setDisabled(!enabled);
            tile.setAttribute("title", "旗色 " + (i + 1) + (taken ? " · 已占" : ""));
            tile.setTextContent(taken ? "×" : color == flag ? "✓" : String.valueOf(i + 1));
            swatch(tile, color);
            if (enabled) actions.put(tile, () -> {
                flag = color;
                editingProfile = true;
            });
        }
        button("save-profile", "保存资料", editable(), editable() && !draftMatches(self()), this::saveProfile);
    }

    // 旗色来自本局数据，只给色样上色，文字沿用主题前景色。
    private static void swatch(Element node, int color) {
        if (color == 0) node.removeInlineStyleProperty("border-bottom");
        else node.setInlineStyleProperty("border-bottom", "4px solid " + String.format("#%06x", color & 0xffffff));
    }

    private void paintAtlas() {
        List<Start> starts = view.starts();
        boolean browse = !starts.isEmpty();
        text("map-hint", browse ? "候选点 " + starts.size() + " · X →  Z ↓ · × 已占" : "等待可用候选点");
        var marks = TrialStartMap.project(starts, new TrialStartMap.Box(0, 0, Math.max(28, chartWidth) - 4, 144));
        var nodes = rows("chart", marks.size(), "button", "start-mark-");
        for (int i = 0; i < marks.size(); i++) {
            var mark = marks.get(i);
            Start point = mark.start();
            Player holder = owner(point);
            Element node = nodes.get(i);
            node.setClassName(point.equals(preview) ? "wb-btn wb-btn-on" : "wb-btn");
            node.setInlineStyleProperty("position", "absolute");
            node.setInlineStyleProperty("left", (mark.x() - 12) + "px");
            node.setInlineStyleProperty("top", (mark.y() - 12) + "px");
            node.setInlineStyleProperty("width", "28px");
            node.setInlineStyleProperty("padding", "0");
            node.setTextContent(holder == null ? String.valueOf(i + 1) : holder == self() ? "✓" : "×");
            node.setAttribute("title", coordinates(point));
            swatch(node, holder == null ? 0 : holder.flagColor());
            actions.put(node, () -> preview = point);
        }
        Player holder = owner(preview);
        boolean canConfirm = selecting() && participant(self()) && preview != null && holder == null;
        text("location", preview == null ? "点击标记预览首都位置" : coordinates(preview)
                + (holder == null ? "" : " · " + holder.playerName()));
        button("start-prev", "上一处", browse, false, () -> previewBy(-1));
        button("start-next", "下一处", browse, false, () -> previewBy(1));
        String label = holder == null ? "确认首都" : holder == self() ? "已确认" : "已占用";
        button("confirm-start", label, canConfirm, canConfirm, () -> send(TrialAction.chooseStart(roundId(), preview.id())));
    }

    private void paintRoster(Player local) {
        rosterPage = Math.clamp(rosterPage, 0, lastRosterPage());
        int first = rosterPage * ROWS;
        var players = rows("players", Math.min(ROWS, view.players().size() - first), "div", "player-");
        for (int i = 0; i < players.size(); i++) {
            Player row = view.players().get(first + i);
            Element node = players.get(i);
            node.setAttribute("role", "button");
            node.setAttribute("tabindex", "0");
            node.setTextContent(playerState(row) + " · " + row.playerName()
                    + (row.id().equals(view.hostId()) ? " (房主)" : "") + (incomingSwap(row) ? " · 请求换位" : ""));
            choice(node, row.id().equals(selectedPlayer), () -> selectPlayer(row.id()));
            swatch(node, row.flagColor());
        }
        show("pager", lastRosterPage() > 0);
        text("page", (rosterPage + 1) + " / " + (lastRosterPage() + 1));
        button("roster-prev", "上一页", rosterPage > 0, false, () -> moveRoster(-1));
        button("roster-next", "下一页", rosterPage < lastRosterPage(), false, () -> moveRoster(1));
        Player target = target();
        text("detail", target == null ? "选择玩家查看详情" : target.playerName() + " · " + playerState(target)
                + (participant(target) ? " · " + target.nationName() + " / " + target.capitalName() : "")
                + (target.startId() == null ? "" : " · " + siteLabel(target.startId())));
        show("move-spectator", isHost());
        boolean move = isHost() && editable() && target != null && target.role() != Role.SPECTATOR && !target.ready();
        button("move-spectator", "转旁观", move, false, () -> send(TrialAction.moveToSpectator(roundId(), target.id())));
        show("swap", participant(local));
        if (participant(local)) {
            boolean incoming = incomingSwap(target);
            boolean outgoing = target != null && target.id().equals(local.swapTargetId());
            boolean canSwap = selecting() && target != null && !local.id().equals(target.id())
                    && local.startId() != null && target.startId() != null && !outgoing;
            String label = incoming ? "同意" : outgoing ? "待同意" : "换位";
            button("swap", label, canSwap, incoming, () -> send(TrialAction.requestSwap(roundId(), target.id())));
        }
    }

    private String statusMessage() {
        return localMessage.isEmpty() ? view.message().strip() : localMessage;
    }

    private void cancelTrial() {
        if (confirmCancel) send(TrialAction.cancel(roundId()));
        confirmCancel = !confirmCancel;
        rebuild = true;
    }

    private void send(TrialAction action) {
        localMessage = TrialClient.send(action) ? "" : "准备大厅连接不可用";
    }

    private void saveProfile() {
        if (nation.isBlank() || capital.isBlank() || flag == 0 || colorTaken(flag)) {
            localMessage = "填写名称并选择可用旗色";
            return;
        }
        if (draftMatches(self())) {
            localMessage = "资料已保存";
            return;
        }
        send(TrialAction.updateProfile(roundId(), nation.strip(), capital.strip(), flag));
    }

    private void readProfile(Player player) {
        nation = player == null ? "" : player.nationName();
        capital = player == null ? "" : player.capitalName();
        flag = player == null ? 0 : player.flagColor();
        editingProfile = false;
    }

    private boolean draftMatches(Player player) {
        return player != null && player.nationName().equals(nation.strip())
                && player.capitalName().equals(capital.strip()) && player.flagColor() == flag;
    }

    private void previewBy(int delta) {
        List<Start> starts = view.starts();
        if (starts.isEmpty()) return;
        int current = preview == null ? -1 : starts.indexOf(preview);
        int next = current < 0 ? (delta > 0 ? 0 : starts.size() - 1) : Math.floorMod(current + delta, starts.size());
        preview = starts.get(next);
        rebuild = true;
    }

    private void selectPlayer(UUID playerId) {
        selectedPlayer = playerId;
        for (int i = 0; i < view.players().size(); i++) {
            if (view.players().get(i).id().equals(playerId)) {
                rosterPage = i / ROWS;
                break;
            }
        }
        rebuild = true;
    }

    private void moveRoster(int delta) {
        rosterPage = Math.clamp(rosterPage + delta, 0, lastRosterPage());
        rebuild = true;
    }

    private int lastRosterPage() {
        return Math.max(0, (view.players().size() - 1) / ROWS);
    }


    private boolean isHost() { return view.viewerId().equals(view.hostId()); }
    private Player self() { return player(view.viewerId()); }
    private Player target() { return player(selectedPlayer); }

    private Player player(UUID id) {
        return view.players().stream().filter(row -> row.id().equals(id)).findFirst().orElse(null);
    }

    private Start start(String id) {
        return view.starts().stream().filter(row -> row.id().equals(id)).findFirst().orElse(null);
    }

    private Player owner(Start start) {
        return start == null ? null : view.players().stream().filter(row -> start.id().equals(row.startId())).findFirst().orElse(null);
    }

    private Optional<Player> currentRequester() {
        return view.players().stream().filter(this::incomingSwap).findFirst();
    }

    private boolean incomingSwap(Player row) {
        return row != null && view.viewerId().equals(row.swapTargetId());
    }

    private boolean colorTaken(int flagColor) {
        return view.players().stream().anyMatch(row -> participant(row) && row.flagColor() == flagColor
                && !row.id().equals(view.viewerId()));
    }

    private boolean editable() {
        return view.phase() == Phase.ROLES || selecting();
    }

    private boolean selecting() {
        return view.phase() == Phase.CAPITALS || view.phase() == Phase.COUNTDOWN;
    }

    private static boolean participant(Player row) {
        return row != null && row.role() == Role.PARTICIPANT;
    }

    private String playerState(Player row) {
        return switch (row.role()) {
            case UNDECIDED -> "待选";
            case SPECTATOR -> "旁观";
            case PARTICIPANT -> row.ready() ? "就绪" : "参战";
        };
    }

    private static String siteLabel(String id) {
        return "desert-risk".equals(id) ? "沙漠 · 无田，靠狩猎续粮"
                : id.startsWith("frontier-risk-") ? "险地 · 缺田或陆路受限"
                : id.startsWith("capital-") ? "推荐 · 近水" : id;
    }

    private static String coordinates(Start start) {
        return "X " + start.x() + " · Z " + start.z() + " · " + siteLabel(start.id());
    }
}
