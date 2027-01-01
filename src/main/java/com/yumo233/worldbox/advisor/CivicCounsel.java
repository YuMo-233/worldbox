package com.yumo233.worldbox.advisor;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import com.mojang.logging.LogUtils;
import com.yumo233.yumoai.core.YumoAiClient;
import com.yumo233.yumoai.core.YumoAiSession;
import com.yumo233.yumoai.ui.YumoAiUi;

/** 模型只决定查询先展示哪条证据，或歧义时问哪件事。任何模型输出都不能变成操作。 */
final class CivicCounsel {
    private static final String STATUS = "正在核对安排…";
    private static Query pending;
    private static final class Query {
        final PlanBinding.Scope scope;
        final String message;
        final long start = System.nanoTime();
        YumoAiClient.Request request;
        Query(PlanBinding.Scope scope, String message) { this.scope = scope; this.message = message; }
    }
    private CivicCounsel() {}

    static void tick() {
        var q = pending;
        if (q != null && (!q.scope.equals(AdvisorClient.planScope()) || q.request != null && q.request.isDone()
                || System.nanoTime() - q.start > TimeUnit.SECONDS.toNanos(12))) flush();
    }
    static void flush() {
        var q = pending;
        pending = null;
        if (q == null) return;
        if (q.request != null) q.request.cancel();
        if (q.scope.equals(AdvisorClient.planScope())) show(q.message);
    }
    static void show(String message) {
        YumoAiSession.history().addAssistant(message);
        YumoAiUi.clearLocalStatus(STATUS);
        YumoAiUi.refreshChat();
    }

    static void answer(PlanBinding.Scope scope, String words, String result, boolean ambiguous) {
        flush();
        var choices = new ArrayList<String>();
        if (ambiguous) {
            choices.addAll(List.of("采矿", "伐木", "照料已有农田", "另开新田", "出猎", "长期发展工业", "只查近况"));
        } else {
            result.lines().filter(v -> !v.isBlank()).forEach(choices::add);
        }
        var q = new Query(scope, result);
        pending = q;
        String reason = ambiguous ? "判断玩家可能想做的事。没有明确需求就选0。"
                : "按玩家的问题选最相关的一行实况。";
        StringBuilder input = new StringBuilder("玩家原话：").append(words).append("\n候选：");
        for (int i = 0; i < choices.size(); i++) input.append("\n").append(i + 1).append(". ").append(choices.get(i));
        q.request = YumoAiClient.narrateLocal(reason + "只输出候选编号的阿拉伯数字，不写解释。", input.toString(),
                new YumoAiClient.Listener() {
            @Override public void onDelta(String text) {}
            @Override public void onError(String reason) { if (pending == q) flush(); }
            @Override public void onDone(String full, boolean truncated) {
                if (pending != q) return;
                pending = null;
                if (!scope.equals(AdvisorClient.planScope())) return;
                int which = !truncated && full.strip().matches("[1-9]") ? Integer.parseInt(full.strip()) - 1 : -1;
                LogUtils.getLogger().info("[worldbox] 本机问策核对，耗时 {} ms，候选 {}",
                        TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - q.start), which + 1);
                if (which < 0 || which >= choices.size()) { show(result); return; }
                String first = choices.remove(which);
                if (ambiguous) show("你指的是“" + first + "”吗？" + result.replaceFirst("^.*？", "") + "尚未下令。");
                else { choices.addFirst(first); show(String.join("\n", choices)); }
            }
        });
    }
}
