package com.yumo233.worldbox.client.ui;

import java.util.List;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.LayeredDraw;
import net.minecraft.resources.ResourceLocation;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 沙盘 HUD 的挂载点（工单 §2）。
 *
 * <p>画面本体已经交给 AUI（{@link AuiHud}）：顶部状态条和选中面板都是 HTML 页面。
 * 这个类只干三件事：</p>
 * <ol>
 *   <li>每 tick 把网络线程收到的快照搬进 {@link SimClientState}，再驱动 {@link AuiHud}；</li>
 *   <li>沙盘维度里把原版 HUD 各层包一层「什么都不画」，物品栏 / 血条 / 护甲 / 经验 / 准星 /
 *       聊天全隐（用 {@link RegisterGuiLayersEvent#wrapLayer}，不用取消 {@code RenderGuiEvent.Pre}
 *       ——那样会连带把 AUI 画 HUD 用的 Post 钩子一起杀掉）；</li>
 *   <li>AUI 页面万一没建出来时，兜底画一行纯文字，至少不至于什么都看不见。</li>
 * </ol>
 */
@OnlyIn(Dist.CLIENT)
public final class SandboxHud implements LayeredDraw.Layer {

    public static final ResourceLocation LAYER_ID =
            ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "sandbox_hud");

    /** 沙盘里要藏掉的原版 HUD 层（1.21.1 的全部 25 层，工单 §2「一律不显示」）。 */
    private static final List<ResourceLocation> VANILLA_LAYERS = List.of(
            VanillaGuiLayers.CAMERA_OVERLAYS,
            VanillaGuiLayers.CROSSHAIR,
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
    /** 进沙盘后继续清 toast 的 tick 数（约 5 秒），够覆盖原版延迟弹出的提示。 */
    private static final int TOAST_CLEAR_TICKS = 100;
    private static boolean wasSandbox;
    private static int toastClearTicks;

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

    /** 每 tick 把网络线程收到的快照搬进 {@link SimClientState}，再驱动 AUI 页面。 */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        SimClientState.frame();
        Minecraft minecraft = Minecraft.getInstance();
        boolean sandbox = SandboxDimension.isSandbox(minecraft.level);
        if (sandbox && !wasSandbox) {
            // 新手教程提示（"Move with W, A, S and D"）是 toast，不走那 25 个 HUD 层，wrapLayer 拦不住。
            // 进沙盘先把它们清掉；刚进门的几秒里原版还可能补弹一条，所以留一小段窗口继续清。
            toastClearTicks = TOAST_CLEAR_TICKS;
            WorldBoxMod.LOGGER.info("worldbox: 进沙盘维度，清掉原版提示弹窗（toast）");
        }
        wasSandbox = sandbox;
        if (toastClearTicks > 0 && sandbox) {
            minecraft.getToasts().clear();
            toastClearTicks--;
        }
        AuiHud.tick();
    }

    /**
     * 兜底层：AUI 页面可用时什么都不画；不可用时退回纯文字，免得 HUD 整个消失。
     */
    @Override
    public void render(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || !snapshot.hud() || AuiHud.available()) {
            return;
        }
        renderTopBar(graphics, minecraft, snapshot);
        renderSelectedPanel(graphics, minecraft, snapshot);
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
            text.append(" · 下次推进 ").append(String.format("%.1fs", seconds));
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
            lines.add("未选中（左键点城/军队，Tab 切城）");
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