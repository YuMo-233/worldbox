package com.yumo233.worldbox.advisor;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.regex.Pattern;

import com.yumo233.worldbox.client.ui.DiplomacyClientState;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.TreeSitesInbox;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.yumoai.PhotoAttachment;
import com.yumo233.yumoai.core.FunctionGemmaClient;
import com.yumo233.yumoai.core.YumoAiSession;
import com.yumo233.yumoai.ui.YumoAiUi;

import net.minecraft.client.Minecraft;

/** 已开跑试玩的聊天分发。状态、校验和发包在客户端线程，模型请求在后台。 */
final class AdvisorDispatch {
    static final String WAITING = "军师正在想…";
    static final String UNAVAILABLE = "我现在没法回答这句。这轮没有下令。";

    /** 本机验收只记来源和结果类别，不写玩家原话、图片或模型原文。 */
    static void trace(Object turn, String source, String result) {
        if (Boolean.getBoolean("worldbox.trialLife.validateModel")) {
            com.mojang.logging.LogUtils.getLogger().info("[trial-talk] turn={} source={} result={}",
                    Integer.toHexString(System.identityHashCode(turn)), source, result);
        }
    }
    private static final String DUPLICATE = "先前指令仍在等待回执。";
    private static final long MODEL_NANOS = TimeUnit.SECONDS.toNanos(65);
    private static final long RECEIPT_SECONDS = 30;
    private static final int MAX_STEPS = 8;
    private static final Pattern MARK = Pattern.compile("标点|地图标记|标记点");
    private static final String PAIR = "(-?[0-9]+)\\s*[,、]\\s*(-?[0-9]+)";
    private static final Pattern COORDINATES = Pattern.compile("\\(\\s*" + PAIR + "\\s*\\)");
    private static final Pattern BARE_COORDINATES = Pattern.compile("(?:坐标|标点)\\s*:?\\s*" + PAIR);
    private static final Pattern MAIL_ID = Pattern.compile("(?:信件?|国书)\\s*#\\s*([0-9]+)|#\\s*([0-9]+)\\s*(?:号信件?|号国书)");
    private static final Pattern ORDERED = Pattern.compile("[，,；;。]\\s*(?:再|接着|然后)|先.{1,80}再(?:叫|派|帮|让)");

    enum Control { PAUSE, RESUME, CLOCK, CONFIRM, ASSENT, CANCEL, CANCEL_SCHEDULED, RECALL_HUNTERS }
    enum Result { ADVANCE, BLOCKED, UNKNOWN, CONFIRMATION }
    record Receipt(Result result, String message) {}

    /** level 和连接使用对象身份。boardId 随盘面更换，日数回退也使原令失效。 */
    record Identity(PlanBinding.Scope scope, Object level, long boardId, long day) {
        boolean accepts(Identity previous) {
            return scope.equals(previous.scope) && scope.connection() == previous.scope.connection()
                    && level == previous.level && boardId == previous.boardId
                    && day >= previous.day;
        }
    }

    record Turn(Identity identity, SimSnapshot snapshot, int selectedKind, int selectedId,
                CouncilSite markedSite, CivicArea area, String targetProblem, String words,
                List<PhotoAttachment> photos, FunctionIntentBinding.Context binding, String cityProblem) {
        Turn {
            photos = List.copyOf(photos);
        }

        Turn(Identity identity, SimSnapshot snapshot, int selectedKind, int selectedId, CouncilSite markedSite,
                CivicArea area, String targetProblem, String words, List<PhotoAttachment> photos,
                FunctionIntentBinding.Context binding) {
            this(identity, snapshot, selectedKind, selectedId, markedSite, area, targetProblem, words, photos, binding, "");
        }

        PlanBinding.Scope scope() { return identity.scope(); }
    }

    interface Hooks {
        boolean writesEnabled();
        void begin(Turn turn);
        String control(Control control, Turn turn);

        /** 在调用内按实况检查权限并发包，未来回执期间不得重发。ADVANCE 才能放行下一步。 */
        CompletableFuture<Receipt> dispatch(Turn turn, String clause, FunctionIntentBinding.Bound action);

