package com.yumo233.worldbox.mixin;

import java.util.function.Supplier;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.yumo233.worldbox.net.CommandReceiptPayload;
import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.registration.NetworkRegistry;

/**
 * 把命令的成功 / 失败回话转成 HUD 回执（Item 255）。
 *
 * <p><b>为什么拦在 {@link CommandSourceStack} 这一层</b>：沙盘里聊天层被整层藏掉，命令输出全丢。
 * 命令实现里 {@code sendSuccess} / {@code sendFailure} 有 180 多处调用、散在十几个文件里，
 * 一个个改既脏又跟别的工单撞行；拦这两个方法，一处覆盖全部。</p>
 *
 * <p><b>为什么只在沙盘转发</b>：聊天层只有沙盘里被藏，别处原版照常显示；不判沙盘的话，
 * 普通世界敲命令会显示两遍。判据用 {@code player.level()}，不需要猜命令名。</p>
 *
 * <p><b>多行拆条</b>：进沙盘那条是「标题\n操作提示」，这里按 {@code \n} 拆开发，
 * HUD 上标题和提示各占一行，提示那行还能单独淡出。</p>
 *
 * <p><b>为什么要先问通道</b>：{@code PacketDistributor.sendToPlayer} 发包前会走
 * {@code NetworkRegistry.checkPacket}，它只认<b>连接上协商过</b>的通道；没协商过就直接抛
 * {@code UnsupportedOperationException}，把整条命令打断。真客户端一定协商过（本 payload 不是 optional），
 * 线上照发；GameTest 里的假玩家是裸 {@code Connection} 套 {@code EmbeddedChannel}，从没协商过通道，必须跳过。</p>
 */
@Mixin(CommandSourceStack.class)
public abstract class CommandSourceStackMixin {

    @Inject(method = "sendSuccess(Ljava/util/function/Supplier;Z)V", at = @At("HEAD"))
    private void worldbox$forwardSuccess(Supplier<Component> message, boolean allowLogging, CallbackInfo ci) {
        if (message != null) {
            worldbox$forward(message.get(), true);
        }
    }

    @Inject(method = "sendFailure(Lnet/minecraft/network/chat/Component;)V", at = @At("HEAD"))
    private void worldbox$forwardFailure(Component message, CallbackInfo ci) {
        worldbox$forward(message, false);
    }

    private void worldbox$forward(Component message, boolean ok) {
        if (message == null) {
            return;
        }
        ServerPlayer player = ((CommandSourceStack) (Object) this).getPlayer();
        if (player == null || !SandboxDimension.isSandbox(player.level())) {
            return;
        }
        if (!NetworkRegistry.hasChannel(player.connection, CommandReceiptPayload.TYPE.id())) {
            return;
        }
        String text = message.getString();
        if (text.isBlank()) {
            return;
        }
        for (String line : text.split("\n")) {
            if (!line.isBlank()) {
                PacketDistributor.sendToPlayer(player, new CommandReceiptPayload(line, ok));
            }
        }
    }
}
