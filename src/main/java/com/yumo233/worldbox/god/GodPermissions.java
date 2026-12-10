package com.yumo233.worldbox.god;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.world.entity.Entity;

/**
 * 把 {@link GodTools#allowed(int)} 的纯判定套到指令来源上。
 *
 * <p>单独一个类是为了让 {@link GodTools} 保持「不引用任何 {@code net.minecraft} 类型」，纯 Java 单测能直接跑。
 * 这里不抛异常：source 为 null（理论上不该有）也当成没权限。</p>
 */
public final class GodPermissions {

    private GodPermissions() {}

    /**
     * 指令 source 的显式判定；不抛异常。委托给 {@link GodAccess}：规则卡
     * {@code godToolsEnabled} 开着时只认本局房主，关着时维持 op≥2。
     */
    public static boolean allowed(CommandSourceStack source) {
        return GodAccess.allowed(source);
    }

    /**
     * 是不是「上帝」：玩家实体带 {@code god} 标签，或没有实体的控制台 / 命令方块有 op 权限。
     * 这是给对局指令用的身份判定，不改变 {@link #allowed(CommandSourceStack)} 原有的上帝工具门槛。
     */
    public static boolean isGod(CommandSourceStack source) {
        if (source == null) {
            return false;
        }
        Entity entity = source.getEntity();
        return GodTools.allowed(entity == null ? null : entity.getTags(),
                source.hasPermission(GodTools.REQUIRED_PERMISSION));
    }
}