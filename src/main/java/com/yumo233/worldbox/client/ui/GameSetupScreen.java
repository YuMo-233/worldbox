package com.yumo233.worldbox.client.ui;

import java.util.List;

import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;
import com.sighs.apricityui.event.Event;
import com.sighs.apricityui.screen.ApricityScreen;
import com.yumo233.worldbox.client.GameSetupKeys;
import com.yumo233.worldbox.net.GameSetupActionPayload;
import com.yumo233.worldbox.net.GameUiStatePayload;

import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 对局设置界面：一个真 {@link ApricityScreen}，页面是 {@code worldbox/pages/hud/setup.html}。
 *
 * <p>为什么用真 Screen 而不是平面 HUD 文档：真 Screen 打开时鼠标没被 grab，AUI 自带的
 * click 分发能命中页面里的元素（平面文档在 grab 时收不到鼠标，只能自己算包围盒）。
 * 选点输入 {@code PlacementInput} 只在 {@code minecraft.screen == null} 时接管，所以开这个界面
 * 不会误投落点。</p>
 *
 * <p>界面只做两件事：把 {@link GameUiClientState} 的最新一份状态画到 DOM 上；
 * 把点击翻译成 {@link GameSetupActionPayload} 发给服务端。所有校验（房主、阶段、规则区间）
 * 都在服务端 {@code GameSetupService}，界面上的置灰只是提前告诉人「这个按钮现在按不动」。</p>
 */
public class GameSetupScreen extends ApricityScreen {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 模板路径（相对 {@code apricity/}，和 {@code HudResources} 的解压目录对齐）。 */
    public static final String PATH = "worldbox/hud/setup.html";

    /** 直接开局的按钮 id。 */
    private static final String[] ACTION_BUTTONS = {"ui-start", "ui-next", "ui-end", "ui-pause", "ui-resume"};

    /** 改规则的按钮 id → 规则字段键。 */
    private static final String[][] RULE_BUTTONS = {
            {"apply-worldSize", "worldSize"},
            {"apply-worldSeed", "worldSeed"},
            {"apply-startPopulation", "startPopulation"},
            {"apply-warPrepDays", "warPrepDays"},
            {"apply-globalSpeed", "globalSpeed"},
            {"apply-godToolsEnabled", "godToolsEnabled"},
    };

    /** 地图项：开局后服务端拒收，界面同步置灰。 */
    private static final List<String> MAP_LOCKED_FIELDS = List.of("worldSize", "worldSeed");

    @Nullable
    private Document document;

    /** 上一次画到 DOM 上的状态指纹，避免每 tick 白写一遍 DOM。 */
    private String painted = "";

    public GameSetupScreen() {
        super(PATH);
        setPauseGame(false);
        setShowDefaultBackground(false);
    }

    @Override
    public void init() {
        // 玩家在沙盘外面按键时，AuiHud 的 bootstrap 还没跑过、页面没解压。这里补一次，
        // 否则 ApricityScreen 会因为模板文件缺失开出一个空白页。
        HudResources.ensureExtracted();
        super.init();
        Document linked = getLinkedDocument();
        if (linked != null && linked != document) {
            document = linked;
            bind(linked);
        }
        painted = "";
        paint();
    }

    @Override
    public void tick() {
        super.tick();
        // 网络线程只往 inbox 塞，这里每 tick 捞一次（AuiHud 也捞，谁先拿到是谁的）。
        GameUiClientState.frame();
        if (document == null) {
            Document linked = getLinkedDocument();
            if (linked != null) {
                document = linked;
                bind(linked);
            }
        }
        paint();
    }

    private void bind(Document doc) {
        if (doc.body == null) {
            LOGGER.warn("[worldbox] 对局设置界面没有 body，模板有问题：{}", PATH);
            return;
        }
        doc.body.addEventListener("click", this::onClick);
    }

    // ------------------------------------------------------------------ 点击 → 动作包

