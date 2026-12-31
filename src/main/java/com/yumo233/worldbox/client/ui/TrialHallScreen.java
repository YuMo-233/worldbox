package com.yumo233.worldbox.client.ui;

import static com.yumo233.worldbox.client.ui.TrialHallLayout.BUTTON;
import static com.yumo233.worldbox.client.ui.TrialHallWidgets.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;

import com.yumo233.worldbox.client.ui.TrialHallLayout.Box;
import com.yumo233.worldbox.net.TrialAction;
import com.yumo233.worldbox.net.TrialClient;
import com.yumo233.worldbox.net.TrialView;
import com.yumo233.worldbox.net.TrialView.Phase;
import com.yumo233.worldbox.net.TrialView.Player;
import com.yumo233.worldbox.net.TrialView.Role;
import com.yumo233.worldbox.net.TrialView.Start;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Trial participants and spectators see the same server-authoritative round. */
public final class TrialHallScreen extends Screen {
    private final Map<String, AbstractWidget> controls = new HashMap<>();
    private TrialView view;
    private TrialHallLayout layout;
    private List<TrialStartMap.Mark> marks = List.of();
    private UUID selectedPlayer;
    private Start preview;
    private int rosterPage;
    private boolean profileOpen;
    private boolean confirmCancel;
    private boolean rebuild;
    private String localMessage = "";
    private String nation = "";
    private String capital = "";
    private int flag;
    private boolean editingProfile;

    public TrialHallScreen(TrialView view) {
        super(Component.literal("试炼大厅"));
        this.view = view;
        readProfile(self());
        preview = self() == null ? null : start(self().startId());
        currentRequester().ifPresent(player -> selectedPlayer = player.id());
    }

    public long roundId() { return view.roundId(); }

    public void update(TrialView current) {
        if (view.equals(current)) return;
        TrialView previousView = view;
        Player previous = self();
        view = current;
        Player local = self();
        localMessage = "";
        if (!participant(local)) {
            profileOpen = false;
            if (participant(previous) || preview != null && !current.starts().contains(preview)) preview = null;
            readProfile(local);
        } else {
            String previousStart = previous == null ? null : previous.startId();
            if (!Objects.equals(previousStart, local.startId()) || preview != null && !current.starts().contains(preview)) {
                preview = start(local.startId());
            }
            if (!editingProfile || draftMatches(local)) readProfile(local);
        }
        if (!editable()) confirmCancel = false;
        if (local != null && target() == null) currentRequester().ifPresent(player -> selectPlayer(player.id()));
        rebuild |= previousView.phase() != current.phase() || !previousView.players().equals(current.players())
                || !previousView.starts().equals(current.starts()) || !previousView.flagColors().equals(current.flagColors());
    }

    @Override
    public boolean isPauseScreen() { return false; }

    @Override
    protected void init() {
        layout = TrialHallLayout.fit(width, height);
        if (selectedPlayer != null) selectPlayer(selectedPlayer);
        rebuildControls();
    }

    @Override
    public void tick() {
        if (rebuild) rebuildControls();
    }

    private void rebuildControls() {
        String focus = controls.entrySet().stream().filter(entry -> entry.getValue() == getFocused())
                .map(Map.Entry::getKey).findFirst().orElse(null);
        int cursor = focus != null && controls.get(focus) instanceof Field field ? field.getCursorPosition() : -1;
        setFocused(null);
        clearWidgets();
        controls.clear();
        rebuild = false;
        Box panel = layout.panel();
        add("close", new Box(panel.right() - 34, panel.y() + 4, 28, 24), "×", true, false, false, 0,
                "关闭大厅 · Esc · 按 J 重开", this::onClose);
        if (isHost()) {
            add("cancel-trial", new Box(panel.right() - 102, panel.y() + 4, 64, BUTTON),
                    confirmCancel ? "确认取消" : "取消试炼", editable(), confirmCancel, false, 0,
                    "结束本轮试炼报名", this::cancelTrial);
        }
        addRoster();
        if (profileOpen && participant(self())) addProfile();
        else addAtlas();
        addFooter();
        if (focus != null) {
            AbstractWidget replacement = controls.get(focus);
            if (replacement != null && replacement.active) {
                setFocused(replacement);
                if (cursor >= 0 && replacement instanceof Field field) {
                    field.setCursorPosition(cursor);
                    field.setHighlightPos(cursor);
                }
            }
        }
    }

