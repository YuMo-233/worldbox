package com.yumo233.worldbox.client.ui;

import java.util.List;

import com.mojang.blaze3d.systems.RenderSystem;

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
import com.yumo233.worldbox.client.ui.NameplateTextLayout.AllyBlockRects;
import com.yumo233.worldbox.client.ui.NameplateTextLayout.Entry;
import com.yumo233.worldbox.client.ui.NameplateTextLayout.FontMetrics;
import com.yumo233.worldbox.client.ui.NameplateTextLayout.Layout;
import com.yumo233.worldbox.client.ui.NameplateTextLayout.Rect;
import com.yumo233.worldbox.client.ui.NameplateTextLayout.VassalTierRects;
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

    /** 「+N」展开名单面板的配色（Item 220）：底板半透明近黑、描边近黑，字与「+N」同款白。 */
    private static final int ALLY_LIST_BG = 0xE6101419;
    private static final int ALLY_LIST_RIM = 0xFF0A0D12;
    private static final int ALLY_LIST_TEXT = 0xFFFFFFFF;
    private static final int ALLY_LIST_TITLE = 0xFFB8C4D4;

    /** 本帧要画的牌（世界层每帧在 AFTER_LEVEL 阶段发过来，GUI 层随后照着画）。 */
    private static List<Entry> entries = List.of();


    /** 本帧没画出来的牌数（世界层每帧交过来，是「实际收集 − 实际画出」的真实差值）。 */
    private static int culled = 0;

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
    public static void publish(List<Entry> next, int culledCount) {
        entries = List.copyOf(next);
        culled = Math.max(0, culledCount);
    }

    public static void clear() {
        entries = List.of();
        badges = List.of();
        targets = List.of();
        culled = 0;
    }

    /**
     * 挤不下时退化的纹章点（item 296 §5）：屏幕坐标（设备像素）+ 王国色 + 一个字。
     *
     * <p>为什么不画成飘带：牌都摆不开了，再加一块飘带只会更糊；一个方块 + 首字足够说明
     * 「这儿有个东西」，而且不吃世界几何。</p>
     */
    public record Badge(int x, int y, int color, String label, int kind, int id) {}

    record Target(int kind, int id, double left, double top, double width, double height) {
        boolean contains(double x, double y) {
            return x >= left && x < left + width && y >= top && y < top + height;
        }
    }

    private static List<Target> targets = List.of();

    static void publishTargets(List<Target> next) {
        targets = List.copyOf(next);
    }

    static Target displayed(int kind, int id) {
        for (var target : targets) {
            if (target.kind() == kind && target.id() == id) return target;
        }
        return null;
    }

    static Target pick(Minecraft minecraft, double x, double y) {
        if (minecraft.options.hideGui || com.yumo233.yumoai.client.photo.PhotoModeClient.active()) return null;
        for (int i = badges.size() - 1; i >= 0; i--) {
            Badge badge = badges.get(i);
            int textWidth = minecraft.font.width(badge.label());
            if (x >= badge.x() - 2 && x < badge.x() + 3 + textWidth
                    && y >= badge.y() - 2 && y < badge.y() - 2 + minecraft.font.lineHeight) {
                return new Target(badge.kind(), badge.id(), 0, 0, 0, 0);
            }
        }
        return hit(targets, x, y);
    }

    static Target hit(List<Target> shown, double x, double y) {
        for (int i = shown.size() - 1; i >= 0; i--) {
            Target target = shown.get(i);
            if (target.contains(x, y)) return target;
        }
        return null;
    }

    /** 这一帧要画的纹章点（{@link NameplateRenderer} 每帧全量换一次）。 */
    private static List<Badge> badges = List.of();

    /** 世界层把这一帧的纹章点交过来（空表 = 这一帧没有挤不下的牌）。 */
    public static void publishBadges(List<Badge> next) {
        badges = next == null ? List.of() : List.copyOf(next);
    }

    /** 探针读这一帧的纹章点。 */
    public static List<Badge> publishedBadges() {
        return badges;
    }

    public static List<Entry> published() {
        return entries;
    }

    @Override
    public void render(GuiGraphics graphics, DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || com.yumo233.yumoai.client.photo.PhotoModeClient.active()
                || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        if (entries.isEmpty() && badges.isEmpty() && culled == 0) {
            return;
        }
        int guiScale = Math.max(1, (int) Math.round(minecraft.getWindow().getGuiScale()));
        int guiWidth = minecraft.getWindow().getGuiScaledWidth();
        int guiHeight = minecraft.getWindow().getGuiScaledHeight();
        Font font = minecraft.font;
        for (Entry entry : entries) {
            draw(graphics, font, entry, guiScale, guiWidth, guiHeight);
        }
        // 被挤掉的牌：一个王国色小方块 + 名字首字（item 296 §5）
        for (Badge badge : badges) {
            drawBadge(graphics, font, badge, guiScale);
        }

        drawCullCount(graphics, font, guiScale, guiHeight);
    }

    /**
     * 一块牌的字与图标。分工是定死的：
     *
     * <ul>
     *   <li><b>普通城</b>：圆形纹章里叠高清城图标（{@code city.png}）。</li>
     *   <li><b>首都</b>：左端是玩家皮肤头（世界层 {@code NameplateRenderer#drawAvatars} 贴的），
     *       这一层只补一个<b>皇冠角标</b>压在头像右上角内侧（item 188 §一.2）。</li>
     *   <li><b>军牌</b>：同样戴玩家皮肤头，右边加一个军旗图标 {@code army.png}（§一.4）。</li>
     *   <li><b>同盟头像块</b>：盟友头像在世界层贴（最近邻放大），这一层只管画挂不下的「+N」角标。</li>
     * </ul>
     *
     * <p>淡出分两条路：图标是 {@code blit}（原版没有顶点色，叠不了 alpha），只能靠
     * {@code graphics.setColor(1,1,1,alpha)} 套住；文字走 ARGB 顶点色（{@code Font#adjustColor}
     * 保留 alpha），不受 shader 色影响。所以顺序必须是「先 setColor 画图标 → flush → 复位成白 →
     * 再画文字」，否则文字会被再乘一次 alpha（0.25² = 0.06，等于看不见）。</p>
     */

    /** 一个纹章点：5×5 的王国色方块，右边一个首字。坐标与尺寸都是 GUI 像素（见 {@code ScreenBox} 注释）。 */
    private static void drawBadge(GuiGraphics graphics, Font font, Badge badge, int guiScale) {
        int x = badge.x();
        int y = badge.y();
        int size = 5;
        int half = size / 2;
        graphics.fill(x - half, y - half, x - half + size, y - half + size,
                0xFF000000 | (badge.color() & 0xFFFFFF));
        String label = badge.label();
        if (label != null && !label.isEmpty()) {
            graphics.drawString(font, label, x + half + 1, y - half, 0xFFFFFFFF, true);
        }
    }

    private static void draw(GuiGraphics graphics, Font font, Entry entry, int guiScale,
            int guiWidth, int guiHeight) {
        // 四个字段量的都是「几个字体像素宽」，与渲染器算飘带宽度时喂的同一套数字
        FontMetrics metrics = new FontMetrics(
                font.width(entry.name()),
                font.width(Integer.toString(entry.population())),
                font.width(Integer.toString(entry.troops())),
                entry.target().isEmpty() ? 0 : font.width(entry.target()));
        Layout layout = NameplateTextLayout.layout(entry, guiScale, metrics,
                guiWidth * guiScale, guiHeight * guiScale);
        if (layout == null) {
            // 牌太小（贴脸）或贴图还没就绪：不画字，别糊成一团
            return;
        }

        float alpha = layout.alpha();
        // 淡出：setColor 改的是全局 shader 色，画完必须复位，否则后面所有 GUI 绘制跟着变透明
        boolean faded = alpha < 1.0F;
        if (faded) {
            graphics.setColor(1.0F, 1.0F, 1.0F, alpha);
        }
        try {
            // 纹章小图案：只有「不戴头」的普通城画城徽。首都 / 军牌的左端已被世界层的
            // 皮肤头占掉，再叠图标会糊在脸上。
            if (layout.crestSize() > 0) {
                blitIcon(graphics, ICON_CITY, layout.crestX(), layout.crestY(), layout.crestSize(), guiScale);
            }
            if (layout.crown().present()) {
                // 皇冠角标：贴头像右上角内侧，约 1/3 头像直径（§一.2）
                Rect crown = layout.crown();
                blitIcon(graphics, ICON_CROWN, crown.x(), crown.y(), crown.size(), guiScale);
            }
            if (layout.flag().present()) {
                // 军旗：头在左、旗在头右侧，同一块牌面内（§一.4）
                Rect flag = layout.flag();
                blitIcon(graphics, ICON_ARMY, flag.x(), flag.y(), flag.size(), guiScale);
            }
        } finally {
            if (faded) {
                graphics.flush();
                graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
            }
        }

        // 城名（王国色 + 深色投影，原版点阵字）
        String name = font.plainSubstrByWidth(entry.name(), layout.nameMaxFontPx());
        drawText(graphics, font, name, layout.nameX(), layout.nameY(), layout.textColor(),
                layout.nameDevicePerFontPixel(), guiScale);
        if (entry.kind() == NameplateRenderer.KIND_CITY) {
            // 人口：与城名同一行、同一王国色，中间空一格
            drawText(graphics, font, NameplateTextLayout.countText(entry.kind(), entry.population(),
                            entry.troops()), layout.popX(), layout.popY(),
                    layout.textColor(), layout.rowDevicePerFontPixel(), guiScale);
        } else {
            // 兵力（Item 256）：军牌的兵力数与城牌人口同位、同色、同一行
            if (entry.troops() > 0 && layout.popX() > 0) {
                drawText(graphics, font, NameplateTextLayout.countText(entry.kind(), entry.population(),
                        entry.troops()), layout.popX(), layout.popY(),
                        layout.textColor(), layout.rowDevicePerFontPixel(), guiScale);
            }
            if (layout.drawTarget()) {
                // 「→ 目的地」：原作军牌没有这一段，是 WorldBox 的既有表达，照旧保留
                drawText(graphics, font, "→", layout.arrowX(), layout.targetY(), layout.textColor(),
                        layout.rowDevicePerFontPixel(), guiScale);
                String target = font.plainSubstrByWidth(entry.target(), layout.targetMaxFontPx());
                drawText(graphics, font, target, layout.targetX(), layout.targetY(), layout.textColor(),
                        layout.rowDevicePerFontPixel(), guiScale);
            }
        }

        AllyBlockRects allies = layout.allies();
        // 盟友格 / 附庸格里**不叠任何图案**：底色就是该政体的王国色，由世界层
        // （NameplateRenderer#drawCrestCells、#drawVassalTier）铺满整格。
        // 曾经这里按格类型往格心叠过一个小房子（{@code blitCrest}）—— 格心一有图案，
        // 「这一格是哪个王国」就变成看图案而不是看颜色，和王国色这条链打架，故去掉。
        // 牌自己左端的圆形纹章（{@link #ICON_CITY}）、城主格右上角的王冠角标、军牌旗
        // 都不在格心之内，照旧画。
        if (allies.present() && allies.overflow() > 0) {
            // 盟友头像块挂不下的成员：最后那格写「+N」。那格的深色底由世界层
            // （NameplateRenderer#drawBackdrop）铺，这里只把白字摆在格心。
            // Item 220 起这块牌展开时块里已经带了一格真的角标格（见 NameplateRenderer#withAllyListExpanded），
            // 角标格与「+N」由名单本身给出，不再依赖 overflow 那个数（两处各算会差一格）。
            if (!layout.showsAllyList()) {
                drawBadge(graphics, font, layout, new Rect(allies.badge().x(), allies.badge().y(),
                        allies.badge().size()), "+" + allies.overflow(), alpha);
            }
        }
        if (layout.showsAllyList()) {
            // 展开：角标格写「+N」，下面弹一块名单面板（Item 220）
            drawAllyList(graphics, font, entry, layout, guiScale);
        }

        VassalTierRects vassals = layout.vassals();
        if (vassals.present() && vassals.overflow() > 0) {
            // 附庸档（v5）：格内同样只有王国色（见上），这里只处理挂不下的成员折成「+N」。
            NameplateTextLayout.SlotRect badge = vassals.slot(vassals.slots().size() - 1);
            drawBadge(graphics, font, layout,
                    new Rect(badge.x(), badge.y(), badge.size()), "+" + vassals.overflow(), alpha);
        }
    }

    /**
     * 「+N」展开出来的名单面板（Item 220）。
     *
     * <p>面板自己铺底、自己描边，所以它压在草地上也读得出来；每行左边一个小方块填该政体的
     * 王国色（和盟友格里的纹章格同一个色），右边写名字 —— 「这几个就是被折起来的」一眼对得上。
     * 被折叠的盟友比上限多时，末行写「还有 M 个」。</p>
     *
     * <p>面板的每一个数都来自 {@link NameplateTextLayout.Layout#allyList()}（与渲染器诊断行同一个函数），
     * 所以判据按诊断行裁的那块矩形，就是这里画的那块矩形。</p>
     */
    private static void drawAllyList(GuiGraphics graphics, Font font, Entry entry,
            Layout layout, int guiScale) {
        NameplateTextLayout.AllyListRects list = layout.allyList();
        if (list.height() <= 0) {
            return;
        }
        int devPerFont = layout.rowDevicePerFontPixel();
        // 面板底 + 一圈描边：底板半透明，下面的地形还能透出来一点，但字一定读得出
        fillDev(graphics, list.x(), list.y(), list.width(), list.height(), ALLY_LIST_BG, guiScale);
        fillDev(graphics, list.x(), list.y(), list.width(), 1, ALLY_LIST_RIM, guiScale);
        fillDev(graphics, list.x(), list.bottom() - 1, list.width(), 1, ALLY_LIST_RIM, guiScale);
        fillDev(graphics, list.x(), list.y(), 1, list.height(), ALLY_LIST_RIM, guiScale);
        fillDev(graphics, list.right() - 1, list.y(), 1, list.height(), ALLY_LIST_RIM, guiScale);

        // 角标格里的「+N」：展开时块里已经带了一格角标格，同样在这里写白字
        int scale = Math.max(1, guiScale);
        double u = Math.round(entry.width() * scale) / (double) Math.max(1, entry.plateWidthPixels());
        NameplateTextLayout.Rect badge = NameplateTextLayout.allyListBadge(entry, entry.allyTotal(), u, scale);
        if (badge.present()) {
            drawBadge(graphics, font, layout, new Rect(badge.x(), badge.y(), badge.size()),
                    "+" + NameplateTextLayout.allyListCollapsed(entry.allyTotal()), layout.alpha());
        }

        // 标题：一眼看出这是「盟友」而不是别的名单
        String title = "盟友 " + entry.allyTotal() + " 个，展开 "
                + NameplateTextLayout.allyListCollapsed(entry.allyTotal()) + " 个";
        drawText(graphics, font, font.plainSubstrByWidth(title,
                        (list.width() - NameplateTextLayout.ALLY_LIST_PAD * 2) / Math.max(1, devPerFont)),
                list.x() + NameplateTextLayout.ALLY_LIST_PAD, list.titleY(), ALLY_LIST_TITLE, devPerFont, guiScale);

        int rowY = list.firstRowY();
        for (NameplateAllyList.AllyEntry row : entry.allyListRows()) {
            int textX = list.x() + NameplateTextLayout.ALLY_LIST_PAD;
            // 行首的小色块：该政体的王国色（与它那一格纹章同色）
            int chip = Math.max(2, (NameplateTextLayout.GLYPH_LINE_PX * devPerFont) / 2);
            fillDev(graphics, textX, rowY + (NameplateTextLayout.GLYPH_LINE_PX * devPerFont - chip) / 2,
                    chip, chip, 0xFF000000 | (row.color() & 0x00FFFFFF), guiScale);
            drawText(graphics, font, row.name(), textX + chip + NameplateTextLayout.ALLY_LIST_PAD / 2,
                    rowY, ALLY_LIST_TEXT, devPerFont, guiScale);
            rowY += list.rowHeight();
        }
        if (list.more() > 0) {
            drawText(graphics, font, "还有 " + list.more() + " 个",
                    list.x() + NameplateTextLayout.ALLY_LIST_PAD, rowY, ALLY_LIST_TITLE, devPerFont, guiScale);
        }
    }

    /**
     * 设备像素矩形填充：GUI 层收的是 GUI 像素，这里统一按 GUI 缩放除回去（对齐到整数设备像素）。
     *
     * <p>不用 {@code GuiGraphics#fill} 的 {@code z} 参数：名牌整层在最底的 GUI 层里，按绘制顺序压
     * 牌面即可，抬 z 反而会和 AUI 面板抢层级（item 175）。</p>
     */
    private static void fillDev(GuiGraphics graphics, int xDev, int yDev, int widthDev, int heightDev,
            int argb, int guiScale) {
        int scale = Math.max(1, guiScale);
        int x = Math.round(xDev / (float) scale);
        int y = Math.round(yDev / (float) scale);
        int w = Math.max(1, Math.round(widthDev / (float) scale));
        int h = Math.max(1, Math.round(heightDev / (float) scale));
        graphics.fill(x, y, x + w, y + h, argb);
    }

    /**
     * 「+N」角标格里的白字：格心居中，字宽超出格宽就收字号（仍是整数个设备像素）。
     *
     * <p>格子常常凸出飘带、底色可能是草地或地形，所以用白字 + 原版投影最稳。</p>
     */
    private static void drawBadge(GuiGraphics graphics, Font font, NameplateTextLayout.Layout layout,
            Rect slot, String text, float alpha) {
        int devPerFont = layout.rowDevicePerFontPixel();
        int textWidth = font.width(text) * devPerFont;
        int textHeight = NameplateTextLayout.GLYPH_LINE_PX * devPerFont;
        if (textWidth > slot.size() - 2 && font.width(text) > 0) {
            devPerFont = Math.max(1, (slot.size() - 2) / font.width(text));
            textWidth = font.width(text) * devPerFont;
            textHeight = NameplateTextLayout.GLYPH_LINE_PX * devPerFont;
        }
        drawText(graphics, font, text,
                slot.x() + (slot.size() - textWidth) / 2,
                slot.y() + (slot.size() - textHeight) / 2,
                NameplateLayout.scaleAlpha(0xFFFFFFFF, alpha), devPerFont, layout.guiScale());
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

    /**
     * 高清图标：72×72 的 Twemoji 缩到目标尺寸画（贴图 .mcmeta 里 blur=true，线性过滤）。
     *
     * <p><b>必须自己开混合</b>：{@code GuiGraphics#blit} 落到 {@code innerBlit(ResourceLocation…)}，
     * 它只 {@code setShaderTexture + begin(QUADS, POSITION_TEX) + drawWithShader}，<b>不碰混合状态</b>
     * （原版 {@code Screen#renderMenuBackgroundTexture}、{@code Gui#renderExperienceBar} 这些调用点
     * 都是自己 {@code enableBlend()} 再 {@code blit} 的）。不开混合时 {@code fragColor = color *
     * ColorModulator} 里的 alpha 只写进帧缓冲 alpha 通道、<b>RGB 原样盖上去</b>，于是
     * {@code setColor(1,1,1,alpha)} 对图标完全无效 —— 远景帧里牌身文字都淡了、皇冠还是纯金
     * (255,204,77)，就是这个原因（item 188 用户报「王冠咋没透明呢」）。</p>
     */
    private static void blitIcon(GuiGraphics graphics, ResourceLocation texture, int xDev, int yDev, int sizeDev,
            int guiScale) {
        int size = Math.max(1, Math.round(sizeDev / (float) guiScale));
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        try {
            graphics.pose().pushPose();
            graphics.pose().translate(xDev / (float) guiScale, yDev / (float) guiScale, 0F);
            graphics.blit(texture, 0, 0, size, size, 0F, 0F,
                    ICON_TEXTURE_SIZE, ICON_TEXTURE_SIZE, ICON_TEXTURE_SIZE, ICON_TEXTURE_SIZE);
            graphics.pose().popPose();
        } finally {
            RenderSystem.disableBlend();
        }
    }

    private static ResourceLocation icon(String name) {
        return ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "textures/gui/icons/" + name + ".png");
    }

    /**
     * 本帧没画出来的牌数（左下角角标，只报数不接交互）：屏外 / 超视距 / 叠到避不开都算在里头。
     *
     * <p>取的是世界层交过来的<b>真实差值</b>（收集 − 画出），不是拼出来的路径；为 0 时整个不画，
     * 省得屏幕上挂一屏没用的角标。位置挑左下角（右下角被图例 DOM 面板占了）。</p>
     */
    private static void drawCullCount(GuiGraphics graphics, Font font, int guiScale, int guiHeight) {
        if (culled <= 0) {
            return;
        }
        String text = "  +" + culled + " ";
        int devPerFont = Math.max(1, guiScale);
        int pad = devPerFont;
        int textWidth = font.width(text) * devPerFont;
        int textHeight = NameplateTextLayout.GLYPH_LINE_PX * devPerFont;
        int boxWidth = textWidth + pad * 2;
        int boxHeight = textHeight + pad;
        int margin = 2 * devPerFont;
        int xDev = margin;
        int yDev = guiHeight * devPerFont - margin - boxHeight;
        fillDev(graphics, xDev, yDev, boxWidth, boxHeight, ALLY_LIST_BG, guiScale);
        fillDev(graphics, xDev, yDev, boxWidth, 1, ALLY_LIST_RIM, guiScale);
        fillDev(graphics, xDev, yDev + boxHeight - 1, boxWidth, 1, ALLY_LIST_RIM, guiScale);
        fillDev(graphics, xDev, yDev, 1, boxHeight, ALLY_LIST_RIM, guiScale);
        fillDev(graphics, xDev + boxWidth - 1, yDev, 1, boxHeight, ALLY_LIST_RIM, guiScale);
        drawText(graphics, font, text, xDev + pad, yDev + pad / 2, ALLY_LIST_TEXT, devPerFont, guiScale);
    }

}
