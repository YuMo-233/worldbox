package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.yumo233.worldbox.client.setup.SetupClientState;
import com.yumo233.worldbox.net.PlayerToolsNetwork;
import com.yumo233.worldbox.net.PreviewInfo;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.TreeSitesInbox;
import com.yumo233.worldbox.sim.CityPolicy;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;

/** 本国城卡显示的工单、操作与回执。服务端仍负责核对和执行命令。 */
final class CityActions {
    static final int PAGE_SIZE = 4;
    private static final long STATUS_INTERVAL_NANOS = 3_000_000_000L;
    private static final long STATUS_RETRY_NANOS = 500_000_000L;
    private static final long RECEIPT_DISPLAY_NANOS = 6_000_000_000L;
    private static final String STATUS_PREFIX = "city:";

    private record Target(ClientLevel level, ClientPacketListener connection, long board, UUID game, int round,
                          int polity, int city) {}

    record Action(String label, String kind, String option, int id, String detail, boolean enabled) {}

    record Page(String text, String detail, List<Action> actions, String next, boolean pending) {}

    private record Status(List<PlayerToolsNetwork.WorkItem> jobs, boolean hasFlags, boolean relief,
                          boolean hunt, boolean expansionPaused, boolean woodPaused, boolean orePaused,
                          boolean huntPaused, String detail) {
        static Status from(PlayerToolsNetwork.Result result) {
            List<PlayerToolsNetwork.WorkItem> jobs = new ArrayList<>();
            List<String> flags = List.of();
            boolean hasFlags = false;
            for (var item : result.jobs()) {
                if (item.id() > 0) jobs.add(item);
                else if (item.id() == 0 && item.label().startsWith(STATUS_PREFIX)) {
                    hasFlags = true;
                    flags = List.of(item.label().substring(STATUS_PREFIX.length()).split(","));
                }
            }
            return new Status(List.copyOf(jobs), hasFlags, flags.contains("relief"), flags.contains("hunt"),
                    flags.contains("expansion_paused"), flags.contains("wood_paused"), flags.contains("ore_paused"),
                    flags.contains("hunt_paused"), result.message());
        }
    }

    private Target target;
    private Status status;
    private String statusError = "";
    private String receipt = "";
    private String expansionPreview = "";
    private Action pending;
    private boolean statusPending;
    private long nextStatusAt;
    private long receiptUntil;
    private int page;

    void reset() {
        target = null;
        status = null;
        statusError = "";
        receipt = "";
        expansionPreview = "";
        pending = null;
        statusPending = false;
        nextStatusAt = 0;
        receiptUntil = 0;
        page = 0;
    }

    Page update(SimSnapshot.CityInfo city) {
        Target selected = targetFor(city);
        if (!Objects.equals(target, selected)) {
            reset();
            target = selected;
        }
        if (target == null) return null;
        if (!expansionPreview.isBlank() && !PlayerTools.citySurveyReady(target.city())) {
            expansionPreview = "";
            receipt = tr("survey_closed");
            receiptUntil = System.nanoTime() + RECEIPT_DISPLAY_NANOS;
        }
        if (Minecraft.getInstance().screen == null) refreshStatus();
        return pageFor(city);
    }

    boolean appliesTo(SimSnapshot.CityInfo city) {
        return target != null && target.equals(targetFor(city));
    }

    private static Target targetFor(SimSnapshot.CityInfo city) {
        if (city == null || city.population() <= 0 || SetupClientState.selecting()
                || city.polityId() != EventLogPanel.myPolityId() || !PlayerTools.available()) return null;
        var minecraft = Minecraft.getInstance();
        var game = GameUiClientState.snapshot();
        return game == null ? null : new Target(minecraft.level, minecraft.getConnection(), TreeSitesInbox.boardId(),
                game.memoryId(), game.round(), city.polityId(), city.id());
    }

    private void refreshStatus() {
        long now = System.nanoTime();
        if (statusPending || pending != null || !expansionPreview.isBlank()
                || nextStatusAt != 0 && now - nextStatusAt < 0) return;
        Target requested = target;
        statusPending = true;
        PlayerTools.cityAction(requested.city(), "work", "status", 0).whenComplete((result, failure) -> {
            if (target != requested) return;
            statusPending = false;
            nextStatusAt = System.nanoTime() + STATUS_INTERVAL_NANOS;
            if (failure == null && result.ok()) {
                status = Status.from(result);
                statusError = "";
            } else {
                statusError = message(result, failure);
            }
        });
    }

    void nextPage() {
        page++;
    }

    void submit(Action action) {
        if (pending != null || target == null || !action.enabled()) return;
        Target requested = target;
        pending = action;
        expansionPreview = "";
        receipt = "";
        PlayerTools.cityAction(requested.city(), action.kind(), action.option(), action.id())
                .whenComplete((result, failure) -> {
                    if (target != requested) return;
                    pending = null;
                    receipt = action.option().equals("aim") && failure == null && result.ok() ? "" : message(result, failure);
                    long now = System.nanoTime();
                    receiptUntil = now + RECEIPT_DISPLAY_NANOS;
                    nextStatusAt = now + STATUS_RETRY_NANOS;
                    if (failure == null && result.ok() && action.kind().equals("expand")
                            && action.option().equals("preview") && !result.token().isBlank()) {
                        expansionPreview = previewText(result.preview(), receipt);
                        page = 0;
                    }
                });
    }