        /** 千问只读，并用当前聊天轮鉴别过期回复。facts 只包含游戏已知事实。 */
        void narrate(Turn turn, String facts);

        /** 查询和未执行的对话由千问作答，永远不进入发令路径。 */
        void answer(Turn turn, String facts, boolean queried);
    }

    interface Client {
        Identity identity();
        long now();
        void execute(Runnable action);
        void record(Turn turn);
        void report(String text, boolean clearWaiting);
    }

    private record Step(String words, CivicIntent.Action civic) {}
    private record Checked(Step step, FunctionIntentBinding.Bound action) {}
    private record RequestKey(PlanBinding.Scope scope, long boardId, String words,
                              int selectedKind, int selectedId, int city, CivicArea area) {}

    private static final class Pending {
        final Turn turn;
        final long deadline;
        final List<Step> steps;
        final List<Checked> checked = new ArrayList<>();
        final List<String> facts = new ArrayList<>();
        CompletableFuture<String> inference;

        Pending(Turn turn, long deadline, List<Step> steps) {
            this.turn = turn;
            this.deadline = deadline;
            this.steps = steps;
        }
    }

    private final Hooks hooks;
    private final Client client;
    private final Function<String, CompletableFuture<String>> complete;
    private final Map<RequestKey, Pending> awaiting = new HashMap<>();
    private final TrialFocus focus = new TrialFocus();
    private Pending active;

    AdvisorDispatch(Hooks hooks) {
        this(hooks, new GameClient(), FunctionGemmaClient::complete);
    }

    AdvisorDispatch(Hooks hooks, Client client, Function<String, CompletableFuture<String>> complete) {
        this.hooks = hooks;
        this.client = client;
        this.complete = complete;
    }

    String submit(String words, List<PhotoAttachment> photos) {
        SimSnapshot snapshot = SimClientState.snapshot();
        Identity identity = client.identity();
        if (identity == null || snapshot == null) return null;
        return submit(capture(identity, snapshot, words == null ? "" : words, photos));
    }

    String submit(Turn turn) {
        Control control = turn.photos().isEmpty() ? control(turn.words()) : null;
        // 简短答应仅能消费上一句明确的提问，绝不给选招模型当成新命令。
        if (TrialConsent.shortAnswer(turn.words())) control = Control.ASSENT;
        if (control != null) {
            if (control == Control.CANCEL) cancel();
            client.record(turn);
            trace(turn, "game", control.name());
            String reply = hooks.control(control, turn);
            return reply == null ? "" : reply;
        }
        if (active != null && key(active.turn).equals(key(turn))) {
            return WAITING;
        }
        if (awaiting.containsKey(key(turn))) return DUPLICATE;
        cancel();
        hooks.begin(turn);
        client.record(turn);
        if (turn.snapshot() != null && turn.cityProblem().isEmpty()) {
            focus.remember(turn.identity(), turn.snapshot().city(turn.binding().cityId()), client.now());
        }
        if (turn.words().length() > 256) return "这条消息太长，请拆开说。";
        // 普通对话不先做关键词分类。只为明确有先后关系的复合句切分步骤。
        var parts = ORDERED.matcher(turn.words()).find() && AdvisorTurn.mode(turn.words()) == AdvisorTurn.Mode.ACT
                ? CivicOrders.parts(turn.words()) : List.<CivicIntent.Part>of();
        var steps = steps(turn.words(), parts);
        if (steps.size() > MAX_STEPS) return "请分批说明要办的事。";
        var pending = new Pending(turn, client.now() + MODEL_NANOS, steps);
        active = pending;
        String problem = turn.cityProblem();
        if (CivicTarget.removedSelection(turn.words())) {
            problem = "圈地功能已取消，请在地图上点一下地面，或拍下目标位置。这次没下令。";
        } else if (turn.photos().isEmpty() && CivicOrders.mentionsPhoto(turn.words())
                && (turn.words().matches(".*(?:这张|那张|图上|图里|图中|照片里|照片中|照片上|拍的|截图里).*")
                    || AdvisorTurn.mode(turn.words()) == AdvisorTurn.Mode.ACT)) {
            problem = "这条消息里没收到照片。把照片附上，或在地图上点一下那块地就行。这次没下令。";
        }
        if (!problem.isEmpty()) {
            String reason = problem;
            client.execute(() -> {
                if (!current(pending)) return;
                active = null;
                trace(turn, "game", "target");
                client.report(reason, true);
            });
        } else if (turn.words().isBlank()) {
            client.execute(() -> {
                if (current(pending)) finish(pending, "玩家只发了照片。本轮没有下令。");
            });
        } else if (parts.size() > 1 && (steps.size() == 1 || turn.area() != null || !turn.targetProblem().isEmpty()
                || !preservesScope(turn, steps))) {
            client.execute(() -> {
                if (current(pending)) finish(pending, "请把几件事分开提交，以便逐项核对顺序和地点。本轮没有下令。");
            });
        } else infer(pending);
        return WAITING;
    }

