package com.yumo233.worldbox.client.ui;

import java.util.List;

import net.minecraft.client.DeltaTracker;
import com.yumo233.yumoai.client.photo.PhotoModeClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.LayeredDraw;
import net.minecraft.resources.ResourceLocation;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.ViewState.Phase;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 沙盘 HUD 的挂载点（工单 §2）。
 *
 * <p>画面本体已经交给 AUI（{@link AuiHud}）：顶部状态条和选中面板都是 HTML 页面。
 * 这个类只干三件事：</p>
 * <ol>
 *   <li>每 tick 把网络线程收到的快照搬进 {@link SimClientState}，再驱动 {@link AuiHud}；</li>
 *   <li>沙盘维度里把原版 HUD 各层包一层「什么都不画」，物品栏 / 血条 / 护甲 / 经验 / 聊天
 *       全隐（用 {@link RegisterGuiLayersEvent#wrapLayer}，不用取消 {@code RenderGuiEvent.Pre}
 *       ——那样会连带把 AUI 画 HUD 用的 Post 钩子一起杀掉）。<b>准星不在这个名单里</b>：
 *       它按视角段开关（俯瞰段藏、近景段画），归 {@code GuiMixin} 管（ADR 0016 §3）；</li>
 *   <li>AUI 页面万一没建出来时，兜底画一行纯文字，至少不至于什么都看不见。</li>
 * </ol>
 */
@OnlyIn(Dist.CLIENT)
public final class SandboxHud implements LayeredDraw.Layer {

    public static final ResourceLocation LAYER_ID =
            ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "sandbox_hud");

    /**
     * 沙盘里要藏掉的原版 HUD 层（1.21.1 里除了准星以外的 24 层，工单 §2「一律不显示」）。
     *
     * <p>准星刻意不在里面：近景段要看得见准星（像原版一样），俯瞰段才藏——那由
     * {@code GuiMixin} 按视角段决定（ADR 0016 §3）。</p>
     */
    private static final List<ResourceLocation> VANILLA_LAYERS = List.of(
            VanillaGuiLayers.CAMERA_OVERLAYS,
            VanillaGuiLayers.HOTBAR,
            VanillaGuiLayers.JUMP_METER,
            VanillaGuiLayers.EXPERIENCE_BAR,
            VanillaGuiLayers.PLAYER_HEALTH,
            VanillaGuiLayers.ARMOR_LEVEL,
            VanillaGuiLayers.FOOD_LEVEL,
            VanillaGuiLayers.VEHICLE_HEALTH,
            VanillaGuiLayers.AIR_LEVEL,
            VanillaGuiLayers.SELECTED_ITEM_NAME,
            VanillaGuiLayers.SPECTATOR_TOOLTIP,
            VanillaGuiLayers.EXPERIENCE_LEVEL,
            VanillaGuiLayers.EFFECTS,
            VanillaGuiLayers.BOSS_OVERLAY,
            VanillaGuiLayers.SLEEP_OVERLAY,
            VanillaGuiLayers.DEMO_OVERLAY,
            VanillaGuiLayers.DEBUG_OVERLAY,
            VanillaGuiLayers.SCOREBOARD_SIDEBAR,
            VanillaGuiLayers.OVERLAY_MESSAGE,
            VanillaGuiLayers.TITLE,
            VanillaGuiLayers.CHAT,
            VanillaGuiLayers.TAB_LIST,
            VanillaGuiLayers.SUBTITLE_OVERLAY,
            VanillaGuiLayers.SAVING_INDICATOR);

    private static final SandboxHud INSTANCE = new SandboxHud();
    private static final int MARGIN = 6;
    private static final int LINE_HEIGHT = 10;
    /** 上一 tick 是否在沙盘：只用来在刚进沙盘时打一条日志。 */
    private static boolean wasSandbox;

    private SandboxHud() {}

    /** 在客户端构造时调到 mod 总线：{@code container.getEventBus().addListener(SandboxHud::register);} */
    public static void register(IEventBus modBus) {
        modBus.addListener(SandboxHud::onRegisterGuiLayers);
    }

    public static void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        int wrapped = 0;
        for (ResourceLocation id : VANILLA_LAYERS) {
            try {
                event.wrapLayer(id, original -> (graphics, delta) -> {
                    if (SandboxDimension.isSandbox(Minecraft.getInstance().level)) {
                        return;
                    }
                    original.render(graphics, delta);
                });
                wrapped++;
            } catch (IllegalArgumentException exception) {
                // 该版本没有这一层：跳过就行，不影响别的层
                WorldBoxMod.LOGGER.warn("worldbox: 原版 HUD 层 {} 不存在，跳过隐藏", id);
            }
        }
        WorldBoxMod.LOGGER.info("worldbox: 沙盘维度里隐藏原版 HUD 层 {}/{}", wrapped, VANILLA_LAYERS.size());
        event.registerAboveAll(LAYER_ID, INSTANCE);
    }

    /** 每帧按刚画出的目标位置移动详情。 */
    @SubscribeEvent
    public static void beforeGui(RenderGuiEvent.Pre event) {
        SelectionPanel.follow(Minecraft.getInstance());
    }

    /** 每 tick 把网络线程收到的快照搬进 {@link SimClientState}，再驱动 AUI 页面。 */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        SimClientState.frame();
        Minecraft minecraft = Minecraft.getInstance();
        boolean sandbox = SandboxDimension.isSandbox(minecraft.level);
        CouncilMap.updateWorld(minecraft);
        // 新手教程提示（"Move with W, A, S and D"）是 toast，不走那 25 个 HUD 层，wrapLayer 拦不住。
        // 原版在进维度后还会补弹，时间窗堵不住；ToastComponent 1.21.1 没有查询接口，
        // 所以沙盘里直接每 tick clear（本 mod 不用 toast，清掉不会误伤自己）。
        if (sandbox) {
            minecraft.getToasts().clear();
        }
        if (sandbox && !wasSandbox) {
            WorldBoxMod.LOGGER.info("worldbox: 进沙盘维度，清掉原版提示弹窗（toast）");
        }
        if (!sandbox) {
            // 离开沙盘：瞄准态不该留着（回来也不该还拿着上一次的能力）
            GodAim.clear();
        }
        wasSandbox = sandbox;
        if (sandbox && PhotoModeClient.active()) {
            if (AuiHud.available()) AuiHud.dispose();
            return;
        }
        AuiHud.tick();
        CommandReceipts.tick(minecraft);
        // 事件日志（item 97）与选中信息面板（item 98）：各管各的文档，各看各的开关位。
        // item 144：事件日志还要服从 hud 总开关——hud 关着时 AuiHud.tick() 刚把它的文档拆掉，
        // 再调它的 tick() 就会每 tick 重建一份裸文档盖屏。这里跟 AuiHud 同一条件先挡一道，
        // 面板自己那层闸门见 EventLogTickGate。
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot != null && snapshot.hud()) {
            EventLogPanel.tick();
        }
        SelectionPanel.tick();
        // 上帝面板（Item 200 / Item 249）：有 HUD 就常驻显示，上帝权限只决定能力段显不显
        // （两档：显示设置栏对所有人开，能力段收 godAllowed）——口径在 GodPanel.tick()。
        GodPanel.tick();
        EndingHud.tick();
    }

    /**
     * 兜底层：AUI 页面可用时什么都不画；不可用时退回纯文字，免得 HUD 整个消失。
     *
     * <p>唯一的例外是「视角被强制」提示行：它必须在 AUI 可用时也画，因为平时能看见的 HUD
     * 就是 AUI，提示只放在兜底分支等于永远看不见（Item 88）。</p>
     */
    @Override
    public void render(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || PhotoModeClient.active() || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        CouncilMap.updateWorld(minecraft);
        CouncilMapOverlay.render(graphics, minecraft);
        renderForcedBanner(graphics, minecraft);
        // Item 299：上帝能力的瞄准态（光标处落点指示 + 落点读数日志）
        GodAim.render(graphics, minecraft);
        // Item 403 Phase 5：鼠标拖拽圈地选框（画在 AUI 兜底早退之前，拖框时一定看得见）
        AreaSelectOverlay.render(graphics, minecraft);
        CommandReceipts.render(graphics, minecraft);
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || !snapshot.hud() || AuiHud.available()) {
            return;
        }
        renderTopBar(graphics, minecraft, snapshot);
        renderSelectedPanel(graphics, minecraft, snapshot);
    }

    /**
     * 视角被 {@code /worldbox view force overview|near} 按住时常驻的一行提示。
     *
     * <p>为什么要有：force 是调试口子，脚本发完忘了收尾的话，相机降到近景高度仍然按 forced
     * 跑俯瞰——真方块层被藏、精灵按 4 倍格宽画，屏幕上就是一片巨大的像素房子，
     * 看上去像渲染坏了，实际只是状态机被人按住。auto 时不出现。</p>
     *
     * <p>位置刻意「单独一行」：不塞进顶部状态条（那是 AUI 的页面，改文案要动 HTML），
     * 也不跟左上角选中面板抢位置，放在状态条下面、屏幕水平居中的一行。</p>
     */
    private static void renderForcedBanner(GuiGraphics graphics, Minecraft minecraft) {
        Phase forced = ViewState.get().forced();
        if (forced == null) {
            return;
        }
        String line = "视角被强制：" + forced.name() + "（/worldbox view force auto 恢复）";
        int width = minecraft.font.width(line);
        int x = (minecraft.getWindow().getGuiScaledWidth() - width) / 2;
        // AUI 状态条是 fixed top:8px、chip 约 20px 高（hud.css），占到 28 左右；
        // 这一行压到它下面，别叠在一起。
        int y = MARGIN + LINE_HEIGHT * 3;
        // 底色比普通状态条更实一点，让这行「跳出来」；字号和字色跟现有 HUD 一致
        graphics.fill(x - 4, y - 2, x + width + 4, y + LINE_HEIGHT, 0xC0000000);
        graphics.drawString(minecraft.font, line, x, y, 0xFFFFFFFF, true);
    }

    private static void renderTopBar(GuiGraphics graphics, Minecraft minecraft, SimSnapshot snapshot) {
        StringBuilder text = new StringBuilder();
        text.append("第 ").append(snapshot.day()).append(" 天 · ");
        if (snapshot.speed() == 0) {
            text.append("已暂停");
        } else {
            text.append("速度 x").append(snapshot.speed());
        }
        text.append(" · 城 ").append(snapshot.cities().size()).append(" 座");
        text.append(" · 在外军队 ").append(snapshot.armies().size()).append(" 支");
        if (snapshot.speed() != 0) {
            double seconds = SimClientState.countdownMillis() / 1000.0;
            text.append(" · 下次推进 ").append(Math.max(0L, Math.round(seconds))).append("s");
        }
        String line = text.toString();
        int width = minecraft.font.width(line);
        int x = (minecraft.getWindow().getGuiScaledWidth() - width) / 2;
        graphics.fill(x - 4, MARGIN - 2, x + width + 4, MARGIN + LINE_HEIGHT, 0x90000000);
        graphics.drawString(minecraft.font, line, x, MARGIN, 0xFFFFFFFF, true);
    }

    private static void renderSelectedPanel(GuiGraphics graphics, Minecraft minecraft, SimSnapshot snapshot) {
        int kind = SimClientState.selectedKind();
        int id = SimClientState.selectedId();
        List<String> lines = new java.util.ArrayList<>();
        if (kind == SimSnapshot.SELECT_CITY) {
            SimSnapshot.CityInfo city = snapshot.city(id);
            if (city == null) {
                lines.add("城市 #" + id + "（已不存在）");
            } else {
                lines.add("城市 #" + city.id() + " " + city.name());
                lines.add("王国: " + polityName(snapshot, city.polityId()));
                lines.add("人口: " + city.population() + "  粮食: " + city.food());
                lines.add("兵力: " + city.troops() + "  幸福: " + city.happiness());
                lines.add("科技: " + city.tech() + "  等级: " + city.tier());
                lines.add("城墙: " + city.walls() + "  疆域半径: " + city.territoryRadius());
                lines.add("坐标: " + city.x() + ", " + city.z());
            }
        } else if (kind == SimSnapshot.SELECT_ARMY) {
            SimSnapshot.ArmyInfo army = snapshot.army(id);
            if (army == null) {
                lines.add("军队 #" + id + "（已不存在）");
            } else {
                lines.add("军队 #" + army.id());
                lines.add("王国: " + polityName(snapshot, army.polityId()));
                lines.add("兵力: " + army.strength());
                lines.add("出发城: " + cityName(snapshot, army.homeCityId()));
                lines.add("目标城: " + (army.marching() && army.targetCityId() != 0
                        ? cityName(snapshot, army.targetCityId()) : "无"));
                lines.add("行军: " + (army.marching() ? "是" : "否"));
                lines.add("坐标: " + army.x() + ", " + army.z());
            }
        } else {
            lines.add("未选中（左键点城/军队，G 切城）");
        }

        int width = 0;
        for (String line : lines) {
            width = Math.max(width, minecraft.font.width(line));
        }
        int height = lines.size() * LINE_HEIGHT;
        int left = MARGIN;
        int top = MARGIN + LINE_HEIGHT + 6;
        graphics.fill(left - 3, top - 2, left + width + 5, top + height + 1, 0x90000000);
        for (int i = 0; i < lines.size(); i++) {
            graphics.drawString(minecraft.font, lines.get(i), left, top + i * LINE_HEIGHT, 0xFFFFFFFF, true);
        }
    }

    private static String polityName(SimSnapshot snapshot, int polityId) {
        SimSnapshot.PolityInfo polity = snapshot.polity(polityId);
        return polity == null ? "无" : polity.name();
    }

    private static String cityName(SimSnapshot snapshot, int cityId) {
        if (cityId == 0) {
            return "无";
        }
        SimSnapshot.CityInfo city = snapshot.city(cityId);
        return city == null ? "#" + cityId : city.name();
    }
}
