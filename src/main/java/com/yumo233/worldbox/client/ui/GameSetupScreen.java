package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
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

import net.neoforged.fml.ModList;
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

    /** 上一次记到日志里的命中区指纹，布局没变就不重复刷屏。 */
    private String hitDump = "";

    /** aiscaffold 输入桥的注册句柄；没装那个调试 mod 时一直是 null。 */
    @Nullable
    private Object bridge;

    /** 输入桥挂到的类名（aiscaffold 只是 run/mods 里的调试 mod，不能进正式依赖）。 */
    private static final String BRIDGE_HOOKS = "com.yumo233.aiscaffold.client.InjectionHooks";
    private static final String BRIDGE_HANDLER = "com.yumo233.aiscaffold.client.InjectionHooks$Handler";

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
        registerBridge();
        painted = "";
        paint();
    }

    @Override
    public void tick() {
        super.tick();
        // 网络线程只往 inbox 塞，这里每 tick 捞一次（AuiHud 也捞，谁先拿到是谁的）。
        GameUiClientState.frame();
        dumpHitBoxes();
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
                activate(action);
                return;
            }
        }
        for (String[] rule : RULE_BUTTONS) {
            if (target.closest("#" + rule[0]) == null) {
                continue;
            }
            activate(rule[0]);
            return;
        }
    }

    /**
     * 按钮 id → 动作包。命中判定（DOM 事件 / 自算包围盒 / 脚本点击桥）都从这里出去，
     * 保证三条路发的是同一种包、走同一套服务端校验。
     */
    private boolean activate(String id) {
        if (document == null || id == null) {
            return false;
        }
        for (String action : ACTION_BUTTONS) {
            if (action.equals(id)) {
                send(new GameSetupActionPayload(switch (action) {
                    case "ui-start" -> GameSetupActionPayload.ACTION_START;
                    case "ui-next" -> GameSetupActionPayload.ACTION_NEXT;
                    case "ui-end" -> GameSetupActionPayload.ACTION_END;
                    case "ui-pause" -> GameSetupActionPayload.ACTION_PAUSE;
                    default -> GameSetupActionPayload.ACTION_RESUME;
                }, "", ""));
                return true;
            }
        }
        for (String[] rule : RULE_BUTTONS) {
            if (rule[0].equals(id)) {
                send(GameSetupActionPayload.ofRule(rule[1], ruleValue(rule[1])));
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------ 点击输入桥（真机安全网）

    /**
     * 真机上 AUI 自己的 click 分发点不中按钮（{@code mcadb tap} 走 screen-event 层返回 false，
     * 鼠标手点也一样），所以界面自己拿 DOM 包围盒判命中。真人鼠标走
     * {@link #mouseClicked}，脚本走 aiscaffold 的注入钩子，两条都落到 {@link #handleClick}——
     * 同一个判定，不会出现「脚本点得动、手点不动」。
     */
    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (handleClick(mouseX, mouseY, button)) {
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    /** 命中就发动作包并吃掉这次点击；没命中返回 {@code false}，交回 AUI / 原版（输入框等还要用）。 */
    private boolean handleClick(double guiX, double guiY, int button) {
        if (document == null || button != 0) {
            return false;
        }
        String id = SetupHitTest.hit(hitBoxes(), guiX, guiY);
        if (id == null) {
            return false;
        }
        return activate(id);
    }

    /** 本帧可点区域的屏幕矩形：按钮与「改」都用 {@code getBoundingClientRect()}，置灰的不算可点。 */
    private List<SetupHitTest.Box> hitBoxes() {
        List<SetupHitTest.Box> boxes = new ArrayList<>();
        if (document == null) {
            return boxes;
        }
        for (String id : ACTION_BUTTONS) {
            addBox(boxes, id);
        }
        for (String[] rule : RULE_BUTTONS) {
            addBox(boxes, rule[0]);
        }
        return boxes;
    }

    private void addBox(List<SetupHitTest.Box> boxes, String id) {
        Element element = document.getElementById(id);
        if (element == null || element.isDisabled()) {
            return;
        }
        Element.DOMRect rect = element.getBoundingClientRect();
        if (rect == null) {
            return;
        }
        boxes.add(new SetupHitTest.Box(id, rect.x, rect.y, rect.width, rect.height));
    }

    /**
     * 命中区一变就打一遍日志（每行一个按钮，带中心点）——云端拍图要喂
     * {@code /api/input/tap}，坐标就照这行读，别靠看图猜。
     */
    private void dumpHitBoxes() {
        String dump = SetupHitTest.describe(hitBoxes());
        if (dump.equals(hitDump)) {
            return;
        }
        hitDump = dump;
        if (dump.isEmpty()) {
            return;
        }
        for (String line : dump.split("\n")) {
            LOGGER.info(line);
        }
    }

    /**
     * 装有 aiscaffold（只是 run/mods 里的调试 mod）时挂一条点击桥，脚本的 tap 直接进
     * {@link #handleClick}；没装、或者版本对不上，就只打一条日志——界面照常能用。
     */
    private void registerBridge() {
        if (bridge != null) {
            return;
        }
        if (!ModList.get().isLoaded("aiscaffold")) {
            return;
        }
        try {
            Class<?> hooks = Class.forName(BRIDGE_HOOKS);
            Class<?> handlerType = Class.forName(BRIDGE_HANDLER);
            Object proxy = java.lang.reflect.Proxy.newProxyInstance(handlerType.getClassLoader(),
                    new Class<?>[] {handlerType}, (proxyObject, method, args) -> {
                        if ("click".equals(method.getName()) && args != null && args.length == 3) {
                            return handleClick(((Number) args[0]).doubleValue(),
                                    ((Number) args[1]).doubleValue(), ((Number) args[2]).intValue());
                        }
                        // text() 之类不接：交回 AUI 让输入框自己吃。
                        return method.getDefaultValue();
                    });
            hooks.getMethod("register", handlerType).invoke(null, proxy);
            bridge = proxy;
        } catch (Throwable throwable) {
            LOGGER.warn("[worldbox] aiscaffold 输入桥没挂上（点击仍走界面自己算的命中判定）", throwable);
        }
    }

    private void unregisterBridge() {
        if (bridge == null) {
            return;
        }
        try {
            Class<?> hooks = Class.forName(BRIDGE_HOOKS);
            Class<?> handlerType = Class.forName(BRIDGE_HANDLER);
            hooks.getMethod("unregister", handlerType).invoke(null, bridge);
        } catch (Throwable throwable) {
            LOGGER.debug("[worldbox] aiscaffold 输入桥卸载失败", throwable);
        }
        bridge = null;
    }

    @Override
    public void removed() {
        unregisterBridge();
        super.removed();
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
        String signature = HudText.language() + "|" + state.phase() + "|" + state.round() + "|" + state.day()
                + "|" + state.speed()
                + "|" + state.participants() + "|" + state.placed() + "|" + state.survivors()
                + "|" + state.paused() + "|" + state.canControl() + "|" + state.message()
                + "|" + String.join(",", state.fields());
        if (signature.equals(painted)) {
            return;
        }
        painted = signature;
        setText("ui-phase", phaseText(state));
        setText("ui-round", HudText.tr("worldbox.hud.setup.round", state.round()));
        setText("ui-day", HudText.tr("worldbox.hud.setup.day", state.day()));
        setText("ui-survivors", survivorsText(state));
        setText("ui-speed", state.speed() == 0
                ? HudText.tr("worldbox.hud.setup.speed_paused")
                : HudText.tr("worldbox.hud.setup.speed", state.speed()));
        setText("ui-role", HudText.tr(state.canControl() ? "worldbox.hud.setup.role_host" : "worldbox.hud.setup.role_player"));
        setText("ui-msg", state.message().isBlank() ? HudText.dash() : state.message());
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
            case GameUiStatePayload.PHASE_PLACING ->
                    HudText.tr("worldbox.hud.setup.phase.placing", state.placed(), state.participants());
            case GameUiStatePayload.PHASE_RUNNING -> HudText.tr(state.paused()
                    ? "worldbox.hud.setup.phase.paused" : "worldbox.hud.setup.phase.running");
            case GameUiStatePayload.PHASE_ENDED -> HudText.tr("worldbox.hud.setup.phase.ended");
            default -> HudText.tr("worldbox.hud.setup.phase.waiting");
        };
    }

    private static String survivorsText(GameUiStatePayload state) {
        if (state.phase() == GameUiStatePayload.PHASE_PLACING || state.phase() == GameUiStatePayload.PHASE_IDLE) {
            return HudText.tr("worldbox.hud.setup.unplaced", Math.max(0, state.participants() - state.placed()));
        }
        return HudText.tr("worldbox.hud.setup.survivors", state.survivors());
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
                setText("input-" + fieldKey, HudText.tr("true".equalsIgnoreCase(value)
                        ? "worldbox.hud.on" : "worldbox.hud.off"));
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
