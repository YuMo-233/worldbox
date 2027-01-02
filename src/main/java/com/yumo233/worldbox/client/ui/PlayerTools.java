package com.yumo233.worldbox.client.ui;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;

import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.net.GatherResource;
import com.yumo233.worldbox.net.GameUiStatePayload;
import com.yumo233.worldbox.net.PlayerToolsNetwork;
import com.yumo233.worldbox.net.PlayerToolsNetwork.Result;
import com.yumo233.worldbox.net.PreviewInfo;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.TreeSitesInbox;
import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;

/** 沙盘王国工具的瞄准、预览和回执。所有状态由客户端线程更新。 */
public final class PlayerTools {
    private enum Tool {
        FOOD("food", "food", "找粮", "点本国城，或框选多城找粮", "", "start"),
        GATHER("gather", "gather", "采集", "指向资源地，或框选采集区", "preview:auto", "start:auto"),
        FIELD("field", "food", "开田", "指向地块，或框选田地范围", "preview:field", "start:field"),
        MINE("mine", "mine", "建矿", "指向矿脉露头查看建矿费用", "preview", "start"),
        WOOD("wood", "gather", "伐木", "指向树林，或框选伐木范围", "preview:wood", "start:wood"),
        EXPAND("expand", "expand", "建城", "指向地块，或框选城址范围", "preview", "start"),
        RESEARCH("research", "research", "科研", "点本国城优先科研", "", "start"),
        DECLARE("declare", "war", "宣战", "点对方王国，进入备战", "", "declare"),
        ATTACK("attack", "war", "出兵", "指向交战国城市查看出兵方案", "preview:attack", "launch"),
        ORE("ore", "gather", "采矿", "指向矿点，或框选采矿范围", "preview:ore", "start:ore");

        final String id;
        final String kind;
        final String label;
        final String hint;
        final String preview;
        final String submit;

        Tool(String id, String kind, String label, String hint, String preview, String submit) {
            this.id = "player." + id;
            this.kind = kind;
            this.label = label;
            this.hint = hint;
            this.preview = preview;
            this.submit = submit;
        }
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

        boolean area() { return mode.equals("area"); }
        boolean inside(int size) { return x0 >= 0 && z0 >= 0 && x1 < size && z1 < size; }
        boolean contains(CityInfo town) { return contains(town.x(), town.z()); }
        boolean contains(int x, int z) { return x >= x0 && x <= x1 && z >= z0 && z <= z1; }
        boolean acceptsConfirmation(Target click) { return click.mode.equals("point") && contains(click.x0, click.z0); }
        String describe() { return area() ? "所选范围" : "（" + x0 + "，" + z0 + "）"; }
    }

    private record Command(String kind, Target target, int city, int id, String subject) {}

    private record Plan(Command command, String error, int polity) {
        static Plan ready(Command command) { return new Plan(command, "", command.id); }
        static Plan rejected(String message, int polity) { return new Plan(null, message, polity); }
    }

    private record AreaAim(Target target, Plan plan) {}

    private static final class Probe {
        final Plan plan;
        final CompletableFuture<Result> response = new CompletableFuture<>();
        long sentAt;
        Result result;

        Probe(Plan plan) { this.plan = plan; }

        boolean expired(long now) {
            return result != null && result.ok() && now - sentAt >= PREVIEW_LIFETIME;
        }
    }

    private static final long QUERY_INTERVAL = TimeUnit.MILLISECONDS.toNanos(300);
    private static final long PREVIEW_LIFETIME = TimeUnit.SECONDS.toNanos(110);
    private static final List<String> IDS = Arrays.stream(Tool.values()).map(value -> value.id).toList();
    private static final Map<Long, CompletableFuture<Result>> REQUESTS = new HashMap<>();
    private static boolean listening;
    private static Session session;
    private static Tool tool;
    private static int motherCity;
    private static AreaAim range;
    private static Plan autoSurvey;
    private static int surveyCity;
    private static Probe probe;
    private static long aimRevision;
    private static long nextQuery;
    private static CompletableFuture<Result> pending;
    private static int highlighted;
    private static String notice = "";
    private static String lastResult = "";
    private static Plan failedPlan;

    private PlayerTools() {}

    public static List<String> ids() { return IDS; }

    public static String label(String id) {
        Tool match = tool(id);
        return match == null ? "" : match.label;
    }