    private Page pageFor(SimSnapshot.CityInfo city) {
        var policy = CityPolicy.fromIdOrDefault(city.policy());
        var actions = new ArrayList<Action>();
        String attack = tr("aim_attack");
        boolean hasTroops = city.troops() > 0;
        actions.add(new Action(attack, "war", "aim", 0, hasTroops ? attack : tr("no_troops"), hasTroops));
        actions.add(action("sow", "food", "sow"));
        actions.add(action("harvest", "food", "harvest"));
        actions.add(expansionPreview.isBlank() ? action("fish", "hunt", "fish")
                : action("confirm_expand", "expand", "start"));
        if (status != null) {
            if (status.relief()) actions.add(action("stop_relief", "food", "cancel"));
            if (status.hasFlags()) {
                actions.add(status.woodPaused() ? action("resume_wood", "work", "resume_wood")
                        : action("stop_wood", "work", "stop_wood"));
                actions.add(status.orePaused() ? action("resume_ore", "work", "resume_ore")
                        : action("stop_ore", "work", "stop_ore"));
                if (status.huntPaused()) actions.add(action("resume_hunt", "hunt", "resume"));
                else actions.add(action("stop_hunt", "hunt", "recall"));
            }
            if (status.hunt()) {
                if (status.huntPaused() || !status.hasFlags()) actions.add(action("recall_hunt", "hunt", "recall"));
                actions.add(action("sow_after", "hunt", "sow_after"));
            }
        }
        actions.add(action("hunt", "hunt", "start"));
        for (CityPolicy choice : CityPolicy.values()) {
            if (choice != policy) actions.add(action("policy_" + choice.id(), "food", "policy:" + choice.id()));
        }
        if (status == null || !status.expansionPaused()) {
            actions.add(action("survey", "expand", "preview"));
            actions.add(action("hold_expand", "expand", "hold"));
        }
        if (status == null || !status.hasFlags() || status.expansionPaused()) {
            actions.add(action("resume_expand", "expand", "resume"));
        }
        if (status != null) {
            for (var job : status.jobs()) {
                String detail = cityJobLabel(city, job);
                String prefix = "#" + job.id() + " ";
                String task = detail.startsWith(prefix) ? detail.substring(prefix.length()) : "";
                if (task.length() > 2) task = task.substring(0, 2);
                actions.add(new Action(tr("stop_job", task, job.id()), "work", "stop", job.id(), detail, true));
            }
        }
        int pages = Math.ceilDiv(actions.size(), PAGE_SIZE);
        page %= pages;
        int start = page * PAGE_SIZE;
        String next = pages > 1 ? tr("next", page + 1, pages) : "";
        return new Page(text(city, policy), detail(policy),
                List.copyOf(actions.subList(start, Math.min(start + PAGE_SIZE, actions.size()))), next, pending != null);
    }

    private String text(SimSnapshot.CityInfo city, CityPolicy policy) {
        if (pending != null) return tr("pending", pending.label());
        if (!expansionPreview.isBlank()) return expansionPreview;
        if (!receipt.isBlank() && System.nanoTime() - receiptUntil < 0) return receipt.lines().findFirst().orElse(receipt);
        if (status == null) return statusError.isBlank() ? tr("loading") : statusError;
        var tasks = new ArrayList<String>();
        if (status.woodPaused()) tasks.add(tr("wood_paused"));
        if (status.orePaused()) tasks.add(tr("ore_paused"));
        if (status.huntPaused()) tasks.add(tr("hunt_paused"));
        if (status.relief()) tasks.add(tr("relief"));
        if (status.hunt()) tasks.add(tr("hunting"));
        if (!status.jobs().isEmpty()) tasks.add(cityJobLabel(city, status.jobs().getFirst()));
        if (tasks.isEmpty()) tasks.add(tr("idle"));
        return policyLabel(policy) + " · " + String.join(" · ", tasks);
    }

    private static String previewText(PreviewInfo preview, String receipt) {
        if (preview == null || preview.summary().isBlank()) return receipt;
        var lines = new ArrayList<String>();
        lines.add(preview.summary());
        for (var cost : preview.costs()) {
            String label = switch (cost.resource()) {
                case "population" -> tr("cost_population");
                case "food" -> tr("cost_food");
                case "escort" -> tr("cost_escort");
                default -> cost.resource();
            };
            lines.add(label + " " + cost.amount());
        }
        return String.join(" · ", lines);
    }

    private String detail(CityPolicy policy) {
        var sections = new ArrayList<String>();
        if (!receipt.isBlank()) sections.add(receipt);
        sections.add(policyLabel(policy));
        if (status != null) sections.add(status.detail());
        if (!statusError.isBlank()) sections.add(statusError);
        return String.join("\n", sections);
    }

    private static String policyLabel(CityPolicy policy) {
        return tr("policy", tr("policy_" + policy.id()));
    }

    private static String cityJobLabel(SimSnapshot.CityInfo city, PlayerToolsNetwork.WorkItem job) {
        String prefix = city.name() + "：";
        return job.label().startsWith(prefix) ? job.label().substring(prefix.length()) : job.label();
    }

    private static Action action(String label, String kind, String option) {
        String text = tr(label);
        return new Action(text, kind, option, 0, text, true);
    }

    private static String message(PlayerToolsNetwork.Result result, Throwable failure) {
        return failure == null ? result.message() : tr("unavailable");
    }

    private static String tr(String suffix, Object... args) {
        return Component.translatable("worldbox.panel.city_task." + suffix, args).getString();
    }
}
