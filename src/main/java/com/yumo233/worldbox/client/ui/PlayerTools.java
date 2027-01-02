package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.net.GameUiStatePayload;
import com.yumo233.worldbox.net.GatherResource;
import com.yumo233.worldbox.net.PlayerToolsNetwork;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.TreeSitesInbox;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.Stance;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;

/** 沙盘地图上的玩家工具。被动点选和工具发令共用同一组地图目标。 */
public final class PlayerTools {
    private enum Tool {
        FOOD("food", "保障口粮", "点本国城市管理农务，或拖框给多城安排粮务", "start"),
        GATHER("gather", "采集物资", "点出工城市、资源地块，或拖框选范围", "preview"),
        EXPAND("expand", "开拓分城", "点母城安排开拓，或在地图点落点、拖框勘察", "preview"),
        HUNT("hunt", "渔猎", "点本国城市、猎场或拖框选范围", "start"),
        WAR("war", "军政", "点对方城市处理宣战或出兵，点本国城市安排留守", "start"),
        WORK("work", "查看工单", "点本国城市或拖框，查看工单和城级禁令", "status"),
        RESEARCH("research", "优先科研", "点要调整的本国城市", "start"),
        MINE("mine", "勘察矿场", "点母城查附近矿脉，或在地图点露头", "preview");

        final String kind;
        final String label;
        final String hint;
        final String option;

        Tool(String kind, String label, String hint, String option) {
            this.kind = kind;
            this.label = label;
            this.hint = hint;
            this.option = option;
        }

        String id() { return "player." + kind; }

        boolean needsGround() { return this == EXPAND || this == MINE; }
    }

    private record Session(ClientPacketListener connection, ClientLevel level, long board, UUID game, int round, int polity) {}

    record Target(String mode, int x0, int z0, int x1, int z1, int city) {
        static Target point(int x, int z) { return new Target("point", x, z, x, z, 0); }
        static Target city(CityInfo city) {
            return new Target("point", city.x(), city.z(), city.x(), city.z(), city.id());
        }
        static Target area(int x0, int z0, int x1, int z1) {
            if (x0 == x1 && z0 == z1) return point(x0, z0);
            return new Target("area", Math.min(x0, x1), Math.min(z0, z1), Math.max(x0, x1), Math.max(z0, z1), 0);
        }
        static Target auto() { return new Target("auto", 0, 0, 0, 0, 0); }

        boolean inside(int size) { return x0 >= 0 && z0 >= 0 && x1 < size && z1 < size; }
        boolean contains(CityInfo town) {
            return town.x() >= x0 && town.x() <= x1 && town.z() >= z0 && town.z() <= z1;
        }
        String describe() {
            return mode.equals("area") ? "（" + x0 + "，" + z0 + "）至（" + x1 + "，" + z1 + "）"
                    : "（" + x0 + "，" + z0 + "）";
        }
    }

    private record Command(Tool tool, Target target, int city, int id, String subject) {}

    enum WaterSelection {
        POINT("点一处水面"), AREA("拖框圈一片水域");

        final String hint;

        WaterSelection(String hint) { this.hint = hint; }

        boolean accepts(Target target) {
            return target.city == 0 && target.mode.equals(this == POINT ? "point" : "area");
        }
    }

    private record FishingSelection(WaterSelection mode, int city) {}

    private static final List<String> IDS = Arrays.stream(Tool.values()).map(Tool::id).toList();
    private static final Map<Long, CompletableFuture<PlayerToolsNetwork.Result>> REQUESTS = new HashMap<>();
    private static boolean listening;
    private static Session session;
    private static Tool tool;
    private static FishingSelection fishing;
    private static Target selection;
    private static int motherCity;
    private static long interaction;
    private static boolean pending;
    private static String status = "";
    private static Screen decisionScreen;

    private PlayerTools() {}

    public static List<String> ids() { return IDS; }

    public static String label(String id) {
        Tool match = tool(id);
        return match == null ? "" : match.label;
    }

    public static String activeId() { return targeting() ? tool.id() : ""; }

    public static String status() {
        sync();
        return status;
    }

