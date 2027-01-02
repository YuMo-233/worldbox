package com.yumo233.worldbox.advisor;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;

import com.google.gson.Gson;
import com.yumo233.worldbox.advisor.AdvisorDispatch.Turn;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.yumoai.core.YumoAiClient;

/** 隔离的本机问策试验。唯一可调用的游戏接口是冻结目标后的只读查询。 */
final class TrialPlanner {
    static final String ROLE = "你是试玩顾问，只输出含kind、query、target、evidence、text的JSON。remaining>0才可用query查一项，只选queries和targets内的值，evidence=[]且text为空。澄清用ask，结论用advice，二者query、target留空。evidence只填已知编号，advice至少引用一项。勿猜测或代执行。";
    private static final Gson JSON = new Gson();
    private static final long LIMIT = 90_000_000_000L;
    private final Turn turn;
    private final CityInfo city;
    private final BooleanSupplier valid;
    private final BiConsumer<String, Boolean> done;
    private final Map<String,String> facts = new LinkedHashMap<>();
    private final Map<String,CivicArea> sites = new LinkedHashMap<>();
    private final Map<String,String> queries;
    private final Map<String,String> used = new LinkedHashMap<>();
    private final long deadline = System.nanoTime() + LIMIT;
    private boolean closed;
    private int generation;
    private YumoAiClient.Request pending;

    TrialPlanner(Turn turn, CityInfo city, BooleanSupplier valid, BiConsumer<String, Boolean> done) {
        this.turn = turn;
        this.city = city;
        this.valid = valid;
        this.done = done;
        boolean point = city != null && turn.targetProblem().isEmpty() && turn.area() != null && turn.area().point();
        queries = city == null ? Map.of() : TrialCapabilities.queries(point, true);
        facts.put("rules", TrialCapabilities.limits());
        if (city != null) facts.put("city", "出发城「" + city.name() + "」，人口" + city.population() + "，存粮" + city.food() + "。");
        else facts.put("scope", "没有唯一确定的本国出发城，不要代选。");
        if (point) facts.put("point", "玩家点选（" + turn.area().x0() + "，" + turn.area().z0() + "）。");
    }

    static boolean accepts(String query, String target, boolean hasPoint, Map<String,CivicArea> candidates) {
        return switch (query) {
            case "work", "research", "sites" -> target.equals("current");
            case "colony", "mine" -> target.equals("current") || target.equals("point") && hasPoint
                    || query.equals("colony") && (target.equals("a") || target.equals("b")) && candidates.containsKey(target);
            case "build_mine" -> target.equals("point") && hasPoint;
            default -> false;
        };
    }

    void start() {
        if (!live()) return;
        var targets = new java.util.ArrayList<>(List.of("current"));
        if (facts.containsKey("point")) targets.add("point");
        targets.addAll(sites.keySet());
        Map<String,Object> request = new LinkedHashMap<>();
        request.put("player", turn.words());
        request.put("queries", used.size() < 2 ? queries : Map.of());
        request.put("facts", facts);
        request.put("remaining", 2 - used.size());
        request.put("targets", targets);
        int token = ++generation;
        try {
            pending = YumoAiClient.narrateLocal(ROLE, JSON.toJson(request), new YumoAiClient.Listener() {
                @Override public void onDelta(String text) {}
                @Override public void onDone(String text, boolean truncated) {
                    if (token != generation || !live()) return;
                    pending = null;
                    if (truncated) { fallback(); return; }
                    try { interpret(TrialSketch.parse(text, queries.keySet(), facts.keySet())); }
                    catch (RuntimeException invalid) { fallback(); }
                }
                @Override public void onError(String reason) { if (token == generation && live()) fallback(); }
            });
        } catch (RuntimeException unavailable) { fallback(); }
    }

    private void interpret(TrialSketch.Sketch result) {
        if (!result.kind().equals("query")) {
            String evidence = result.evidence().stream().map(facts::get).collect(java.util.stream.Collectors.joining("\n"));
            var checked = TrialReply.check(evidence, result.text(), List.of(), false);
            if (!checked.issue().isEmpty()) { fallback(); return; }
            finish(checked.text(), true);
            return;
        }
        String query = result.query(), target = result.target();
        if (city == null || used.size() >= 2 || !accepts(query, target, facts.containsKey("point"), sites)
                || used.putIfAbsent(query + "/" + target, query) != null) { fallback(); return; }
        CivicArea point = target.equals("point") ? turn.area() : sites.get(target);
        int token = ++generation;
        AdvisorDispatch.trace(turn, "plan-read", query);
        TrialOffice.query(turn.scope(), city.id(), point, query).whenComplete((receipt, failure) -> {
            if (token != generation || !live()) return;
            if (failure != null || receipt == null || receipt.message().isBlank()) { fallback(); return; }
            facts.put("f" + used.size(), query + "（" + target + "） " + receipt.message());
            if (query.equals("sites") && receipt.result() == AdvisorDispatch.Result.ADVANCE)
                sites.putAll(TrialFacts.sitePoints(receipt.message()));
            start();
        });
    }

    private void fallback() {
        var text = facts.entrySet().stream().filter(e -> e.getKey().startsWith("f")).map(Map.Entry::getValue)
                .collect(java.util.stream.Collectors.joining("\n"));
        finish(text.isBlank() ? "这次没核实出可行方案。请补充目标，或从地图选择目标后使用玩家工具。"
                : "暂时没核实出完整方案。已查到的实况如下。\n" + text, false);
    }

    private void finish(String text, boolean model) {
        if (closed) return;
        cancel();
        done.accept(text, model);
    }

    boolean live() {
        if (closed) return false;
        if (!valid.getAsBoolean()) { finish("现场或选择已变化，原方案作废。", false); return false; }
        if (System.nanoTime() >= deadline) { fallback(); return false; }
        return true;
    }

    void cancel() {
        closed = true;
        generation++;
        if (pending != null) pending.cancel();
        pending = null;
    }
}