    public static String activeId() { return targeting() ? tool.id : ""; }

    public static String status() { return feedback(); }

    public static String feedback() {
        Session owner = sync();
        if (pending != null || !notice.isEmpty()) return notice;
        if (!lastResult.isEmpty()) return lastResult;
        if (tool == null) return "";
        CityInfo city = owner == null ? null : ownCity(SimClientState.snapshot(), motherCity, owner.polity);
        return city == null ? tool.hint : line(city.name() + " · " + tool.hint);
    }

    static boolean showingCosts() {
        return probe != null && probe.result != null && probe.result.ok() && probe.result.preview() != null
                && !probe.result.preview().costs().isEmpty();
    }

    public static boolean targeting() { return sync() != null && tool != null; }

    public static boolean available() { return sync() != null; }

    static int highlightedPolity() {
        sync();
        return highlighted;
    }

    static long aimRevision() {
        sync();
        return aimRevision;
    }

    static Target areaPreview() {
        sync();
        return range == null ? null : range.target;
    }

    public static void choose(String id) {
        Tool choice = tool(id);
        if (choice == null || sync() == null || pending != null) return;
        if (tool == choice) clearAim();
        else select(choice, 0);
    }

    public static boolean point(int x, int z) { return click(Target.point(x, z)); }

    public static boolean city(int cityId) {
        var snapshot = SimClientState.snapshot();
        CityInfo city = snapshot == null ? null : snapshot.city(cityId);
        return city != null && click(Target.city(city));
    }

    public static boolean area(int x0, int z0, int x1, int z1) {
        Target target = Target.area(x0, z0, x1, z1);
        if (!target.area()) return click(target);
        Session owner = sync();
        if (owner == null || tool == null) return false;
        if (pending != null) return true;
        autoSurvey = null;
        range = null;
        replaceProbe(null);
        Plan plan = resolve(owner, target);
        if (plan.command != null && tool == Tool.FOOD) {
            submit(owner, plan, "");
        } else {
            if (plan.command != null) range = new AreaAim(target, plan);
            showPlan(owner, plan);
        }
        return true;
    }

    static void hover(Target target) {
        Session owner = sync();
        highlighted = 0;
        if (owner == null || tool == null || pending != null || autoSurvey != null) return;
        if (range != null) {
            showPlan(owner, rangePlan(owner));
            if (target == null || !range.target.acceptsConfirmation(target)) highlighted = 0;
            if (target != null && !range.target.acceptsConfirmation(target)
                    && (probe == null || probe.result == null || probe.result.ok())) {
                notice = "请点所选范围确认，或重新框选。";
            }
        } else if (target == null) {
            replaceProbe(null);
            notice = "";
        } else {
            showPlan(owner, resolve(owner, target));
        }
    }

    static boolean click(Target target) {
        Session owner = sync();
        if (owner == null || tool == null || target == null) return false;
        if (pending != null) return true;
        if (autoSurvey != null) {
            notice = "请在城卡确认自动勘察。";
            return true;
        }
        if (!target.inside(SimClientState.snapshot().size())) {
            notice = "选点超出沙盘范围。";
            return true;
        }
        if (range != null && !range.target.acceptsConfirmation(target)) {
            notice = "请点所选范围确认，或重新框选。";
            return true;
        }
        Plan plan = range == null ? resolve(owner, target) : rangePlan(owner);
        if (plan.command == null) showPlan(owner, plan);
        else if (tool.preview.isEmpty()) submit(owner, plan, "");
        else confirmPreview(owner, plan);
        return true;
    }

    private static Plan rangePlan(Session owner) {
        Plan now = resolve(owner, range.target);
        if (now.command == null || now.equals(range.plan)) return now;
        return Plan.rejected("范围内的目标已变，请重新框选。", 0);
    }

    public static void cancel() { clearAim(); }

    /** 取消尚未发出的命令。已经提交的请求仍会显示回执。 */
    static void clearAim() {
        if (tool == null) return;
        resetAim();
        if (pending == null) notice = "已取消选目标。";
    }

    private static void select(Tool choice, int city) {
        GodAim.cancel();
        GodSelection.clear();
        resetAim();
        tool = choice;
        motherCity = city;
        notice = "";
        lastResult = "";
    }