    public static boolean targeting() {
        return sync() != null && tool != null;
    }

    public static boolean available() { return sync() != null; }

    static boolean canManageCity(int cityId) {
        Session owner = owner();
        return owner != null && ownCity(SimClientState.snapshot(), cityId, owner.polity) != null;
    }

    /** 详情卡只绑定眼前这一座城，不继承此前在地图上框选的地区。 */
    static void manageCity(int cityId) {
        Session owner = sync();
        if (owner == null || pending || SimClientState.selectedKind() != SimSnapshot.SELECT_CITY
                || SimClientState.selectedId() != cityId) return;
        var city = ownCity(SimClientState.snapshot(), cityId, owner.polity);
        if (city == null) return;
        tool = null;
        fishing = null;
        selection = Target.city(city);
        motherCity = cityId;
        long revision = ++interaction;
        var actions = new ArrayList<PlayerToolMenu.Action>();
        for (var choice : List.of(Tool.FOOD, Tool.GATHER, Tool.WORK, Tool.HUNT, Tool.EXPAND, Tool.RESEARCH)) {
            String label = switch (choice) {
                case FOOD -> "粮务与城策";
                case WORK -> "工单与禁令";
                default -> choice.label;
            };
            actions.add(new PlayerToolMenu.Action(label, () -> {
                if (!stillSelected(owner, revision) || !canManageCity(cityId)) return;
                run(owner, new Command(choice, Target.auto(), cityId, 0, "「" + city.name() + "」"));
            }));
        }
        openDecision(new PlayerToolMenu(city.name() + " · 调度", actions));
    }

    public static void choose(String id) {
        Tool choice = tool(id);
        if (choice == null) return;
        Session owner = sync();
        if (owner == null) { announce("本局没有可操作的王国。"); return; }
        if (pending) { announce("正在等待上一项工具回执。"); return; }
        if (tool == choice) {
            tool = null;
            fishing = null;
            announce("已取消选目标。");
            return;
        }
        tool = choice;
        fishing = null;
        Target target = selection;
        if (target == null && SimClientState.selectedKind() == SimSnapshot.SELECT_CITY) {
            CityInfo selected = SimClientState.snapshot().city(SimClientState.selectedId());
            if (selected != null) target = Target.city(selected);
        }
        if (target == null && choice == Tool.HUNT) {
            run(owner, new Command(Tool.HUNT, Target.auto(), 0, 0, "本国出工城市"));
        } else if (target == null) prompt(owner);
        else accept(owner, target);
    }

    public static boolean point(int x, int z) { return map(Target.point(x, z)); }

    public static boolean area(int x0, int z0, int x1, int z1) { return map(Target.area(x0, z0, x1, z1)); }

    public static boolean city(int cityId) {
        var snapshot = SimClientState.snapshot();
        CityInfo city = snapshot == null ? null : snapshot.city(cityId);
        return city != null && map(Target.city(city));
    }

    /** 显式清空整轮选图，例如离开沙盘时。 */
    public static void cancel() {
        interaction++;
        tool = null;
        fishing = null;
        selection = null;
        motherCity = 0;
        pending = false;
        status = "";
    }

    private static Tool tool(String id) {
        for (Tool value : Tool.values()) if (value.id().equals(id)) return value;
        return null;
    }

    private static Session owner() {
        var minecraft = Minecraft.getInstance();
        var board = SimClientState.snapshot();
        var game = GameUiClientState.snapshot();
        if (minecraft.getConnection() == null || minecraft.player == null
                || !SandboxDimension.isSandbox(minecraft.level) || board == null || game == null
                || game.phase() != GameUiStatePayload.PHASE_RUNNING) return null;
        int polity = EventLogPanel.myPolityId();
        var country = board.polity(polity);
        var diplomacy = DiplomacyClientState.snapshot();
        int trialPolity = diplomacy == null ? 0 : diplomacy.polityId();
        if (!MapToolAccess.countryTools(minecraft.player.isSpectator(), board.trialTime() >= 0,
                polity, trialPolity, country != null && country.cityCount() > 0)) return null;
        return new Session(minecraft.getConnection(), minecraft.level, TreeSitesInbox.boardId(),
                game.memoryId(), game.round(), polity);
    }

