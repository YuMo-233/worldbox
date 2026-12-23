package com.yumo233.worldbox.advisor;

import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.yumo233.worldbox.order.Intent;
import com.yumo233.worldbox.order.LlmPort;
import com.yumo233.worldbox.order.LlmAvailability;
import com.yumo233.yumoai.ChatCallbacks;
import com.yumo233.yumoai.ChatHandle;
import com.yumo233.yumoai.YumoAi;

/**
 * 生产用的 {@link LlmPort}：一句话解析与回报润色都走 worldbox 现有的模型通道 ——
 * 跟参谋聊天同一个 {@link YumoAi#chat}（同一套引擎 / 节点 / 配置），不在 order 包里碰模型库。
 *
 * <p><b>安全底线</b>：模型没就绪、正忙、超时、回的不是 JSON、抛异常 —— 一律安全返回
 * （解析 → {@link Intent#unknown()}，润色 → {@code null}），绝不崩、绝不吞玩家原话。</p>
 *
 * <p><b>线程</b>：{@link #parseOrder} / {@link #polish} 都会<b>阻塞等</b>模型，必须在后台线程调，
 * 不能占客户端线程（yumoai 的回调本身回到客户端线程，阻塞它就会自己等自己）。
 * {@code clientThread} 用来把「发起这一轮」的调用丢回客户端线程（聊天面板在渲染线程），
 * 传 {@code null} 就在当前线程直接发起（单测 / 无界面路径）。</p>
 *
 * <p><b>已知限制（Phase 1）</b>：这一轮跟玩家聊天共用同一段共享历史、会出现在聊天面板里，
 * 工具表也随该轮下发给模型；所以提示词里明确「只做解析、不许执行动作、不许调工具」。
 * 后续要拆独立通道时只改这一个类。</p>
 */
public final class AdvisorOrderLlm implements LlmPort {

    /** 解析一句话最多等多久。
     */
    public static final long PARSE_TIMEOUT_MILLIS = 30_000L;

    /** 润色一句回报最多等多久。 */
    public static final long POLISH_TIMEOUT_MILLIS = 15_000L;

    /** 局势文字最多塞多少字进解析提示词（省上下文）。 */
    public static final int MAX_CONTEXT_CHARS = 1200;

    /** 润色结果的长度上限：超过就认为模型没照要求只说一句，回落到原话。 */
    public static final int MAX_POLISH_CHARS = 240;

    private final long parseTimeoutMillis;
    private final long polishTimeoutMillis;
    private final Consumer<Runnable> clientThread;

    public AdvisorOrderLlm() {
        this(PARSE_TIMEOUT_MILLIS, POLISH_TIMEOUT_MILLIS, null);
    }

    public AdvisorOrderLlm(long parseTimeoutMillis, long polishTimeoutMillis, Consumer<Runnable> clientThread) {
        this.parseTimeoutMillis = parseTimeoutMillis <= 0 ? PARSE_TIMEOUT_MILLIS : parseTimeoutMillis;
        this.polishTimeoutMillis = polishTimeoutMillis <= 0 ? POLISH_TIMEOUT_MILLIS : polishTimeoutMillis;
        this.clientThread = clientThread;
    }

    // ------------------------------------------------------------------ LlmPort

    @Override
    public Intent parseOrder(String text, String context) {
        String input = text == null ? "" : text.trim();
        if (input.isEmpty()) {
            return Intent.unknown();
        }
        String reply = ask(buildParsePrompt(input, context), parseTimeoutMillis);
        return parseReply(reply);
    }
    /** 引擎状态直接读 yumoai 的就绪位，供编排层区分「模型没开」与「没听懂」。 */
    @Override
    public LlmAvailability availability() {
        return YumoAi.isReady() ? LlmAvailability.READY : LlmAvailability.UNAVAILABLE;
    }