    void tick() {
        focus.expire(client.identity(), client.now());
        if (active != null) current(active);
    }

    Identity identity() { return client.identity(); }

    boolean checkingTurn() { return active != null && sameBoard(active.turn); }

    boolean awaitingReceipt() {
        return awaiting.values().stream().anyMatch(pending -> sameBoard(pending.turn));
    }

    /** 撤回选招及后续动作。已经发包的回执继续收取。 */
    boolean cancel() {
        if (active == null) return false;
        Pending pending = active;
        active = null;
        if (pending.inference != null) pending.inference.cancel(true);
        if (sameBoard(pending.turn)) {
            client.report(String.join("\n", pending.facts), true);
        } else {
            client.report("", true);
        }
        return true;
    }

    private boolean sameBoard(Turn turn) {
        Identity identity = client.identity();
        return identity != null && identity.accepts(turn.identity());
    }

    /** 校验仍在准备确认单的请求。晚到的回执仍由原轮次接收。 */
    boolean canPropose(Turn turn) {
        return active != null && active.turn == turn && sameBoard(turn) && client.now() - active.deadline < 0;
    }

    private boolean current(Pending pending) {
        if (active != pending) return false;
        if (!sameBoard(pending.turn)) {
            cancel();
            return false;
        }
        if (client.now() - pending.deadline >= 0) {
            cancel();
            client.report("本轮核对已超时，余下步骤已停止。", true);
            return false;
        }
        return true;
    }

    private void infer(Pending pending) {
        if (!current(pending)) return;
        Step step = pending.steps.get(pending.checked.size());
        Turn turn = pending.turn;
        try {
            var inference = complete.apply(FunctionIntentTemplate.render(TrialPolicyWords.forModel(step.words()), turn.binding()));
            pending.inference = inference;
            inference.whenComplete((raw, failure) -> client.execute(() -> selected(pending, step, raw, failure)));
        } catch (RuntimeException failure) {
            client.execute(() -> selected(pending, step, null, failure));
        }
    }