    private static Session sync() {
        Session now = owner();
        var minecraft = Minecraft.getInstance();
        if (decisionScreen != null && minecraft.screen != decisionScreen) decisionScreen = null;
        if (!Objects.equals(now, session)) {
            cancel();
            session = now;
            if (decisionScreen != null) {
                decisionScreen = null;
                minecraft.setScreen(null);
            }
        }
        return now;
    }

    private static void openDecision(Screen screen) {
        var minecraft = Minecraft.getInstance();
        if (minecraft.screen != null) return;
        decisionScreen = screen;
        minecraft.setScreen(screen);
    }

    private static boolean map(Target target) {
        Session owner = sync();
        if (owner == null || !target.inside(SimClientState.snapshot().size())) return false;
        if (pending) return false;
        if (fishing != null) {
            acceptWater(owner, target);
            return true;
        }
        Target mapTarget = atCityCenter(SimClientState.snapshot().cities(), target);
        if (tool == null) { remember(owner, mapTarget); return false; }
        accept(owner, mapTarget);
        return true;
    }

    static Target atCityCenter(List<CityInfo> cities, Target target) {
        if (target.city != 0 || !target.mode.equals("point")) return target;
        for (CityInfo city : cities) {
            if (city.population() > 0 && city.x() == target.x0 && city.z() == target.z0) return Target.city(city);
        }
        return target;
    }

    private static void acceptWater(Session owner, Target target) {
        var water = fishing;
        if (!water.mode.accepts(target)) {
            announce(water.mode.hint + "来指定捕鱼地点。");
            return;
        }
        tool = null;
        fishing = null;
        remember(owner, target);
        var command = new Command(Tool.HUNT, target, water.city, 0, target.describe());
        confirm(owner, ++interaction, command, title(command), "派猎人到所选水域捕活鱼，捕获后送回粮仓。",
                "确认捕鱼", "fish", "");
    }

    private static void remember(Session owner, Target target) {
        selection = target;
        CityInfo selected = ownCity(SimClientState.snapshot(), target.city, owner.polity);
        if (selected != null) motherCity = selected.id();
    }

    private static CityInfo ownCity(SimSnapshot snapshot, int id, int polity) {
        CityInfo city = id > 0 ? snapshot.city(id) : null;
        return city != null && city.population() > 0 && city.polityId() == polity ? city : null;
    }

    private static void prompt(Session owner) {
        CityInfo mother = ownCity(SimClientState.snapshot(), motherCity, owner.polity);
        announce(tool.label + " · " + tool.hint + (mother == null ? "" : " · 母城「" + mother.name() + "」"));
    }

    private static void accept(Session owner, Target target) {
        remember(owner, target);
        var snapshot = SimClientState.snapshot();
        boolean area = target.mode.equals("area");
        CityInfo hit = target.city != 0 ? snapshot.city(target.city) : null;
        if (!area && hit == null) {
            hit = TerritoryClaim.cityAt(snapshot.cities(), TerritoryGround.height(), FarTerrainClient.seaLevel(), target.x0, target.z0);
        }
        int homeHit = hit != null && hit.polityId() == owner.polity && hit.population() > 0 ? hit.id() : 0;
        if (tool.needsGround() && target.city != 0) {
            if (homeHit > 0) {
                run(owner, new Command(tool, Target.auto(), homeHit, 0, "「" + hit.name() + "」"));
            } else {
                announce("请选择本国母城，或在地图上点目标地块。");
            }
            return;
        }
        if (tool == Tool.MINE && area) {
            announce("勘察矿场需要点中一处矿脉露头。");
            return;
        }
        if (tool == Tool.WAR) {
            warTarget(owner, snapshot, target, hit, homeHit);
            return;
        }
        if (tool == Tool.RESEARCH || (tool == Tool.FOOD || tool == Tool.WORK) && !area) {
            if (homeHit == 0) { announce("请点一座还有居民的本国城市。"); return; }
            run(owner, new Command(tool, Target.auto(), homeHit, 0, "「" + hit.name() + "」"));
            return;
        }
        if ((tool == Tool.HUNT || tool == Tool.GATHER) && target.city != 0) {
            if (homeHit == 0) { announce("请选择本国出工城市，或点目标地块。"); return; }
            run(owner, new Command(tool, Target.auto(), homeHit, 0, "「" + hit.name() + "」"));
            return;
        }
        if (tool == Tool.FOOD || tool == Tool.WORK) {
            run(owner, new Command(tool, target, 0, 0, target.describe()));
            return;
        }
        CityInfo mother = ownCity(snapshot, motherCity, owner.polity);
        if (motherCity != 0 && mother == null) {
            motherCity = 0;
            announce("上次选择的母城已变更，请重新选城或再选一次目标地块。");
            return;
        }
        String subject = target.describe() + (mother == null ? "" : " · 母城「" + mother.name() + "」");
        run(owner, new Command(tool, target, mother == null ? 0 : mother.id(), 0, subject));
    }

