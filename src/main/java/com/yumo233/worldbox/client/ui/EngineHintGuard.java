package com.yumo233.worldbox.client.ui;

import java.util.List;

import com.sighs.apricityui.init.Document;
import com.sighs.apricityui.init.Element;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.yumoai.api.AuiPaths;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/**
 * yumoai 引擎提示的换行兜底（工单 {@code worldbox-place-confirm-fix} 的 C 条）。
 *
 * <p><b>那条提示为什么原来画不出来</b>：它是 yumoai 的 {@code #ya-hud-hint}，jar 内
 * {@code chat.css} 给它写了 {@code white-space:nowrap; overflow:hidden; text-overflow:ellipsis}，
 * 宽度由 {@code #ya-hud-panel}（320px 封顶）定。AUI 1.3.2 的绘制阶段
 * ({@code render/Drawer.java#processStackingContext}) 对<b>所有</b> {@code overflow:hidden}
 * 元素的后代统一 {@code maskPush}，{@code position:fixed} 也只影响布局、不影响 paint 的裁栈 ——
 * 所以「把 hint 拆出面板钉到视口底部」这条老路子即使 RECT 算到了 (4,222) 也会被父面板的
 * mask 整块裁掉（云端三张图里那一条带亮度 &gt;100 的像素数为 0 就是这么来的）。
 * 另外钉到 {@code bottom:4px} 会正面压住 182×22 的快捷栏，本身也违反尺寸预算。</p>
 *
 * <p><b>现在的做法</b>：不脱离面板，只把 hint 的<b>换行</b>打开 —— 面板是
 * {@code flex-direction:column} 且高度 auto，hint 折成几行面板就向上长几行，永远待在
 * {@code bottom:26px} 之上那条空带里，宽度天然等于面板内容宽（427 视口下 306px，
 * 满足「≤ 视口宽 − 16」），也不会被父 mask 裁到。</p>
 *
 * <p><b>两条红线</b>：只写 hint 自己的 5 个样式（换行相关），不碰 {@code #ya-hud-panel} /
 * {@code #ya-hud-log} 的宽度与定位（yumoai 每 tick 会整条覆写面板的 inline 样式），
 * 也不改 hud.css 里 {@code #eventlog} / {@code #selpanel} / {@code #panel} 的宽度。
 * yumoai 只对 hint 做 {@code setTextContent}、不写它的样式，所以这里的 inline 不会被冲掉。</p>
 *
 * <p>宽度口径是纯算术，放在 {@link EngineHintLayout} 里单测；本类的判定只吃基本类型，包兜底。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class EngineHintGuard {

    private static final String HINT_ID = "ya-hud-hint";

    /** 只在这几个值变了才写样式：资源重载后文档是新的一张白纸（refresh 号变）要重刷。 */
    private static String lastKey = "";

    private EngineHintGuard() {
    }

    /** 提示的宽度上限在 {@link EngineHintLayout}（那是纯算术，普通 JUnit 能直接测）。 */
    static int hintWidth(int guiWidth) {
        return EngineHintLayout.hintWidth(guiWidth);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        apply();
    }

    /** 沙盘里每 tick 调一次：开 hint 的换行，别让它在 320px 面板里被 nowrap 截断。包异常别把 tick 拖死。 */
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
            String text = hint.getTextContent();
            String key = doc.getRefreshGeneration() + "|" + guiWidth + "|" + text;
            if (key.equals(lastKey)) {
                continue;
            }
            lastKey = key;
            // 只在面板正常流里换行：不加 position/left/bottom/width/background，
            // 那些会让 hint 脱离面板（paint 仍被父 mask 裁掉），也会压到快捷栏。
            setStyle(hint, "white-space", "normal");
            // AUI 1.3.2 的 CssString 只认 normal/break-all/keep-all，break-word 会被规范成 normal、
            // overflow-wrap 根本不在属性表里，所以用 break-all 让长路径（bin/llama-server.exe）也能断。
            setStyle(hint, "word-break", "break-all");
            setStyle(hint, "overflow", "visible");
            setStyle(hint, "text-overflow", "clip");
            // 给别的引擎（和以后修好百分比 max-width 的 AUI）留的保险。AUI 1.3.2 里
            // clampScaleWidth 只吃裸长度、百分比会被静默跳过（见 hud.css 文件头注释），
            // 所以真正保证「不超面板」的是列向 flex 的 stretch + 文本按自身宽折行。
            setStyle(hint, "max-width", "100%");
        }
    }

    /** yumoai 的提示文档（没装 / 没建出来时是空表，调用方照常跑）。 */
    private static List<Document> yumoaiHintDocuments() {
        try {
            return Document.get(AuiPaths.HUD_PATH);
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