    private void selected(Pending pending, Step step, String raw, Throwable failure) {
        if (!current(pending)) return;
        pending.inference = null;
        if (failure != null) {
            trace(pending.turn, "FunctionGemma", "unavailable");
            finish(pending, "本机军师暂时无法核对命令。本轮没有下令。");
            return;
        }
        Turn turn = pending.turn;
        var parsed = FunctionIntent.parse(raw == null ? "" : raw);
        trace(turn, "FunctionGemma", parsed.map(FunctionIntent::tool).orElse("invalid"));
        if (parsed.isEmpty()) {
            finish(pending, "没能识别这条安排。本轮没有下令。请说明想做的事和目标。");
            return;
        }
        var intent = parsed.get();
        if ("clarify".equals(intent.tool()) || "revise".equals(intent.tool())) {
            finish(pending, "请说明现在想办哪件事，以及要在哪儿办。本轮没有下令。");
            return;
        }
        if (intent.writes()) {
            if (!hooks.writesEnabled() || !turn.scope().canIssueOrders()) {
                finish(pending, "本轮未提交动作。当前试玩的模型下令功能未启用或没有可用王国。");
                return;
            }
            if (!intent.tool().equals("policy") && TrialPolicyWords.parse(step.words()) != null) {
                finish(pending, "这句话只涉及一座城的长期安排，未核对到对应城策。本轮没有下令。");
                return;
            }
            if (AdvisorTurn.mode(turn.words()) == AdvisorTurn.Mode.ASK
                    && !(intent.tool().equals("civic") && CivicOrders.explicitStop(turn.words()))) {
                finish(pending, "这轮按问策处理，没有下令。");
                return;
            }
            boolean point = "point".equals(intent.argument("target"));
            if (!turn.targetProblem().isEmpty()) {
                finish(pending, turn.targetProblem() + "本轮没有下令。");
                return;
            }
            if (turn.area() != null && !point && (spatial(intent) || intent.tool().equals("civic"))) {
                finish(pending, "这项安排带了具体地点，需要按原位置核对。本轮没有下令。");
                return;
            }
        }
        if (step.civic() != null && (!"civic".equals(intent.tool())
                || !step.civic().name().equalsIgnoreCase(intent.argument("action")))) {
            finish(pending, "没能核对好这几步安排，请分开下令。本轮没有下令。");
            return;
        }
        if ("civic".equals(intent.tool()) && step.civic() == null) {
            var parts = CivicOrders.parts(step.words());
            if (parts.size() != 1 || !parts.getFirst().action().name().equalsIgnoreCase(intent.argument("action"))) {
                finish(pending, "这条安排需要再确认。本轮没有下令。");
                return;
            }
        }
        if (turn.area() != null && !turn.area().point() && intent.writes()) {
            finish(pending, "这件事需要一个明确的地块，请重新点选。本轮没有下令。");
            return;
        }
        var bound = FunctionIntentBinding.bind(intent, step.words(), turn.binding());
        if (bound.isEmpty()) {
            finish(pending, "目标或条件仍需确认，请补充说明。本轮没有下令。");
            return;
        }
        pending.checked.add(new Checked(step, bound.get()));
        if (pending.checked.size() < pending.steps.size()) infer(pending);
        else dispatch(pending, 0);
    }

    private void dispatch(Pending pending, int index) {
        if (!current(pending)) return;
        Checked checked = pending.checked.get(index);
        if (checked.action().intent().writes() && !hooks.writesEnabled()) {
            finish(pending, "模型下令现已关闭，余下步骤已停止。");
            return;
        }
        var key = key(pending.turn);
        awaiting.put(key, pending);
        try {
            hooks.dispatch(pending.turn, checked.step().words(), checked.action())
                    .orTimeout(RECEIPT_SECONDS, TimeUnit.SECONDS)
                    .whenComplete((receipt, failure) -> client.execute(() -> received(pending, index, receipt, failure)));
        } catch (RuntimeException failure) {
            received(pending, index, null, failure);
        }
    }

    private void received(Pending pending, int index, Receipt receipt, Throwable failure) {
        awaiting.remove(key(pending.turn), pending);
        boolean continuing = current(pending);
        if (!sameBoard(pending.turn)) return;
        if (failure != null || receipt == null || receipt.result() == null
                || receipt.message() == null || receipt.message().isBlank()) {
            receipt = new Receipt(Result.UNKNOWN, "未取得回执，结果未知。请先查工单或现状。");
        }
        String fact = receipt.message();
        if (pending.checked.size() > 1) fact = "第 " + (index + 1) + " 步 " + fact;
        if (!continuing) {
            if (pending.checked.get(index).action().intent().writes())
                client.report("先前指令「" + pending.turn.words() + "」的回执 " + fact, false);
            return;
        }
        pending.facts.add(fact);
        boolean more = index + 1 < pending.checked.size();
        if (receipt.result() == Result.ADVANCE && more) {
            dispatch(pending, index + 1);
            return;
        }
        if (pending.turn.snapshot() != null && pending.checked.size() == 1
                && (receipt.result() == Result.ADVANCE || receipt.result() == Result.CONFIRMATION)) {
            int city = pending.checked.getFirst().action().cityId();
            focus.remember(pending.turn.identity(), pending.turn.snapshot().city(city), client.now());
        }
        if (more) pending.facts.add("后续步骤尚未提交。");
        finish(pending, "");
    }