    private static void warTarget(Session owner, SimSnapshot snapshot, Target target, CityInfo hit, int homeHit) {
        if (homeHit > 0) {
            if (snapshot.wars().stream().noneMatch(war -> war.polityA() == owner.polity || war.polityB() == owner.polity)) {
                announce("本国当前未正式交战。可点对方城市提出宣战。");
                return;
            }
            tool = null;
            var command = new Command(Tool.WAR, Target.auto(), homeHit, 0, "「" + hit.name() + "」");
            var actions = List.of(option(owner, ++interaction, command, "安排本城留守", "defend"));
            openDecision(new PlayerToolMenu(title(command), actions));
            return;
        }
        boolean area = target.mode.equals("area");
        int enemy = area ? uniqueForeignPolity(snapshot.cities(), target, owner.polity)
                : hit == null || hit.population() <= 0 ? 0 : hit.polityId();
        if (enemy == 0) { announce("请在地图选一个对方王国。"); return; }
        var realm = snapshot.polity(enemy);
        String realmName = realm == null ? "王国 #" + enemy : "「" + realm.name() + "」";
        if (snapshot.atWar(owner.polity, enemy)) {
            tool = null;
            Target attackTarget = area ? Target.auto() : Target.city(hit);
            String subject = area ? realmName : realmName + "的「" + hit.name() + "」";
            var command = new Command(Tool.WAR, attackTarget, 0, enemy, subject);
            confirm(owner, ++interaction, command, title(command), "从本国调可用兵力进攻" + subject + "，出发城会留下守军。",
                    "确认出兵", "attack", "");
            return;
        }
        if (snapshot.stances().stream().anyMatch(stance -> stance.polityA() == Math.min(owner.polity, enemy)
                && stance.polityB() == Math.max(owner.polity, enemy) && stance.stanceEnum() == Stance.TENSION)) {
            announce("双方正在备战，正式开战后可调兵。");
            return;
        }
        run(owner, new Command(Tool.WAR, Target.auto(), 0, enemy, realmName));
    }

    static int uniqueForeignPolity(List<CityInfo> cities, Target target, int self) {
        int polity = 0;
        for (CityInfo city : cities) {
            if (city.polityId() <= 0 || city.polityId() == self || city.population() <= 0 || !target.contains(city)) continue;
            if (polity != 0 && polity != city.polityId()) return 0;
            polity = city.polityId();
        }
        return polity;
    }

    private static void run(Session owner, Command command) {
        tool = null;
        if (switch (command.tool) {
            case FOOD, GATHER, HUNT, WORK, RESEARCH, MINE -> true;
            case EXPAND -> command.target.mode.equals("auto");
            default -> false;
        }) {
            options(owner, ++interaction, command);
        } else {
            submit(owner, command, command.tool.option, "");
        }
    }

