package com.yumo233.worldbox.client.ui;

import java.lang.reflect.Proxy;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;

import net.neoforged.fml.ModList;

/**
 * mcadb（只装在 run/mods 里的调试 mod）的输入注入桥。
 *
 * <p>云端拍图脚本的 {@code /api/input/tap} 走 {@code InjectionHooks.handleClick}，
 * 而 AUI 的点击只认真实 GLFW 光标，脚本注入的坐标到不了；所以界面自己挂一个 Handler，
 * 把点击接进界面自己的命中判定。手游、真人鼠标都不走这条路。</p>
 *
 * <p><b>槽位是单例</b>：后注册的覆盖先注册的，{@code unregister} 只撤自己那一份。
 * 抢槽的界面（设置页 / 外交面板）打开时另修，关掉时卸载，yumoai 的聊天面板桥会自己抢回来。</p>
 *
 * <p>没装 mcadb、或版本对不上（反射拿不到类）：一律静默降级成「没桥」，界面照常能用。</p>
 */
final class AiscaffoldBridge {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 候选脚手架（modid + 注入钩子入口）：云端 @visual-v4 起叫 aiscaffold，本地老调试 mod 叫 mcadb。 */
    private static final String[][] SCAFFOLDS = {
            {"aiscaffold", "com.yumo233.aiscaffold.client.InjectionHooks"},
            {"mcadb", "com.yumo233.mcadb.client.InjectionHooks"},
    };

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
        for (String[] scaffold : SCAFFOLDS) {
            String modid = scaffold[0];
            String hooks = scaffold[1];
            try {
                if (!ModList.get().isLoaded(modid)) {
                    continue;
                }
                Class<?> hooksClass = Class.forName(hooks);
                Class<?> handlerType = Class.forName(hooks + "$Handler");
                Object proxy = Proxy.newProxyInstance(handlerType.getClassLoader(),
                        new Class<?>[] {handlerType}, (proxyObject, method, args) -> {
                            if ("click".equals(method.getName()) && args != null && args.length == 3) {
                                return sink.click(((Number) args[0]).doubleValue(),
                                        ((Number) args[1]).doubleValue(), ((Number) args[2]).intValue());
                            }
                            // text() 之类不接：交回 AUI 让输入框自己吃。
                            // 返回值必须按**方法返回类型**兜底：Method#getDefaultValue() 只认注解成员的
                            // 默认值，对接口方法一律返回 null，而 boolean 返回 null 会让代理抛
                            // NullPointerException（Java 21 的 Proxy 就是这么定的）——那样文本输入
                            // 这一下就炸在桥上，而不是「交给 AUI 自己吃」。
                            return unhandledValue(method.getReturnType());
                        });
                hooksClass.getMethod("register", handlerType).invoke(null, proxy);
                return proxy;
            } catch (Throwable throwable) {
                LOGGER.warn("[worldbox] {} 的 {} 输入桥没挂上（点击仍走界面自己算的命中判定）", who, hooks,
                        throwable);
            }
        }
        return null;
    }

    /** 卸载；{@code handle} 为 {@code null} 时什么也不做。 */
    static void uninstall(Object handle) {
        if (handle == null) {
            return;
        }
        for (String[] scaffold : SCAFFOLDS) {
            try {
                Class<?> hooks = Class.forName(scaffold[1]);
                Class<?> handlerType = Class.forName(scaffold[1] + "$Handler");
                hooks.getMethod("unregister", handlerType).invoke(null, handle);
                return;
            } catch (Throwable throwable) {
                LOGGER.debug("[worldbox] {} 输入桥卸载失败", scaffold[1], throwable);
            }
        }
    }

    /** 桥不接的方法交回去的默认值：按返回类型给零值，接口 / {@code void} 给 {@code null}。 */
    private static Object unhandledValue(Class<?> type) {
        if (type == boolean.class) {
            return Boolean.FALSE;
        }
        if (type == int.class || type == short.class || type == byte.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == double.class) {
            return 0.0d;
        }
        if (type == float.class) {
            return 0.0f;
        }
        if (type == char.class) {
            return '\0';
        }
        return null;
    }
}