    @Override
    public String polish(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String reply = ask(buildPolishPrompt(text), polishTimeoutMillis);
        if (reply == null) {
            return null;
        }
        String line = reply.replace('\r', ' ').replace('\n', ' ').trim();
        if (line.isEmpty() || line.length() > MAX_POLISH_CHARS) {
            return null;
        }
        // 模型爱把原话再念一遍：没变就当没润色，调用方直接显示原话
        return line;
    }

    // ------------------------------------------------------------------ 提示词（纯函数，单测直接测）

    /** 解析用的提示词：只要一个 JSON，不要工具、不要动作、不要 id。 */
    public static String buildParsePrompt(String text, String context) {
        StringBuilder sb = new StringBuilder();
        sb.append("【内部意图解析】只把玩家这句话归类成一个 JSON，不要对话、不要解释、不要调用任何工具、");
        sb.append("不要执行任何动作。\n");
        sb.append("只输出一个 JSON 对象，不要 markdown 代码块，字段：\n");
        sb.append("{\"action\":\"ATTACK|HOLD|MUSTER|EXPAND|DEFEND|DEVELOP|DECLARE_WAR|BETRAY|MAKE_PEACE|ALLY|THREAT|SCOUT|");
        sb.append("WORLD_OVERVIEW|LIST_ALLIANCES|RENAME_CITY|RENAME_POLITY|SET_CAPITAL|ABANDON_CITY|UNKNOWN\",");
        sb.append("\"targetRef\":\"玩家点名的城名或国名，没点名留空串\",");
        sb.append("\"direction\":\"东|东南|南|西南|西|西北|北|东北，玩家用方位指城才填，否则空串\",");
        sb.append("\"text\":\"发信/回信类动作的正文，没有就空串\",");
        sb.append("\"whenDay\":0,\"whenTroops\":0}\n");
        sb.append("规则：action 只准填上面列的词，听不懂填 UNKNOWN；不要输出任何 id；不要编城名国名；");
        sb.append("whenDay = 玩家说的「第几天以后」，whenTroops = 「兵到多少再动」，没提就是 0。\n");
        sb.append("「把这片地发展起来 / 把这一片经营起来」这种要整体发展一块地的，action 填 DEVELOP。\n");
        sb.append("「把这片地发展起来 / 把这一片经营起来」这种要整体发展一块地的，action 填 DEVELOP。\n");
        sb.append("「把这座城改名叫 X / 把城名改成 X」填 RENAME_CITY，targetRef 填城名、text 填新名字（1–16 字）。\n");
        sb.append("「我们国家叫 X / 国号改成 X」填 RENAME_POLITY，text 填新国号（1–16 字）。\n");
        sb.append("「把都迁到 X / 迁都到 X」填 SET_CAPITAL，targetRef 填新都城名。\n");
        sb.append("「放弃 X 这座城 / 不要 X 城了」填 ABANDON_CITY，targetRef 填要放弃的城名（只剩最后一座城时会被拒绝）。\n");
        String ctx = context == null ? "" : context.trim();
        if (!ctx.isEmpty()) {
            if (ctx.length() > MAX_CONTEXT_CHARS) {
                ctx = ctx.substring(0, MAX_CONTEXT_CHARS);
            }
            sb.append("当前局势：\n").append(ctx).append('\n');
        }
        sb.append("玩家原话：").append(text).append('\n');
        sb.append("只回 JSON：");
        return sb.toString();
    }

    /** 润色提示词：只改口吻，不改事实。 */
    public static String buildPolishPrompt(String text) {
        return "【内部润色】把下面这句给玩家的回报改得更口语、更像人话：意思、数字、动作都不能变，"
                + "不许加新动作或新承诺，不要调用任何工具，不要加解释或引号。只输出改写后的一句话。\n原话："
                + text;
    }

    // ------------------------------------------------------------------ 解析（纯函数）

