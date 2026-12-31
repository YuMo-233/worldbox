package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.sighs.apricityui.init.Element;

import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.setup.PlacementConfirmHud;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/** 驱动终局结算界面并汇总其布局探针。 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class EndingHud {

    private EndingHud() {}

    /** 每客户端 tick 调一次（{@code SandboxHud#onClientTick} 末尾）。 */
    public static void tick() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            EndingPanel.detach();
            return;
        }
        // 结算文档自行管理，HUD 关闭时在这里拆除它。
        // 这里只拆文档、不动数据 —— HUD 再打开时还是原来那份结算。
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot != null && !snapshot.hud()) {
            EndingPanel.detach();
            return;
        }
        EndingPanel.tick();
    }

    /** 探针：终局结算的数据和布局读数。 */
    public static String describeAll() {
        return EndingPanel.rectDebug() + "\n"
                + "结算数据={" + (EndingClientState.ending() == null ? "无"
                        : EndingClientState.ending().kind()) + "} 预览="
                + (EndingClientState.isPreview() ? "是" : "否") + "\n"
                + layoutDebug();
    }

    /** 布局探针中的面板顺序。 */
    private static final List<String> BLOCK_NAMES = List.of("结算", "日志", "放置", "选中");

    /** 读取在场面板与快捷栏的矩形，检查交叠和视口越界。 */
    public static String layoutDebug() {
        int vw = viewportWidth();
        int vh = viewportHeight();
        List<GodPanelLayout.Box> boxes = new ArrayList<>();
        boxes.add(toBox(EndingPanel.rootBox()));
        boxes.add(toBox(EventLogPanel.rootBox()));
        boxes.add(toBox(PlacementConfirmHud.rootBox()));
        boxes.add(toBox(SelectionPanel.rootBox()));
        GodPanelLayout.Box hotbar = GodPanelLayout.hotbar(vw, vh);
        boolean any = false;
        for (GodPanelLayout.Box box : boxes) {
            any |= box != null;
        }
        if (!any) {
            // 一块都没挂（空态 / HUD 关着）：还是把视口报出来 —— 门禁靠「来源=无」认这一档，
            // 顺手带上视口，省得再猜这一帧是按多大视口算的。
            return String.format(Locale.ROOT, "布局 来源=无 视口=%dx%d", vw, vh);
        }

        List<String> clashes = new ArrayList<>();
        for (int i = 0; i < boxes.size(); i++) {
            for (int j = i + 1; j < boxes.size(); j++) {
                clash(clashes, BLOCK_NAMES.get(i) + "-" + BLOCK_NAMES.get(j),
                        boxes.get(i), boxes.get(j));
            }
            clash(clashes, BLOCK_NAMES.get(i) + "-快捷栏", boxes.get(i), hotbar);
        }

        List<String> outside = new ArrayList<>();
        for (int i = 0; i < boxes.size(); i++) {
            outside(outside, BLOCK_NAMES.get(i), boxes.get(i), vw, vh);
        }

        StringBuilder out = new StringBuilder();
        out.append(String.format(Locale.ROOT, "布局 来源=AUI 视口=%dx%d", vw, vh));
        for (int i = 0; i < boxes.size(); i++) {
            out.append(' ').append(BLOCK_NAMES.get(i)).append('=').append(text(boxes.get(i)));
        }
        out.append(" 快捷栏=").append(text(hotbar));
        out.append(" 交叠=[").append(String.join(",", clashes)).append(']');
        out.append(" 越界=[").append(String.join(",", outside)).append(']');
        return out.toString();
    }

    /** 布局诊断用的视口宽：先问在场的页面，都没有再退回窗口的逻辑尺寸。 */
    private static int viewportWidth() {
        double[] size = EndingPanel.viewport();
        return size == null ? Minecraft.getInstance().getWindow().getGuiScaledWidth()
                : (int) Math.round(size[0]);
    }

    private static int viewportHeight() {
        double[] size = EndingPanel.viewport();
        return size == null ? Minecraft.getInstance().getWindow().getGuiScaledHeight()
                : (int) Math.round(size[1]);
    }

    static GodPanelLayout.Box toBox(Element.DOMRect rect) {
        return rect == null || rect.width <= 0 || rect.height <= 0 ? null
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

    /**
     * 断开连接 / 换存档：整份状态清一次。
     *
     * <p>为什么挂在登出事件上而不是靠 tick 判空：{@code tick()} 只在「在沙盘世界里」那一支被
     * {@code SandboxHud} 调到，退回主菜单以后就没人跑了 —— 上一局的结算数据会一直躺在静态字段里，
     * 进下一个存档时先显示上一局的胜者。{@link #reset()} 写了却没人调，等于没写。</p>
     */
    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        reset();
    }

    /** 断开连接 / 换存档时清除结算界面和数据。 */
    public static void reset() {
        EndingPanel.detach();
        EndingClientState.reset();
        WorldBoxMod.LOGGER.info("[worldbox] 终局结算状态已清空");
    }
}