    private void onClick(Event event) {
        if (document == null || event == null || !"click".equals(event.type)) {
            return;
        }
        if (!(event.target instanceof Element target)) {
            return;
        }
        // 点到按钮里的文字节点也算（按钮里没有子元素，但 input 之类会有），统一往上找到带 id 的那层。
        for (String action : ACTION_BUTTONS) {
            if (target.closest("#" + action) != null) {
                send(new GameSetupActionPayload(switch (action) {
                    case "ui-start" -> GameSetupActionPayload.ACTION_START;
                    case "ui-next" -> GameSetupActionPayload.ACTION_NEXT;
                    case "ui-end" -> GameSetupActionPayload.ACTION_END;
                    case "ui-pause" -> GameSetupActionPayload.ACTION_PAUSE;
                    default -> GameSetupActionPayload.ACTION_RESUME;
                }, "", ""));
                return;
            }
        }
        for (String[] rule : RULE_BUTTONS) {
            if (target.closest("#" + rule[0]) == null) {
                continue;
            }
            send(GameSetupActionPayload.ofRule(rule[1], ruleValue(rule[1])));
            return;
        }
    }

    /**
     * 读出这条规则要发出去的值。
     *
     * <p>{@code godToolsEnabled} 没有输入框，按「取反当前值」处理；其余读 {@code #input-<key>}。</p>
     */
    private String ruleValue(String fieldKey) {
        if ("godToolsEnabled".equals(fieldKey)) {
            GameUiStatePayload state = GameUiClientState.snapshot();
            boolean now = state != null && fieldValue(state.fields(), fieldKey).equalsIgnoreCase("true");
            return now ? "false" : "true";
        }
        Element input = document == null ? null : document.getElementById("input-" + fieldKey);
        String value = input == null ? "" : input.getValue();
        return value == null ? "" : value.trim();
    }

    private static void send(GameSetupActionPayload payload) {
        PacketDistributor.sendToServer(payload);
    }

    // ------------------------------------------------------------------ 状态 → DOM

    private void paint() {
        if (document == null) {
            return;
        }
        GameUiStatePayload state = GameUiClientState.snapshot();
        if (state == null) {
            return;
        }
        String signature = state.phase() + "|" + state.round() + "|" + state.day() + "|" + state.speed()
                + "|" + state.participants() + "|" + state.placed() + "|" + state.survivors()
                + "|" + state.paused() + "|" + state.canControl() + "|" + state.message()
                + "|" + String.join(",", state.fields());
        if (signature.equals(painted)) {
            return;
        }
        painted = signature;
        setText("ui-phase", phaseText(state));
        setText("ui-round", "第 " + state.round() + " 局");
        setText("ui-day", "第 " + state.day() + " 天");
        setText("ui-survivors", survivorsText(state));
        setText("ui-speed", state.speed() == 0 ? "时间暂停" : state.speed() + "×");
        setText("ui-role", state.canControl() ? "你是房主/上帝：能改规则、能开局" : "只有房主或上帝能改，你只能看");
        setText("ui-msg", state.message().isBlank() ? "-" : state.message());
        setText("ui-keyhint", keyHint());

        paintRuleLines(state.ruleLines());
        paintInputs(state, state.canControl(), mapLocked(state));
        paintButtons(state);
    }

    /**
     * 键位提示：整条文案在语言文件（{@code worldbox.key.game_setup.hint}），
     * 键名问 {@link GameSetupKeys} 要（玩家改过键位就跟着变），这里不写死 J。
     */
    private static String keyHint() {
        String key = GameSetupKeys.openSetup == null
                ? "?"
                : GameSetupKeys.openSetup.getTranslatedKeyMessage().getString();
        return net.minecraft.network.chat.Component
                .translatable("worldbox.key.game_setup.hint", key).getString();
    }

    private static String phaseText(GameUiStatePayload state) {
        return switch (state.phase()) {
            case GameUiStatePayload.PHASE_PLACING -> "选点中 " + state.placed() + "/" + state.participants();
            case GameUiStatePayload.PHASE_RUNNING -> state.paused() ? "进行中（暂停）" : "进行中";
            case GameUiStatePayload.PHASE_ENDED -> "已结束";
            default -> "等待开局";
        };
    }