    private void addRoster() {
        Box roster = layout.roster();
        Player local = self();
        rosterPage = Math.clamp(rosterPage, 0, lastRosterPage());
        int first = rosterPage * layout.rosterRows();
        int end = Math.min(first + layout.rosterRows(), view.players().size());
        for (int i = first; i < end; i++) {
            Player row = view.players().get(i);
            String state = playerState(row);
            String name = row.playerName() + (row.id().equals(view.hostId()) ? " (房主)" : "");
            String label = state + " " + name;
            String detail = name + " · " + state;
            if (participant(row)) detail += " · " + row.nationName() + " / " + row.capitalName();
            if (row.startId() != null) detail += " · " + row.startId();
            Action action = new Action(font, roster.row(18 + (i - first) * BUTTON, BUTTON), label, true,
                    row.id().equals(selectedPlayer), incomingSwap(row), true, row.flagColor(), detail,
                    button -> selectPlayer(row.id()));
            controls.put("player-" + row.id(), addRenderableWidget(action));
        }
        Box pager = roster.row(roster.height() - 50, BUTTON);
        Player requester = currentRequester().orElse(null);
        boolean paged = lastRosterPage() > 0;
        if (paged) {
            int parts = requester == null ? 2 : 3;
            add("roster-prev", pager.part(0, parts), "‹", rosterPage > 0, false, false, 0,
                    "名单上一页", () -> moveRoster(-1));
            add("roster-next", pager.part(parts - 1, parts), "›", rosterPage < lastRosterPage(), false, false, 0,
                    "名单下一页", () -> moveRoster(1));
        }
        if (requester != null) {
            add("incoming-swap", paged ? pager.part(1, 3) : pager, paged ? "换位" : "处理换位请求",
                    true, false, true, 0, requester.playerName() + " 请求换位", () -> selectPlayer(requester.id()));
        }
        Player target = target();
        Box actions = roster.row(roster.height() - BUTTON, BUTTON);
        boolean host = isHost();
        if (host) {
            boolean canMove = editable() && target != null && target.role() != Role.SPECTATOR && !target.ready();
            add("move-spectator", actions.part(0, 2), "转旁观", canMove, false, false, 0,
                    "将选中的未就绪玩家转为旁观", () -> send(TrialAction.moveToSpectator(roundId(), target.id())));
        }
        if (participant(local)) {
            boolean incoming = incomingSwap(target);
            boolean outgoing = target != null && target.id().equals(local.swapTargetId());
            boolean canSwap = selecting() && target != null && !local.id().equals(target.id())
                    && local.startId() != null && target.startId() != null && !outgoing;
            String label = incoming ? "同意" : outgoing ? "待同意" : "换位";
            add("swap", host ? actions.part(1, 2) : actions, label, canSwap, false, incoming, 0,
                    "双方各自同意后交换已确认的首都", () -> send(TrialAction.requestSwap(roundId(), target.id())));
        }
    }

    private void addAtlas() {
        Player local = self();
        Box area = layout.workspace();
        marks = TrialStartMap.project(view.starts(), mapBox());
        boolean canBrowse = !view.starts().isEmpty();
        Box pager = area.row(area.height() - 74, BUTTON);
        add("start-prev", pager.part(0, 2), "上一处", canBrowse, false, false, 0, "预览前一个候选点", () -> previewBy(-1));
        add("start-next", pager.part(1, 2), "下一处", canBrowse, false, false, 0, "预览后一个候选点", () -> previewBy(1));
        Player owner = owner(preview);
        boolean mine = owner != null && owner.id().equals(view.viewerId());
        boolean canConfirm = selecting() && participant(local) && preview != null && owner == null;
        String label = mine ? "本国首都已确认" : owner == null ? "确认首都" : "此点已被占用";
        String detail = preview == null ? "先预览一个候选点" : coordinates(preview);
        add("confirm-start", area.row(area.height() - BUTTON, BUTTON), label, canConfirm, mine, canConfirm, 0, detail,
                () -> send(TrialAction.chooseStart(roundId(), preview.id())));
    }

    private void addProfile() {
        Box area = layout.workspace();
        boolean enabled = editable();
        Box fields = area.row(16, BUTTON);
        addField("nation", fields.part(0, 2), "国号", nation, value -> { nation = value; editingProfile = true; });
        addField("capital", fields.part(1, 2), "首都名", capital, value -> { capital = value; editingProfile = true; });
        enableField("nation", enabled);
        enableField("capital", enabled);

        int columns = Math.min(8, (area.width() + 2) / 26);
        List<Integer> colors = view.flagColors();
        for (int i = 0; i < colors.size(); i++) {
            int color = colors.get(i);
            boolean taken = colorTaken(color);
            Box tile = area.row(58 + i / columns * 25, BUTTON).part(i % columns, columns, 2);
            add("flag-" + i, tile, taken ? "×" : color == flag ? "✓" : "", enabled && !taken,
                    color == flag, false, color, "旗色 " + (i + 1) + (taken ? " · 已占用" : " · 可用"), () -> {
                        flag = color;
                        editingProfile = true;
                        rebuild = true;
                    });
        }
        add("save-profile", area.row(area.height() - BUTTON, BUTTON), "保存资料", enabled, false, true, 0,
                "保存国号、首都名和旗色", this::saveProfile);
    }

