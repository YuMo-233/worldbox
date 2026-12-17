package com.yumo233.worldbox.client.setup;

import com.mojang.logging.LogUtils;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;

import com.yumo233.worldbox.client.ui.GodPanel;
import com.yumo233.worldbox.client.ui.GodAim;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.fml.ModList;

import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * 把脚手架（mc-adb，modid {@code mcadb}）的 {@code /api/input/tap} 注入回调
 * 接到放置确认的判定口（{@link PlacementInput#handleClick}）。
 *
 * <p><b>为什么要有这个</b>：脚手架在世界里（没有 Screen）的 tap 直接走 gameMode，
 * <b>不经过</b> NeoForge 的 {@code InputEvent.MouseButton.Pre}，所以真人能点到的
 * 「确定 / 取消」按钮，脚本点击 {@link PlacementInput} 根本收不到。脚手架留了
 * {@code com.yumo233.aiscaffold.client.InjectionHooks.register(Handler)} 这个口子（modid {@code aiscaffold}）：
 * 回调在渲染线程、坐标是 GUI 缩放坐标、button 用 GLFW 编号，返回 true = 吃掉这一击、
 * 脚手架不再走默认点击。</p>
 *
 * <p><b>不许编译期依赖</b>：worldbox 对 mcadb 只有反射接触 —— mod 没装就静默跳过，
 * 装了但类/接口对不上只打一条 warn，整段 catch Throwable，绝不影响启动。
 * {@code Handler} 用 {@link Proxy} 造：{@code click} 接（只吃左键，走
 * {@link PlacementInput#handleClick} 这一口），{@code text} 与其他默认方法一律不接
 * （返回 false / 默认语义），世界点击那套保持脚手架默认路径。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class PlacementInjectHook {

    private static final Logger LOGGER = LogUtils.getLogger();

    /** 候选脚手架（modid + 注入钩子入口）：云端 @visual-v4 起叫 aiscaffold，本地老调试 mod 叫 mcadb。 */
    private static final String[][] SCAFFOLDS = {
            {"aiscaffold", "com.yumo233.aiscaffold.client.InjectionHooks"},
            {"mcadb", "com.yumo233.mcadb.client.InjectionHooks"},
    };

    private PlacementInjectHook() {}

    /** 客户端初始化时调一次；失败只记日志，不抛。 */
    public static void install() {
        for (String[] scaffold : SCAFFOLDS) {
            String modid = scaffold[0];
            String hooksName = scaffold[1];
            try {
                if (!ModList.get().isLoaded(modid)) {
                    continue;
                }
                Class<?> hooksClass = Class.forName(hooksName);
                Class<?> handlerClass = Class.forName(hooksName + "$Handler");
                Object handler = Proxy.newProxyInstance(PlacementInjectHook.class.getClassLoader(),
                        new Class<?>[] {handlerClass}, PlacementInjectHook::dispatch);
                hooksClass.getMethod("register", handlerClass).invoke(null, handler);
                LOGGER.info("[worldbox] 已接入脚手架点击钩子（{}），tap 走放置确认同一判定口", hooksName);
                return;
            } catch (Throwable t) {
                LOGGER.warn("[worldbox] 接入脚手架点击钩子失败（继续跑，脚本点击退回默认路径）：{}", t.toString());
            }
        }
    }

    /**
     * 代理分发：只认 {@code click(guiX, guiY, button)}，其余（{@code text}、
     * {@code toString} 等）按「不接」处理，保持脚手架默认语义。
     */
    private static Object dispatch(Object proxy, Method method, Object[] args) {
        String name = method.getName();
        if (name.equals("click") && args != null && args.length >= 3) {
            double guiX = ((Number) args[0]).doubleValue();
            double guiY = ((Number) args[1]).doubleValue();
            int button = ((Number) args[2]).intValue();
            return click(guiX, guiY, button);
        }
        if (name.equals("hashCode")) {
            return System.identityHashCode(proxy);
        }
        if (name.equals("equals")) {
            return proxy == args[0];
        }
        if (name.equals("toString")) {
            return "worldbox PlacementInjectHook";
        }
        // text(...) 等默认方法：worldbox 不接，一律 false（脚手架继续默认路径）
        return defaultValue(method.getReturnType());
    }

    /**
     * 一次注入点击：只吃左键、只在没开界面时接。
     *
     * <p>顺序：先走放置确认（选点模式活着时那一击归「确定 / 取消」），没吃掉再问上帝面板
     * （{@link com.yumo233.worldbox.client.ui.GodPanel#tap}）—— 脚手架的 tap 槽是<b>单例</b>，
     * 两个界面都靠这一个槽收脚本点击，所以必须在这里串起来，不能各挂各的。</p>
     */
    private static boolean click(double guiX, double guiY, int button) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null) {
            // Item 363：开界面时面板挂在原版界面之上（Esc 设置栏 / 背包上的详细面板），
            // 注入点击必须先问面板：鼠标落点正好压着同位置的原版按钮时，Screen.mouseClicked
            // 会被那个隐藏按钮直接吃掉，面板永远收不到这一下。
            if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT
                    && (minecraft.screen instanceof PauseScreen || minecraft.screen instanceof InventoryScreen)
                    && GodPanel.tap(guiX, guiY)) {
                return true;
            }
            return false;
        }
        if (button != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            // Item 299：瞄准态里右键 = 取消瞄准（别的右键仍交回脚手架默认路径）
            return GodAim.tap(minecraft, guiX, guiY, button);
        }
        if (PlacementInput.placementActive(minecraft) && PlacementInput.handleClick(guiX, guiY, button)) {
            return true;
        }
        if (GodPanel.tap(guiX, guiY)) {
            return true;
        }
        // Item 299：面板没吃掉的那一击再看瞄准态（左键 = 按光标射线落点）
        return GodAim.tap(minecraft, guiX, guiY, button);
    }

    private static Object defaultValue(Class<?> returnType) {
        if (returnType == boolean.class) {
            return Boolean.FALSE;
        }
        if (returnType == int.class) {
            return 0;
        }
        if (returnType == long.class) {
            return 0L;
        }
        if (returnType == double.class) {
            return 0.0d;
        }
        if (returnType == float.class) {
            return 0.0f;
        }
        if (returnType == short.class) {
            return (short) 0;
        }
        if (returnType == byte.class) {
            return (byte) 0;
        }
        if (returnType == char.class) {
            return (char) 0;
        }
        return null;
    }
}
