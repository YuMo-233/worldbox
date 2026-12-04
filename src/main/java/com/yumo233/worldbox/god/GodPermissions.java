package com.yumo233.worldbox.god;

import net.minecraft.commands.CommandSourceStack;

/**
 * 把 {@link GodTools#allowed(int)} 的纯判定套到指令来源上。
 *
 * <p>单独一个类是为了让 {@link GodTools} 保持「不引用任何 {@code net.minecraft} 类型」，纯 Java 单测能直接跑。
 * 这里不抛异常：source 为 null（理论上不该有）也当成没权限。</p>
 */
public final class GodPermissions {

    private GodPermissions() {}

    /** 指令 source 的显式判定；不抛异常。 */
    public static boolean allowed(CommandSourceStack source) {
        return source != null && source.hasPermission(GodTools.REQUIRED_PERMISSION);
    }
}