    private static void options(Session owner, long revision, Command command) {
        var actions = new ArrayList<PlayerToolMenu.Action>();
        switch (command.tool) {
            case FOOD -> {
                actions.addAll(List.of(
                        option(owner, revision, command, "安排应急找粮", "start"),
                        option(owner, revision, command, "查看粮务", "status"),
                        option(owner, revision, command, "撤回应急找粮", "cancel"),
                        option(owner, revision, command, "播种", "sow"),
                        option(owner, revision, command, "收割", "harvest")));
                if (command.city > 0) actions.add(option(owner, revision, command, "开新田…", "preview:field"));
                actions.addAll(List.of(
                        option(owner, revision, command, "城策：扩张", "policy:expand"),
                        option(owner, revision, command, "城策：守城", "policy:defend"),
                        option(owner, revision, command, "城策：征兵", "policy:muster")));
            }
            case GATHER -> actions.addAll(List.of(
                    option(owner, revision, command, "勘察林木", GatherResource.WOOD.previewOption()),
                    option(owner, revision, command, "勘察矿物", GatherResource.ORE.previewOption()),
                    option(owner, revision, command, "勘察石料", GatherResource.STONE.previewOption()),
                    option(owner, revision, command, "勘察熟麦", GatherResource.FOOD.previewOption()),
                    option(owner, revision, command, "勘察活鱼", GatherResource.FISH.previewOption()),
                    option(owner, revision, command, "勘察全部资源", "preview")));
            case HUNT -> {
                var nearby = new Command(Tool.HUNT, Target.auto(), command.city, 0,
                        "城郊水域");
                actions.addAll(List.of(
                        option(owner, revision, command, "派人打猎", "start"),
                        option(owner, revision, nearby, "就近捕鱼", "fish"),
                        waterOption(owner, revision, command.city, "点水捕鱼", WaterSelection.POINT),
                        waterOption(owner, revision, command.city, "圈水域捕鱼", WaterSelection.AREA),
                        option(owner, revision, command, "查看渔猎进度", "status"),
                        option(owner, revision, command, "暂停自主渔猎并召回", "recall")));
                if (!command.target.mode.equals("auto")) {
                    actions.add(option(owner, revision, command, "在所选水域捕鱼", "fish"));
                }
                if (command.city > 0 && command.target.mode.equals("auto")) {
                    actions.add(option(owner, revision, command, "解除本城停猎", "resume"));
                    actions.add(option(owner, revision, command, "打猎交仓后播种", "sow_after"));
                }
            }
            case EXPAND -> {
                var national = new Command(Tool.EXPAND, Target.auto(), 0, 0, "全国");
                actions.addAll(List.of(
                        option(owner, revision, command, "自动勘察城址", "preview"),
                        mapOption(owner, revision, command.tool, "在地图选落点", "点地块指定落点，或拖框勘察。"),
                        option(owner, revision, national, "查看全国开拓状态", "status"),
                        new PlayerToolMenu.Action("暂停全国开拓", () -> {
                            if (stillSelected(owner, revision)) {
                                confirm(owner, revision, national, title(national),
                                        "全国各城暂停派出新开拓队。在途开拓队继续行进。", "暂停全国开拓", "hold", "");
                            }
                        }),
                        option(owner, revision, national, "恢复全国开拓", "resume")));
            }
            case MINE -> {
                if (command.target.mode.equals("auto")) {
                    actions.add(option(owner, revision, command, "查看附近矿脉", "status"));
                    actions.add(mapOption(owner, revision, command.tool, "在地图选露头", "点一处矿脉露头。"));
                } else {
                    actions.add(option(owner, revision, command, "查看矿脉", "status"));
                    actions.add(option(owner, revision, command, "勘察建矿…", "preview"));
                }
            }
            case WORK -> actions.addAll(List.of(
                    option(owner, revision, command, "查看工单与禁令", "status"),
                    option(owner, revision, command, "解除城级停伐", "resume_wood"),
                    option(owner, revision, command, "解除城级停采", "resume_ore"),
                    stopWork(owner, revision, command, "城级停伐", "伐木", "stop_wood"),
                    stopWork(owner, revision, command, "城级停采", "采矿", "stop_ore")));
            case RESEARCH -> actions.addAll(List.of(
                    option(owner, revision, command, "优先科研", "start"),
                    option(owner, revision, command, "查看科研", "status")));
            default -> throw new IllegalArgumentException("没有后续操作的工具：" + command.tool);
        }
        openDecision(new PlayerToolMenu(title(command), actions));
    }

