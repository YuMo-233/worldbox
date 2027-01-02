package com.yumo233.worldbox.god;

import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

/**
 * 上帝视角（旁观者模式）的开 / 关：{@code /worldbox god on|off} 与上帝面板那颗按钮的
 * <b>同一段落点</b>。
 *
 * <p><b>为什么从命令树里搬出来（Item 235）</b>：这段逻辑原来是
 * {@code WorldBoxCommands#god} 的方法体，而上帝面板服务 {@code GodActionService} 要复用它，
 * 只好反过来 import 命令树 —— {@code god → command} 的反向依赖就这么来的，
 * 命令包于是被业务包拽进每一条编译链。搬到本服务后命令层只剩「解析 on/off、把回执打给来源」，
 * 面板与指令走同一个 {@link #toggle(CommandSourceStack, boolean)}。</p>
 *
 * <p>开关和拒绝文案都由 {@link GodPermissions} 判定，
 * 跟 sculpt / order / disaster 是同一处口径。</p>
 *
 * <p>回执只回文本（{@code Result#message()}），由调用方决定往聊天层还是往面板发；
 * 指令那条路上的按键提示（{@code SandboxHints}）属于命令层文案，留在命令层发，
 * 免得本服务反过来 import {@code command} 包。</p>
 */
public final class GodModeService {

    private GodModeService() {}

    /** 一次开 / 关的结果：{@code ok=false} 时 {@code message} 是拒绝理由（给调用方发失败回执）。 */
    public record Result(boolean ok, String message) {

        static Result ok(String message) {
            return new Result(true, message);
        }

        static Result fail(String message) {
            return new Result(false, message);
        }
    }

    /**
     * 开 / 关上帝视角。
     *
     * <p>开 = 旁观者模式（{@code SPECTATOR}）；关 = 创造模式，并直接落到脚下这一列的地面上，
     * 不从高空自由落体（否则关视角那一下会摔出一段伤害）。</p>
     */
    public static Result toggle(CommandSourceStack source, boolean on) {
        ServerPlayer player = source == null ? null : source.getPlayer();
        if (player == null) {
            return Result.fail("这条指令要玩家来执行");
        }
        // 上帝视角 = 旁观者模式，也是「上帝工具」的一部分：卡开着的非房主（哪怕有 op）不许切。
        // 判定跟 sculpt / order / disaster 同一条口径（GodPermissions），文案也走同一处（GodAccess#denyMessage）。
        GodActionKind kind = !on && GameService.isTrial(source.getServer())
                ? GodActionKind.VIEW_GOD_OFF : GodActionKind.VIEW_GOD_ON;
        if (!GodPermissions.allowed(source, kind)) {
            return Result.fail(GodPermissions.denyMessage(source, kind));
        }
        if (!SandboxDimension.isSandbox(player.level())) {
            return Result.fail("你现在不在沙盘里，/worldbox god 只在沙盘里好使");
        }

        if (on) {
            player.setGameMode(GameType.SPECTATOR);
            return Result.ok("上帝视角：开（旁观者模式）");
        }

        ServerLevel level = (ServerLevel) player.level();
        BlockPos pos = player.blockPosition();
        int surface = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, pos.getX(), pos.getZ());
        player.setGameMode(GameType.CREATIVE);
        // 直接落到脚下这一列的地面上，不从高空自由落体，摔不着。
        player.teleportTo(level, pos.getX() + 0.5, surface, pos.getZ() + 0.5, player.getYRot(), player.getXRot());
        player.setDeltaMovement(Vec3.ZERO);
        player.fallDistance = 0.0F;
        player.getAbilities().mayfly = true;
        player.getAbilities().flying = false;
        player.onUpdateAbilities();
        return Result.ok("上帝视角：关（创造模式，已落到地面上）");
    }
}