    private void finish(Pending pending, String extra) {
        active = null;
        boolean received = !pending.facts.isEmpty();
        if (!extra.isEmpty()) pending.facts.add(extra);
        String facts = String.join("\n", pending.facts);
        boolean order = received && pending.checked.getFirst().action().intent().writes();
        try {
            if (order) {
                client.report("", true);
                hooks.narrate(pending.turn, facts);
            } else {
                hooks.answer(pending.turn, facts, !pending.checked.isEmpty() && extra.isEmpty());
            }
        } catch (RuntimeException unavailable) {
            client.report(order ? facts : UNAVAILABLE, true);
        }
    }

    private static RequestKey key(Turn turn) {
        return new RequestKey(turn.scope(), turn.identity().boardId(), turn.words(), turn.selectedKind(),
                turn.selectedId(), turn.binding().cityId(), turn.area());
    }

    private static boolean spatial(FunctionIntent intent) {
        if ("settle".equals(intent.tool())) return true;
        if (!"civic".equals(intent.tool())) return false;
        return switch (intent.argument("action")) {
            case "wood", "ore", "farm", "expand_field", "harvest" -> true;
            default -> false;
        };
    }

    /** 拆句会丢掉“云港，先……”里的前置限定。含局部指代时不能扩大到全国。 */
    private static boolean preservesScope(Turn turn, List<Step> steps) {
        String words = turn.words();
        boolean scoped = TrialFocus.pointsToCity(words) || words.contains("首都")
                || RealmDirective.explicitCityId(words) != 0 || CivicOrders.mentionsPlace(words)
                || turn.binding().cities().stream().anyMatch(c -> words.contains(c.name()));
        if (!scoped) return true;
        if (steps.stream().anyMatch(s -> s.civic() == CivicIntent.Action.HOLD || s.civic() == CivicIntent.Action.RESUME))
            return false;
        // 只在每个子句都有自己的指向时独立交给模型。
        return steps.stream().allMatch(s -> TrialFocus.pointsToCity(s.words()) || s.words().contains("首都")
                || RealmDirective.explicitCityId(s.words()) > 0
                || turn.binding().cities().stream().anyMatch(c -> s.words().contains(c.name())));
    }

    private static List<Step> steps(String words, List<CivicIntent.Part> parts) {
        if (parts.size() > 1 && ORDERED.matcher(words).find() && parts.stream().noneMatch(part -> switch (part.action()) {
            case ADVICE, CLARIFY, STATUS, HUNT_REPORT -> true;
            default -> false;
        })) return parts.stream().map(part -> new Step(part.clause(), part.action())).toList();
        return List.of(new Step(words, null));
    }

    static Control control(String words) {
        String text = Normalizer.normalize(words.strip(), Normalizer.Form.NFKC).replaceFirst("[。.!！?？]+$", "");
        if (text.matches("(?:现在)?(?:几点了?|现在什么时间|游戏里几点了?|现在是第几天|沙盘时间)")) return Control.CLOCK;
        if (words.contains("?") || words.contains("？")) return null;
        if (text.matches("(?:请)?(?:暂停|先暂停|暂停游戏|暂停沙盘|暂停时间|把时间停一下)")) return Control.PAUSE;
        if (text.matches("(?:请)?(?:继续|继续游戏|恢复游戏|继续跑|恢复时间|时间继续走)")) return Control.RESUME;
        if (text.matches("(?:请)?(?:取消|撤回|撤销)(?:上一条(?:已登记的?)?|已登记的?)(?:定时|预约)(?:命令|指令|安排)"))
            return Control.CANCEL_SCHEDULED;
        if (text.matches("(?:取消|取消计划|撤回|撤回指令|取消指令|算了|先别执行|先别下令)")) return Control.CANCEL;
        if (text.matches("(?:请|马上|立刻)?(?:把|让)?(?:猎人|猎队)(?:撤回|回来|回家|回城)吧?"
                + "|(?:请|马上|立刻)?(?:撤回|召回|叫回)(?:猎人|猎队)吧?|(?:请|马上|立刻)?把(?:猎人|猎队)(?:叫|喊|召)回来吧?"))
            return Control.RECALL_HUNTERS;
        return AdvisorTurn.accept(text) || CounselOrders.confirms(text) ? Control.CONFIRM : null;
    }

