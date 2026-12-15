package com.yumo233.worldbox.client.ui;

import java.lang.reflect.Proxy;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;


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
    /** 挂不上一次就记住：运行中不会突然多出这个 mod，之后直接返回 null，
     * 既不反射也不刷栈（HUD 每帧都会来问一次，不记住就是每帧一条警告）。 */
    private static boolean failed;

    /** 运行时的类名：脚手架的 modid 是 aiscaffold（命令行工具叫 mcadb），包名跟着 modid 走。 */
    private static final String HOOKS = "com.yumo233.aiscaffold.client.InjectionHooks";
    private static final String HANDLER = HOOKS + "$Handler";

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
    /** 装好的桥：自己的代理，外加装的时候槽里原有的那份处理器（链在后面）。 */
    record Bridge(Object proxy, Object previous) {
    }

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
        if (failed) {
            return null;
        }
        try {
            Class<?> hooks = Class.forName(HOOKS);
            Class<?> handlerType = Class.forName(HANDLER);
            // AUI 自己会在客户端初始化时注册一份（上帝面板就靠它吃注入点击）：记下来链在后面，
            // 我们没吃到的时候原样交给它，别把别人的输入路径顶掉。
            Object previous = hooks.getMethod("handler").invoke(null);
            Object proxy = Proxy.newProxyInstance(handlerType.getClassLoader(),
                    new Class<?>[] {handlerType}, (proxyObject, method, args) -> {
                        if ("click".equals(method.getName()) && args != null && args.length == 3) {
                            if (sink.click(((Number) args[0]).doubleValue(),
                                    ((Number) args[1]).doubleValue(), ((Number) args[2]).intValue())) {
                                return true;
                            }
                            return delegate(handlerType, previous, "click", args);
                        }
                        // text() 不接管：原样交给装之前那份处理器，没有就交回 AUI 让输入框自己吃。
                        if ("text".equals(method.getName()) && args != null && args.length == 1) {
                            return delegate(handlerType, previous, "text", args);
                        }
                        return method.getDefaultValue();
                    });
            hooks.getMethod("register", handlerType).invoke(null, proxy);
            return new Bridge(proxy, previous);
        } catch (Throwable throwable) {
            failed = true;
            LOGGER.warn("[worldbox] {} 的 mcadb 输入桥没挂上（点击仍走界面自己算的命中判定）", who,
                    throwable);
            return null;
        }
        return null;
    }

    /** 槽里现在还是不是这一份桥（界面开开关关会把槽让出去，HUD 靠它判断要不要重装）。 */
    static boolean isCurrent(Object handle) {
        if (handle == null) {
            return false;
        }
        Object proxy = handle instanceof Bridge bridge ? bridge.proxy() : handle;
        try {
            Class<?> hooks = Class.forName(HOOKS);
            return hooks.getMethod("handler").invoke(null) == proxy;
        } catch (Throwable throwable) {
            return false;
        }
    }

    /** 把调用转给装之前那份处理器；它没有或抛异常，就当没接管。 */
    private static Object delegate(Class<?> handlerType, Object target, String name, Object[] args) {
        if (target == null) {
            return Boolean.FALSE;
        }
        for (java.lang.reflect.Method method : handlerType.getMethods()) {
            if (!method.getName().equals(name) || method.getParameterCount() != args.length) {
                continue;
            }
            try {
                return method.invoke(target, args);
            } catch (Throwable throwable) {
                LOGGER.debug("[worldbox] 链上的 {} 处理器没接住", name, throwable);
                return Boolean.FALSE;
            }
        }
        return Boolean.FALSE;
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
        Object proxy = handle instanceof Bridge bridge ? bridge.proxy() : handle;
        Object previous = handle instanceof Bridge bridge ? bridge.previous() : null;
        try {
            Class<?> hooks = Class.forName(HOOKS);
            Class<?> handlerType = Class.forName(HANDLER);
            // 只有槽里还是自己那份才退：界面关得比开的乱时别把别人的处理器抹了。
            if (hooks.getMethod("handler").invoke(null) != proxy) {
                return;
            }
            hooks.getMethod("unregister", handlerType).invoke(null, proxy);
            if (previous != null) {
                hooks.getMethod("register", handlerType).invoke(null, previous);
            }
        } catch (Throwable throwable) {
            LOGGER.debug("[worldbox] mcadb 输入桥卸载失败", throwable);
        }
    }
}