    /** 从模型回复里抠出 JSON 对象并映射成 {@link Intent}；任何不对路都回落成 UNKNOWN。 */
    public static Intent parseReply(String reply) {
        if (reply == null) {
            return Intent.unknown();
        }
        String json = extractObject(reply);
        if (json == null) {
            return Intent.unknown();
        }
        try {
            JsonElement element = JsonParser.parseString(json);
            if (element == null || !element.isJsonObject()) {
                return Intent.unknown();
            }
            JsonObject obj = element.getAsJsonObject();
            Intent.Action action = actionOf(str(obj, "action"));
            if (action == null || action == Intent.Action.UNKNOWN) {
                return Intent.unknown();
            }
            return new Intent(action,
                    str(obj, "targetRef", "target_ref", "target"),
                    str(obj, "direction", "dir"),
                    str(obj, "text", "body", "message"),
                    num(obj, "whenDay", "when_day"),
                    num(obj, "whenTroops", "when_troops"));
        } catch (RuntimeException e) {
            return Intent.unknown();
        }
    }

    /** 抠第一个 {@code &#123;} 到最后一个 {@code &#125;}；抠不到 / 太短返回 {@code null}。 */
    static String extractObject(String reply) {
        int start = reply.indexOf('{');
        int end = reply.lastIndexOf('}');
        if (start < 0 || end <= start) {
            return null;
        }
        return reply.substring(start, end + 1);
    }

    static Intent.Action actionOf(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String up = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        for (Intent.Action a : Intent.Action.values()) {
            if (a.name().equals(up)) {
                return a;
            }
        }
        // 模型偶尔会多写点前缀/后缀（打城 → ATTACK_CITY、ATTACKING 之类）：认里面第一个出现的动作词
        for (Intent.Action a : Intent.Action.values()) {
            if (a != Intent.Action.UNKNOWN && up.contains(a.name())) {
                return a;
            }
        }
        return null;
    }

    private static String str(JsonObject obj, String... keys) {
        for (String key : keys) {
            JsonElement e = obj.get(key);
            if (e != null && e.isJsonPrimitive()) {
                return e.getAsString();
            }
        }
        return "";
    }

    private static int num(JsonObject obj, String... keys) {
        for (String key : keys) {
            JsonElement e = obj.get(key);
            if (e != null && e.isJsonPrimitive()) {
                try {
                    return Math.max(0, e.getAsInt());
                } catch (RuntimeException ignored) {
                    // 模型填了句人话：「第几天以后」之类的就当没提
                }
            }
        }
        return 0;
    }

    // ------------------------------------------------------------------ 调模型

    /**
     * 走 {@link YumoAi#chat} 问一句，等回话；不可用 / 出错 / 超时都返回 {@code null}。
     *
     * <p>不可用时<b>不碰引擎</b>：模型没就绪就直接放弃（玩家得等引擎冷启动几分钟，不如按规则办）。</p>
     */
    private String ask(String prompt, long timeoutMillis) {
        if (prompt == null || prompt.isBlank()) {
            return null;
        }
        if (!YumoAi.isReady() || YumoAi.isBusy()) {
            return null;
        }
        CompletableFuture<String> future = new CompletableFuture<>();
        ChatHandle[] handle = new ChatHandle[1];
        Runnable send = () -> {
            try {
                handle[0] = YumoAi.chat(prompt, new ChatCallbacks() {
                    @Override
                    public void onDone(String fullText) {
                        future.complete(fullText);
                    }

                    @Override
                    public void onError(String humanMessage) {
                        future.complete(null);
                    }
                });
            } catch (RuntimeException e) {
                future.complete(null);
            }
        };
        try {
            if (clientThread != null) {
                clientThread.accept(send);
            } else {
                send.run();
            }
        } catch (RuntimeException e) {
            return null;
        }
        try {
            return future.get(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            // 超时 / 出错：下面统一取消
        }
        ChatHandle h = handle[0];
        if (h != null) {
            try {
                h.cancel();
            } catch (RuntimeException ignored) {
                // 取消失败无所谓，这轮结果反正不要了
            }
        }
        return null;
    }
}
