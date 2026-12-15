package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.sighs.apricityui.init.Element;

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
                AchievementToast.pushOnce(entry.id(),
                        HudText.tr("worldbox.ach.toast", HudText.tr(entry.nameKey())));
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
                + EndingClientState.describeCatalog() + "]\n"
                + layoutDebug();
    }

    /**
     * 探针：四块（结算 / 事件日志 / 成就 / 成就提示）+ 快捷栏那条底带，全部读真矩形，
     * 再把「两两有没有一块像素共用」算出来。
     *
     * <p><b>为什么不在 CSS 里算</b>：左右两块侧栏的宽高是 {@code OverlayBudget} 按视口分的，
     * 文档之间又读不到彼此的 DOM，只有在运行时把四份矩形摆到一起才判得准。
     * 门禁认 {@code 交叠=[]} 与 {@code 越界=[]} 两个字段。</p>
     */
    public static String layoutDebug() {
        double[] viewport = EndingPanel.viewport();
        if (viewport == null) {
            return "布局 来源=无";
        }
        int vw = (int) Math.round(viewport[0]);
        int vh = (int) Math.round(viewport[1]);
        GodPanelLayout.Box panel = toBox(EndingPanel.rootBox());
        GodPanelLayout.Box log = toBox(EventLogPanel.rootBox());
        GodPanelLayout.Box ach = toBox(AchievementListPanel.rootBox());
        GodPanelLayout.Box toast = toBox(AchievementToast.rootBox());
        GodPanelLayout.Box hotbar = GodPanelLayout.hotbar(vw, vh);

        List<String> clashes = new ArrayList<>();
        clash(clashes, "结算-日志", panel, log);
        clash(clashes, "结算-成就", panel, ach);
        clash(clashes, "结算-提示", panel, toast);
        clash(clashes, "日志-成就", log, ach);
        clash(clashes, "日志-提示", log, toast);
        clash(clashes, "成就-提示", ach, toast);
        clash(clashes, "结算-快捷栏", panel, hotbar);
        clash(clashes, "日志-快捷栏", log, hotbar);
        clash(clashes, "成就-快捷栏", ach, hotbar);
        clash(clashes, "提示-快捷栏", toast, hotbar);

        List<String> outside = new ArrayList<>();
        outside(outside, "结算", panel, vw, vh);
        outside(outside, "日志", log, vw, vh);
        outside(outside, "成就", ach, vw, vh);
        outside(outside, "提示", toast, vw, vh);

        return String.format(Locale.ROOT,
                "布局 来源=AUI 视口=%dx%d 结算=%s 日志=%s 成就=%s 提示=%s 快捷栏=%s 交叠=[%s] 越界=[%s]",
                vw, vh, text(panel), text(log), text(ach), text(toast), text(hotbar),
                String.join(",", clashes), String.join(",", outside));
    }

    private static GodPanelLayout.Box toBox(Element.DOMRect rect) {
        return rect == null ? null
                : new GodPanelLayout.Box(rect.x, rect.y, rect.width, rect.height);
    }

    private static String text(GodPanelLayout.Box box) {
        return box == null ? "(无)"
                : String.format(Locale.ROOT, "(%.1f,%.1f,%.1f,%.1f)",
                        box.x(), box.y(), box.w(), box.h());
    }

    private static void clash(List<String> out, String name,
                              GodPanelLayout.Box a, GodPanelLayout.Box b) {
        if (a != null && b != null && a.overlaps(b)) {
            out.add(name);
        }
    }

    private static void outside(List<String> out, String name,
                                GodPanelLayout.Box box, int vw, int vh) {
        if (box != null && (box.x() < 0 || box.y() < 0
                || box.right() > vw + 0.5 || box.bottom() > vh + 0.5)) {
            out.add(name);
        }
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