    private static void resetAim() {
        aimRevision++;
        tool = null;
        motherCity = 0;
        range = null;
        autoSurvey = null;
        surveyCity = 0;
        highlighted = 0;
        failedPlan = null;
        replaceProbe(null);
    }

    private static Tool tool(String id) {
        for (Tool value : Tool.values()) if (value.id.equals(id)) return value;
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
        if (!Objects.equals(now, session)) {
            session = now;
            pending = null;
            nextQuery = 0;
            notice = "";
            lastResult = "";
            resetAim();
        }
        return now;
    }

    private static Plan resolve(Session owner, Target target) {
        var snapshot = SimClientState.snapshot();
        if (!target.inside(snapshot.size())) return Plan.rejected("选点超出沙盘范围。", 0);
        List<CityInfo> cities = snapshot.cities();
        if (tool == Tool.DECLARE || tool == Tool.ATTACK) return warPlan(owner, snapshot, target);
        if (tool == Tool.FOOD || tool == Tool.RESEARCH) {
            CityInfo hit = target.area() ? null : snapshot.city(atCityCenter(cities, target).city);
            if (target.area()) {
                var homes = cities.stream().filter(city -> owned(city, owner.polity) && target.contains(city)).toList();
                if (tool == Tool.FOOD && !homes.isEmpty()) return Plan.ready(command(target, 0, 0, target.describe()));
                hit = homes.size() == 1 ? homes.getFirst() : null;
            }
            if (!owned(hit, owner.polity) || motherCity > 0 && motherCity != hit.id()) {
                return Plan.rejected(motherCity == 0 ? "请选择一座有居民的本国城。" : "请选择城卡指定的本国城。", 0);
            }
            return Plan.ready(command(Target.auto(), hit.id(), 0, hit.name()));
        }
        if (tool == Tool.MINE && target.area()) return Plan.rejected("请点一处矿脉露头。", 0);
        return Plan.ready(command(target, 0, 0, target.describe()));
    }

    private static Plan warPlan(Session owner, SimSnapshot snapshot, Target target) {
        CityInfo hit = null;
        if (!target.area()) {
            hit = tool == Tool.DECLARE ? hitCity(snapshot, target)
                    : snapshot.city(atCityCenter(snapshot.cities(), target).city);
        }
        int enemy = target.area() ? uniqueForeignPolity(snapshot.cities(), target, owner.polity)
                : hit == null || hit.population() <= 0 || hit.polityId() == owner.polity ? 0 : hit.polityId();
        if (enemy <= 0) return Plan.rejected(tool == Tool.ATTACK ? "请选择一座敌城。" : "请选择一个对方王国。", 0);
        var realm = snapshot.polity(enemy);
        String realmName = realm == null ? "对方王国" : realm.name();
        boolean atWar = snapshot.atWar(owner.polity, enemy);
        if (tool == Tool.DECLARE) {
            return atWar ? Plan.rejected(realmName + "已与本国交战。", enemy)
                    : Plan.ready(command(Target.auto(), 0, enemy, realmName));
        }
        if (!atWar) return Plan.rejected("尚未与" + realmName + "交战。", enemy);
        if (target.area()) {
            hit = uniqueEnemyCity(snapshot.cities(), target, enemy);
            if (hit == null) return Plan.rejected("框内有多座敌城，请点明确目标。", enemy);
        }
        if (motherCity > 0 && ownCity(snapshot, motherCity, owner.polity) == null) {
            return Plan.rejected("原出兵城已变，请重新选择。", enemy);
        }
        return Plan.ready(command(Target.city(hit), motherCity, enemy, hit.name()));
    }

    private static Command command(Target target, int city, int id, String subject) {
        return new Command(tool.kind, target, city, id, subject);
    }

    private static CityInfo hitCity(SimSnapshot snapshot, Target target) {
        Target exact = atCityCenter(snapshot.cities(), target);
        return exact.city != 0 ? snapshot.city(exact.city)
                : TerritoryClaim.cityAt(snapshot.cities(), TerritoryGround.height(), FarTerrainClient.seaLevel(), target.x0, target.z0);
    }

    private static CityInfo ownCity(SimSnapshot snapshot, int id, int polity) {
        CityInfo city = id > 0 ? snapshot.city(id) : null;
        return owned(city, polity) ? city : null;
    }

