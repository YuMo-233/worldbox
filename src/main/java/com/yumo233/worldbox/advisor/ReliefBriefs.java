package com.yumo233.worldbox.advisor;

import java.util.LinkedHashMap;
import java.util.concurrent.TimeUnit;
import com.mojang.logging.LogUtils;
import com.yumo233.yumoai.core.YumoAiClient;
import com.yumo233.yumoai.core.YumoAiSession;
import com.yumo233.yumoai.ui.YumoAiUi;

/** 客户端按发令顺序合并实况，不阻塞下一道令。过期的生成结果永远不进聊天记录。 */
final class ReliefBriefs {
    private static final String INSTRUCTION = "将用户给出的几条游戏实况合成一句简短的中文汇报，保留事实、数字、否定、时态和最后状态。"
            + "直接用原文中的短语，删去重复，禁止增添推断或新主张。只输出一句汇报。";
    private static final LinkedHashMap<Integer, String> receipts = new LinkedHashMap<>();
    private static PlanBinding.Scope owner;
    private static long revision;
    private static long quietUntil;
    private static YumoAiClient.Request active;

    private static void invalidate() {
        revision++;
        if (active != null) active.cancel();
        active = null;
    }

    static void started(PlanBinding.Scope scope, int id) {
        invalidate();
        if (!scope.equals(owner)) receipts.clear();
        owner = scope;
        receipts.put(id, null);
        if (receipts.size() > 8) receipts.pollFirstEntry();
    }

    static void received(PlanBinding.Scope scope, int id, String facts) {
        if (!scope.equals(owner) || !receipts.containsKey(id)) return;
        receipts.put(id, facts);
        quietUntil = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(700);
    }

    /** 保留完整的屏幕回执，但不给简报模型同时喂已经互相取代的安排。 */
    private static String currentFacts() {
        var lines = new LinkedHashMap<String, String>();
        for (String receipt : receipts.values()) {
            for (String line : receipt.lines().toList()) {
                String key = line;
                if (line.startsWith("已暂停外出建城") || line.startsWith("已允许继续建城")) key = "建城";
                else if (line.contains("打到猎物才会入库") || line.contains("停猎") || line.contains("已召回")
                        || line.startsWith("上一次出猎") || line.startsWith("上次派的人")) key = "出猎";
                if (line.startsWith("未重复伐木") && lines.values().stream().anyMatch(s -> s.contains("采伐") || s.contains("根原木"))) continue;
                lines.put(key, line);
            }
        }
        return String.join("\n", lines.values());
    }

    /** 模型只能转述。若新增数值、把建议说成执行、把返程说成已到，保留原回执。 */
    private static boolean consistent(String facts, String text) {
        var numbers = java.util.regex.Pattern.compile("[0-9]+");
        var known = numbers.matcher(facts).results().map(java.util.regex.MatchResult::group).toList();
        if (numbers.matcher(text).results().anyMatch(n -> !known.contains(n.group()))) return false;
        if (text.matches("(?s).*(?:出兵|派兵|下令禁止|告急|即将|亟需|务必|臣将|臣会|需尽快|将派|[0-9]天后).*")) return false;
        if (text.matches("(?s).*(?:猎|回城|城内|到家|归队|返城|召回).*")
                && !facts.matches("(?s).*(?:猎|回城|城内|到家|召回).*")) return false;
        if (facts.contains("已暂停外出建城") && text.matches("(?s).*(?:自动恢复|后恢复|就恢复|恢复后|再恢复|已恢复|允许建城|可以建城).*")) return false;
        if (facts.contains("停猎") && text.matches("(?s).*(?:等待猎|待猎|打到|已获猎物|收获了|猎物入库|仍在狩猎).*")) return false;
        if (facts.contains("已允许继续建城") && !text.matches("(?s).*(?:开拓|建城|扩张).*")) return false;
        if (text.contains("停猎") && !facts.contains("停猎")) return false;
        if (text.contains("城内") && !facts.contains("城内")) return false;
        if (text.contains("建议") && !facts.contains("建议")) return false;
        if (facts.contains("建议") && !text.contains("建议")) return false;
        if (facts.contains("通知回城") && !facts.contains("已回到家")
                && text.matches("(?s).*(?:已到家|已回家|已安全|已被召回|已经回|已召回).*")) return false;
        if (facts.contains("未办成") && text.matches("(?s).*(?:已砍|已伐|已清理|砍完|伐木完成|伐木成功).*")) return false;
        if (facts.contains("没有猎获") && text.matches("(?s).*(?:猎获成功|打到了|已猎获).*")) return false;
        if (facts.contains("仅供参考") && text.matches("(?s).*(?:正在|现正|已经派|已派|已收|已补|安排了|将会).*")) return false;
        if (!facts.contains("已回到家") && text.matches("(?s).*(?:已|顺利|安全)(?:经)?(?:到家|抵达家|回到家|归家).*")) return false;
        if (!facts.contains("人在城内") && !facts.contains("已回到家")
                && text.matches("(?s).*(?:已|顺利|安全)(?:经)?(?:抵达|回到|归来|归队|返城|回城|在城内).*")) return false;
        return !text.matches("(?s).*(?:已收获|已入库|已打到|已猎获).*")
                || facts.matches("(?s).*(?:实际入库|已收割|入库 [0-9]+ 根).*");
    }

    static void tick(PlanBinding.Scope scope) {
        if (receipts.isEmpty()) return;
        if (!scope.equals(owner)) {
            invalidate();
            receipts.clear();
            return;
        }
        if (active != null && active.isDone()) {
            active = null;
            receipts.clear();
            return;
        }
        if (active != null || YumoAiUi.isBusy() || System.nanoTime() < quietUntil || receipts.containsValue(null)) return;
        String facts = currentFacts();
        long turn = revision;
        long start = System.nanoTime();
        LogUtils.getLogger().info("[worldbox] 本机合并汇报 {}，无工具", receipts.keySet());
        active = YumoAiClient.narrateLocal(INSTRUCTION, facts, new YumoAiClient.Listener() {
            @Override public void onDelta(String text) {}

            @Override public void onDone(String full, boolean truncated) {
                if (turn != revision || !scope.equals(AdvisorClient.planScope())) return;
                long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
                LogUtils.getLogger().info("[worldbox] 本机汇报完成 {}，耗时 {} ms，{} 字", receipts.keySet(), ms, full.length());
                receipts.clear();
                active = null;
                if (truncated || full.isBlank() || !consistent(facts, full)) {
                    LogUtils.getLogger().warn("[worldbox] 本机汇报未通过回执核对，仅显示实况");
                } else {
                    YumoAiSession.history().addAssistant(full.strip());
                    YumoAiUi.refreshChat();
                }
            }

            @Override public void onError(String reason) {
                if (turn != revision || !scope.equals(AdvisorClient.planScope())) return;
                LogUtils.getLogger().warn("[worldbox] 本机汇报失败，保留实况：{}", reason);
                receipts.clear();
                active = null;
            }
        });
    }
}
