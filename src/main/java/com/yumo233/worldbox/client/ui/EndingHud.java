package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.sighs.apricityui.init.Document;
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
import com.yumo233.yumoai.api.AuiPaths;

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
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class EndingHud {

    /** 上一 tick 观察到的已解锁集合（只认名册里的 id）。 */
    private static Set<String> seen = Set.of();

    /** 基线建了没：第一帧不弹提示。 */
    private static boolean baseline;
    private static int observedRound = -1;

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
        // HUD 整个关掉时（F1 / 设置里关 HUD）三块都得拆：它们是各自独立的 AUI 文档，
        // 不在 AuiHud 的层里，AuiHud.tick() 拆不到它们（事件日志 item 144 就是栽在这儿）。
        // 这里只拆文档、不动数据 —— HUD 再打开时还是原来那份结算。
        SimSnapshot snapshot = SimClientState.snapshot();
        var game = GameUiClientState.snapshot();
        if (game != null && observedRound != game.round()) {
            observedRound = game.round();
            AchievementToast.reset();
            baseline = false;
        }
        if (snapshot != null && !snapshot.hud()) {
            EndingPanel.detach();
            AchievementListPanel.detach();
            AchievementToast.detach();
            return;
        }
        EndingPanel.tick();
        AchievementListPanel.tick();
        AchievementToast.tick();
        if (snapshot != null || EndingClientState.isPreview()) diffUnlocks();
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

    /** 布局诊断里出现的块（顺序就是读数里的字段顺序，也与 {@link #BLOCKS} 一致）。 */
    private static final List<String> BLOCK_NAMES = List.of("结算", "日志", "成就", "提示", "放置", "选中");

    /**
     * 探针：<b>所有在场面板</b>（结算 / 事件日志 / 成就 / 成就提示 / 建城放置框 / 选中面板）
     * 加快捷栏那条底带，全部读真矩形，再把「两两有没有一块像素共用」算出来。
     *
     * <p><b>为什么不在 CSS 里算</b>：左右两块侧栏的宽高是 {@code OverlayBudget} 按视口分的，
     * 文档之间又读不到彼此的 DOM，只有在运行时把几份矩形摆到一起才判得准。
     * 门禁认 {@code 交叠=[]} 与 {@code 越界=[]} 两个字段 —— 少算一块（比如放置框）就等于
     * 把「成就被框压住」这种事故漏过去，所以这里按<b>全组合</b>两两比，不再手写 10 对。</p>
     *
     * <p>视口不从结算文档取：结算没开时也要能报出布局（同屏可能只有成就 / 提示）。</p>
     */
    public static String layoutDebug() {
        int vw = viewportWidth();
        int vh = viewportHeight();
        List<GodPanelLayout.Box> boxes = new ArrayList<>();
        boxes.add(toBox(EndingPanel.rootBox()));
        boxes.add(toBox(EventLogPanel.rootBox()));
        boxes.add(toBox(AchievementListPanel.rootBox()));
        boxes.add(toBox(AchievementToast.rootBox()));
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
        double[] size = viewport();
        return size == null ? Minecraft.getInstance().getWindow().getGuiScaledWidth()
                : (int) Math.round(size[0]);
    }

    private static int viewportHeight() {
        double[] size = viewport();
        return size == null ? Minecraft.getInstance().getWindow().getGuiScaledHeight()
                : (int) Math.round(size[1]);
    }

    /** 在场的任意一个页面的视口（三块都拆了才返回 {@code null}）。 */
    private static double[] viewport() {
        double[] size = EndingPanel.viewport();
        if (size == null) {
            size = AchievementListPanel.viewport();
        }
        if (size == null) {
            size = AchievementToast.viewport();
        }
        return size;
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

    /**
     * 同屏会压住终局界面的弹窗矩形（建城放置确认框、选中信息面板）。
     *
     * <p>成就列表与成就提示据此让位：这两块都在右侧那一竖列上，CSS 算不出别人占了多少。</p>
     */
    public static List<GodPanelLayout.Box> blockers() {
        List<GodPanelLayout.Box> out = new ArrayList<>(2);
        GodPanelLayout.Box place = toBox(PlacementConfirmHud.rootBox());
        if (place != null) {
            out.add(place);
        }
        GodPanelLayout.Box selected = toBox(SelectionPanel.rootBox());
        if (selected != null) {
            out.add(selected);
        }
        return out;
    }

    /**
     * 提示条专用的遮挡集：在通用遮挡之外再算上成就列表本身。
     *
     * <p>列表与提示都是我们自己画的，两边各让各的会互相推着跑：列表按 {@link #blockers()}
     * 让位（里面没有提示），提示则必须避开列表 —— 512×288 那种小档上列表正挂在右栏，
     * 提示不看它就会直接压上去。只有单向依赖，不会成环。</p>
     */
    public static List<GodPanelLayout.Box> toastBlockers() {
        return toastBlockers(true);
    }

    static List<GodPanelLayout.Box> toastBlockers(boolean includeTools) {
        List<GodPanelLayout.Box> out = new ArrayList<>(blockers());
        // 聊天提示条高度会随引擎状态和缩放变化，只读当前可见区域。
        for (Document doc : Document.getAll()) {
            if (doc == null || doc.isDisposed() || !doc.isActive() || !AuiPaths.HUD_PATH.equals(doc.getPath())) continue;
            Element hint = doc.getElementById("ya-hud-panel");
            GodPanelLayout.Box box = hint == null ? null : toBox(hint.getBoundingClientRect());
            if (box != null) out.add(box);
        }
        GodPanelLayout.Box list = toBox(AchievementListPanel.rootBox());
        if (list != null) {
            out.add(list);
        }
        GodPanelLayout.Box royal = toBox(RoyalHud.activeBox());
        if (royal != null) out.add(royal);
        if (includeTools && GodPanel.visible()) {
            // 分类和钉住都在底板内，回话和快捷栏名称可能超出底板。
            Document tools = GodPanel.document();
            for (String id : List.of("god", "god-strip", "god-msg", "god-name")) {
                Element el = tools.getElementById(id);
                if (el == null || el.getClassList().contains("wb-hidden")) continue;
                GodPanelLayout.Box box = toBox(el.getBoundingClientRect());
                if (box != null) out.add(box);
            }
        }
        return out;
    }

    /** 断开连接 / 换存档：三块全清。 */
    public static void reset() {
        EndingPanel.detach();
        AchievementListPanel.detach();
        AchievementToast.reset();
        EndingClientState.reset();
        seen = Set.of();
        baseline = false;
        observedRound = -1;
        WorldBoxMod.LOGGER.info("[worldbox] 终局结算 / 成就状态已清空");
    }
}