    private static boolean owned(CityInfo city, int polity) {
        return city != null && city.population() > 0 && city.polityId() == polity;
    }

    static Target atCityCenter(List<CityInfo> cities, Target target) {
        if (target.city != 0 || !target.mode.equals("point")) return target;
        for (CityInfo city : cities) {
            if (city.population() > 0 && city.x() == target.x0 && city.z() == target.z0) return Target.city(city);
        }
        return target;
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

    static CityInfo uniqueEnemyCity(List<CityInfo> cities, Target target, int enemy) {
        CityInfo hit = null;
        for (CityInfo city : cities) {
            if (!owned(city, enemy) || !target.contains(city)) continue;
            if (hit != null) return null;
            hit = city;
        }
        return hit;
    }

    private static void showPlan(Session owner, Plan plan) {
        highlighted = plan.polity;
        if (plan.command == null) {
            replaceProbe(null);
            notice = brief(plan.error);
        } else if (tool.preview.isEmpty()) {
            String action = tool == Tool.DECLARE ? (range == null ? "点击进入备战" : "点范围确认备战")
                    : (range == null ? "点击" : "点范围确认") + tool.label;
            notice = plan.equals(failedPlan) ? lastResult : line(plan.command.subject, 44, " · " + action);
        } else {
            if (probe == null || !probe.plan.equals(plan) || probe.expired(System.nanoTime())) {
                replaceProbe(new Probe(plan));
            }
            if (probe.result == null) {
                notice = line(plan.command.subject + " · 正在预览" + tool.label);
                requestPreview(owner, probe);
            } else {
                notice = previewText(plan.command, probe.result);
            }
        }
    }

    private static void replaceProbe(Probe replacement) {
        Probe previous = probe;
        probe = replacement;
        if (previous != null && previous.result == null) {
            previous.response.complete(refused(previous.plan.command.kind, "目标已变，请重新预览。"));
        }
    }

    private static void requestPreview(Session owner, Probe expected) {
        long now = System.nanoTime();
        if (expected.sentAt != 0 || queryWait(now) > 0) return;
        expected.sentAt = now;
        nextQuery = now + QUERY_INTERVAL;
        Command command = expected.plan.command;
        send(command, tool.preview, "").whenComplete((result, failure) -> {
            if (!owner.equals(sync()) || probe != expected) return;
            if (failure != null) result = refused(command.kind, "预览未返回，请重新预览。");
            else if (result.ok() && result.token().isBlank()) {
                result = refused(command.kind, "未取得确认凭据，请重新预览。");
            }
            expected.result = result;
            notice = previewText(command, result);
            expected.response.complete(result);
        });
    }

    private static CompletableFuture<Result> confirmPreview(Session owner, Plan plan) {
        if (probe == null || !probe.plan.equals(plan)) {
            showPlan(owner, plan);
            return CompletableFuture.completedFuture(refused(plan.command.kind, "请先查看当前目标的预览。"));
        }
        if (probe.expired(System.nanoTime())) {
            showPlan(owner, plan);
            return CompletableFuture.completedFuture(refused(plan.command.kind, "预览已过期，请重新确认。"));
        }
        if (probe.result == null) {
            requestPreview(owner, probe);
            return CompletableFuture.completedFuture(refused(plan.command.kind, "正在等待预览，请稍后确认。"));
        }
        if (!probe.result.ok()) {
            Result rejected = probe.result;
            replaceProbe(new Probe(plan));
            showPlan(owner, plan);
            return CompletableFuture.completedFuture(rejected);
        }
        return submit(owner, plan, probe.result.token());
    }

    private static CompletableFuture<Result> submit(Session owner, Plan plan, String token) {
        Command command = plan.command;
        long selected = aimRevision;
        replaceProbe(null);
        failedPlan = null;
        notice = line(command.subject + " · 等待" + tool.label + "回执");
        var response = send(command, tool.submit, token);
        pending = response;
        return response.handle((result, failure) -> {
            if (failure != null) result = refused(command.kind, "未收到回执，请先查看执行结果。");
            if (!owner.equals(sync()) || pending != response) return result;
            pending = null;
            if (selected == aimRevision) {
                if (result.ok()) {
                    resetAim();
                } else {
                    failedPlan = plan;
                    if (!tool.preview.isEmpty()) {
                        probe = new Probe(plan);
                        probe.result = result;
                        probe.response.complete(result);
                    }
                }
            }
            lastResult = brief(result.message());
            notice = "";
            return result;
        });
    }

    /** 城卡直接命令和自动勘察共用网络，工单查询不占用地图瞄准。 */
    public static CompletableFuture<Result> cityAction(int cityId, String kind, String option, int id) {
        Session owner = sync();
        CityInfo city = owner == null ? null : ownCity(SimClientState.snapshot(), cityId, owner.polity);
        if (city == null) return CompletableFuture.completedFuture(refused(kind, "请选择一座有居民的本国城。"));
        if (option.equals("aim")) {
            Tool choice = tool(kind.equals("war") ? "player.attack" : "player." + kind);
            if (pending != null || choice == null) {
                return CompletableFuture.completedFuture(refused(kind, "当前无法选择这项工具。"));
            }
            boolean local = choice == Tool.ATTACK || choice == Tool.FOOD || choice == Tool.RESEARCH;
            select(choice, local ? cityId : 0);
            notice = line(local ? city.name() + " · " + choice.hint : choice.hint);
            return CompletableFuture.completedFuture(new Result(0, kind, true, notice, ""));
        }
        if (kind.equals("expand")) {
            if (option.equals("preview")) return autoSurvey(owner, cityId);
            if (option.equals("start")) {
                if (!citySurveyReady(cityId)) {
                    return CompletableFuture.completedFuture(refused(kind, "请重新勘察后再确认开拓。"));
                }
                return confirmPreview(owner, autoSurvey);
            }
        }
        Command command = new Command(kind, Target.auto(), cityId, id, city.name());
        return option.equals("status") ? cityStatus(owner, command) : send(command, option, "");
    }

    static boolean citySurveyReady(int cityId) {
        Session owner = sync();
        return owner != null && pending == null && autoSurvey != null && surveyCity == cityId
                && probe != null && probe.result != null && probe.result.ok() && !probe.expired(System.nanoTime())
                && ownCity(SimClientState.snapshot(), cityId, owner.polity) != null;
    }

    private static CompletableFuture<Result> autoSurvey(Session owner, int cityId) {
        if (pending != null) return CompletableFuture.completedFuture(refused("expand", "请先等待当前命令回执。"));
        select(Tool.EXPAND, 0);
        surveyCity = cityId;
        autoSurvey = Plan.ready(command(Target.auto(), 0, 0, "自动勘察"));
        showPlan(owner, autoSurvey);
        Probe expected = probe;
        awaitAutoPreview(owner, expected);
        return expected.response;
    }

    private static long queryWait(long now) { return nextQuery == 0 ? 0 : nextQuery - now; }

    private static void awaitAutoPreview(Session owner, Probe expected) {
        if (expected.sentAt != 0) return;
        long wait = queryWait(System.nanoTime());
        if (wait <= 0) {
            requestPreview(owner, expected);
        } else {
            delay(wait, () -> {
                if (owner.equals(sync()) && probe == expected) awaitAutoPreview(owner, expected);
            });
        }
    }

    private static CompletableFuture<Result> cityStatus(Session owner, Command command) {
        if (!owner.equals(sync())) {
            return CompletableFuture.completedFuture(refused(command.kind, "对局已变更，请重新选择。"));
        }
        long now = System.nanoTime();
        long wait = queryWait(now);
        if (wait <= 0) {
            nextQuery = now + QUERY_INTERVAL;
            return send(command, "status", "");
        }
        var response = new CompletableFuture<Result>();
        delay(wait, () -> cityStatus(owner, command).whenComplete((result, failure) -> {
            if (failure == null) response.complete(result);
            else response.completeExceptionally(failure);
        }));
        return response;
    }

    private static void delay(long nanos, Runnable callback) {
        var minecraft = Minecraft.getInstance();
        CompletableFuture.delayedExecutor(nanos, TimeUnit.NANOSECONDS).execute(() -> minecraft.execute(callback));
    }

    /** 军师仍发起待批准的宣战或毁盟决策卡。 */
    public static CompletableFuture<Result> requestWar(int targetPolityId, boolean betray) {
        Session owner = sync();
        if (owner == null || targetPolityId <= 0 || targetPolityId == owner.polity) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("请指定一个对方王国。"));
        }
        return send(new Command("war", Target.auto(), 0, targetPolityId, ""), betray ? "betray" : "start", "");
    }

    private static CompletableFuture<Result> send(Command command, String option, String token) {
        if (!listening) {
            PlayerToolsNetwork.listen(result -> Minecraft.getInstance().execute(() -> {
                var waiting = REQUESTS.remove(result.requestId());
                if (waiting != null) waiting.complete(result);
            }));
            listening = true;
        }
        Target target = command.target;
        long id;
        try {
            id = PlayerToolsNetwork.send(command.kind, target.mode, command.city, command.id,
                    target.x0, target.z0, target.x1, target.z1, option, token);
        } catch (RuntimeException error) {
            return CompletableFuture.failedFuture(error);
        }
        if (id <= 0) return CompletableFuture.completedFuture(refused(command.kind, "当前连线不支持玩家工具。"));
        var waiting = new CompletableFuture<Result>();
        REQUESTS.put(id, waiting);
        delay(TimeUnit.SECONDS.toNanos(15), () -> {
            if (REQUESTS.remove(id, waiting)) waiting.completeExceptionally(new TimeoutException());
        });
        return waiting;
    }

    private static Result refused(String kind, String message) { return new Result(0, kind, false, message, ""); }

    static String gatherDispatchNotice(GatherResource resource) {
        if (resource == GatherResource.WOOD) return "手动派单伐木，停伐禁令继续生效";
        if (resource == GatherResource.ORE) return "手动派单采矿，停采禁令继续生效";
        return "";
    }

    private static String previewText(Command command, Result result) {
        if (!result.ok()) return brief(result.message());
        PreviewInfo preview = result.preview();
        if (preview == null) return brief(result.message());
        String action = preview.summary().isBlank() ? command.subject + " · " + tool.label : preview.summary();
        String cost = preview.costs().stream().map(value -> costLabel(value.resource()) + value.amount())
                .collect(Collectors.joining(" / "));
        String confirm = autoSurvey != null ? "在城卡确认" : range != null ? "点范围确认" : "点击确认";
        if (cost.isEmpty() && command.kind.equals("gather")) {
            String dispatch = gatherDispatchNotice(tool == Tool.WOOD ? GatherResource.WOOD
                    : tool == Tool.ORE ? GatherResource.ORE : null);
            return line(action) + "\n" + confirm + " · " + (dispatch.isEmpty() ? "仅此一单，禁令不变" : dispatch);
        }
        if (cost.isEmpty()) return line(action) + "\n" + confirm;
        String suffix = range == null ? "" : " · " + confirm;
        return line(action, 44, suffix) + "\n" + line(cost);
    }

    private static String costLabel(String resource) {
        return switch (resource) {
            case "wood" -> "木材 ";
            case "stone" -> "石料 ";
            case "population" -> "迁民 ";
            case "food" -> "粮食 ";
            case "escort" -> "护卫 ";
            case "troops" -> "兵力 ";
            default -> "物资 ";
        };
    }

    static String brief(String text) {
        String flat = text.replaceAll("\\s+", " ").strip();
        int split = fit(flat, 44);
        if (split == flat.length()) return flat;
        for (int i = split; i > split / 2; i--) {
            if ("，。；、·".indexOf(flat.charAt(i - 1)) >= 0) {
                split = i;
                break;
            }
        }
        while (split > 1 && Character.isDigit(flat.charAt(split - 1)) && Character.isDigit(flat.charAt(split))) split--;
        return flat.substring(0, split) + "\n" + line(flat.substring(split).strip());
    }

    private static String line(String text) {
        return line(text, 44, "");
    }

    private static String line(String text, int width, String suffix) {
        int suffixWidth = suffix.codePoints().map(PlayerTools::characterWidth).sum();
        int remaining = width - suffixWidth;
        if (fit(text, remaining) == text.length()) return text + suffix;
        return text.substring(0, fit(text, remaining - 2)).stripTrailing() + "…" + suffix;
    }

    private static int fit(String text, int width) {
        int index = 0;
        while (index < text.length()) {
            int codePoint = text.codePointAt(index);
            width -= characterWidth(codePoint);
            if (width < 0) break;
            index += Character.charCount(codePoint);
        }
        return index;
    }

    private static int characterWidth(int codePoint) { return codePoint < 0x7f ? 1 : 2; }
}
