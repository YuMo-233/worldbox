package com.yumo233.worldbox.client.ui;

import java.util.Set;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 终局结算 / 成就这一组的<b>总闸</b>（Item 304）：一块地方驱动三个 AUI 页面。
 *
 * <p>{@code SandboxHud#onClientTick} 只加一行 {@code EndingHud.tick();}，三个页面的建 / 拆 /
 * 刷新都在这里排队 —— 共享文件的改动面就那一行，别人改 HUD 时不至于撞车。</p>
 *
 * <p>本类还负责<b>成就提示的出队</b>：每 tick 比一次「已解锁集合」，新冒出来的成就押一条
 * 提示进 {@link AchievementToast}。第一次观察只建基线不弹 —— 否则一开局就把已经达成的**
 * 全部**一次性糊一屏。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class EndingHud {

    /** 上一 tick 观察到的已解锁集合（只认名册里的 id）。 */
    private static Set<String> seen = Set.of();

    /** 基线建了没：第一帧不弹提示。 */
    private static boolean baseline;

    private EndingHud() {}

    /** 每客户端 tick 调一次（{@code SandboxHud#onClientTick} 末尾）。 */
    public static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            EndingPanel.detach();
            AchievementListPanel.detach();
            AchievementToast.detach();
            seen = Set.of();
            baseline = false;
            return;
        }
        EndingPanel.tick();
        AchievementListPanel.tick();
        AchievementToast.tick();
        diffUnlocks();
    }

    /** 新解锁的成就押一条提示。 */
    private static void diffUnlocks() {
        Set<String> now = EndingClientState.unlockedIds();
        if (!baseline) {
            seen = now;
            baseline = true;
            return;
        }
        for (AchievementCatalog.Entry entry : AchievementCatalog.entries()) {
            if (now.contains(entry.id()) && !seen.contains(entry.id())) {
                AchievementToast.push(HudText.tr("worldbox.ach.toast", HudText.tr(entry.nameKey())));
            }
        }
        seen = now;
    }

    /** 探针：把三块读数一次打全（{@code /worldbox ending probe}）。返回多行文本。 */
    public static String describeAll() {
        return EndingPanel.rectDebug() + "\n"
                + AchievementListPanel.rectDebug() + "\n"
                + AchievementToast.rectDebug() + "\n"
                + "结算数据={" + (EndingClientState.ending() == null ? "无"
                        : EndingClientState.ending().kind()) + "} 预览="
                + (EndingClientState.isPreview() ? "是" : "否") + " 成就=["
                + EndingClientState.describeCatalog() + "]";
    }

    /** 断开连接 / 换存档：三块全清。 */
    public static void reset() {
        EndingPanel.detach();
        AchievementListPanel.detach();
        AchievementToast.reset();
        EndingClientState.reset();
        seen = Set.of();
        baseline = false;
        WorldBoxMod.LOGGER.info("[worldbox] 终局结算 / 成就状态已清空");
    }
}
