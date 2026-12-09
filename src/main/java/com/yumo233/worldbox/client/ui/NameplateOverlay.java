package com.yumo233.worldbox.client.ui;

import java.util.List;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.LayeredDraw;
import net.minecraft.resources.ResourceLocation;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ui.NameplateTextLayout.Entry;
import com.yumo233.worldbox.client.ui.NameplateTextLayout.FontMetrics;
import com.yumo233.worldbox.client.ui.NameplateTextLayout.Layout;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 名牌的文字与纹章层（item 184 照《世界盒子》原作重做）。
 *
 * <p>一块牌上只有<b>一行</b>：城牌是 {@code <城名> <人口>}，军牌是 {@code 军队 <编号> → <目的地>}，
 * 文字取该王国的颜色，飘带与纹章圆盘由 {@link NameplateRenderer} 在世界层画，这里只画飘带上
 * 的字和纹章里的小图案。</p>
 *
 * <p>为什么字要挪到 GUI 层：世界空间里「1 个字体像素 = 牌面像素 × 距离系数」算出来是 1.875 这种
 * 非整数倍，汉字笔画一会儿 1 像素一会儿 2 像素，糊成一坨；GUI 层里 pose 的缩放是「整数个设备像素 /
 * GUI 缩放」（{@link Layout#nameScaleFactor()}），乘上整数 GUI 缩放就是 <b>整数个设备像素</b>，
 * 和「视角被强制…」提示行同款清晰。版面数学全在 {@link NameplateTextLayout}（纯函数，单测覆盖），
 * 这里只负责画。</p>
 *
 * <p>图标走 {@link GuiGraphics#blit} 直接画 72×72 的高清 Twemoji（贴图 {@code .png.mcmeta} 里
 * {@code blur=true}，线性过滤缩小）。</p>
 *
 * <p>层级：注册在 <b>GUI 层列表的最底（index 0，z = 0）</b>。ApricityUI 的 HUD 面板
 * 不在 {@code RegisterGuiLayersEvent} 里，而是在 {@code RenderGuiEvent.Post} 用自家 pass
 * 画（z 从 1.0 起），比 {@code SandboxHud}、{@code PlacementOverlay} 都晚，
 * 所以所有 AUI 面板天然盖在名牌上面（item 175）。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class NameplateOverlay implements LayeredDraw.Layer {

    public static final ResourceLocation LAYER_ID =
            ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "nameplate_text");

    /** Twemoji 官方 PNG 的边长（72×72）。 */
    public static final int ICON_TEXTURE_SIZE = 72;

    /** 纹章里的小图案：普通城是城徽，首都戴冠，军队用军徽。 */
    private static final ResourceLocation ICON_CITY = icon("city");
    private static final ResourceLocation ICON_CROWN = icon("crown");
    private static final ResourceLocation ICON_ARMY = icon("army");

    /** 本帧要画的牌（世界层每帧在 AFTER_LEVEL 阶段发过来，GUI 层随后照着画）。 */
    private static List<Entry> entries = List.of();

    private NameplateOverlay() {
    }

    public static void register(IEventBus modBus) {
        modBus.addListener(NameplateOverlay::onRegisterGuiLayers);
    }

    public static void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        // 必须是最底一层（index 0）：AUI 面板不在 RegisterGuiLayersEvent 里，而是在
        // RenderGuiEvent.Post 用自家 pass 画，z 从 GLOBAL_DOCUMENT_Z_OFFSET=1.0 起。
        // 名牌原来 registerAboveAll（z ≈ 200×(层数-1)），比面板近得多，于是盖在事件日志、
        // 选择面板、确认框上（item 175）。registerBelowAll → z = 0 < 1.0，所有 AUI 文档
        // 一口气全压在名牌上面，不用逐个面板打补丁。
        event.registerBelowAll(LAYER_ID, new NameplateOverlay());
    }

    /** 世界层每帧调用一次：把这一帧真正画出来的牌交过来（空表 = 这帧没有牌）。 */
    public static void publish(List<Entry> next) {
        entries = List.copyOf(next);
    }

    public static void clear() {
        entries = List.of();
    }

    public static List<Entry> published() {
        return entries;
    }

    @Override
    public void render(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        if (entries.isEmpty()) {
            return;
        }
        int guiScale = Math.max(1, (int) Math.round(minecraft.getWindow().getGuiScale()));
        Font font = minecraft.font;
        for (Entry entry : entries) {
            draw(graphics, font, entry, guiScale);
        }
    }

    private static void draw(GuiGraphics graphics, Font font, Entry entry, int guiScale) {
        // 四个字段量的都是「几个字体像素宽」，与渲染器算飘带宽度时喂的同一套数字
        FontMetrics metrics = new FontMetrics(
                font.width(entry.name()),
                font.width(Integer.toString(entry.population())),
                font.width(Integer.toString(entry.troops())),
                entry.target().isEmpty() ? 0 : font.width(entry.target()));
        Layout layout = NameplateTextLayout.layout(entry, guiScale, metrics);
        if (layout == null) {
            // 牌太小（贴脸）或贴图还没就绪：不画字，别糊成一团
            return;
        }

        // 纹章里的小图案：首都戴冠，普通城用城徽，军队用军徽
        ResourceLocation crestIcon = entry.kind() == NameplateRenderer.KIND_CITY
                ? (entry.capital() ? ICON_CROWN : ICON_CITY)
                : ICON_ARMY;
        blitIcon(graphics, crestIcon, layout.crestX(), layout.crestY(), layout.crestSize(), guiScale);

        // 城名（王国色 + 深色投影，原版点阵字）
        String name = font.plainSubstrByWidth(entry.name(), layout.nameMaxFontPx());
        drawText(graphics, font, name, layout.nameX(), layout.nameY(), layout.textColor(),
                layout.nameDevicePerFontPixel(), guiScale);

        if (entry.kind() == NameplateRenderer.KIND_CITY) {
            // 人口：与城名同一行、同一王国色，中间空一格
            drawText(graphics, font, Integer.toString(entry.population()), layout.popX(), layout.popY(),
                    layout.textColor(), layout.rowDevicePerFontPixel(), guiScale);
        } else if (layout.drawTarget()) {
            // 「→ 目的地」：原作军牌没有这一段，是 WorldBox 的既有表达，照旧保留
            drawText(graphics, font, "→", layout.arrowX(), layout.targetY(), layout.textColor(),
                    layout.rowDevicePerFontPixel(), guiScale);
            String target = font.plainSubstrByWidth(entry.target(), layout.targetMaxFontPx());
            drawText(graphics, font, target, layout.targetX(), layout.targetY(), layout.textColor(),
                    layout.rowDevicePerFontPixel(), guiScale);
        }
    }

    /**
     * 按整数设备像素画文字：先把左上角挪到整数设备像素，再用 pose 放大
     * {@code devPerFont / guiScale} 倍（pose 的单位是 GUI 像素，乘上 GUI 缩放正好是
     * {@code devPerFont} 个设备像素/字体像素，整数 → 笔画不糊）。
     */
    private static void drawText(GuiGraphics graphics, Font font, String text, int xDev, int yDev, int color,
            int devPerFont, int guiScale) {
        if (text.isEmpty()) {
            return;
        }
        float scale = devPerFont / (float) Math.max(1, guiScale);
        graphics.pose().pushPose();
        graphics.pose().translate(xDev / (float) guiScale, yDev / (float) guiScale, 0F);
        graphics.pose().scale(scale, scale, 1F);
        graphics.drawString(font, text, 0, 0, color, true);
        graphics.pose().popPose();
    }

    /** 高清图标：72×72 的 Twemoji 缩到目标尺寸画（贴图 .mcmeta 里 blur=true，线性过滤）。 */
    private static void blitIcon(GuiGraphics graphics, ResourceLocation texture, int xDev, int yDev, int sizeDev,
            int guiScale) {
        int size = Math.max(1, Math.round(sizeDev / (float) guiScale));
        graphics.pose().pushPose();
        graphics.pose().translate(xDev / (float) guiScale, yDev / (float) guiScale, 0F);
        graphics.blit(texture, 0, 0, size, size, 0F, 0F,
                ICON_TEXTURE_SIZE, ICON_TEXTURE_SIZE, ICON_TEXTURE_SIZE, ICON_TEXTURE_SIZE);
        graphics.pose().popPose();
    }

    private static ResourceLocation icon(String name) {
        return ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "textures/gui/icons/" + name + ".png");
    }
}