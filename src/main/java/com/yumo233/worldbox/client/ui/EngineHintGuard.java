package com.yumo233.worldbox.client.ui;

import java.util.List;

import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.yumoai.ui.YumoAiUi;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * yumoai 引擎提示的版面兜底（工单 {@code worldbox-place-confirm-fix} 的 C 条）。
 *
 * <p><b>为什么归 worldbox 管</b>：那条「没找到本地模型引擎，AI 功能已停用。请检查…」是 yumoai
 * 的 {@code #ya-hud-hint}（jar 内 {@code chat.css} 里是 {@code white-space: nowrap} + 省略号，
 * 宽度由 yumoai 每 tick 覆写 {@code #ya-hud-panel} 的 inline 样式定，视口窄时文字会溢出右边被切），
 * 工单点名要修但「yumoai 侧不能动」。yumoai 只 {@code setTextContent} 到 hint、不写 hint 的样式，
 * 所以 worldbox 每 tick 给 hint 写自己的 inline 样式是安全的：不会被冲掉，也不会改到 yumoai 的面板。</p>
 *
 * <p><b>只动 hint，两条红线</b>：不碰 {@code #ya-hud-panel} / {@code #ya-hud-log} 的宽度规则，
 * 也不改 hud.css 里 {@code #eventlog} / {@code #selpanel} / {@code #panel} 的宽度。
 * 改法是把 hint 从 yumoai 面板的流式布局里拿出来（{@code position: fixed}，AUI 里 fixed 子元素
 * 不参与父容器排版），钉在<b>底部左角</b>那条空带：</p>
 * <ul>
 *   <li>宽 = {@code min(320, 视口宽 − 16)}（{@link EngineHintLayout#hintWidth}，与工单要求一致），允许换行、不带省略号；</li>
 *   <li>带<b>不透明</b>底色，绝不半透明压字；</li>
 *   <li>原位置在 yumoai 面板里（矮视口下该面板 [163,214] 与 {@code #panel} [103,199] 相交），
 *       挪到底部空带后与 {@code #selpanel}（右上）/ {@code #panel}（左上）都不再重叠。</li>
 * </ul>
 *
 * <p>沙盘里原版快捷栏是隐藏的（{@code SandboxHud.VANILLA_LAYERS} 含 HOTBAR），所以底部这条空带
 * 一直空着 —— 提示挪过去不会挡别的东西。只限沙盘维度，沙盘外（存档 / 主世界）不碰 yumoai 的 HUD。</p>
 *
 * <p>宽度口径是纯算术，放在 {@link EngineHintLayout} 里单测；本类的判定只吃基本类型，包兜底。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class EngineHintGuard {

    /** 提示行底色：yumoai chat.css 的 {@code --ya-surface}（实色 #0e1013，不透明）。 */
    private static final String HINT_BACKGROUND = "#0e1013";
    /** 边框用 yumoai 的 {@code --ore-edge} 同款暗蓝灰，跟沙盘 HUD 的描边一致。 */
    private static final String HINT_BORDER = "#2a3340";

    private static final String HINT_ID = "ya-hud-hint";

    /** 只在这几个值变了才写样式：资源重载后文档是新的一张白纸（refresh 号变）要重刷。 */
    private static String lastKey = "";

    private EngineHintGuard() {
    }

    /** 宽度与定位常数在 {@link EngineHintLayout}（那是纯算术，普通 JUnit 能直接测）。 */
    static int hintWidth(int guiWidth) {
        return EngineHintLayout.hintWidth(guiWidth);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        apply();
    }

    /** 沙盘里每 tick 调一次：给 yumoai 的 hint 写好宽度 / 定位 / 换行样式。包异常别把 tick 拖死。 */
    static void apply() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            lastKey = "";
            return;
        }
        int guiWidth = minecraft.getWindow().getGuiScaledWidth();
        for (Document doc : yumoaiHintDocuments()) {
            if (doc.isDisposed()) {
                continue;
            }
            Element hint = doc.getElementById(HINT_ID);
            if (hint == null) {
                continue;
            }
            int width = hintWidth(guiWidth);
            String text = hint.getTextContent();
            String key = doc.getRefreshGeneration() + "|" + width + "|" + text;
            if (key.equals(lastKey)) {
                continue;
            }
            lastKey = key;
            setStyle(hint, "position", "fixed");
            setStyle(hint, "left", EngineHintLayout.HINT_LEFT + "px");
            setStyle(hint, "bottom", EngineHintLayout.HINT_BOTTOM + "px");
            setStyle(hint, "width", width + "px");
            setStyle(hint, "box-sizing", "border-box");
            setStyle(hint, "white-space", "normal");
            setStyle(hint, "word-break", "break-all");
            setStyle(hint, "overflow", "hidden");
            setStyle(hint, "text-overflow", "clip");
            setStyle(hint, "text-align", "left");
            setStyle(hint, "margin-top", "0px");
            setStyle(hint, "padding-top", "1px");
            setStyle(hint, "padding-bottom", "1px");
            setStyle(hint, "background", HINT_BACKGROUND);
            setStyle(hint, "border-top", "1px solid " + HINT_BORDER);
            setStyle(hint, "border-bottom", "none");
            setStyle(hint, "border-left", "none");
            setStyle(hint, "border-right", "none");
            setStyle(hint, "pointer-events", "none");
        }
    }

    /** yumoai 的提示文档（没装 / 没建出来时是空表，调用方照常跑）。 */
    private static List<Document> yumoaiHintDocuments() {
        try {
            return Document.get(YumoAiUi.HUD_PATH);
        } catch (RuntimeException e) { // 文档树还没起来 / 类加载异常：这一帧不修，下 tick 再来
            return List.of();
        }
    }

    private static void setStyle(Element element, String property, String value) {
        if (!value.equals(element.getInlineStylePropertyValue(property))) {
            element.setInlineStyleProperty(property, value);
        }
    }
}