    private void addFooter() {
        Box bar = layout.footer();
        Player local = self();
        boolean participating = participant(local);
        boolean enabled = editable() && local != null;
        boolean spectating = local != null && local.role() == Role.SPECTATOR;
        add("role-participate", bar.part(0, 4), "参战", enabled && !participating, participating, false, 0,
                "选择参战身份", () -> send(TrialAction.chooseRole(roundId(), Role.PARTICIPANT)));
        add("role-spectate", bar.part(1, 4), "旁观", enabled && !spectating, spectating, false, 0,
                "选择旁观身份", () -> send(TrialAction.chooseRole(roundId(), Role.SPECTATOR)));
        add("profile", bar.part(2, 4), profileOpen ? "看候选点" : "国家资料", participating, false, false, 0,
                "国号、首都名与旗色", () -> { profileOpen = !profileOpen; rebuild = true; });
        boolean ready = participating && local.ready();
        boolean canReady = enabled && participating && (ready || selecting() && local.startId() != null
                && local.flagColor() != 0 && draftMatches(local));
        add("ready", bar.part(3, 4), ready ? "取消准备" : "准备", canReady, false, canReady, 0,
                "保存资料并选定首都后即可准备", () -> send(TrialAction.setReady(roundId(), !ready)));
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        Box panel = layout.panel();
        fill(g, panel, SURFACE);
        frame(g, panel, 1, BORDER);
        g.fill(panel.x() + 2, panel.y() + 2, panel.right() - 2, panel.y() + 4, PRIMARY);
        text(g, font, getTitle().getString(), panel.x() + 8, panel.y() + 10, 88, TITLE, TEXT);
        renderStatus(g);
        renderRosterTitle(g);
        if (profileOpen && participant(self())) renderProfileLabels(g);
        else renderAtlas(g);
        super.render(g, mouseX, mouseY, partialTick);
        String status = statusMessage();
        int right = panel.right() - (isHost() ? 106 : 38);
        if (!status.isEmpty() && mouseX >= panel.x() + 102 && mouseX < right
                && mouseY >= panel.y() + 18 && mouseY < panel.y() + 34) {
            g.renderTooltip(font, Component.literal(status), mouseX, mouseY);
        }
    }

    private void renderStatus(GuiGraphics g) {
        Box panel = layout.panel();
        int x = panel.x() + 102;
        int width = panel.right() - (isHost() ? 106 : 38) - x;
        String headline = switch (view.phase()) {
            case ROLES -> "选择身份";
            case CAPITALS -> "选择首都";
            case COUNTDOWN -> view.countdownSeconds() + " 秒后开局";
            case STARTING -> "正在落定首都";
            case STARTED -> "已开局";
            case CLOSED -> "大厅已关闭";
        };
        String message = statusMessage();
        if (message.isEmpty()) {
            float size = view.phase() == Phase.COUNTDOWN ? 1.6f : BODY;
            text(g, font, headline, x, panel.y() + 7, width, size, view.phase() == Phase.COUNTDOWN ? WARNING : TEXT);
            if (view.phase() == Phase.ROLES || view.phase() == Phase.CAPITALS) {
                text(g, font, "沙盘暂停", x, panel.y() + 20, width, BODY, SECONDARY);
            }
        } else {
            text(g, font, headline, x, panel.y() + 5, width, BODY, TEXT);
            text(g, font, message, x, panel.y() + 19, width, BODY, DANGER);
        }
    }

    private String statusMessage() {
        return localMessage.isEmpty() ? view.message().strip() : localMessage;
    }

    private void renderRosterTitle(GuiGraphics g) {
        Box roster = layout.roster();
        int ready = 0;
        int fighters = 0;
        for (Player player : view.players()) {
            if (participant(player)) fighters++;
            if (player.ready()) ready++;
        }
        text(g, font, "就绪 " + ready + "/" + fighters + " · " + view.players().size() + " 人",
                roster.x(), roster.y() + 2, roster.width(), BODY, TEXT);

    }

