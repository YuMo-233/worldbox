package com.yumo233.worldbox.client.ui;

import java.lang.reflect.Proxy;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.neoforged.fml.ModList;

/**
 * aiscaffold（只装在 run/mods 里的调试 mod）的输入注入桥。
 *
 * <p>云端拍图脚本的 {@code /api/input/tap} 走 {@code InjectionHooks.handleClick}，
 * 而 AUI 的点击只认真实 GLFW 光标，脚本注入的坐标到不了；所以界面自己挂一个 Handler，
 * 把点击接进界面自己的命中判定。手游、真人鼠标都不走这条路。</p>
 *
 * <p><b>槽位是单例</b>：后注册的覆盖先注册的，{@code unregister} 只撤自己那一份。
 * 抢槽的界面（设置页 / 外交面板）打开时另修，关掉时卸载，yumoai 的聊天面板桥会自己抢回来。</p>
 *
 * <p>没装 aiscaffold、或版本对不上（反射拿不到类）：一律静默降级成「没桥」，界面照常能用。</p>
 */
final class AiscaffoldBridge {

    private static final Logger LOGGER = LogUtils.getLogger();

    private static final String HOOKS = "com.yumo233.aiscaffold.client.InjectionHooks";
    private static final String HANDLER = "com.yumo233.aiscaffold.client.InjectionHooks$Handler";

    /** 界面侧接点击的入口：返回 {@code true} = 这次点击被吃掉。 */
    @FunctionalInterface
    interface ClickSink {
        boolean click(double guiX, double guiY, int button);
    }

    private AiscaffoldBridge() {
    }

    /**
     * 挂桥；返回的句柄交给 {@link #uninstall(Object)}，挂不上返回 {@code null}。
     *
     * @param who 日志里用来认人的名字（{@code setup} / {@code diplomacy}）
     */
    static Object install(String who, ClickSink sink) {
        if (!ModList.get().isLoaded("aiscaffold")) {
            return null;
        }
        try {
            Class<?> hooks = Class.forName(HOOKS);
            Class<?> handlerType = Class.forName(HANDLER);
            Object proxy = Proxy.newProxyInstance(handlerType.getClassLoader(),
                    new Class<?>[] {handlerType}, (proxyObject, method, args) -> {
                        if ("click".equals(method.getName()) && args != null && args.length == 3) {
                            return sink.click(((Number) args[0]).doubleValue(),
                                    ((Number) args[1]).doubleValue(), ((Number) args[2]).intValue());
                        }
                        // text() 之类不接：交回 AUI 让输入框自己吃。
                        return method.getDefaultValue();
                    });
            hooks.getMethod("register", handlerType).invoke(null, proxy);
            return proxy;
        } catch (Throwable throwable) {
            LOGGER.warn("[worldbox] {} 的 aiscaffold 输入桥没挂上（点击仍走界面自己算的命中判定）", who,
                    throwable);
            return null;
        }
    }

    /** 卸载；{@code handle} 为 {@code null} 时什么也不做。 */
    static void uninstall(Object handle) {
        if (handle == null) {
            return;
        }
        try {
            Class<?> hooks = Class.forName(HOOKS);
            Class<?> handlerType = Class.forName(HANDLER);
            hooks.getMethod("unregister", handlerType).invoke(null, handle);
        } catch (Throwable throwable) {
            LOGGER.debug("[worldbox] aiscaffold 输入桥卸载失败", throwable);
        }
    }
}