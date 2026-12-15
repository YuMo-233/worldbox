package com.yumo233.worldbox.net;

import java.util.List;

import net.minecraft.network.chat.Component;

import com.yumo233.worldbox.sim.SimEvent;

/**
 * 事件文案的参数归一化（item 296）：事件参数里带 {@code worldbox.} 前缀的是<b>语言键</b>
 * 而不是人话（野兽种类 / 袭城结果 / 空城都改成传键），塞进模板前要各自翻一遍；
 * 老日志里的中文 / 数字参数原样透传。
 *
 * <p>日志面板、{@code /worldbox log} 聊天栏、AI 参谋三处必须同一套翻法，否则同一件事
 * 在三个地方显示不同 —— 所以收在 {@code net} 包里共用，别各写一遍。</p>
 */
public final class EventText {

    private static final String KEY_PREFIX = "worldbox.";

    private EventText() {}

    /** 客户端快照事件（参数是字符串表）→ 翻译参数。 */
    public static Object[] params(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return new Object[0];
        }
        Object[] out = new Object[raw.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = translate(raw.get(i));
        }
        return out;
    }

    /** 服务端事件（参数已经是 Object[]，里面仍可能是语言键字符串）。 */
    public static Object[] params(Object[] raw) {
        if (raw == null || raw.length == 0) {
            return new Object[0];
        }
        Object[] out = new Object[raw.length];
        for (int i = 0; i < out.length; i++) {
            out[i] = raw[i] instanceof String s ? translate(s) : raw[i];
        }
        return out;
    }

    /** 服务端事件 → 本地化正文。 */
    public static Component component(SimEvent event) {
        return Component.translatable(event.messageKey(), params(event.params()));
    }

    private static Object translate(String param) {
        return param != null && param.startsWith(KEY_PREFIX) ? Component.translatable(param) : param;
    }
}