    private void renderProfileLabels(GuiGraphics g) {
        Box area = layout.workspace();
        text(g, font, "国号", area.x(), area.y() + 1, area.width() / 2, BODY, TEXT);
        text(g, font, "首都名", area.part(1, 2).x(), area.y() + 1, area.width() / 2, BODY, TEXT);
        text(g, font, "可用旗色 · × 已占", area.x(), area.y() + 42, area.width(), BODY, SECONDARY);
    }

    private void renderAtlas(GuiGraphics g) {
        Box area = layout.workspace();
        text(g, font, "候选点 " + view.starts().size() + " · X→ Z↓", area.x(), area.y() + 2, area.width(), BODY, TEXT);
        Box chart = mapBox();
        fill(g, chart, BASE);
        frame(g, chart, 1, BORDER);
        int midX = chart.x() + chart.width() / 2;
        int midY = chart.y() + chart.height() / 2;
        if (!marks.isEmpty()) {
            g.hLine(chart.x() + 1, chart.right() - 2, midY, BORDER);
            g.vLine(midX, chart.y() + 1, chart.bottom() - 2, BORDER);
        }
        for (TrialStartMap.Mark mark : marks) {
            if (!mark.start().equals(preview)) marker(g, mark, false);
        }
        for (TrialStartMap.Mark mark : marks) {
            if (mark.start().equals(preview)) marker(g, mark, true);
        }
        if (marks.isEmpty()) {
            text(g, font, "等待可用候选点", chart.x() + 8, midY - 6, chart.width() - 16, BODY, TEXT);
        }
        String line = preview == null ? "点击图中标记预览" : coordinates(preview);
        text(g, font, line, area.x(), area.bottom() - 44, area.width(), BODY, preview == null ? SECONDARY : TEXT);
    }

    private void marker(GuiGraphics g, TrialStartMap.Mark mark, boolean selected) {
        Player owner = owner(mark.start());
        boolean mine = owner != null && owner.id().equals(view.viewerId());
        Box icon = new Box(mark.x() - 4, mark.y() - 4, 9, 9);
        if (selected) frame(g, new Box(mark.x() - 8, mark.y() - 8, 17, 17), 2, PRIMARY);
        fill(g, icon, owner == null ? RAISED : mine ? SUCCESS : INFO);
        frame(g, icon, 1, TEXT);
        if (mine) g.fill(mark.x() - 1, mark.y() - 1, mark.x() + 2, mark.y() + 2, RAISED);
    }

    @Override
    public boolean mouseClicked(double x, double y, int button) {
        if (super.mouseClicked(x, y, button)) return true;
        if (button != 0 || profileOpen || !mapBox().contains(x, y)) return false;
        Start hit = TrialStartMap.hit(marks, x, y);
        if (hit == null) return false;
        preview = hit;
        rebuild = true;
        return true;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double deltaX, double deltaY) {
        if (deltaY != 0 && layout.roster().contains(x, y) && lastRosterPage() > 0) {
            moveRoster(deltaY > 0 ? -1 : 1);
            return true;
        }
        return super.mouseScrolled(x, y, deltaX, deltaY);
    }

    private void add(String key, Box box, String label, boolean enabled, boolean selected, boolean strong,
                     int swatch, String detail, Runnable onPress) {
        Action button = new Action(font, box, label, enabled, selected, strong, false, swatch, detail, ignored -> onPress.run());
        controls.put(key, addRenderableWidget(button));
    }

    private void addField(String key, Box box, String label, String value, Consumer<String> change) {
        Field field = new Field(font, box, label, value);
        field.setResponder(text -> {
            change.accept(text);
            AbstractWidget ready = controls.get("ready");
            Player local = self();
            if (ready != null && participant(local) && !local.ready()) {
                ready.active = selecting() && local.startId() != null && local.flagColor() != 0 && draftMatches(local);
            }
        });
        controls.put(key, addRenderableWidget(field));
    }

    private void enableField(String id, boolean enabled) {
        Field field = (Field) controls.get(id);
        field.active = enabled;
        field.setEditable(enabled);
    }

    private void cancelTrial() {
        if (confirmCancel) send(TrialAction.cancel(roundId()));
        confirmCancel = !confirmCancel;
        rebuild = true;
    }

    private void send(TrialAction action) {
        localMessage = TrialClient.send(action) ? "" : "试炼连接不可用";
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
                rosterPage = i / layout.rosterRows();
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
        return Math.max(0, (view.players().size() - 1) / layout.rosterRows());
    }

    private Box mapBox() {
        Box area = layout.workspace();
        return area.row(18, area.height() - 92);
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

    private static String coordinates(Start start) {
        return "X " + start.x() + " · Z " + start.z() + " · " + start.id();
    }
}
