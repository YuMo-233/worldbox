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
public final class AiscaffoldBridge {

    private static final Logger LOGGER = LogUtils.getLogger();

    /**
     * 挂不上一次就记住：运行中不会突然多出这个 mod，之后直接返回 {@code null}，
     * 既不反射也不刷栈（HUD 每帧都会来问一次，不记住就是每帧一条警告）。
     */
    private static boolean failed;

    /** 候选脚手架（modid + 注入钩子入口）：云端 @visual-v4 起叫 aiscaffold，本地老调试 mod 叫 mcadb。 */
    private static final String[][] SCAFFOLDS = {
            {"aiscaffold", "com.yumo233.aiscaffold.client.InjectionHooks"},
            {"mcadb", "com.yumo233.mcadb.client.InjectionHooks"},
    };

    /** 这次挂上的是哪一个（卸载、判槽都用同一份）。 */
    private static volatile String chosen;

    /** 界面侧接点击的入口：返回 {@code true} = 这次点击被吃掉。 */
    @FunctionalInterface
    public interface ClickSink {
        boolean click(double guiX, double guiY, int button);
    }

    private static java.lang.reflect.Method swipeDispatch;
    private static java.lang.reflect.Method swipeCancel;

    /** 老版调试模组没有拖动能力，游戏本身不依赖它。 */
    public static void installToolSwipe() {
        if (swipeDispatch != null || !ModList.get().isLoaded("mcadb")) return;
        try {
            Class<?> type = Class.forName("com.yumo233.mcadb.client.WorldSwipe");
            var dispatch = type.getMethod("isDispatching");
            var cancel = type.getMethod("isCancelling");
            java.util.function.BiPredicate<Integer, Integer> guard = SandboxInputHandler::canDragTool;
            type.getMethod("registerStartGuard", java.util.function.BiPredicate.class).invoke(null, guard);
            swipeCancel = cancel;
            swipeDispatch = dispatch;
        } catch (ClassNotFoundException | NoSuchMethodException unavailable) {
            LOGGER.debug("[worldbox] 当前 mcadb 不支持世界拖动");
        } catch (ReflectiveOperationException failure) {
            LOGGER.warn("[worldbox] 未能注册工具拖动", failure);
        }
    }

    static boolean swipeDispatching() {
        return swipeFlag(swipeDispatch);
    }

    static boolean swipeCancelled() {
        return swipeFlag(swipeCancel);
    }

    private static boolean swipeFlag(java.lang.reflect.Method method) {
        if (method == null) return false;
        try {
            return Boolean.TRUE.equals(method.invoke(null));
        } catch (ReflectiveOperationException e) {
            LOGGER.warn("[worldbox] 无法检查工具拖动状态", e);
            return method == swipeCancel;
        }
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

    public static Object install(String who, ClickSink sink) {
        if (failed) {
            return null;
        }
        for (String[] scaffold : SCAFFOLDS) {
            if (!ModList.get().isLoaded(scaffold[0])) continue;
            String hooksName = scaffold[1];
            try {
                Class<?> hooks = Class.forName(hooksName);
                Class<?> handlerType = Class.forName(hooksName + "$Handler");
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
                            return switch (method.getName()) {
                                case "hashCode" -> System.identityHashCode(proxyObject);
                                case "equals" -> proxyObject == args[0];
                                case "toString" -> "WorldBox / " + who;
                                default -> method.getDefaultValue();
                            };
                        });
                hooks.getMethod("register", handlerType).invoke(null, proxy);
                chosen = hooksName;
                return new Bridge(proxy, previous);
            } catch (Throwable throwable) {
                LOGGER.warn("[worldbox] {} 的 {} 输入桥没挂上（点击仍走界面自己算的命中判定）", who, hooksName,
                        throwable);
            }
        }
        failed = true;
        return null;
    }

    /** 槽里现在还是不是这一份桥（界面开开关关会把槽让出去，HUD 靠它判断要不要重装）。 */
    static boolean isCurrent(Object handle) {
        if (handle == null) {
            return false;
        }
        Object proxy = handle instanceof Bridge bridge ? bridge.proxy() : handle;
        try {
            Class<?> hooks = Class.forName(chosen);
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
        Object proxy = handle instanceof Bridge bridge ? bridge.proxy() : handle;
        Object previous = handle instanceof Bridge bridge ? bridge.previous() : null;
        try {
            Class<?> hooks = Class.forName(chosen);
            Class<?> handlerType = Class.forName(chosen + "$Handler");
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