    private Turn capture(Identity identity, SimSnapshot snapshot, String words, List<PhotoAttachment> photos) {
        int kind = SimClientState.selectedKind();
        int id = SimClientState.selectedId();
        CouncilSite site = SimClientState.markedSite();
        int city = kind == SimSnapshot.SELECT_CITY ? id : 0;
        int army = kind == SimSnapshot.SELECT_ARMY ? id : 0;
        var cityInfo = snapshot.city(city);
        var armyInfo = snapshot.army(army);
        int polity = cityInfo != null ? cityInfo.polityId() : armyInfo == null ? 0 : armyInfo.polityId();
        CivicArea area = null;
        String targetProblem = "";
        try {
            String normalized = Normalizer.normalize(words, Normalizer.Form.NFKC).replace('−', '-');
            String targetWords = BARE_COORDINATES.matcher(normalized).replaceAll("($1,$2)");
            if (COORDINATES.matcher(targetWords).find()) targetWords = targetWords.replace('、', ',');
            else targetWords = MARK.matcher(targetWords).replaceAll("我点的");
            targetWords = targetWords.replaceAll(TrialFocus.CITY, "目标城");
            area = CivicTarget.capture(targetWords, photos);
        } catch (IllegalArgumentException unclear) {
            targetProblem = unclear.getMessage();
        }
        FunctionIntentBinding.Point point = area != null
                ? new FunctionIntentBinding.Point(area.x0(), area.z0()) : null;
        var cities = snapshot.cities().stream().map(c -> new FunctionIntentBinding.Named(c.id(), c.name())).toList();
        var polities = snapshot.polities().stream().map(p -> new FunctionIntentBinding.Named(p.id(), p.name())).toList();
        var ownPolity = snapshot.polity(identity.scope().polityId());
        int capitalId = ownPolity == null ? 0 : ownPolity.capitalCityId();
        long mailId = captureMail(words, identity.scope().polityId());
        var choice = focus.resolve(identity, snapshot, city, area, words, client.now());
        var context = new FunctionIntentBinding.Context(choice.id(), army, polity, mailId, point, cities, polities, snapshot.day(), capitalId);
        return new Turn(identity, snapshot, kind, id, site, area, targetProblem, words, photos, context, choice.problem());
    }

    private static long captureMail(String words, int owner) {
        var mailbox = DiplomacyClientState.snapshot();
        if (mailbox == null || owner <= 0 || mailbox.polityId() != owner) return 0L;
        var reference = MAIL_ID.matcher(Normalizer.normalize(words, Normalizer.Form.NFKC));
        if (!reference.find()) return 0L;
        String number = reference.group(1) == null ? reference.group(2) : reference.group(1);
        if (reference.find()) return 0L;
        try {
            long id = Long.parseLong(number);
            return mailbox.inbox().stream().anyMatch(mail -> mail.id() == id && mail.toPolityId() == owner
                    && mail.statusOrdinal() == MailStatus.PENDING.ordinal()) ? id : 0L;
        } catch (NumberFormatException invalid) {
            return 0L;
        }
    }

    private static final class GameClient implements Client {
        @Override public Identity identity() {
            var minecraft = Minecraft.getInstance();
            var snapshot = SimClientState.snapshot();
            if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level) || snapshot == null
                    || snapshot.phase() != SimSnapshot.PHASE_RUNNING || snapshot.trialTime() < 0) return null;
            return new Identity(AdvisorClient.planScope(), minecraft.level, TreeSitesInbox.boardId(), snapshot.day());
        }

        @Override public long now() { return System.nanoTime(); }

        @Override public void execute(Runnable action) { Minecraft.getInstance().tell(action); }

        @Override public void record(Turn turn) {
            var history = YumoAiSession.history();
            if (turn.photos().isEmpty()) history.addUser(turn.words());
            else history.addUserWithImages(turn.words(), turn.photos().stream().map(PhotoAttachment::imagePath).toList());
        }

        @Override public void report(String text, boolean clearWaiting) {
            if (!text.isBlank()) {
                YumoAiSession.history().addAssistant("【实况】" + text);
                YumoAiUi.clearLocalStatus(DUPLICATE);
            }
            if (clearWaiting) YumoAiUi.clearLocalStatus(WAITING);
            YumoAiUi.refreshChat();
        }
    }
}