    private static PlayerToolMenu.Action option(Session owner, long revision, Command command, String label, String option) {
        return new PlayerToolMenu.Action(label, () -> {
            if (stillSelected(owner, revision)) submit(owner, command, option, "");
        });
    }

    private static PlayerToolMenu.Action mapOption(Session owner, long revision, Tool choice, String label, String hint) {
        return new PlayerToolMenu.Action(label, hint, () -> {
            if (stillSelected(owner, revision)) {
                tool = choice;
                prompt(owner);
            }
        });
    }

    private static PlayerToolMenu.Action waterOption(Session owner, long revision, int city, String label, WaterSelection mode) {
        return new PlayerToolMenu.Action(label, mode.hint, () -> {
            if (!stillSelected(owner, revision)) return;
            tool = Tool.HUNT;
            fishing = new FishingSelection(mode, city);
            announce(mode.hint + "来指定捕鱼地点。");
        });
    }

    private static PlayerToolMenu.Action stopWork(Session owner, long revision, Command command, String label, String work, String option) {
        return new PlayerToolMenu.Action(label, () -> {
            if (stillSelected(owner, revision)) {
                confirm(owner, revision, command, title(command),
                        "所选城市会停掉已有的" + work + "工单，已采物资先交仓。居民暂停自行派工，仍可手动派单。",
                        label, option, "");
            }
        });
    }

    private static void submit(Session owner, Command command, String option, String token) {
        long revision = ++interaction;
        pending = true;
        announce(title(command) + " · 正在核对");
        send(command, option, token).whenComplete((result, failure) -> {
            if (!stillSelected(owner, revision)) return;
            pending = false;
            if (failure != null) { announce("未取得回执。请先查工单或决策卡再补办。"); return; }
            boolean proposal = command.tool == Tool.WAR && (option.equals("start") || option.equals("betray"));
            announce(result.ok() && proposal ? result.message() + " 请点击决策卡上的确认按钮。" : result.message());
            if (!result.ok()) return;
            if (option.equals("preview") || option.startsWith("preview:")) preview(owner, revision, command, option, result);
            if (command.tool == Tool.WORK && option.equals("status")) showJobs(owner, revision, command, result.jobs());
        });
    }

    private static boolean stillSelected(Session owner, long revision) {
        return owner.equals(sync()) && revision == interaction;
    }

    private static void showJobs(Session owner, long revision, Command command, List<PlayerToolsNetwork.WorkItem> jobs) {
        var mc = Minecraft.getInstance();
        if (mc.screen != null || jobs.isEmpty()) return;
        var actions = jobs.stream().map(job -> new PlayerToolMenu.Action(job.label(), job.label(), () -> {
            if (!stillSelected(owner, revision)) return;
            var selected = new Command(command.tool, command.target, command.city, job.id(), command.subject);
            confirm(owner, revision, selected, "工单 #" + job.id(),
                    job.label() + "\n只停这张工单。已采物资先交仓，城市仍可按条件另派新单。",
                    "停止这张工单", "stop", "");
        })).toList();
        openDecision(new PlayerToolMenu(title(command), actions));
    }

    private static void preview(Session owner, long revision, Command command, String option, PlayerToolsNetwork.Result result) {
        if (command.tool == Tool.GATHER) {
            gatherPreview(owner, revision, command, result.jobs());
            return;
        }
        String token = result.token();
        if (token == null || token.isBlank()) {
            announce("预览没有给出可确认的落点，请重新勘察。");
            return;
        }
        String label = switch (command.tool) {
            case FOOD -> "确认开田";
            case EXPAND -> "确认开拓";
            case MINE -> "确认建矿";
            default -> throw new IllegalStateException("工具不支持勘察：" + command.tool);
        };
        confirm(owner, revision, command, title(command), result.message(), label, startOptionForPreview(option), token);
    }