    private static String survivorsText(GameUiStatePayload state) {
        if (state.phase() == GameUiStatePayload.PHASE_PLACING || state.phase() == GameUiStatePayload.PHASE_IDLE) {
            return "还剩 " + Math.max(0, state.participants() - state.placed()) + " 人没选";
        }
        return "剩 " + state.survivors() + " 国";
    }

    private static boolean mapLocked(GameUiStatePayload state) {
        return state.phase() != GameUiStatePayload.PHASE_IDLE;
    }

    private void paintRuleLines(List<String> lines) {
        for (int i = 0; i < 10; i++) {
            setText("rule-line-" + i, i < lines.size() ? lines.get(i) : "");
        }
    }

    private void paintInputs(GameUiStatePayload state, boolean canControl, boolean mapLocked) {
        for (String[] rule : RULE_BUTTONS) {
            String fieldKey = rule[1];
            String value = fieldValue(state.fields(), fieldKey);
            if ("godToolsEnabled".equals(fieldKey)) {
                setText("input-" + fieldKey, "true".equalsIgnoreCase(value) ? "开" : "关");
                continue;
            }
            writeInput("input-" + fieldKey, value,
                    canControl && !(mapLocked && MAP_LOCKED_FIELDS.contains(fieldKey)));
        }
    }

    /** 输入框只在「没被聚焦」时回写，否则人正在打字会被服务端的状态覆盖。 */
    private void writeInput(String id, String value, boolean enabled) {
        Element input = document == null ? null : document.getElementById(id);
        if (input == null) {
            return;
        }
        input.setDisabled(!enabled);
        if (document.getActiveElement() == input) {
            return;
        }
        if (value != null && !value.equals(input.getValue())) {
            input.setValue(value);
        }
    }

    private void paintButtons(GameUiStatePayload state) {
        boolean can = state.canControl();
        boolean idle = state.phase() == GameUiStatePayload.PHASE_IDLE;
        boolean ended = state.phase() == GameUiStatePayload.PHASE_ENDED;
        boolean placing = state.phase() == GameUiStatePayload.PHASE_PLACING;
        boolean running = state.phase() == GameUiStatePayload.PHASE_RUNNING;

        for (String id : ACTION_BUTTONS) {
            boolean enabled = switch (id) {
                // 服务端 start/next 都允许从 IDLE 或 ENDED 进；重复 start 由服务端兜（会回「已经在局中」）。
                case "ui-start", "ui-next" -> can && (idle || ended);
                case "ui-end" -> can && (placing || running);
                case "ui-pause" -> can && running && !state.paused();
                default -> can && running && state.paused();
            };
            setEnabled(id, enabled, id.equals("ui-start") ? "wb-btn wb-btn-ok" : "wb-btn");
        }
        boolean lockMap = mapLocked(state);
        for (String[] rule : RULE_BUTTONS) {
            boolean enabled = can && !(lockMap && MAP_LOCKED_FIELDS.contains(rule[1]));
            setEnabled(rule[0], enabled, "wb-btn wb-btn-mini");
        }
    }

    // ------------------------------------------------------------------ DOM 小工具

    private void setText(String id, String text) {
        Element element = document == null ? null : document.getElementById(id);
        if (element == null) {
            return;
        }
        String next = text == null ? "" : text;
        if (!next.equals(element.getTextContent())) {
            element.setTextContent(next);
        }
    }

    private void setEnabled(String id, boolean enabled, String baseClass) {
        Element element = document == null ? null : document.getElementById(id);
        if (element == null) {
            return;
        }
        element.setDisabled(!enabled);
        String className = enabled ? baseClass : baseClass + " wb-btn-off";
        if (!className.equals(element.getClassName())) {
            element.setClassName(className);
        }
    }

    private static String fieldValue(List<String> fields, String fieldKey) {
        for (String entry : fields) {
            int split = entry.indexOf('|');
            if (split > 0 && entry.substring(0, split).equals(fieldKey)) {
                return entry.substring(split + 1);
            }
        }
        return "";
    }
}
