package com.yumo233.worldbox.client.ui;

import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.LayeredDraw;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.Mth;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 顶部 HUD + 左上角选中面板（M4 的第四样画面）。
 *
 * <p>顶部一行：{@code 第 N 天 · 速度 x2 · 城 5 座 · 在外军队 2 支 · 下次推进 0.8s}，
 * 暂停时显示「已暂停」。左上角是选中面板：选城时列城名 / 王国 / 人口 / 粮食 / 兵力 / 幸福 /
 * 科技 / 等级 / 城墙 / 疆域半径 / 坐标，选军队时列王国 / 兵力 / 出发城 / 目标城 / 是否行军 / 坐标。
 * 切换选中立刻换内容（本地乐观更新，不用等服务端往返）。</p>
 *
 * <p>用 {@link RegisterGuiLayersEvent#registerAboveAll} 挂在原版 HUD 最上面；整层只在
 * 「沙盘维度 + 收到快照 + {@code /worldbox ui hud on}」时画东西，平时是空的。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class SandboxHud implements LayeredDraw.Layer {

    public static final ResourceLocation LAYER_ID =
            ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "sandbox_hud");

    private static final SandboxHud INSTANCE = new SandboxHud();
    private static final int MARGIN = 6;
    private static final int LINE_HEIGHT = 10;

    private SandboxHud() {}

    /** 在客户端构造时调到 mod 总线：{@code container.getEventBus().addListener(SandboxHud::register);} */
    public static void register(net.neoforged.bus.api.IEventBus modBus) {
        modBus.addListener(SandboxHud::onRegisterGuiLayers);
    }

    public static void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        event.registerAboveAll(LAYER_ID, INSTANCE);
    }

    /** 每 tick 把网络线程收到的快照搬进 {@link SimClientState}（点选逻辑也靠它）。 */
    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        SimClientState.frame();
    }

    @Override
    public void render(GuiGraphics graphics, net.minecraft.client.DeltaTracker deltaTracker) {
        SimClientState.frame();
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            return;
        }
        // 城市名牌先画（会被顶栏和选中面板压住），HUD 永远在最上层
        CityLabelRenderer.render(graphics);
        if (snapshot.hud()) {
            renderTopBar(graphics, minecraft, snapshot);
            renderSelectedPanel(graphics, minecraft, snapshot);
        }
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

    /** 顶部栏宽（调试用）。 */
    static int topBarWidth(Minecraft minecraft, SimSnapshot snapshot) {
        return Mth.clamp(minecraft.font.width("第 " + snapshot.day() + " 天 · 速度 x4 · 城 999 座 · 在外军队 64 支 · 下次推进 0.0s"), 0, 10000);
    }
}