    private static void gatherPreview(Session owner, long revision, Command command, List<PlayerToolsNetwork.WorkItem> resources) {
        var actions = new ArrayList<PlayerToolMenu.Action>();
        int landResources = 0;
        for (var target : resources) {
            GatherResource resource = GatherResource.fromId(target.id());
            if (resource == null) continue;
            if (resource != GatherResource.FISH) landResources++;
            Runnable choose = () -> {
                if (!stillSelected(owner, revision)) return;
                confirm(owner, revision, command, title(command), target.label() + gatherDispatchNotice(resource),
                        resource == GatherResource.FISH ? "确认捕鱼" : "派人采集", resource.startOption(), "");
            };
            actions.add(new PlayerToolMenu.Action(target.label(), choose));
        }
        if (landResources > 1) {
            actions.add(new PlayerToolMenu.Action("采集全部陆上资源", () -> {
                if (!stillSelected(owner, revision)) return;
                confirm(owner, revision, command, title(command), "在所选范围内手动派单采集。城级停伐和停采禁令仍然生效。",
                        "派人采集", "start", "");
            }));
        }
        if (actions.size() == 1) {
            actions.getFirst().run().run();
        } else if (!actions.isEmpty()) {
            openDecision(new PlayerToolMenu(title(command), actions));
        }
    }

    static String startOptionForPreview(String option) { return "start" + option.substring("preview".length()); }

    static String gatherDispatchNotice(GatherResource resource) {
        return switch (resource) {
            case WOOD -> "。手动派单伐木，已有的停伐禁令继续生效。";
            case ORE -> "。手动派单采矿，已有的停采禁令继续生效。";
            default -> "";
        };
    }

    private static void confirm(Session owner, long revision, Command command, String title, String text,
                                String label, String option, String token) {
        var mc = Minecraft.getInstance();
        openDecision(new ConfirmScreen(accepted -> {
            mc.setScreen(null);
            if (accepted && stillSelected(owner, revision)) submit(owner, command, option, token);
        }, Component.literal(title), Component.literal(text), Component.literal(label), Component.literal("返回地图")));
    }

    private static String title(Command command) { return command.tool.label + " · " + command.subject; }

    /** 军师和地图共用宣战与毁盟的待批准决策卡。 */
    public static CompletableFuture<PlayerToolsNetwork.Result> requestWar(int targetPolityId, boolean betray) {
        Session owner = sync();
        if (owner == null || targetPolityId <= 0 || targetPolityId == owner.polity) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("请指定一个对方王国。"));
        }
        return send(new Command(Tool.WAR, Target.auto(), 0, targetPolityId, ""), betray ? "betray" : "start", "");
    }

    private static CompletableFuture<PlayerToolsNetwork.Result> send(Command command, String option, String token) {
        if (!listening) {
            PlayerToolsNetwork.listen(result -> Minecraft.getInstance().execute(() -> {
                var waiting = REQUESTS.remove(result.requestId());
                if (waiting != null) waiting.complete(result);
            }));
            listening = true;
        }
        var target = command.target;
        long id;
        try {
            id = PlayerToolsNetwork.send(command.tool.kind, target.mode, command.city, command.id,
                    target.x0, target.z0, target.x1, target.z1, option, token);
        } catch (RuntimeException error) {
            return CompletableFuture.failedFuture(error);
        }
        if (id <= 0) {
            return CompletableFuture.completedFuture(new PlayerToolsNetwork.Result(0, command.tool.kind, false,
                    "当前连线没有可用的玩家工具。", ""));
        }
        var waiting = new CompletableFuture<PlayerToolsNetwork.Result>();
        REQUESTS.put(id, waiting);
        var mc = Minecraft.getInstance();
        CompletableFuture.delayedExecutor(15, TimeUnit.SECONDS).execute(() -> mc.execute(() -> {
            if (REQUESTS.remove(id, waiting)) waiting.completeExceptionally(new java.util.concurrent.TimeoutException());
        }));
        return waiting;
    }

    private static void announce(String message) {
        status = message;
        var mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(Component.literal(message), false);
    }
}
