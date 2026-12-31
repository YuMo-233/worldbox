package com.yumo233.worldbox.client.ui;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Optional;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderStateShard;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.world.phys.Vec3;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import org.joml.Matrix4f;
import org.joml.Vector3f;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.LiveFov;
import com.yumo233.worldbox.client.ProjectionMorph;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.render.ResidentSkin;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;

/**
 * 城市 / 军队的世界空间名牌底版（item 184 照《世界盒子》原作重做）。
 *
 * <p>牌子是挂在相机 right/down 基向量上的<b>一条深色细飘带</b>：不管相机怎么转，牌面永远平行屏幕，
 * 所以「透视段真 billboard」和「正交段屏幕对齐」在几何上是同一件事，区别只在
 * {@link NameplateLayout#worldPerPixel} 封不封顶（工单 §3.3 / §3.2）。</p>
 *
 * <p>形状（{@link NameplateLayout#bannerLeftEdge} / {@link NameplateLayout#bannerRightEdge}）：
 * 左端是半径 = 半高的圆，右端收成一个尖角；<b>宽度随文字长度自适应</b>
 * （{@link NameplateTextLayout#bannerWidth}），高度固定
 * {@link NameplateLayout#PLATE_HEIGHT_PIXELS} 牌面像素。牌上只有一行字
 * （「城名 人口」/「军队 编号 → 目的地」）。</p>
 *
 * <p>左端那个圆上画什么（item 188，口径「用该城所属玩家的皮肤头」）：首都与军牌画<b>玩家皮肤头</b>
 * （2D 裁脸，最近邻，见 {@link #drawAvatars}），首都再在头像右上角贴一个皇冠角标；普通城仍是
 * 王国色圆盘 + 城图标。某个王国还有盟友玩家时，头像右边再接一块<b>盟友头像积木</b>
 * （等大方形、居中分行、紧贴无缝，见 {@link NameplateLayout#allyBlockGeometry}），
 * 整块以飘带中轴为中心上下对称地凸出飘带。头像与积木是<b>带贴图的图元</b>，走自己的渲染类型
 * （{@link #texturedType}）；皇冠角标、军旗、{@code +N} 这类 Twemoji 图标仍在 GUI 层画
 * （线性过滤更清晰）。</p>
 *
 * <p><b>远近靠透明度表达，不靠数量截断</b>（item 188 取消「最近若干块」的上限）：相机到牌子的
 * 欧氏距离过 {@link NameplateLayout#fadeAlpha}（{@code nameplateFadeNearBlocks} /
 * {@code nameplateFadeFarBlocks} / {@code nameplateFadeMinAlpha} 三个配置项）得透视段的 alpha，
 * 再过 {@link NameplateLayout#viewAlpha} 与正交权重混合——<b>沙盘俯瞰段恒为 1.0</b>
 * （主人 2026-12-10 定：沙盘不做透明度衰减），切换途中线性过渡不硬跳。</p>
 *
 * <p><b>文字与纹章里的图案不在这里画</b>：世界空间里 1 个字体像素会落成 1.6×1.25 这种非整数屏幕像素，
 * 汉字笔画必然糊（G240）。它们由 {@link NameplateOverlay} 在 GUI 层按整数设备像素重新排版，
 * 世界层每帧只把这一帧的牌面屏幕矩形交给它（{@link NameplateOverlay#publish}）。</p>
 *
 * <p>深度策略：透视和正交一样，全部关深度测试、永远画在方块上面（2026-12-07 主人拍板）；
 * 「该不该画」只看到底读不读得清——牌面投到屏幕后太窄、或者城名会摊成不到
 * {@link NameplateTextLayout#MIN_TEXT_DEVICE_PIXELS} 个设备像素，就剔除，判据与
 * {@link NameplateTextLayout#isReadable} 同一条线，不再跟地形比深度、也不做遮挡判定。
 * 选中的那块永远不剔，最后一趟单独画。</p>
 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class NameplateRenderer {

    static final int KIND_CITY = 1;
    static final int KIND_ARMY = 2;

    /**
     * 诊断行里最多列几块牌面矩形（门禁靠它们给差分开洞，列少了会把没列出的牌当噪声）。
     *
     * <p>item 188 取消了「每帧最多画 N 块」的截断，这里只剩「诊断行最多列几块」的作用，
     * 与画多少块无关；超出的部分用结尾的 {@code …+N} 标出来。</p>
     */
    private static final int MAX_RECT_SUMMARY = 24;

    /** 牌面高度（牌面像素）：单行飘带，所有牌一样高。 */
    private static final float PLATE_H = NameplateLayout.PLATE_HEIGHT_PIXELS;

    /** 左端圆形纹章半径（牌面像素）：圆心在左边缘往里这么远，直径比牌高多 2 像素。 */
    private static final float CREST_RADIUS = NameplateLayout.CREST_RADIUS_PIXELS;

    /** 右端尖角长度（牌面像素）。 */
    private static final float TIP = NameplateTextLayout.TIP;

    /** 飘带沿 y 切多少条：16 条时左端半圆的台阶 ≤ 0.1 像素，放大也看不出棱。 */
    private static final int BANNER_SLICES = 16;

    /** 圆形纹章切多少条（横条填充一个圆）。 */
    private static final int CREST_SLICES = 10;

    /** 牌子离地表多高（格）。 */
    private static final double LIFT = 7.0;
    private static final int BG_ALPHA = 191;

    /** 牌底近黑（描边、纹章环）；选中时换成金色。 */
    private static final int RIM_DARK = 0xFF11151C;
    private static final int RIM_SELECTED = 0xFFFFD24A;

    /**
     * 纹章格那圈外框的颜色（ARGB）：比牌底再深一档，压在王国色上刚好勾出格子的边。
     * 与 {@link #RIM_DARK} 分开，是因为它在很亮的王国色上也要读得出来。
     */
    private static final int CREST_RING_ARGB = 0xFF0A0D12;

    private static final Map<Boolean, RenderType> SOLID_TYPES = new HashMap<>();
    /** 带贴图的图元按 (贴图, 是否穿透) 缓存渲染类型：皮肤贴图种类就那么几张，别每帧重建。 */
    private static final Map<String, RenderType> TEXTURED_TYPES = new HashMap<>();
    /** 贴图真实宽高（UV 按它算）：皮肤 64×64 / 128×128 都有，读不到就兜底 64×64。 */
    private static final Map<ResourceLocation, int[]> TEXTURE_SIZES = new HashMap<>();

    private static NameplateLayout.Mode mode = NameplateLayout.Mode.PERSPECTIVE;
    private static double frameWorldPerPixel = 1.0;
    /** 正交段 >0：本帧一个牌面像素该占多少世界格（常数，不随距离变）。 */
    private static double frameOrthoHalfHeight = -1.0;
    /** 与主投影同一份宽高比（帧缓冲宽/高）；非正交帧为 -1。 */
    private static double frameOrthoAspect = -1.0;
    private static int lastDrawn;
    /** 本帧因「牌面投影太小、读不清」被距离剔除的块数（2026-12-07 起遮挡剔除改距离剔除）。 */
    private static int lastTooSmall;
    private static int lastAvoidMoved;
    private static int lastAvoidDropped;
    private static int lastPlates;
    /** 本帧实际没画出来的牌数（收集 − 画出）：屏外 / 超视距 / 叠到避不开，全算在里头。 */
    private static int lastCulled;
    /** 本帧参与避让的屏幕框（探针用真数据跑，不再自己造样本；{@code probe296} 只读）。 */
    private static List<NameplateLayout.ScreenBox> lastScreenBoxes = List.of();
    private static int lastScreenW;
    private static int lastScreenH;
    private static int lastCandidates;
    private static String lastReason = "还没到渲染阶段";
    private static String lastDetail = "";
    /**
     * 诊断用：本帧真正画出来的前几块牌的 GUI 矩形（{@code 城/军#序号 左/上 宽×高}，GUI 像素）。
     * 门禁要「让一块牌恰好落在某个 AUI 面板矩形里」（item 175 层级顺序），机位得照着这个数调，
     * 所以画出来的时候也要报一份（不画的时候 {@link #lastDetail} 里已经有每块的屏幕中心）。
     */
    private static String lastRects = "";
    /**
     * 诊断用：本帧画出来的牌里哪几块是首都（下标同 {@link #lastRects} 的 {@code #i}）。
     * 云端像素门禁只靠差分形状分不出首都和普通城，要靠这一项精确挑出首都那块牌去量头像 / 皇冠角标。
     */
    private static String lastCapitals = "";
    /**
     * 诊断用：本帧画出来的牌里每块的盟友数（下标同 {@link #lastRects} 的 {@code #i}，形如
     * {@code #1=1 #2=0}；本帧没画牌就 {@code 无}）。
     *
     * <p>item 188「盟友头像块」的云端判据靠它判「同盟城的牌有盟友格、对照城没有」：块是画在
     * 头像右边的一坨等大方形（{@link NameplateLayout#allyBlockGeometry}），像素差分只能说
     * 「这里多了一块」，说不出它是不是盟友格；盟友数还剔掉了 {@code playerUuid} 为空的政体
     * （见 {@link #allyCells}），光看「有盟友」不够，得看「块里要画几个格」。</p>
     */
    private static String lastAllies = "";
    /**
     * 诊断用：本帧盟友头像块的**几何读数**（牌面像素，下标同 {@link #lastRects} 的 {@code #i}，
     * 形如 {@code #1=2,3,12,36,24,24}；本帧没有块就 {@code 无}）。
     *
     * <p>字段顺序 = {@code 行,列,格边长,块宽,块高,块起点x}。云端判据拿它跟几何公式反算的
     * 行/列/边长/宽高逐项对账，再拿 {@link #lastAllySlots} 的每格矩形核对「行内居中、行高一致」。
     * 块起点 x 在这里单列一项，是为了让判据能从<b>锚点头像</b>反推它
     * （{@code 锚点右沿 + 2}），而不是自己照抄渲染器的数。</p>
     */
    private static String lastAllyBlocks = "";
    /**
     * 诊断用：本帧盟友头像块里**每一格**的设备像素矩形（下标同 {@link #lastRects} 的 {@code #i}，
     * 形如 {@code #1=x,y,s|x,y,s|…}，顺序 = 填格顺序；末格可能是「+N」角标格）。
     *
     * <p>像素门禁按这些矩形裁图，判据另会校验它们落在块外接矩形里、同一行内等距紧贴、
     * 每行以块中心左右对称。</p>
     */
    private static String lastAllySlots = "";
    /**
     * 诊断用：本帧每块牌**锚点头像**（城主/军牌自己的头，恒 18、固定最左）的设备像素矩形，
     * 形如 {@code #1=x,y,s}；不戴头的普通城不出现。判据拿它证明「块排在锚点右边、锚点没被缩放挤走」。
     */
    private static String lastAllyAnchors = "";
    /**
     * 诊断用：本帧每块首都牌**王冠角标**的设备像素矩形，形如 {@code #1=x,y,s}；
     * 没有王冠的牌不出现。判据拿它证明「王冠落在城主格右上角范围内」。
     */
    private static String lastCrowns = "";
    /** 诊断用：本帧每块牌块里每格画什么（类型 + 王国色），形如 {@code #0=领:0,友:0,纹:ff00ff00}。 */
    private static String lastAllyCellKinds = "";
    /** 诊断用：本帧每块牌自己的王国色，形如 {@code #0=ff00ff00 #1=ffff0000}（判据用它给格色做provenance）。 */
    private static String lastPolityColors = "";
    /**
     * 诊断用：本帧每块牌**附庸档**的几何读数（牌面像素），形如 {@code #1=1,0,12,4,22}。
     * 五个数 = 真画的附庸格数、折成「+N」的成员数、格边长、档左沿 x、档上沿 y。
     */
    private static String lastVassalTiers = "";
    /** 诊断用：本帧每块牌**附庸档逐格**的设备像素矩形，形如 {@code #1=700,522,15|715,522,15}。 */
    private static String lastVassalSlots = "";
    /** 诊断用：本帧每块牌**附庸格的颜色**，形如 {@code #1=ff4060ff|ff4060ff}（「+N」角标记 {@code -}）。 */
    private static String lastVassalColors = "";
    /**
     * 判据读数：本帧真填进盟友块里的每个「AI 盟国纹章格」，一行一个，形如
     * {@code [nameplate] ally-cell polity=秦国 crest=#00ff00 kingdom=#00ff00 plate=中城 self=#ff0000 match=true}。
     *
     * <p>{@code crest} 是<b>这一格身上</b>的颜色（{@link NameplateLayout.AllyCell#color()}，就是真会画出去的那个），
     * <p>{@code kingdom} 是快照里该盟国自己的王国色，{@code crest} 是<b>这一格身上</b>的颜色
     * （{@link NameplateLayout.AllyCell#color()}，就是真会画出去的那个）；两者相等才说明「纹章格画的是
     * 这个盟国的品牌色」。{@code self} 是这块牌<b>自己</b>那个政体的王国色——判据拿它排掉「格子被画成
     * 牌子自己的颜色」这种看似有格子、实则没画对家色的情况。只记 AI 盟国（玩家盟友画的是皮肤，
     * 没纹章色可对），每帧重建。</p>
     */
    private static final java.util.LinkedHashSet<String> ALLY_CELL_LINES = new java.util.LinkedHashSet<>();
    /** 诊断用：本帧相机的俯仰角、偏航角、位置、GUI 缩放、正交权重（出问题时一眼看出机位/模式对不对）。 */
    private static double lastPitchDegrees;
    /** 诊断用：本帧相机的偏航角（度，原版口径 0=正南、90=正西）。调机位脚本用它核对相机真的转过去了。 */
    private static double lastYawDegrees;
    private static double lastCameraX;
    private static double lastCameraY;
    private static double lastCameraZ;
    private static double lastGuiScale = 1.0;
    private static float lastOrthoWeight;
    /**
     * 诊断用：本帧画出来的牌里最虚的那块的 alpha（淡出强度）。沙盘俯瞰段应恒为 1.00
     * （{@link NameplateLayout#viewAlpha} 把正交权重压到 1），近景段越远越小、下限是
     * {@code nameplateFadeMinAlpha}。门禁拿这行判断「沙盘没衰减 / 近景按距离变虚」。
     */
    private static float lastFadeAlpha = 1.0F;
    /**
     * 诊断用：本帧画出来的牌里离相机最近 / 最远的那块的欧氏距离（格，0 = 本帧没画牌）。
     * 门禁拿它跟 {@link #lastFadeAlpha} 对账：近景段应满足
     * {@code 最虚 == NameplateLayout.fadeAlpha(最远, 近, 远, 最低)}，沙盘俯瞰段例外
     * （那一段 {@link NameplateLayout#viewAlpha} 把 alpha 一律压回 1）。
     */
    private static double lastFadeNearDistance;
    private static double lastFadeFarDistance;
    private static long lastFailureNanos;
    private static long lastAnnounceNanos;
    /** Item 220 的 {@code [allylist]} 诊断行节流（每 5 秒一行，与名牌诊断同一档）。 */
    private static long lastAllyListNanos;

    private NameplateRenderer() {}

    /**
     * 一块要画的牌子：世界位置 + 牌面内容。
     *
     * @param plateWidth 飘带宽度（牌面像素），按本块牌的文字长度算出来
     *                  （{@link NameplateTextLayout#bannerWidth}，{@code collect} 里算）
     * @param playerUuid 这块牌所属王国的玩家 UUID（{@code polity.playerUuid}）；空串表示没主，
     *                   城主格画该王国的王国色纹章（不是默认皮 Steve）
     * @param allyCells  盟友块里每格画什么（城主格 / 玩家盟友格 / AI 纹章格），
     *                   第 0 位是城主格；空列表表示不画块（v5：附庸不进这一块）
     * @param vassalCells 附庸档里的每格（附庸纹章格），单行、挂在盟友块下方；空列表表示不画档
     * @param allyList    本帧要不要展开这张牌的「+N」名单（Item 220）。只在<b>鼠标怼着这块牌的角标</b>
     *                    那一帧非 {@link NameplateAllyList.ListData#NONE}；数据源就是 {@code polity} 自己的
     *                    {@code allyPolityIds()}，见 {@link NameplateAllyList#of}
     * @param allyListNameFontPx 名单里最长那行名字的字体像素宽（定名单面板宽度用；{@code Font#width}）
     * @param allyTotal   这块牌的<b>盟友总数</b>（{@code polity.allyPolityIds()} 剔掉自己之后的个数）。
     *                    {@code N = allyTotal − MAX_ALLY_CELLS}；「+N」角标格的位置与大小由它推出来，
     *                    所以展开时不必让 {@code allyCells} 带一个不属于它格表的角标格
     */
    private record Plate(int kind, int id, int polityId, String name, int plateWidth,
            int population, int troops, String targetName, boolean capital, boolean selected,
            double x, double y, double z, String playerUuid,
            List<NameplateLayout.AllyCell> allyCells,
            List<NameplateLayout.AllyCell> vassalCells,
            NameplateAllyList.ListData allyList, int allyListNameFontPx, int allyTotal) {}

    /**
     * @param alpha 这块牌本帧的整牌透明度（淡出）：世界层乘进每个顶点色的 alpha，
     *              GUI 层乘进图标与文字色，飘带 / 头像 / 纹章 / 文字一起淡
     */
    private record Job(Plate plate, double distance, Matrix4f origin, double offsetY, float alpha) {}

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        try {
            render(event);
        } catch (RuntimeException exception) {
            // 画名牌炸了不许把整局带下去：一秒最多抱怨一次，画面照常
            reportFailure(exception);
        }
    }

    private static void reportFailure(RuntimeException exception) {
        long now = System.nanoTime();
        if (now - lastFailureNanos < 1_000_000_000L) {
            return;
        }
        lastFailureNanos = now;
        WorldBoxMod.LOGGER.warn("worldbox 名牌渲染出错（本秒只报一次）", exception);
    }

    private static void render(RenderLevelStageEvent event) {
        try {
            draw(event);
        } finally {
            announce();
        }
    }

    /**
     * 每 5 秒报一次诊断：为什么一块都没画、画了多少块、被距离剔掉多少块、本帧最虚一块有多虚。
     *
     * <p><b>格式不许动前面那段</b>：{@code tools/g243_behavior.py:47}、
     * {@code tools/g245_plate_survival.py:30}、{@code tools/g246_diag.py:41} 都用正则抓
     * 「牌子 N 块 → 候选 N 块 → 本帧画 N 块」这几段。新增读数只能往行尾追加。</p>
     */
    private static void announce() {
        long now = System.nanoTime();
        if (now - lastAnnounceNanos < 5_000_000_000L) {
            return;
        }
        lastAnnounceNanos = now;
        WorldBoxMod.LOGGER.info(
                "worldbox 名牌诊断: 模式 {}，相机 {}/{}/{} 俯仰{}° 偏航{}° 正交权重{} GUI×{} 可读门槛{}×{}设备像素，"
                        + "牌子 {} 块 → 候选 {} 块 → 本帧画 {} 块（距离剔除 {} 块）重叠避让：移动 {} 块，丢弃 {} 块"
                        + "{}；淡化 近{}格 远{}格 最低{}，本帧最虚 {}，本帧最近 {}格 最远 {}格，首都牌面 {}，盟友格 {}，"
                        + "盟友块 {}，盟友格位 {}，锚点头像 {}，王冠角标 {}，盟友格样 {}，王国色 {}，"
                        + "附庸档 {}，附庸格位 {}，附庸格样 {}",
                mode, Math.round(lastCameraX), Math.round(lastCameraY), Math.round(lastCameraZ),
                Math.round(lastPitchDegrees), Math.round(lastYawDegrees), String.format("%.2f", lastOrthoWeight),
                Math.round(lastGuiScale),
                NameplateTextLayout.MIN_PLATE_W_DEVICE_PIXELS, NameplateTextLayout.MIN_PLATE_H_DEVICE_PIXELS,
                lastPlates, lastCandidates, lastDrawn, lastTooSmall, lastAvoidMoved, lastAvoidDropped,
                lastDrawn > 0 ? "；牌面" + lastRects : "（" + lastReason + "）" + lastDetail,
                String.format("%.0f", Config.NAMEPLATE_FADE_NEAR_BLOCKS.get()),
                String.format("%.0f", Config.NAMEPLATE_FADE_FAR_BLOCKS.get()),
                String.format("%.2f", Config.NAMEPLATE_FADE_MIN_ALPHA.get()),
                String.format("%.2f", lastFadeAlpha),
                String.format("%.0f", lastFadeNearDistance),
                String.format("%.0f", lastFadeFarDistance),
                lastDrawn > 0 ? lastCapitals : "无",
                lastDrawn > 0 ? lastAllies : "无",
                lastDrawn > 0 ? lastAllyBlocks : "无",
                lastDrawn > 0 ? lastAllySlots : "无",
                lastDrawn > 0 ? lastAllyAnchors : "无",
                lastDrawn > 0 ? lastCrowns : "无",
                lastDrawn > 0 ? lastAllyCellKinds : "无",
                lastDrawn > 0 ? lastPolityColors : "无",
                lastDrawn > 0 ? lastVassalTiers : "无",
                lastDrawn > 0 ? lastVassalSlots : "无",
                lastDrawn > 0 ? lastVassalColors : "无");
        // item 224：AI 盟国纹章格的 provenance（哪个盟国、格子到底画了什么颜色），一行一个。
        if (lastDrawn > 0) {
            for (String allyCellLine : ALLY_CELL_LINES) {
                WorldBoxMod.LOGGER.info("{}", allyCellLine);
            }
        }
    }

    /**
     * 诊断用：本帧画出来的首都牌，形如 {@code #0 中123,456 88x25}（没有就 {@code 无}）。
     *
     * <p>下标与 {@link #rectSummary} 的 {@code #i} 对齐；矩形是**设备像素**（左,上,宽,高 的
     * 中心与尺寸），云端判据直接拿它裁图量头像与皇冠角标——差分只给形状，认不出哪个是首都。
     * {@link #rectSummary} 里那块牌已经带了 {@code 首} 标记，这里的矩形是同一块牌的冗余副本，
     * 方便判据脚本一行取到，不必先解析整行牌面段。</p>
     */
    private static String capitalSummary(List<NameplateTextLayout.Entry> overlay) {
        StringBuilder sb = new StringBuilder();
        int shown = Math.min(MAX_RECT_SUMMARY, overlay.size());
        for (int i = 0; i < shown; i++) {
            NameplateTextLayout.Entry entry = overlay.get(i);
            if (!entry.capital()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append('#').append(i)
                    .append(" ").append(Math.round(entry.left())).append(',')
                    .append(Math.round(entry.top())).append(' ')
                    .append(Math.round(entry.width())).append('x')
                    .append(Math.round(entry.height()));
        }
        return sb.length() == 0 ? "无" : sb.toString();
    }

    /**
     * 诊断用：本帧每块牌块里的格数（城主格 + 盟友格 + 附庸格），形如 {@code #1=2 #2=0}（没有牌就 {@code 无}）。
     *
     * <p>下标与 {@link #rectSummary} 的 {@code #i} 对齐。v4 起<b>不再按 {@code playerUuid} 过滤</b>：
     * AI 盟友、附庸都算格（AI 盟友画王国色纹章格、附庸画纹章格 + 边条），所以这里的数就是块里
     * 要画的格数，超过 {@link NameplateLayout#MAX_ALLY_CELLS} 时末格换成「+N」角标。</p>
     */
    private static String alliesSummary(List<NameplateTextLayout.Entry> overlay) {
        StringBuilder sb = new StringBuilder();
        int shown = Math.min(MAX_RECT_SUMMARY, overlay.size());
        for (int i = 0; i < shown; i++) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append('#').append(i).append('=').append(overlay.get(i).allyCount());
        }
        return sb.length() == 0 ? "无" : sb.toString();
    }

    /**
     * 诊断用：本帧每块牌**块里每格画什么**，形如 {@code #0=领:0,友:0,纹:ff00ff00,附:ff0000ff}。
     *
     * <p>每格是 {@code 类型:王国色}，类型取 {@code 领}（城主格）/ {@code 友}（玩家盟友格）/
     * {@code 纹}（AI 王国色纹章格）/ {@code 附}（附庸纹章格，带边条），顺序 = 填格顺序。
     * 皮肤格的颜色记 {@code 0}（它画的是贴图，没有固有色）。判据靠这段证明：AI 盟友没被过滤掉、
     * 纹章格用的是该王国的王国色、附庸格带边条。</p>
     */
    private static String allyCellSummary(List<NameplateTextLayout.Entry> overlay) {
        StringBuilder sb = new StringBuilder();
        int shown = Math.min(MAX_RECT_SUMMARY, overlay.size());
        for (int i = 0; i < shown; i++) {
            NameplateTextLayout.Entry entry = overlay.get(i);
            java.util.List<NameplateLayout.AllyCell> cells = entry.allyCells();
            if (cells.isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append('#').append(i).append('=');
            for (int slot = 0; slot < cells.size(); slot++) {
                NameplateLayout.AllyCell cell = cells.get(slot);
                if (slot > 0) {
                    sb.append(',');
                }
                sb.append(cellKindTag(cell.kind())).append(':');
                if (cell.crest()) {
                    sb.append(String.format("%08x", cell.color()));
                } else {
                    sb.append('0');
                }
            }
        }
        return sb.length() == 0 ? "无" : sb.toString();
    }

    /** 格类型 → 诊断读数里的单字（领 / 友 / 纹 / 附）。 */
    private static String cellKindTag(int kind) {
        switch (kind) {
            case NameplateLayout.AllyCell.LEADER:
                return "领";
            case NameplateLayout.AllyCell.PLAYER:
                return "友";
            case NameplateLayout.AllyCell.AI:
                return "纹";
            case NameplateLayout.AllyCell.VASSAL:
                return "附";
            default:
                return "?";
        }
    }

    /**
     * 诊断用：本帧每块牌**自己的王国色**，形如 {@code #0=ff00ff00 #1=ffff0000}。
     *
     * <p>判据拿它跟 {@link #allyCellSummary} 的格色对账：盟友 / 附庸的纹章格必须是<b>另一个王国</b>
     * 的颜色（≠ 本牌这块），而 AI 王国的城主格必须是它自己的颜色。</p>
     */
    private static String polityColorSummary(List<NameplateTextLayout.Entry> overlay) {
        StringBuilder sb = new StringBuilder();
        int shown = Math.min(MAX_RECT_SUMMARY, overlay.size());
        for (int i = 0; i < shown; i++) {
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append('#').append(i).append('=')
                    .append(String.format("%08x", overlay.get(i).color()));
        }
        return sb.length() == 0 ? "无" : sb.toString();
    }

    private static void reason(String text) {
        lastReason = text;
    }

    /**
     * 诊断用：本帧每块牌**附庸档**的几何读数（牌面像素），形如 {@code #1=1,0,12,4,22}（没有就 {@code 无}）。
     *
     * <p>五个数依次是 <b>真画的附庸格数、折成「+N」的成员数、格边长、档左沿 x、档上沿 y</b>；
     * 左沿相对牌面左边缘、上沿相对牌面上边缘（都按牌面像素）。判据拿它跟自己按
     * {@link NameplateLayout#vassalCellSize} / {@link NameplateLayout#vassalTierTop} 反算的结果对账，
     * 并跟盟友块的读数比出「附庸格 = 盟友格的 2/3」「附庸档在盟友块下沿之下」。</p>
     */
    private static String vassalTierSummary(List<NameplateTextLayout.Entry> overlay) {
        StringBuilder sb = new StringBuilder();
        int shown = Math.min(MAX_RECT_SUMMARY, overlay.size());
        for (int i = 0; i < shown; i++) {
            NameplateTextLayout.Entry entry = overlay.get(i);
            java.util.List<NameplateLayout.AllyCell> vassals = entry.vassalCells();
            if (vassals.isEmpty()) {
                continue;
            }
            boolean leader = entry.capital() || entry.kind() == KIND_ARMY;
            NameplateLayout.AllyBlock block = NameplateLayout.allyBlock(entry.allyCells());
            NameplateLayout.VassalTier tier = NameplateLayout.vassalTier(block.cellSize(), vassals.size());
            if (!tier.present()) {
                continue;
            }
            float leaderLeft = block.present() && block.leaderSlot() >= 0
                    ? NameplateTextLayout.blockStart(entry.kind(), leader) + block.slotX(block.leaderSlot())
                    : NameplateTextLayout.blockStart(entry.kind(), leader);
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append('#').append(i).append('=').append(tier.cells()).append(',').append(tier.overflow())
                    .append(',').append(tier.cellSize()).append(',')
                    .append(Math.round(leaderLeft)).append(',')
                    .append(Math.round(NameplateLayout.vassalTierTop(block.blockHeight())));
        }
        return sb.length() == 0 ? "无" : sb.toString();
    }

    /**
     * 诊断用：本帧每块牌**附庸档逐格**的设备像素矩形，形如 {@code #1=700,522,15|715,522,15}。
     *
     * <p>几何与 {@link #drawVassalTier} 同源（牌面像素 → 设备像素用 {@code u}），
     * 末格在溢出时是「+N」角标格。判据按这些矩形量的就是画上去的那几格：
     * 「附庸格边长 = 盟友格的 2/3（±1 设备像素）」「附庸档 y 起点在盟友块下沿之下」都靠它。</p>
     */
    private static String vassalSlotSummary(List<NameplateTextLayout.Entry> overlay) {
        StringBuilder sb = new StringBuilder();
        int shown = Math.min(MAX_RECT_SUMMARY, overlay.size());
        for (int i = 0; i < shown; i++) {
            NameplateTextLayout.Entry entry = overlay.get(i);
            java.util.List<NameplateLayout.AllyCell> vassals = entry.vassalCells();
            if (vassals.isEmpty()) {
                continue;
            }
            boolean leader = entry.capital() || entry.kind() == KIND_ARMY;
            NameplateLayout.AllyBlock block = NameplateLayout.allyBlock(entry.allyCells());
            NameplateLayout.VassalTier tier = NameplateLayout.vassalTier(block.cellSize(), vassals.size());
            if (!tier.present()) {
                continue;
            }
            double u = entry.width() / (double) entry.plateWidthPixels();
            float leaderLeft = block.present() && block.leaderSlot() >= 0
                    ? NameplateTextLayout.blockStart(entry.kind(), leader) + block.slotX(block.leaderSlot())
                    : NameplateTextLayout.blockStart(entry.kind(), leader);
            double leftDev = entry.left() + NameplateTextLayout.px(leaderLeft, u);
            double topDev = entry.top()
                    + NameplateTextLayout.px(NameplateLayout.vassalTierTop(block.blockHeight()), u);
            double cellDev = Math.max(1, NameplateTextLayout.px(tier.cellSize(), u));
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append('#').append(i).append('=');
            for (int slot = 0; slot < tier.slots(); slot++) {
                if (slot > 0) {
                    sb.append('|');
                }
                sb.append(Math.round(leftDev + NameplateTextLayout.px(tier.slotX(slot), u))).append(',')
                        .append(Math.round(topDev)).append(',')
                        .append(Math.round(cellDev));
            }
        }
        return sb.length() == 0 ? "无" : sb.toString();
    }

    /**
     * 诊断用：本帧每块牌**附庸档里每格的颜色**（{@code 附庸格样}），形如
     * {@code #1=ff4060ff|ff4060ff}；「+N」角标格记 {@code -}（它没有王国色）。
     *
     * <p>判据拿它证明「附庸格画的是该政体自己的王国色纹章」：每一格都必须非 0、且
     * <b>不等于本牌自己的王国色</b>（附庸是另一个政体），末位角标格除外。</p>
     */
    private static String vassalColorSummary(List<NameplateTextLayout.Entry> overlay) {
        StringBuilder sb = new StringBuilder();
        int shown = Math.min(MAX_RECT_SUMMARY, overlay.size());
        for (int i = 0; i < shown; i++) {
            NameplateTextLayout.Entry entry = overlay.get(i);
            java.util.List<NameplateLayout.AllyCell> vassals = entry.vassalCells();
            if (vassals.isEmpty()) {
                continue;
            }
            boolean leader = entry.capital() || entry.kind() == KIND_ARMY;
            NameplateLayout.AllyBlock block = NameplateLayout.allyBlock(entry.allyCells());
            NameplateLayout.VassalTier tier = NameplateLayout.vassalTier(block.cellSize(), vassals.size());
            if (!tier.present()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append('#').append(i).append('=');
            for (int slot = 0; slot < tier.slots(); slot++) {
                if (slot > 0) {
                    sb.append('|');
                }
                int index = tier.vassalIndexOf(slot);
                if (index < 0 || index >= vassals.size()) {
                    sb.append('-');
                } else {
                    sb.append(String.format("%08x", vassals.get(index).color()));
                }
            }
        }
        return sb.length() == 0 ? "无" : sb.toString();
    }

    /**
     * 诊断用：本帧每块牌的盟友头像块几何（牌面像素），形如 {@code #1=2,3,12,36,24,24}（没有就 {@code 无}）。
     *
     * <p>下标与 {@link #rectSummary} / {@link #alliesSummary} 的 {@code #i} 对齐，只列有块的牌。
     * 六个数依次是 行、列、格边长、块宽、块高、块起点 x。判据拿它跟自己按
     * {@code ceil(sqrt(slots))} 反算的结果逐项对账——所以「块被画成了右对齐的一条带」或者
     * 「格不是等大方形」都会在这里露出来。</p>
     */
    private static String allyBlockSummary(List<NameplateTextLayout.Entry> overlay) {
        StringBuilder sb = new StringBuilder();
        int shown = Math.min(MAX_RECT_SUMMARY, overlay.size());
        for (int i = 0; i < shown; i++) {
            NameplateTextLayout.Entry entry = overlay.get(i);
            boolean leader = entry.capital() || entry.kind() == KIND_ARMY;
            NameplateLayout.AllyBlock block = NameplateLayout.allyBlock(entry.allyCells());
            if (!block.present()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append('#').append(i).append('=').append(block.rows()).append(',').append(block.cols())
                    .append(',').append(block.cellSize()).append(',').append(block.blockWidth())
                    .append(',').append(block.blockHeight()).append(',')
                    .append(Math.round(NameplateTextLayout.blockStart(entry.kind(), leader)));
        }
        return sb.length() == 0 ? "无" : sb.toString();
    }

    /**
     * 诊断用：本帧每块牌的盟友头像块**逐格**设备像素矩形，形如 {@code #1=815,494,22|837,494,22}。
     *
     * <p>几何与 {@code drawAvatars} 同源（牌面像素 → 设备像素用 {@code u = 设备宽 / 牌面宽}），
     * 所以判据量的就是画上去的那几格。填格顺序 = 从底行往上、行内从左到右；有「+N」时末格是角标格。
     * 云端判据按这些矩形裁图做差分，也按它们核对「同一行等距紧贴、每行以块中心对称」。</p>
     */
    private static String allySlotSummary(List<NameplateTextLayout.Entry> overlay) {
        StringBuilder sb = new StringBuilder();
        int shown = Math.min(MAX_RECT_SUMMARY, overlay.size());
        for (int i = 0; i < shown; i++) {
            NameplateTextLayout.Entry entry = overlay.get(i);
            boolean leader = entry.capital() || entry.kind() == KIND_ARMY;
            NameplateLayout.AllyBlock block = NameplateLayout.allyBlock(entry.allyCells());
            if (!block.present()) {
                continue;
            }
            double u = entry.width() / (double) entry.plateWidthPixels();
            double leftDev = entry.left() + NameplateTextLayout.px(
                    NameplateTextLayout.blockStart(entry.kind(), leader), u);
            double topDev = entry.top() + NameplateTextLayout.px(
                    (NameplateLayout.PLATE_HEIGHT_PIXELS - block.blockHeight()) / 2F, u);
            double cellDev = Math.max(1, NameplateTextLayout.px(block.cellSize(), u));
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append('#').append(i).append('=');
            for (int slot = 0; slot < block.slots(); slot++) {
                if (slot > 0) {
                    sb.append('|');
                }
                sb.append(Math.round(leftDev + NameplateTextLayout.px(block.slotX(slot), u))).append(',')
                        .append(Math.round(topDev + NameplateTextLayout.px(block.slotY(slot), u))).append(',')
                        .append(Math.round(cellDev));
            }
        }
        return sb.length() == 0 ? "无" : sb.toString();
    }

    /**
     * 诊断用：本帧每块牌**城主格**的设备像素矩形，形如 {@code #1=693,495,22}（普通城不出现）。
     *
     * <p>v4 起城主就是块的第 0 格（底行最左），它的边长恒等于格边长、位置跟着块走：
     * 判据拿它证明「城主格边长 == 盟友格边长」以及「王冠角标落在城主格右上角范围内」。
     * 1 个盟友都没有时它就是一格 18 的城主头，读数与 v3 之前的单个头像逐像素一致。</p>
     */
    private static String allyAnchorSummary(List<NameplateTextLayout.Entry> overlay) {
        StringBuilder sb = new StringBuilder();
        int shown = Math.min(MAX_RECT_SUMMARY, overlay.size());
        for (int i = 0; i < shown; i++) {
            NameplateTextLayout.Entry entry = overlay.get(i);
            boolean leader = entry.capital() || entry.kind() == KIND_ARMY;
            if (!leader) {
                continue;
            }
            NameplateLayout.AllyBlock block = NameplateLayout.allyBlock(entry.allyCells());
            int leaderSlot = block.leaderSlot();
            if (!block.present() || leaderSlot < 0) {
                continue;
            }
            double u = entry.width() / (double) entry.plateWidthPixels();
            double size = Math.max(1, NameplateTextLayout.px(block.cellSize(), u));
            double x = entry.left() + NameplateTextLayout.px(
                    NameplateTextLayout.blockStart(entry.kind(), true) + block.slotX(leaderSlot), u);
            double y = entry.top()
                    + NameplateTextLayout.px((NameplateLayout.PLATE_HEIGHT_PIXELS - block.blockHeight()) / 2F
                            + block.slotY(leaderSlot), u);
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append('#').append(i).append('=')
                    .append(Math.round(x)).append(',').append(Math.round(y)).append(',')
                    .append(Math.round(size));
        }
        return sb.length() == 0 ? "无" : sb.toString();
    }

    /**
     * 诊断用：本帧每块首都牌**王冠角标**的设备像素矩形，形如 {@code #1=700,495,8}（没有就 {@code 无}）。
     *
     * <p>读数走 {@link NameplateTextLayout#layout} —— 与 GUI 层真正画角标时同一条路径、同一套
     * 字体度量，不是拿公式另算一遍。判据拿它证明「王冠贴在城主格右上角、不飘到盟友格上」。</p>
     */
    private static String crownSummary(List<NameplateTextLayout.Entry> overlay) {
        StringBuilder sb = new StringBuilder();
        int shown = Math.min(MAX_RECT_SUMMARY, overlay.size());
        Font font = minecraft().font;
        for (int i = 0; i < shown; i++) {
            NameplateTextLayout.Entry entry = overlay.get(i);
            if (!entry.capital()) {
                continue;
            }
            NameplateTextLayout.FontMetrics metrics = new NameplateTextLayout.FontMetrics(
                    font.width(entry.name()),
                    font.width(Integer.toString(entry.population())),
                    font.width(Integer.toString(entry.troops())),
                    entry.target().isEmpty() ? 0 : font.width(entry.target()));
            NameplateTextLayout.Layout layout = NameplateTextLayout.layout(entry, guiScale(), metrics);
            if (layout == null || !layout.crown().present()) {
                continue;
            }
            NameplateTextLayout.Rect crown = layout.crown();
            if (sb.length() > 0) {
                sb.append(' ');
            }
            sb.append('#').append(i).append('=').append(crown.x()).append(',')
                    .append(crown.y()).append(',').append(crown.size());
        }
        return sb.length() == 0 ? "无" : sb.toString();
    }

    /**
     * 诊断用：牌的 GUI 矩形，一行写完（{@code #序号 城|军 左/上 宽x高}，GUI 像素）。
     *
     * <p>门禁靠这些矩形给差分「开洞」：面板矩形里常常不止一块牌，只列前几块会让没列出的牌
     * 在「面板内差分必须落在牌上」那条判据里被当成噪声（item 175 二次取证踩过）。上限
     * {@link #MAX_RECT_SUMMARY} 块，超出部分用结尾的 {@code …+} 标出来，别让读的人以为列全了。
     */
    private static String rectSummary(List<NameplateTextLayout.Entry> overlay) {
        int shown = Math.min(MAX_RECT_SUMMARY, overlay.size());
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < shown; i++) {
            NameplateTextLayout.Entry entry = overlay.get(i);
            sb.append(" #").append(i).append(entry.kind() == KIND_CITY ? " 城" : " 军").append(' ')
                    .append(Math.round(entry.left())).append('/').append(Math.round(entry.top())).append(' ')
                    .append(Math.round(entry.width())).append('x').append(Math.round(entry.height()));
            if (entry.capital()) {
                // 首都标记（item 188）：云端判据靠它从同帧的牌面矩形里挑出首都那块牌，
                // 再按 (左,上,宽,高) 裁出来量头像与皇冠角标——差分只给形状，认不出哪个是首都。
                sb.append(" 首");
            }
        }
        if (overlay.size() > shown) {
            sb.append(" …+").append(overlay.size() - shown);
        }
        return sb.toString();
    }

    /** 本帧的 GUI 缩放（整数、≥1），取整口径与 {@link NameplateOverlay} 相同。 */
    private static int guiScale() {
        return Math.max(1, (int) Math.round(lastGuiScale));
    }

    /**
     * 每帧一进来先抓相机姿态，早于任何提前返回。
     *
     * <p>诊断行（{@link #announce}）里的相机坐标/俯仰/偏航必须是**当前帧**的：名牌开关关着、
     * 界面打开、还没收到快照时 {@link #draw} 会直接 return，姿态若只在能画的帧里更新，
     * 就会冻结在最后一次真正绘制的那帧上。调机位脚本靠「命令的 yaw/pitch 与诊断对得上」
     * 判断相机真的转过去了；冻结过一次，它就会把几分钟前的旧牌面矩形当本帧结果，
     * 调机位越调越偏、最后拍出一堆没有名牌的天空图（item 175 近景取证踩过这个坑）。
     */
    private static void capturePose(RenderLevelStageEvent event, Minecraft minecraft) {
        Camera camera = event.getCamera();
        Vec3 cameraPos = camera.getPosition();
        Vector3f look = camera.getLookVector();
        // 俯仰：正 = 低头（与原版 xRot 同号）。偏航：0 = 正南(+Z)，90 = 正西(-X)，与 /tp 的 yaw 同一套口径。
        double pitchDegrees = Math.toDegrees(Math.asin(clamp(-look.y(), -1.0, 1.0)));
        lastYawDegrees = Math.toDegrees(Math.atan2(-look.x(), look.z()));
        // 倾角生效时相机 pitch 只有 75°，仍在正交投影里；投影完整正交就强制按 ORTHO 排版（Item 437）。
        boolean orthoProjection = !ProjectionMorph.isOrthoDisabled()
                && ViewState.get().orthoWeight() >= 1.0f;
        mode = NameplateLayout.nextMode(mode, pitchDegrees, orthoProjection);
        lastPitchDegrees = pitchDegrees;
        lastCameraX = cameraPos.x;
        lastCameraY = cameraPos.y;
        lastCameraZ = cameraPos.z;
        lastGuiScale = Math.max(1.0, minecraft.getWindow().getGuiScale());
        lastOrthoWeight = ViewState.get().orthoWeight();
    }

    private static void draw(RenderLevelStageEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        // 先清空上一帧的屏幕层排版：任何一条提前返回都不会留下过期的文字
        NameplateOverlay.clear();
        capturePose(event, minecraft);
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            reason("不在沙盘维度");
            reset();
            return;
        }
        // 文字层（NameplateOverlay）在任何界面打开时整层跳过，世界层要是照画底板，
        // 屏幕上就只剩「只有深色飘带没有字」的空牌（2026-12-08 主人看图拍的板）。
        // 一条判据收口：文字不画 → 牌面整块也不画，绝不留空板子。
        if (minecraft.screen != null || com.yumo233.yumoai.client.photo.PhotoModeClient.active()) {
            reason("界面打开着，文字层不画，牌面整块也不画");
            reset();
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            reason("还没收到模拟快照");
            reset();
            return;
        }
        if (!snapshot.labels()) {
            reason("名牌开关关着（/worldbox ui labels on）");
            reset();
            return;
        }
        ScreenProjector.Camera projectionCamera = SandboxInputHandler.camera(minecraft);
        if (projectionCamera == null) {
            reason("相机没就绪");
            reset();
            return;
        }

        Camera camera = event.getCamera();
        Vec3 cameraPos = camera.getPosition();
        // 牌面大小按当前帧的投影/分辨率标定：1 个牌面像素 ≈ 1.25 个屏幕像素（距离 32 格处）
        double tanHalfFovY = 1.0 / Math.max(1.0E-4, event.getProjectionMatrix().m11());
        frameWorldPerPixel = NameplateLayout.baseWorldPerPixel(tanHalfFovY, minecraft.getWindow().getHeight());
        // 正交下世界格/像素是常数：不按 distance 放大，否则远处城牌会越远越大（G63）
        boolean ortho = !ProjectionMorph.isOrthoDisabled()
                && ViewState.get().orthoWeight() >= 1.0f;
        // 工单要求：不从事件投影矩阵反解（该阶段矩阵未必是正交主投影），
        // 直接用主投影同一份 halfHeight，保证牌面尺寸与画面比例一致。
        double orthoHalfHeight = ProjectionMorph.viewHalfHeight(cameraPos.y,
                SandboxParams.get().seaLevel(), LiveFov.fovY(minecraft));
        frameOrthoHalfHeight = ortho ? orthoHalfHeight : -1.0;
        // 正交投影的宽高比必须与 GameRendererMixin 塞给主投影的那一份同源（帧缓冲宽高）
        frameOrthoAspect = ortho
                ? (double) minecraft.getWindow().getWidth() / Math.max(1, minecraft.getWindow().getHeight())
                : -1.0;
        // 牌面基向量：相机 right / down，屏幕框与牌面顶点都用这一份
        Vector3f left = camera.getLeftVector();
        Vector3f up = camera.getUpVector();
        Vector3f right = new Vector3f(-left.x(), -left.y(), -left.z());
        Vector3f down = new Vector3f(-up.x(), -up.y(), -up.z());

        List<Plate> plates = collect(snapshot);
        lastPlates = plates.size();
        // 空帧也得把上一帧的屏幕框清掉：探针的 real= 读的是「这一帧有几块框」，
        // 留着上一帧的数会让 real=[1-9] 的等待把空画面当成有牌。
        lastScreenBoxes = List.of();
        if (plates.isEmpty()) {
            reason("快照里没有城也没有军队");
            lastDrawn = 0;
            lastTooSmall = 0;
            lastAvoidMoved = 0;
            lastAvoidDropped = 0;
            lastCulled = 0;
            NameplateOverlay.publishBadges(java.util.List.of());
            NameplateOverlay.publishTargets(List.of());
            NameplateOverlay.publish(java.util.List.of(), 0);
            return;
        }

        List<NameplateLayout.Candidate> candidates = new ArrayList<>(plates.size());
        Map<Integer, Double> distances = new LinkedHashMap<>();
        // 屏幕框每块只算一次：候选判定（onScreen）与重叠避让吃同一份数据，不会各说各话。
        // 正交段尤其重要——用透视口径投出来的矩形根本不在正确位置（G127）
        Map<Integer, NameplateLayout.ScreenBox> boxByKey = new HashMap<>();
        int screenWidth = projectionCamera.screenWidth();
        int screenHeight = projectionCamera.screenHeight();
        StringBuilder detail = new StringBuilder();
        int tooSmall = 0;
        for (Plate plate : plates) {
            double distance = Math.sqrt(sq(plate.x() - cameraPos.x) + sq(plate.y() - cameraPos.y)
                    + sq(plate.z() - cameraPos.z));
            distances.put(key(plate), distance);
            int rank = plate.kind() == KIND_CITY ? plate.population() : plate.troops();
            NameplateLayout.ScreenBox box = screenBox(projectionCamera, right, down, plate, distance);
            if (box != null) {
                boxByKey.put(key(plate), box);
            }
            // 距离剔除（2026-12-07 主人拍板）：牌画不画只看「投到屏幕上还摆不摆得下版面」，
            // 不再拿地形遮挡当依据——牌本来就画在最上层（见下方深度策略）。
            // 判据只有一条：NameplateTextLayout.isReadable（牌太窄就停画），
            // 和文字层 layout() 返回 null 是同一根线，不存在「牌不画了字还画」的可能。
            // 单位要当心：box 是 GUI 像素（ScreenProjector 的相机拿的是 getGuiScaledWidth/Height），
            // isReadable 内部乘 GUI 缩放，别在外面自己乘。
            // 选中的那块不剔：它是玩家点出来的，再远也得看得见自己在选谁。
            // 两条剔除线：牌面摆不下（isReadable），或者城名的字会画成 1 个设备像素的糊点
            // （MIN_TEXT_DEVICE_PIXELS，低 GUI 缩放下的空板子就是这条线没兜住，2026-12-08 主人拍板）。
            boolean unreadable = box != null && !plate.selected()
                    && (!NameplateTextLayout.isReadable(box.width(), box.height(), guiScale())
                        || NameplateTextLayout.nameFontDevicePixels(box.width(), plate.plateWidth(), guiScale())
                                < NameplateTextLayout.MIN_TEXT_DEVICE_PIXELS);
            if (unreadable) {
                tooSmall++;
            }
            boolean onScreen = !unreadable && (box != null
                    ? NameplateLayout.boxTouchesScreen(box, screenWidth, screenHeight)
                    : onScreen(projectionCamera, plate));
            if (detail.length() < 420) {
                detail.append(' ').append(plate.kind() == KIND_CITY ? "城" : "军").append(plate.id())
                        .append(",世界 ").append(Math.round(plate.x())).append('/')
                        .append(Math.round(plate.y())).append('/').append(Math.round(plate.z()))
                        .append(",距 ").append(Math.round(distance))
                        .append(",屏幕 ").append(box == null ? "背后"
                                : Math.round(box.centerX()) + "/" + Math.round(box.centerY())
                                        + ",高" + Math.round(box.height() * lastGuiScale));
            }
            candidates.add(new NameplateLayout.Candidate(plate.kind(), plate.id(), distance, rank,
                    plate.selected(), onScreen));
        }
        lastTooSmall = tooSmall;
        lastDetail = detail.toString();
        List<NameplateLayout.Candidate> chosen = NameplateLayout.choose(candidates, mode);
        lastCandidates = chosen.size();
        if (chosen.isEmpty()) {
            reason("候选全被剔掉（屏幕外或超出视距）");
            lastDrawn = 0;
            lastAvoidMoved = 0;
            lastAvoidDropped = 0;
            lastCulled = lastPlates;
            lastScreenBoxes = List.of();
            NameplateOverlay.publishBadges(java.util.List.of());
            NameplateOverlay.publishTargets(List.of());
            NameplateOverlay.publish(java.util.List.of(), lastPlates);
            return;
        }

        Map<Integer, Plate> byKey = new HashMap<>();
        for (Plate plate : plates) {
            byKey.put(key(plate), plate);
        }

        // 屏幕空间重叠避让（工单改动 B）：屏幕框上面已经按当前投影口径算过一次，
        // 这里只把选中的那些挑出来（不再重复投影，避免和 onScreen 判定对不上）
        List<NameplateLayout.ScreenBox> screenBoxes = new ArrayList<>(chosen.size());
        for (NameplateLayout.Candidate candidate : chosen) {
            NameplateLayout.ScreenBox box = boxByKey.get(key(candidate.kind(), candidate.id()));
            if (box != null) {
                screenBoxes.add(box);
            }
        }
        // 探针注入的「同点叠 N 份」：真框的摆放必须先单独算一遍，复制框不许参与——
        // 复制框和真框同 rank，会被 avoidOverlaps 排到前面、占掉真框要用的偏移，
        // 让真牌凭空挪位或被丢弃。复制框走自己一遍避让，被挤掉的照样由
        // badgesForDropped 发布（共用那条下发路径），探针不自己发一个点，见 probeInjectCrowd。
        List<NameplateLayout.ScreenBox> realBoxes = List.copyOf(screenBoxes);
        List<NameplateLayout.Placement> placements = NameplateLayout.avoidOverlaps(realBoxes,
                screenWidth, screenHeight);
        Map<Integer, Double> offsetByKey = new HashMap<>();
        // 谁被摆下了按<b>对象身份</b>认，不按 key：复制框和真框同一个 id，key 一样，
        // 按 key 判会把被挤掉的复制框也算成「摆下了」。
        java.util.Set<NameplateLayout.ScreenBox> placedBoxes =
                java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        int moved = 0;
        for (NameplateLayout.Placement placement : placements) {
            NameplateLayout.ScreenBox box = placement.box();
            placedBoxes.add(box);
            offsetByKey.put(key(box.kind(), box.id()), placement.offsetY());
            if (placement.offsetY() != 0.0) {
                moved++;
            }
        }
        lastAvoidMoved = moved;
        lastAvoidDropped = realBoxes.size() - placements.size();
        // 只记真框：探针的 real= 读数与下一轮注入都以这一份为准，别把注入的份数越叠越多
        lastScreenBoxes = realBoxes;
        lastScreenW = screenWidth;
        lastScreenH = screenHeight;

        // 复制框单独摆一遍（同点叠 N 份）：只用来逼出纹章点，这一帧不画它们
        List<NameplateLayout.ScreenBox> probeBoxes = new ArrayList<>();
        int crowdCopies = probeCrowdCopies;
        if (crowdCopies > 0 && !realBoxes.isEmpty()) {
            NameplateLayout.ScreenBox seed = null;
            for (NameplateLayout.ScreenBox box : realBoxes) {
                if (!box.selected()) {
                    seed = box;
                    break;
                }
            }
            if (seed == null) {
                seed = realBoxes.get(0);
            }
            for (int i = 0; i < crowdCopies; i++) {
                probeBoxes.add(new NameplateLayout.ScreenBox(seed.kind(), seed.id(), seed.centerX(),
                        seed.centerY(), seed.width(), seed.height(), seed.rank(), false));
            }
            for (NameplateLayout.Placement placement : NameplateLayout.avoidOverlaps(probeBoxes,
                    screenWidth, screenHeight)) {
                placedBoxes.add(placement.box());
            }
        }

        List<Job> jobs = new ArrayList<>(chosen.size());
        List<NameplateTextLayout.Entry> overlay = new ArrayList<>(chosen.size());
        List<NameplateOverlay.Target> targets = new ArrayList<>(chosen.size());
        // 挤不下的牌退化成纹章点（item 296 §5），这一帧要画的点全在这
        List<NameplateOverlay.Badge> badges = badgesForDropped(realBoxes,
                box -> !placedBoxes.contains(box));
        if (!probeBoxes.isEmpty()) {
            // 探针复制框被挤掉的点，同样走 badgesForDropped 下发
            badges.addAll(badgesForDropped(probeBoxes, box -> !placedBoxes.contains(box)));
        }
        // 与 overlay 下标一一对齐：每块牌的名单数据（展开时才填进 Entry，见 expandAllyListIfHovered）。
        // 名单只此一份，折叠帧 Entry 里是空的 —— 面板「画不画」由这里的数据决定，不是常驻。
        List<NameplateAllyList.ListData> allyData = new ArrayList<>(chosen.size());
        // 本帧最虚的一块（诊断行报它）；沙盘俯瞰段应恒为 1.00
        lastFadeAlpha = 1.0F;
        lastFadeNearDistance = 0.0;
        lastFadeFarDistance = 0.0;
        for (NameplateLayout.Candidate candidate : chosen) {
            Plate plate = byKey.get(key(candidate.kind(), candidate.id()));
            if (plate == null) {
                continue;
            }
            int plateKey = key(plate);
            NameplateLayout.ScreenBox box = boxByKey.get(plateKey);
            if (box != null && !offsetByKey.containsKey(plateKey)) {
                // 所有候选位置都压着别的牌：整块牌不画（绝不留叠字）。纹章点已由
                // badgesForDropped 按同一份屏幕框统一下发（item 296 §5）。
                continue;
            }
            double distance = distances.getOrDefault(plateKey, candidate.distance());
            // 整块牌的透明度（淡出）：世界层与 GUI 层吃同一份，飘带 / 头像 / 文字一起淡
            float alpha = plateAlpha(distance);
            if (alpha < lastFadeAlpha) {
                lastFadeAlpha = alpha;
            }
            if (lastFadeNearDistance == 0.0 || distance < lastFadeNearDistance) {
                lastFadeNearDistance = distance;
            }
            if (distance > lastFadeFarDistance) {
                lastFadeFarDistance = distance;
            }
            double localOffsetY = 0.0;
            if (box != null && box.height() > 1.0E-6) {
                // 屏幕像素 → 牌面局部像素：这块牌在屏幕上高 = 牌高 个牌面像素
                localOffsetY = offsetByKey.getOrDefault(plateKey, 0.0) * PLATE_H / box.height();
            }
            jobs.add(new Job(plate, distance, new Matrix4f(event.getModelViewMatrix())
                    .translate((float) (plate.x() - cameraPos.x), (float) (plate.y() - cameraPos.y),
                            (float) (plate.z() - cameraPos.z)), localOffsetY, alpha));
            if (box != null) {
                // 文字与纹章图案交给 GUI 层按整数设备像素画（G240）：这里只把这一帧的屏幕矩形搬过去。
                // 文字颜色跟着当前图层走（Item 256）：唯一出口 MapLayerColors.nameplateColor，
                // 与底板 / 顶栏 / 圆盘同一个出口，名牌文字和名牌底色不再各说各话。
                // 这块牌在屏幕上的竖向错位（设备像素，避让重叠用）：master 同一份口径，别按牌面像素算。
                double screenOffsetY = offsetByKey.getOrDefault(plateKey, 0.0);
                if (alpha > 0) {
                    targets.add(new NameplateOverlay.Target(plate.kind(), plate.id(),
                            box.centerX() - box.width() / 2.0, box.centerY() + screenOffsetY - box.height() / 2.0,
                            box.width(), box.height()));
                }
                overlay.add(new NameplateTextLayout.Entry(plate.kind(), plate.name(), plate.population(),
                        plate.troops(), hasTarget(plate) ? plate.targetName() : "", plate.capital(),
                        MapLayerColors.nameplateColor(snapshot, plate.polityId()), plate.plateWidth(),
                        box.centerX() - box.width() / 2.0,
                        box.centerY() + screenOffsetY - box.height() / 2.0,
                        box.width(), box.height(),
                        plate.playerUuid(), plate.allyCells(), plate.vassalCells(), alpha,
                        // 折叠态：名单行留空（面板不画）；真数据在 allyData 里，悬停时才填进来
                        List.of(), 0, plate.allyListNameFontPx(),
                        plate.allyTotal()));
                allyData.add(plate.allyList());
            }
        }
        lastDrawn = jobs.size();
        lastRects = rectSummary(overlay);
        lastCapitals = capitalSummary(overlay);
        lastAllies = alliesSummary(overlay);
        lastAllyBlocks = allyBlockSummary(overlay);
        lastAllySlots = allySlotSummary(overlay);
        lastAllyAnchors = allyAnchorSummary(overlay);
        lastCrowns = crownSummary(overlay);
        lastAllyCellKinds = allyCellSummary(overlay);
        lastPolityColors = polityColorSummary(overlay);
        lastVassalTiers = vassalTierSummary(overlay);
        lastVassalSlots = vassalSlotSummary(overlay);
        lastVassalColors = vassalColorSummary(overlay);
        List<NameplateTextLayout.Entry> shown = expandAllyListIfHovered(overlay, allyData);
        announceAllyList(overlay, shown);
        int culled = Math.max(0, lastPlates - lastDrawn);
        lastCulled = culled;
        NameplateOverlay.publishBadges(badges);
        NameplateOverlay.publishTargets(targets);
        NameplateOverlay.publish(shown, culled);
        if (jobs.isEmpty()) {
            return;
        }
        lastReason = "";
        MultiBufferSource.BufferSource buffer = minecraft.renderBuffers().bufferSource();
        drawWorldLayer(buffer, jobs, right, down, snapshot);
    }

    /**
     * 本帧可选出的牌叠好之后，把「+N」悬停的那块牌展开成名单（Item 220）。
     *
     * <p>交互选的是<b>悬停</b>（不是点击）：名牌本来就跟着相机满屏飞，点击要先「选中再展开」两步、
     * 还得跟点击选城抢同一个左键；悬停一问就走、鼠标一挪就收，最贴近「看看把谁折起来了」这个念头，
     * 也不会在世界里留下任何状态（不必记「上一帧点开了谁」）。
     */
    static final String ALLY_LIST_TRIGGER = "hover";

    /** 悬停判定半径的额外余量（设备像素）：手抖 1~2 像素不算离开。 */
    static final int HOVER_SLOP = 2;

    /** 最近一次悬停命中的「+N」角标（诊断用）。 */
    private static String lastAllyHover = "";

    /** 展开状态刚变过：诊断行不许等 5 秒节流，立刻把新状态打出来（判据要读到「展开=开」那一行）。 */
    private static boolean allyListDirty = true;

    /** 让下一帧的诊断行立刻重打（probe park / off 改的是靶子，不经过 hit 分支，得手动置脏）。 */
    public static void markAllyListDirty() {
        allyListDirty = true;
    }

    /**
     * 鼠标现在怼在哪一格的「+N」上、靶子是谁。两个 sources：
     * <ul>
     *   <li>{@code mouse} —— 真鼠标在窗口里、且没有界面打开；</li>
     *   <li>{@code probe}  —— scaffold 的 {@code /api/input/probe} 注入的「想看这块牌的名单」。
     *       云端人机里没有真鼠标（Xvfb 下鼠标坐标恒在窗口外），悬停必须有一个真投递的入口，
     *       否则「交互能展开名单」这条在云端永远验不到。probe 的<b>真实鼠标位置优先</b>：
     *       它只是把「镜头对着它、鼠标怼上去」这件事喂给同一条 {@link #pickAllyBadge} 判定。</li>
     * </ul>
     */
    static String hoverSource() {
        return NameplateHover.source();
    }

    /**
     * 本帧鼠标的位置（设备像素）；没有鼠标 / 有界面打开时返回 null。
     *
     * <p>GUI 层与设备像素是两套单位：{@code GuiGraphics} 用的是 GUI 像素，牌面读数用的是
     * 「GUI 像素 × GUI 缩放」的设备像素，所以这里换算一次。</p>
     */
    static int[] pointerDevice() {
        Minecraft minecraft = minecraft();
        if (minecraft.screen != null || minecraft.mouseHandler == null) {
            return null;
        }
        double mx = minecraft.mouseHandler.xpos();
        double my = minecraft.mouseHandler.ypos();
        double scale = minecraft.getWindow().getGuiScale();
        if (scale < 1.0) {
            scale = 1.0;
        }
        int[] real = new int[] {(int) Math.round(mx), (int) Math.round(my)};
        // 云端人机没有真鼠标（Xvfb 下坐标恒在窗口外）：probe 投递的靶子优先，喂给同一条判定
        int[] probed = NameplateHover.pointerDevice();
        return NameplateHover.probeActive() && probed != null ? probed : real;
    }

    /**
     * 鼠标落在哪一块牌的「+N」角标上。
     *
     * <p>与 {@link NameplateOverlay#draw} 吃同一个 {@link NameplateTextLayout#layout}，所以
     * 「画在哪」与「点得中」不可能差一像素。被点中的格<b>整块矩形</b>（够大够好点）加一点余量。</p>
     *
     * @param pointer    鼠标位置（设备像素）；{@code null} 表示没有鼠标
     * @param guiScale   本帧 GUI 缩放
     * @param screenWidth, screenHeight 屏幕尺寸（设备像素）
     * @param kept       本帧真画出来的牌（下标与诊断行的 {@code #i} 对齐）
     * @return 命中的牌子下标；没有命中返回 −1
     */
    public static int pickAllyBadge(int[] pointer, int guiScale, int screenWidth, int screenHeight,
            List<NameplateTextLayout.Entry> kept) {
        if (pointer == null || kept == null || kept.isEmpty()) {
            return -1;
        }
        Font font = minecraft().font;
        for (int i = 0; i < kept.size(); i++) {
            NameplateTextLayout.Entry entry = kept.get(i);
            if (entry.allyTotal() <= NameplateLayout.MAX_ALLY_CELLS) {
                continue;
            }
            NameplateTextLayout.Layout layout = NameplateTextLayout.layout(entry, guiScale,
                    metricsOf(font, entry), screenWidth, screenHeight);
            if (layout == null) {
                continue;
            }
            int scale = Math.max(1, guiScale);
            double u = Math.round(entry.width() * scale)
                    / (double) Math.max(1, entry.plateWidthPixels());
            NameplateTextLayout.Rect badge = NameplateTextLayout.allyListBadge(entry,
                    entry.allyTotal(), u, scale);
            if (!badge.present()) {
                continue;
            }
            boolean hit = pointer[0] >= badge.x() - HOVER_SLOP
                    && pointer[0] < badge.x() + badge.size() + HOVER_SLOP
                    && pointer[1] >= badge.y() - HOVER_SLOP
                    && pointer[1] < badge.y() + badge.size() + HOVER_SLOP;
            if (NameplateHover.probeActive()) {
                // 探针活着时才打：判据对不上时就靠这一行分清「几何错位」还是「指针没进来」
                WorldBoxMod.LOGGER.info("[allylist] 探针命中 #{} 指针={},{} 角标={},{},{} 命中={}",
                        i, pointer[0], pointer[1], badge.x(), badge.y(), badge.size(), hit);
            }
            // 上一帧已经展开的那块：鼠标落在面板里也算「还怼着」，不然名单一弹出来就闪断
            if (!hit) {
                NameplateTextLayout.AllyListRects list = layout.allyList();
                if (entry.allyListLines() > 0 && list.height() > 0) {
                    hit = pointer[0] >= list.x() - HOVER_SLOP
                            && pointer[0] < list.right() + HOVER_SLOP
                            && pointer[1] >= list.y() - HOVER_SLOP
                            && pointer[1] < list.bottom() + HOVER_SLOP;
                }
            }
            if (hit) {
                return i;
            }
        }
        return -1;
    }

    /** 牌面文字度量：与 {@link NameplateOverlay#draw} 喂给 {@code layout} 的同一套。 */
    static NameplateTextLayout.FontMetrics metricsOf(Font font, NameplateTextLayout.Entry entry) {
        return new NameplateTextLayout.FontMetrics(
                font.width(entry.name()),
                font.width(Integer.toString(entry.population())),
                font.width(Integer.toString(entry.troops())),
                entry.target().isEmpty() ? 0 : font.width(entry.target()));
    }

    /** 名单里最长那行名字的字体像素宽（定面板宽度用）。 */
    static int longestNameFontPx(Font font, NameplateAllyList.ListData list) {
        int width = 0;
        for (NameplateAllyList.AllyEntry row : list.rows()) {
            width = Math.max(width, font.width(row.name()));
        }
        return width;
    }

    /**
     * 把本帧命中的那块牌的名单填进它要画的数据里（其余牌原样）。
     *
     * <p>名单数据只此一份，来自 {@code draw} 里与 overlay 下标对齐的 {@code allyData}
     * （源头是牌自己的盟友列表，{@link NameplateAllyList#of}）；折叠帧的 Entry 里是空的，
     * 所以「面板画不画」完全由这里决定 —— 不是常驻。</p>
     */
    public static List<NameplateTextLayout.Entry> withAllyListExpanded(List<NameplateTextLayout.Entry> overlay,
            List<Integer> targets, List<NameplateAllyList.ListData> allyData) {
        if (overlay == null || overlay.isEmpty()) {
            return overlay == null ? List.of() : overlay;
        }
        List<NameplateTextLayout.Entry> out = new ArrayList<>(overlay.size());
        for (int i = 0; i < overlay.size(); i++) {
            NameplateTextLayout.Entry entry = overlay.get(i);
            NameplateAllyList.ListData data = allyData != null && i < allyData.size() ? allyData.get(i) : null;
            if (!targets.contains(i) || data == null || !data.present()) {
                out.add(entry);
                continue;
            }
            // 展开时块里多一格真的角标格（与 allyListBadge 推的 geometry 同源）：块几何要跟着变，
            // 但不许再补一份「+N」数值 —— N 由 allyTotal 算，两处各算会差一格。
            NameplateLayout.AllyBlock listed = NameplateLayout.allyBlock(entry.allyCells());
            if (!listed.present()) {
                out.add(entry);
                continue;
            }
            List<NameplateLayout.AllyCell> cells = new ArrayList<>(entry.allyCells());
            NameplateLayout.AllyCell last = cells.get(cells.size() - 1);
            cells.add(new NameplateLayout.AllyCell(last.kind(), last.uuid(), last.color(), false));
            out.add(new NameplateTextLayout.Entry(entry.kind(), entry.name(), entry.population(),
                    entry.troops(), entry.target(), entry.capital(), entry.color(),
                    entry.plateWidthPixels(), entry.left(), entry.top(), entry.width(), entry.height(),
                    entry.playerUuid(), cells, entry.vassalCells(), entry.alpha(),
                    data.rows(), data.more(), entry.allyListNameFontPx(),
                    entry.allyTotal()));
        }
        return out;
    }

    /**
     * 本帧鼠标怼在哪一格的「+N」上，以及要不要展开。
     *
     * <p>交互选的是<b>悬停</b>（不是点击）：名牌本来就跟着相机满屏飞，点击要先「选中再展开」两步、
     * 还得跟点击选城抢同一个左键；悬停一问就走、鼠标一挪就收，最贴近「看看把谁折起来了」这个念头，
     * 也不会在世界里留下任何状态（不必记「上一帧点开了谁」）。</p>
     */
    static List<NameplateTextLayout.Entry> expandAllyListIfHovered(List<NameplateTextLayout.Entry> overlay,
            List<NameplateAllyList.ListData> allyData) {
        Minecraft minecraft = minecraft();
        int guiScale = Math.max(1, (int) Math.round(minecraft.getWindow().getGuiScale()));
        int screenWidth = minecraft.getWindow().getGuiScaledWidth() * guiScale;
        int screenHeight = minecraft.getWindow().getGuiScaledHeight() * guiScale;
        int[] pointer = pointerDevice();
        int hit = pickAllyBadge(pointer, guiScale, screenWidth, screenHeight, overlay);
        lastAllyHover = hit >= 0 ? "开 #" + hit : "关";
        if (hit < 0) {
            return overlay;
        }
        allyListDirty = true;
        return withAllyListExpanded(overlay, List.of(hit), allyData);
    }

    /**
     * Item 220 的诊断行：展开时每帧打一行，判据靠它读数（**不许只靠肉眼看图**）。
     *
     * <p>格式（{@code [allylist]} 开头，一行到底）：</p>
     * <pre>
     * [allylist] 展开=开 牌=#1 角标=x,y,s 行数=20 条数=21 首行=A 末行=T 行高=26
     *   首行y=612 末行y=638 屏高=864 名单=A,B,... 盟友数=34 N=29 还有=9
     *   名单矩形=x,y,w,h 屏=1536x864 来源=mouse|probe
     * </pre>
     *
     * <p>「行数」= 名字行数（不含「还有 M 个」那一行）；「条数」= 面板里一共几行（含那一行）。
     * 「首行y / 末行y / 行高 / 屏高」是判据的<b>可见性</b>断言
     * （{@code 末行y > 0 且 末行y + 行高 ≤ 屏高}）—— 数据有 ≠ 玩家看得见。</p>
     */
    static void announceAllyList(List<NameplateTextLayout.Entry> overlay, List<NameplateTextLayout.Entry> shown) {
        long now = System.nanoTime();
        if (now - lastAllyListNanos < 5_000_000_000L && !allyListDirty) {
            return;
        }
        lastAllyListNanos = now;
        allyListDirty = false;
        Minecraft minecraft = minecraft();
        int guiScale = Math.max(1, (int) Math.round(minecraft.getWindow().getGuiScale()));
        int screenWidth = minecraft.getWindow().getGuiScaledWidth() * guiScale;
        int screenHeight = minecraft.getWindow().getGuiScaledHeight() * guiScale;
        WorldBoxMod.LOGGER.info("{}", allyListDiagLine(shown, overlay, guiScale, screenWidth, screenHeight,
                minecraft.font, hoverSource()));
        if (NameplateHover.probeActive()) {
            // info 不是 debug：这行是给判据读的证据（靶子坐标 + 存活），云端只抓 info 及以上
            WorldBoxMod.LOGGER.info("{}", NameplateHover.probeLog());
        }
    }

    /**
     * 见 {@link #announceAllyList} 的格式说明；单独抽出来是为了让判据的读法在代码里只有一处。
     *
     * <p>角标矩形必须取<b>折叠态</b>那块牌算（{@code folded}）—— 那正是
     * {@link #pickAllyBadge} 判「怼没怼上」用的同一份几何。展开态的牌盟友格多了一格，
     * 拿它算角标会整体错位一格，判据照着诊断行去点会点空。</p>
     */
    static String allyListDiagLine(List<NameplateTextLayout.Entry> shown,
            List<NameplateTextLayout.Entry> folded, int guiScale,
            int screenWidth, int screenHeight, Font font, String source) {
        int scale = Math.max(1, guiScale);
        for (int i = 0; i < shown.size(); i++) {
            NameplateTextLayout.Entry entry = shown.get(i);
            NameplateTextLayout.Entry badgeSource = folded != null && i < folded.size() ? folded.get(i) : entry;
            // 「能不能展开」看盟友数，不看这一帧填没填名单 —— 折叠帧的名单是空的，
            // 但角标照样画在屏幕上，判据必须能从折叠帧读出角标矩形去怼它。
            if (badgeSource.allyTotal() <= NameplateLayout.MAX_ALLY_CELLS) {
                continue;
            }
            NameplateTextLayout.Layout layout = NameplateTextLayout.layout(entry, guiScale,
                    metricsOf(font, entry), screenWidth, screenHeight);
            int badgeTotal = badgeSource.allyTotal();
            double u = Math.round(badgeSource.width() * scale)
                    / (double) Math.max(1, badgeSource.plateWidthPixels());
            NameplateTextLayout.Rect badge = NameplateTextLayout.allyListBadge(badgeSource,
                    badgeTotal, u, scale);
            if (layout == null || !layout.showsAllyList()) {
                // 折叠态：名单没画，但角标在 —— 报角标（判据拿它当靶子），名单矩形记 '-'。
                return String.format(java.util.Locale.ROOT,
                        "[allylist] 展开=关 牌=#%d 角标=%d,%d,%d 行数=0 条数=0 首行=- 末行=-"
                                + " 行高=0 首行y=- 末行y=- 屏高=%d 名单=- 盟友数=%d N=%d 还有=0"
                                + " 名单矩形=- 屏=%dx%d 来源=%s 鼠标=%s",
                        i, badge.x(), badge.y(), badge.size(), screenHeight, badgeTotal,
                        NameplateTextLayout.allyListCollapsed(badgeTotal),
                        screenWidth, screenHeight, source, pointerOf());
            }
            NameplateTextLayout.AllyListRects list = layout.allyList();
            return String.format(java.util.Locale.ROOT,
                    "[allylist] 展开=开 牌=#%d 角标=%d,%d,%d 行数=%d 条数=%d 首行=%s 末行=%s"
                            + " 行高=%d 首行y=%d 末行y=%d 屏高=%d 名单=%s 盟友数=%d N=%d 还有=%d"
                            + " 名单矩形=%d,%d,%d,%d 屏=%dx%d 来源=%s 鼠标=%s",
                    i, badge.x(), badge.y(), badge.size(), list.rows(), list.rows() + (list.more() > 0 ? 1 : 0),
                    entry.allyListRows().isEmpty() ? "-" : entry.allyListRows().get(0).name(),
                    entry.allyListRows().isEmpty() ? "-"
                            : entry.allyListRows().get(entry.allyListRows().size() - 1).name(),
                    list.rowHeight(), list.firstRowY(), list.lastRowY(), screenHeight, namesOf(entry),
                    entry.allyTotal(), NameplateTextLayout.allyListCollapsed(entry.allyTotal()),
                    list.more(), list.x(), list.y(), list.width(), list.height(),
                    screenWidth, screenHeight, source, pointerOf());
        }
        return String.format(java.util.Locale.ROOT,
                "[allylist] 展开=关 牌=- 角标=- 行数=0 条数=0 首行=- 末行=- 行高=0 首行y=- 末行y=-"
                        + " 屏高=%d 名单=- 盟友数=- N=- 还有=0 名单矩形=- 屏=%dx%d 来源=%s 鼠标=%s",
                screenHeight, screenWidth, screenHeight, source, pointerOf());
    }

    /**
     * 本帧判定实际用到的鼠标点（设备像素），诊断行末尾的 {@code 鼠标=x,y}。
     *
     * <p>和 {@link #pointerDevice()} 是同一个入口：折叠帧要同时看到 {@code 来源=probe} 与
     * {@code 鼠标=-1,-1}，一行就能证明「靶子活着且被挪开了」，不必再猜。</p>
     */
    private static String pointerOf() {
        int[] pointer = pointerDevice();
        return pointer == null ? "无" : pointer[0] + "," + pointer[1];
    }

    private static String namesOf(NameplateTextLayout.Entry entry) {
        StringBuilder sb = new StringBuilder();
        for (NameplateAllyList.AllyEntry row : entry.allyListRows()) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(row.name());
        }
        return sb.length() == 0 ? "-" : sb.toString();
    }

    /** 本帧所有选出来的牌：牌身 → 头像 → 选中的那块，三批画完（深度策略见方法内注释）。 */
    private static void drawWorldLayer(MultiBufferSource.BufferSource buffer, List<Job> jobs,
            Vector3f right, Vector3f down, SimSnapshot snapshot) {
        if (jobs.isEmpty()) {
            return;
        }
        // 深度策略统一（2026-12-07 主人拍板）：名牌永远画在方块上面，透视和正交都走
        // NO_DEPTH_TEST + 显式关深度测试。远近观感靠距离剔除（见候选循环），不靠和地形比深度。
        RenderType solid = solidType(true);
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        RenderSystem.disableCull();
        // 牌面内部不写深度：底色 / 描边 / 纹章靠绘制顺序叠，写深度会自己咬自己
        RenderSystem.depthMask(false);
        // 雾：position_color 会把顶点色往雾色上混，俯瞰时牌子离相机好几百格，
        // 不关雾整块牌会被雾吃掉（远景网格那边同样处理）。画完恢复。
        float fogStartBefore = RenderSystem.getShaderFogStart();
        float fogEndBefore = RenderSystem.getShaderFogEnd();
        RenderSystem.setShaderFogStart(1.0E7F);
        RenderSystem.setShaderFogEnd(1.0E7F + 1.0F);
        // 正交往常整屏深度被像素风合成写成 0.5，牌在视空间里离相机很远，
        // 光靠 RenderType 的 NO_DEPTH_TEST 实测不生效（G127），这里显式关深度测试。
        // 透视段同理：llvmpipe（云端 Xvfb 软件渲染）下带 LEQUAL 深度测试的牌一个像素都不出，
        // 统一关掉后两条路径行为一致（视觉槽扩容 spike 的结论）。
        RenderSystem.disableDepthTest();
        // 顶点色里已经乘进了淡出 alpha，着色器色必须回白，否则会和上一帧 GUI 层残留的颜色相乘
        RenderSystem.setShaderColor(1.0F, 1.0F, 1.0F, 1.0F);

        try {
            for (Job job : jobs) {
                if (!job.plate().selected()) {
                    drawBackdrop(buffer, job, right, down, snapshot, solid);
                }
            }
            buffer.endBatch(solid);
            // 头像走另一套带贴图的渲染类型，单独一批：必须在牌身之后画（否则被牌身盖住）
            for (Job job : jobs) {
                if (!job.plate().selected()) {
                    drawAvatars(buffer, job, right, down);
                }
            }
            buffer.endBatch();

            drawSelected(buffer, jobs, right, down, snapshot);
        } finally {
            buffer.endBatch();
            RenderSystem.setShaderFogStart(fogStartBefore);
            RenderSystem.setShaderFogEnd(fogEndBefore);
            RenderSystem.enableDepthTest();
            RenderSystem.depthMask(true);
            RenderSystem.enableCull();
            RenderSystem.disableBlend();
        }
    }

    /** 选中的那块：关深度测试，穿透地形画在最上层（工单 §3.6）。文字/纹章图案由 {@link NameplateOverlay} 叠在上面。 */
    private static void drawSelected(MultiBufferSource.BufferSource buffer, List<Job> jobs,
            Vector3f right, Vector3f down, SimSnapshot snapshot) {
        Job selected = null;
        for (Job job : jobs) {
            if (job.plate().selected()) {
                selected = job;
            }
        }
        if (selected == null) {
            return;
        }
        RenderType solid = solidType(true);
        RenderSystem.disableDepthTest();
        RenderSystem.depthMask(false);
        try {
            drawBackdrop(buffer, selected, right, down, snapshot, solid);
            buffer.endBatch(solid);
            drawAvatars(buffer, selected, right, down);
            buffer.endBatch();
        } finally {
            RenderSystem.depthMask(true);
            RenderSystem.enableDepthTest();
        }
    }

    // ---------------------------------------------------------------- 牌面

    /**
     * 一条飘带底版：外扩一圈深色描边（选中时金色）→ 王国色压暗的牌身 → 下沿递进压暗 →
     * 顶边王国色细条 → 左端那个圆（首都 / 军牌由 {@link #drawAvatars} 贴玩家皮肤头，
     * 普通城画王国色圆盘、图案由 GUI 层叠城图标）。
     *
     * <p>所有横条都按 {@link NameplateLayout#bannerLeftEdge} / {@link NameplateLayout#bannerRightEdge}
     * 收口，所以描边等宽地贴着轮廓走，不会像矩形边框那样在圆角和尖角上戳出去（G167 的像素判据）。</p>
     *
     * <p>每个颜色都先过 {@link NameplateLayout#scaleAlpha}：整块牌（含描边、牌身、顶边条、圆盘）
     * 按 {@code job.alpha()} 一起淡，不是只淡底框（item 188 §二.4）。{@code alpha = 1} 时
     * 原样返回，不改变既有观感。</p>
     */
    private static void drawBackdrop(MultiBufferSource.BufferSource buffer, Job job, Vector3f right,
            Vector3f down, SimSnapshot snapshot, RenderType type) {
        Plate plate = job.plate();
        float alpha = job.alpha();
        Matrix4f matrix = transform(job, right, down, 0F);
        int argb = MapLayerColors.nameplateColor(snapshot, plate.polityId());
        int body = NameplateLayout.scaleAlpha(darken(argb, BG_ALPHA), alpha);
        int accent = NameplateLayout.scaleAlpha(0xFF000000 | (argb & 0x00FFFFFF), alpha);
        int rim = NameplateLayout.scaleAlpha(plate.selected() ? RIM_SELECTED : RIM_DARK, alpha);
        float rimWidth = plate.selected() ? 2.2F : 1.2F;
        VertexConsumer quads = buffer.getBuffer(type);
        float hw = plate.plateWidth() / 2F;
        float hh = PLATE_H / 2F;

        // 描边：同一形状按边缘外扩一圈先画，牌身随后盖上去，露出来的就是一圈等宽轮廓
        bannerBand(quads, matrix, hw + rimWidth, hh + rimWidth, TIP + rimWidth,
                -(hh + rimWidth), hh + rimWidth, rim, BANNER_SLICES);
        bannerBand(quads, matrix, hw, hh, TIP, -hh, hh, body, BANNER_SLICES);
        // 下沿递进压暗：两档黑叠出来，飘带才不像一块平贴的纸（工单 §3.5 的原观感）
        bannerBand(quads, matrix, hw, hh, TIP, hh / 3F, hh * 2F / 3F,
                NameplateLayout.scaleAlpha(0x3A000000, alpha), BANNER_SLICES / 2);
        bannerBand(quads, matrix, hw, hh, TIP, hh * 2F / 3F, hh,
                NameplateLayout.scaleAlpha(0x66000000, alpha), BANNER_SLICES / 2);
        // 顶边王国色细条：牌上除了字还有一处王国色，三块牌一眼分得清是谁的
        bannerBand(quads, matrix, hw, hh, TIP, -hh, -hh + 2F, accent, 1);
        float crestX = -hw + CREST_RADIUS;
        if (wearsAvatar(plate)) {
            // 首都与军牌：左端圆里是玩家皮肤头（下方 drawAvatars 贴），这里只保留一圈深色环，
            // 免得头像旁边露出王国色圆盘显得像「头像贴在纹章上」两层皮。
            discFill(quads, matrix, crestX, 0F, CREST_RADIUS + 1.2F, rim, CREST_SLICES);
        } else {
            // 普通城的圆形纹章：深色环 + 王国色圆盘，图案由文字层叠上去（高清城图标，G242）
            discFill(quads, matrix, crestX, 0F, CREST_RADIUS + 1.2F, rim, CREST_SLICES);
            discFill(quads, matrix, crestX, 0F, CREST_RADIUS, accent, CREST_SLICES);
        }

        NameplateLayout.AllyBlock block = NameplateLayout.allyBlock(plate.allyCells());

        // 头像积木块：纹章格（AI 盟友）的底色 + 外框都跟牌身同一个 solid 批次画，
        // 皮肤格（城主 / 玩家盟友）由 drawAvatars 贴（走贴图渲染类型，单独一批）。
        drawCrestCells(quads, matrix, plate, alpha);

        // 附庸档（v5）：单独一档挂在盟友块下方，格边长缩到 2/3，外加那条「└」连线。
        // 同一批次纯色四边形，跟牌身一起淡出。
        drawVassalTier(quads, matrix, plate, block, alpha);
        // 「+N」角标格：盟友块里挂不下的成员。块常常凸出飘带，角标格底由这里铺深色格
        // （白字由 GUI 层画上去），不然白字压在草地上读不出来。
        if (block.overflow() > 0) {
            int slot = block.slots() - 1;
            float badgeX = -hw + NameplateTextLayout.blockStart(plate.kind(), NameplateTextLayout.ledByLeader(plate.allyCells()))
                    + block.slotX(slot);
            float badgeY = -block.blockHeight() / 2F + block.slotY(slot);
            quad(quads, matrix, badgeX, badgeY, badgeX + block.cellSize(), badgeY + block.cellSize(), rim);
        }
    }

    /**
     * 头像积木块里所有<b>纹章格</b>（AI 盟友 / 附庸 / 没主的城主）的实体底色。
     *
     * <p>格子里那道<b>纹章图案</b>由 GUI 层（{@link NameplateOverlay}）叠上去；这里只铺
     * 王国色底 + 一圈深色外框 + 附庸边条。纯色四边形，必须走牌身同一个 solid 批次
     * （{@link #drawBackdrop} 里调用），不能放 drawAvatars —— 那里已经 endBatch(solid)。</p>
     */
    private static void drawCrestCells(VertexConsumer quads, Matrix4f matrix, Plate plate, float alpha) {
        java.util.List<NameplateLayout.AllyCell> cells = plate.allyCells();
        if (cells.isEmpty()) {
            return;
        }
        NameplateLayout.AllyBlock block = NameplateLayout.allyBlock(cells);
        if (!block.present()) {
            return;
        }
        float hw = plate.plateWidth() / 2F;
        boolean leader = NameplateTextLayout.ledByLeader(cells);
        float blockLeft = -hw + NameplateTextLayout.blockStart(plate.kind(), leader);
        float blockTop = -block.blockHeight() / 2F;
        float cell = block.cellSize();
        float frame = Math.max(0.6F, cell / 14F);
        int drawn = Math.min(block.slots(), cells.size());
        for (int slot = 0; slot < drawn; slot++) {
            NameplateLayout.AllyCell spec = cells.get(slot);
            if (!spec.crest()) {
                continue;
            }
            float x0 = blockLeft + block.slotX(slot);
            float y0 = blockTop + block.slotY(slot);
            // 底色：纹章格用该王国的王国色
            quad(quads, matrix, x0, y0, x0 + cell, y0 + cell,
                    NameplateLayout.scaleAlpha(spec.color(), alpha));
            // 外框：一圈深色，格与格紧贴无缝才读得出「一格一格」
            quad(quads, matrix, x0, y0, x0 + cell, y0 + frame,
                    NameplateLayout.scaleAlpha(CREST_RING_ARGB, alpha));
            quad(quads, matrix, x0, y0 + cell - frame, x0 + cell, y0 + cell,
                    NameplateLayout.scaleAlpha(CREST_RING_ARGB, alpha));
            quad(quads, matrix, x0, y0, x0 + frame, y0 + cell,
                    NameplateLayout.scaleAlpha(CREST_RING_ARGB, alpha));
            quad(quads, matrix, x0 + cell - frame, y0, x0 + cell, y0 + cell,
                    NameplateLayout.scaleAlpha(CREST_RING_ARGB, alpha));
        }
    }

    /**
     * 附庸档（Item 188 v5）：单独一档，挂在盟友块下方、边长缩到盟友格的 2/3、左沿对齐城主格左沿。
     *
     * <p>格内只铺<b>该政体的王国色纹章</b>底色 + 一圈深色外框（纹章图案由 GUI 层叠上去），
     * 不画皮肤头、不画王冠。溢出时末格是「+N」角标格，铺深色底（白字由 GUI 层画），
     * 底色不压草地才读得出字。两档之间那条「└」直角短线也在这里画（牌底近黑）。</p>
     */
    private static void drawVassalTier(VertexConsumer quads, Matrix4f matrix, Plate plate,
            NameplateLayout.AllyBlock block, float alpha) {
        java.util.List<NameplateLayout.AllyCell> cells = plate.vassalCells();
        NameplateLayout.VassalTier tier = NameplateLayout.vassalTier(block.cellSize(), cells.size());
        if (!tier.present()) {
            return;
        }
        float hw = plate.plateWidth() / 2F;
        float leaderLeft = block.present() && block.leaderSlot() >= 0
                ? NameplateTextLayout.blockStart(plate.kind(), NameplateTextLayout.ledByLeader(plate.allyCells()))
                        + block.slotX(block.leaderSlot())
                : NameplateTextLayout.blockStart(plate.kind(),
                        NameplateTextLayout.ledByLeader(plate.allyCells()));
        float tierLeft = -hw + leaderLeft;
        float tierTop = -PLATE_H / 2F + NameplateLayout.vassalTierTop(block.blockHeight());
        float cell = tier.cellSize();
        float frame = Math.max(0.5F, cell / 14F);
        for (int slot = 0; slot < tier.slots(); slot++) {
            float x0 = tierLeft + tier.slotX(slot);
            if (tier.isBadge(slot)) {
                // 「+N」角标格：深色底，白字由 GUI 层写
                quad(quads, matrix, x0, tierTop, x0 + cell, tierTop + cell,
                        NameplateLayout.scaleAlpha(RIM_DARK, alpha));
                continue;
            }
            int vassalIndex = tier.vassalIndexOf(slot);
            NameplateLayout.AllyCell spec = vassalIndex >= 0 && vassalIndex < cells.size()
                    ? cells.get(vassalIndex)
                    : null;
            if (spec == null) {
                continue;
            }
            quad(quads, matrix, x0, tierTop, x0 + cell, tierTop + cell,
                    NameplateLayout.scaleAlpha(spec.color(), alpha));
            quad(quads, matrix, x0, tierTop, x0 + cell, tierTop + frame,
                    NameplateLayout.scaleAlpha(CREST_RING_ARGB, alpha));
            quad(quads, matrix, x0, tierTop + cell - frame, x0 + cell, tierTop + cell,
                    NameplateLayout.scaleAlpha(CREST_RING_ARGB, alpha));
            quad(quads, matrix, x0, tierTop, x0 + frame, tierTop + cell,
                    NameplateLayout.scaleAlpha(CREST_RING_ARGB, alpha));
            quad(quads, matrix, x0 + cell - frame, tierTop, x0 + cell, tierTop + cell,
                    NameplateLayout.scaleAlpha(CREST_RING_ARGB, alpha));
        }
        // 连线「└」：城主格下沿 → 附庸档上沿的一条 1 像素直角短线（牌底近黑）。
        // 没有这条线，读者会以为附庸是「另一组小盟友」；加了才读成「从属」。
        // 没有城主格的牌（普通城）没有「从城主格下来」这件事，就不画连线。
        if (block.present() && block.leaderSlot() >= 0) {
            float allyBottom = block.blockHeight() / 2F;
            float link = NameplateLayout.VASSAL_LINK_PIXELS;
            float run = NameplateLayout.VASSAL_LINK_RUN_PIXELS;
            // 竖笔：从盟友块下沿落到附庸档上沿
            quad(quads, matrix, tierLeft, allyBottom, tierLeft + link, tierTop,
                    NameplateLayout.scaleAlpha(RIM_DARK, alpha));
            // 横笔：附庸档上沿前一行向右拐进档左沿
            quad(quads, matrix, tierLeft, tierTop - link, tierLeft + run, tierTop,
                    NameplateLayout.scaleAlpha(RIM_DARK, alpha));
        }
    }

    /**
     * 这块牌左端画不画玩家皮肤头：首都与军牌画，普通城保留王国色纹章圆盘
     * （item 188 §一.2 / §一.3 / §一.4）。
     */
    private static boolean wearsAvatar(Plate plate) {
        return plate.kind() == KIND_ARMY || plate.capital();
    }

    /**
     * 左端头像积木块：皮肤格走贴图四边形（{@link #texturedType}，最近邻），
     * 纹章格走纯色四边形 + 深色描边，附庸格再压一条白边条。
     *
     * <p>块里每格等大、紧贴无缝：第 0 格是城主格（没有玩家就画纹章），之后按填格顺序排盟友格与附庸格。
     * 块竖直居中于飘带中轴（1 行不凸出、≥2 行上下对称凸出），填格顺序见
     * {@link NameplateLayout.AllyBlock#slotX}。</p>
     *
     * <p>纹章格里那道<b>纹章图案</b>由 GUI 层（{@link NameplateOverlay}）叠上去；世界层只铺底色与边条，
     * 所以纹章格的读数在两层都量得到。</p>
     */
    private static void drawAvatars(MultiBufferSource.BufferSource buffer, Job job, Vector3f right,
            Vector3f down) {
        Plate plate = job.plate();
        java.util.List<NameplateLayout.AllyCell> cells = plate.allyCells();
        boolean leader = NameplateTextLayout.ledByLeader(cells);
        NameplateLayout.AllyBlock block = NameplateLayout.allyBlock(cells);
        if (!block.present()) {
            return;
        }
        float alpha = job.alpha();
        float hw = plate.plateWidth() / 2F;
        // 头像与飘带画在同一层深度（localZ = 0），靠绘制顺序压在牌身之上：
        // 头先画会让牌身盖住它，所以头像必须画在 drawBackdrop 之后（调用方保证）。
        Matrix4f matrix = transform(job, right, down, 0F);
        // 块起点 = 牌面左沿 + blockStart（城主格的块顶替头像，原地从 4 起）；
        // 块竖直居中于牌中心，1 行时嵌在 20 高的飘带里、≥2 行时上下对称凸出。
        float blockLeft = -hw + NameplateTextLayout.blockStart(plate.kind(), leader);
        float blockTop = -block.blockHeight() / 2F;
        float cell = block.cellSize();
        int drawn = Math.min(block.slots(), cells.size());
        for (int slot = 0; slot < drawn; slot++) {
            NameplateLayout.AllyCell cellSpec = cells.get(slot);
            // 纹章格的底色 / 外框 / 附庸边条已经由 drawBackdrop（solid 批次）铺好，这里只贴皮肤格
            if (cellSpec.crest()) {
                continue;
            }
            drawSkinHead(buffer, matrix, cellSpec.uuid(),
                    blockLeft + block.slotX(slot), blockTop + block.slotY(slot), cell, alpha);
        }
    }

    /**
     * 一张玩家皮肤脸（最近邻贴图四边形），可选叠帽子层。
     *
     * <p>贴图查询走 {@link ResidentSkin#texture(String)}：它内部是
     * {@code getInsecureSkin}（只查本地缓存，不阻塞），空串 / 坏 UUID / 没缓存都兜底成
     * {@code DefaultPlayerSkin.getDefaultTexture()}，所以这里永远有一张能画的图。</p>
     */
    private static void drawSkinHead(MultiBufferSource.BufferSource buffer, Matrix4f matrix, String uuid,
            float x0, float y0, float size, float alpha) {
        ResourceLocation texture = ResidentSkin.texture(uuid);
        int[] texSize = textureSize(texture);
        float tw = Math.max(1, texSize[0]);
        float th = Math.max(1, texSize[1]);
        int tint = NameplateLayout.scaleAlpha(0xFFFFFFFF, alpha);
        VertexConsumer quads = buffer.getBuffer(texturedType(texture, true));
        quadUv(quads, matrix, x0, y0, x0 + size, y0 + size,
                8F / tw, 8F / th, 16F / tw, 16F / th, tint);
        if (texSize[1] >= 64) {
            // 帽子层：同一块位置的第二层皮（透明底，只有发带 / 帽子 / 眼镜有像素）
            quadUv(quads, matrix, x0, y0, x0 + size, y0 + size,
                    40F / tw, 8F / th, 48F / tw, 16F / th, tint);
        }
    }

    /** 带 UV 的四边形（顶点顺序与 {@link #quad} 一致）。 */
    private static void quadUv(VertexConsumer consumer, Matrix4f matrix, float x0, float y0, float x1, float y1,
            float u0, float v0, float u1, float v1, int argb) {
        consumer.addVertex(matrix, x0, y0, 0F).setColor(argb).setUv(u0, v0).setLight(LightTexture.FULL_BRIGHT);
        consumer.addVertex(matrix, x0, y1, 0F).setColor(argb).setUv(u0, v1).setLight(LightTexture.FULL_BRIGHT);
        consumer.addVertex(matrix, x1, y1, 0F).setColor(argb).setUv(u1, v1).setLight(LightTexture.FULL_BRIGHT);
        consumer.addVertex(matrix, x1, y0, 0F).setColor(argb).setUv(u1, v0).setLight(LightTexture.FULL_BRIGHT);
    }

    /**
     * 皮肤贴图的真实宽高（像素），按贴图缓存。读不到就按 64×64 算——那是原版皮肤的尺寸，
     * 也是最常见的尺寸，读失败时 UV 仍然是对的。
     */
    private static int[] textureSize(ResourceLocation texture) {
        int[] cached = TEXTURE_SIZES.get(texture);
        if (cached != null) {
            return cached;
        }
        int[] size = {64, 64};
        try {
            Optional<Resource> resource = minecraft().getResourceManager().getResource(texture);
            if (resource.isPresent()) {
                try (InputStream stream = resource.get().open();
                        NativeImage image = NativeImage.read(stream)) {
                    size = new int[] {image.getWidth(), image.getHeight()};
                }
            }
        } catch (IOException | RuntimeException ignored) {
            // 贴图还没加载完 / 被资源包换掉：先用 64×64，不强求（UV 兜底值就是原版尺寸）
        }
        TEXTURE_SIZES.put(texture, size);
        return size;
    }

    /**
     * 带贴图的四边形用的渲染类型：{@code POSITION_COLOR_TEX_LIGHTMAP}，顶点色带 alpha（淡出）、
     * 光照钉死全亮、{@code NO_DEPTH_TEST}（与牌面一致，画在最上层）。
     *
     * <p>关键是 {@code new TextureStateShard(texture, false, false)} 的两个 {@code false}：
     * {@code blur=false} + {@code mipmap=false} = <b>最近邻</b>取样。皮肤是 8×8 的像素画，
     * 线性过滤会把眼睛糊成一片；Twemoji 图标反而不受影响（它们是矢量风格的大图，留在 GUI 层
     * 用线性过滤画，更清晰）。</p>
     */
    private static RenderType texturedType(ResourceLocation texture, boolean seeThrough) {
        return TEXTURED_TYPES.computeIfAbsent(texture.toString() + '|' + seeThrough, key -> RenderType.create(
                "worldbox_plate_textured",
                DefaultVertexFormat.POSITION_COLOR_TEX_LIGHTMAP,
                VertexFormat.Mode.QUADS,
                8192,
                false,
                false,
                RenderType.CompositeState.builder()
                        .setShaderState(RenderStateShard.RENDERTYPE_TEXT_SHADER)
                        .setTextureState(new RenderStateShard.TextureStateShard(texture, false, false))
                        .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                        .setCullState(RenderStateShard.NO_CULL)
                        .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                        .setDepthTestState(seeThrough ? RenderStateShard.NO_DEPTH_TEST
                                : RenderStateShard.LEQUAL_DEPTH_TEST)
                        .setLightmapState(RenderStateShard.LIGHTMAP)
                        .createCompositeState(false)));
    }

    /** 飘带在某一段 y 区间内的填充：逐条横切，每条的左右边界取该行的轮廓。 */
    private static void bannerBand(VertexConsumer quads, Matrix4f matrix, float halfWidth, float halfHeight,
            float tip, float y0, float y1, int argb, int slices) {
        float top = Math.max(y0, -halfHeight);
        float bottom = Math.min(y1, halfHeight);
        if (bottom - top <= 0F) {
            return;
        }
        int steps = Math.max(1, slices);
        float step = (bottom - top) / steps;
        for (int i = 0; i < steps; i++) {
            float ya = top + i * step;
            float yb = i == steps - 1 ? bottom : ya + step;
            float xl0 = (float) NameplateLayout.bannerLeftEdge(halfWidth, halfHeight, ya);
            float xl1 = (float) NameplateLayout.bannerLeftEdge(halfWidth, halfHeight, yb);
            float xr0 = (float) NameplateLayout.bannerRightEdge(halfWidth, halfHeight, tip, ya);
            float xr1 = (float) NameplateLayout.bannerRightEdge(halfWidth, halfHeight, tip, yb);
            trapezoid(quads, matrix, xl0, ya, xr0, xl1, yb, xr1, argb);
        }
    }

    /** 实心圆（纹章盘）：横条填充，每条的半宽取该行的弦长。 */
    private static void discFill(VertexConsumer quads, Matrix4f matrix, float centerX, float centerY,
            float radius, int argb, int slices) {
        int steps = Math.max(1, slices);
        float step = 2F * radius / steps;
        for (int i = 0; i < steps; i++) {
            float ya = -radius + i * step;
            float yb = i == steps - 1 ? radius : ya + step;
            float wa = (float) Math.sqrt(Math.max(0F, radius * radius - ya * ya));
            float wb = (float) Math.sqrt(Math.max(0F, radius * radius - yb * yb));
            trapezoid(quads, matrix, centerX - wa, centerY + ya, centerX + wa,
                    centerX - wb, centerY + yb, centerX + wb, argb);
        }
    }

    // ---------------------------------------------------------------- 数据

    private static List<Plate> collect(SimSnapshot snapshot) {
        ALLY_CELL_LINES.clear();
        Map<Integer, SimSnapshot.PolityInfo> polities = new HashMap<>();
        for (SimSnapshot.PolityInfo polity : snapshot.polities()) {
            polities.put(polity.id(), polity);
        }
        Map<Integer, String> cityNames = new HashMap<>();
        for (SimSnapshot.CityInfo city : snapshot.cities()) {
            cityNames.put(city.id(), city.name());
        }
        int selectedKind = SimClientState.selectedKind();
        int selectedId = SimClientState.selectedId();
        Font font = minecraft().font;

        List<Plate> plates = new ArrayList<>(snapshot.cities().size() + snapshot.armies().size());
        for (SimSnapshot.CityInfo city : snapshot.cities()) {
            SimSnapshot.PolityInfo polity = polities.get(city.polityId());
            double y = surfaceY(city.x(), city.z()) + LIFT;
            boolean selected = selectedKind == SimSnapshot.SELECT_CITY && selectedId == city.id();
            boolean capital = polity != null && polity.capitalCityId() == city.id();
            String plateName = vassalMarkedName(city.name(), polity);
            NameplateTextLayout.FontMetrics metrics = new NameplateTextLayout.FontMetrics(
                    font.width(plateName), font.width(Integer.toString(city.population())), 0, 0);
            java.util.List<NameplateLayout.AllyCell> cityCells = allyCells(polities, polity, capital);
            java.util.List<NameplateLayout.AllyCell> cityVassals = vassalCells(polities, polity);
            // Item 220：角标展开时要把被折叠的盟友列出来。数据直接由 polity 自己的盟友列表映射
            // （NameplateAllyList.of 只查名字/颜色，不重排、不攒第二份），与本块格子的来源同一份。
            NameplateAllyList.ListData cityList = NameplateAllyList.of(polity, polities);
            plates.add(new Plate(KIND_CITY, city.id(), city.polityId(), plateName,
                    NameplateTextLayout.bannerWidth(metrics, KIND_CITY, cityCells),
                    city.population(), city.troops(), null,
                    capital, selected, city.x() + 0.5, y, city.z() + 0.5,
                    ownerUuid(polity), cityCells, cityVassals,
                    cityList, longestNameFontPx(font, cityList),
                    NameplateAllyList.allyIds(polity).size()));
        }
        if (snapshot.armiesOn()) {
            for (SimSnapshot.ArmyInfo army : snapshot.armies()) {
                double x = SimClientState.armyX(army.id());
                double z = SimClientState.armyZ(army.id());
                double y = surfaceY((int) Math.floor(x), (int) Math.floor(z)) + LIFT;
                boolean selected = selectedKind == SimSnapshot.SELECT_ARMY && selectedId == army.id();
                String target = army.targetCityId() == 0 ? null : cityNames.get(army.targetCityId());
                String name = "军队 " + army.id();
                NameplateTextLayout.FontMetrics metrics = new NameplateTextLayout.FontMetrics(
                        font.width(name), 0, font.width(Integer.toString(army.strength())),
                        target == null || target.isBlank() ? 0 : font.width(target));
                SimSnapshot.PolityInfo polity = polities.get(army.polityId());
                java.util.List<NameplateLayout.AllyCell> armyCells = allyCells(polities, polity, true);
                java.util.List<NameplateLayout.AllyCell> armyVassals = vassalCells(polities, polity);
                NameplateAllyList.ListData armyList = NameplateAllyList.of(polity, polities);
                plates.add(new Plate(KIND_ARMY, army.id(), army.polityId(), name,
                        NameplateTextLayout.bannerWidth(metrics, KIND_ARMY, armyCells),
                        army.strength(), army.strength(), target, false, selected, x, y, z,
                        ownerUuid(polity), armyCells, armyVassals,
                        armyList, longestNameFontPx(font, armyList),
                        NameplateAllyList.allyIds(polity).size()));
            }
        }
        return plates;
    }

    /** 王国的玩家 UUID；没这个王国或没主 → 空串（头像走 {@link ResidentSkin} 的默认皮兜底）。 */
    private static String ownerUuid(SimSnapshot.PolityInfo polity) {
        return polity == null || polity.playerUuid() == null ? "" : polity.playerUuid();
    }

    /**
     * 附庸关系在名牌上的最小标记（item 208）：附庸国的城名牌名前挂「附庸·」。
     *
     * <p><b>只加前缀，不动任何几何 / 布局</b>：{@code plateWidth} 本来就是按名字宽度算的
     * （{@link NameplateTextLayout#bannerWidth}），所以前缀会跟着把飘带撑宽，布局代码一行没改。
     * 前缀进的是 {@code Plate.name()}，跟同盟拼图那块 {@link #allyCells} 各算各的，互不覆盖。</p>
     */
    private static String vassalMarkedName(String name, SimSnapshot.PolityInfo polity) {
        if (polity == null || polity.vassalOf() <= 0) {
            return name;
        }
        return "附庸·" + name;
    }

    /**
     * 盟友块里每格画什么：城主格（只有首都 / 军牌有）+ 盟友格。
     *
     * <p>{@code polity.allyPolityIds()} 来自 {@code SimSnapshot.alliesOf}，只收
     * {@code stance == ALLIANCE}，<b>天然不含附庸</b>（{@code Stance.VASSAL} 是另一个值）。
     * v5 起附庸<b>不进这一块</b>，由 {@link #vassalCells} 单独成档（见 {@link NameplateLayout#vassalTier}）：
     * 联盟是平级关系，画成一样大才读得出「同类」；附庸是下级，靠「缩小 + 下移 + 连线」表地位。</p>
     *
     * <p>主人 2026-12-11 拍板：<b>不再按 {@code playerUuid} 过滤</b>——盟友王国没主（AI 王国）
     * 就画它自己的<b>王国色纹章格</b>，而不是跳过（旧口径会画出默认皮 Steve，看着像某个玩家）。
     * 城主格同理：这国没主就画纹章。</p>
     *
     * @param leader 这块牌画不画城主格（首都 / 军牌 = true，普通城 = false）
     */
    private static List<NameplateLayout.AllyCell> allyCells(Map<Integer, SimSnapshot.PolityInfo> polities,
            SimSnapshot.PolityInfo self, boolean leader) {
        List<NameplateLayout.AllyCell> cells = new ArrayList<>();
        if (self == null) {
            return List.of();
        }
        if (leader) {
            cells.add(NameplateLayout.AllyCell.leader(ownerUuid(self), self.colorArgb()));
        }
        for (int allyId : self.allyPolityIds()) {
            if (allyId == self.id()) {
                continue;
            }
            SimSnapshot.PolityInfo ally = polities.get(allyId);
            int color = ally == null ? 0 : ally.colorArgb();
            NameplateLayout.AllyCell cell = NameplateLayout.AllyCell.ally(ownerUuid(ally), color);
            cells.add(cell);
            if (ally != null && ownerUuid(ally).isEmpty()) {
                recordAllyCell(self, ally, cell);
            }
        }
        return List.copyOf(cells);
    }

    /**
     * 记一条「AI 盟国纹章格」的 provenance（item 224）。{@code crest} 从格子上读回来、
     * {@code kingdom} 从快照读，两边不是同一次取值——格色被谁篡改（写 0 / 写成自己的颜色 / 写成默认皮）都会对不上。
     */
    private static void recordAllyCell(SimSnapshot.PolityInfo self, SimSnapshot.PolityInfo ally,
            NameplateLayout.AllyCell cell) {
        if (ALLY_CELL_LINES.size() >= MAX_RECT_SUMMARY) {
            return;
        }
        ALLY_CELL_LINES.add(String.format(
                "[nameplate] ally-cell polity=%s crest=#%06x kingdom=#%06x plate=%s self=#%06x match=%s",
                ally.name(), cell.color() & 0xFFFFFF, ally.colorArgb() & 0xFFFFFF, self.name(),
                self.colorArgb() & 0xFFFFFF, cell.color() == ally.colorArgb()));
    }

    /**
     * 附庸档里每格画什么：{@code self} 的附庸们（按 id 升序），一律画该政体的王国色纹章。
     *
     * <p>附庸国是<b>下级政体</b>，格内不画皮肤头、不画王冠；档内的缩放、下移、连线由
     * {@link NameplateLayout#vassalTier} 与 {@link #drawVassalTier} 负责。</p>
     */
    private static List<NameplateLayout.AllyCell> vassalCells(Map<Integer, SimSnapshot.PolityInfo> polities,
            SimSnapshot.PolityInfo self) {
        if (self == null) {
            return List.of();
        }
        List<NameplateLayout.AllyCell> cells = new ArrayList<>();
        for (SimSnapshot.PolityInfo vassal : vassalsOf(polities, self.id())) {
            cells.add(NameplateLayout.AllyCell.vassal(vassal.colorArgb()));
        }
        return List.copyOf(cells);
    }

    /** {@code overlordId} 的附庸们（按 id 升序，去重）。{@code Polity.vassalOf} 只有单向表，客户端自己反查。 */
    private static List<SimSnapshot.PolityInfo> vassalsOf(
            Map<Integer, SimSnapshot.PolityInfo> polities, int overlordId) {
        if (overlordId <= 0 || polities.isEmpty()) {
            return List.of();
        }
        List<SimSnapshot.PolityInfo> out = new ArrayList<>();
        for (SimSnapshot.PolityInfo polity : polities.values()) {
            if (polity.id() != overlordId && polity.vassalOf() == overlordId) {
                out.add(polity);
            }
        }
        out.sort((a, b) -> Integer.compare(a.id(), b.id()));
        return out;
    }

    private static boolean hasTarget(Plate plate) {
        return plate.targetName() != null && !plate.targetName().isBlank();
    }

    private static double surfaceY(int x, int z) {
        int groundY = FarTerrainClient.surfaceYAt(x, z);
        return groundY < 0 ? TerritoryClaim.FALLBACK_Y : groundY;
    }

    // ---------------------------------------------------------------- 距离剔除
    // 牌面要不要画，只看「投影到屏幕后还剩多高」（候选循环里的 unreadable 判据），
    // 不再做地形遮挡判定——深度策略已统一为「永远画在最上层」，遮挡判断既多余，
    // 又在软件渲染（llvmpipe）下被深度测试坑掉一整批牌（视觉槽扩容 spike，见报告）。

    // ---------------------------------------------------------------- 几何

    /**
     * 一块牌在当前帧屏幕上的外接矩形：四个角 = 城/军队位置 ± 相机 right/down × 半宽半高
     * （世界单位），投到屏幕后取 bbox。和 {@link #transform} 用的是同一套基向量与 wpp，
     * 所以 bbox 就是这块牌实际画出来的范围。
     *
     * <p>投影口径必须和当前帧真正用的投影一致：正交段自己按正交口径投（和
     * {@code ProjectionMorph.ortho} 同一份 halfHeight / aspect），不能借
     * {@code ScreenProjector} 的透视公式——正交下它会把看得见的牌算到屏幕外（G127）。
     * 透视段照旧。任意一个角投不出来（在相机背后）就返回 null，这块牌不参与避让、照旧按原位画。</p>
     */
    private static NameplateLayout.ScreenBox screenBox(ScreenProjector.Camera camera, Vector3f right,
            Vector3f down, Plate plate, double distance) {
        double wpp = plateWorldPerPixel(distance);
        double halfWidth = plate.plateWidth() / 2.0 * wpp;
        double halfHeight = PLATE_H / 2.0 * wpp;
        boolean ortho = frameOrthoHalfHeight > 0.0;
        double aspect = frameOrthoAspect > 0.0 ? frameOrthoAspect : camera.aspect();
        double minX = Double.MAX_VALUE;
        double minY = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE;
        double maxY = -Double.MAX_VALUE;
        for (int ix = -1; ix <= 1; ix += 2) {
            for (int iy = -1; iy <= 1; iy += 2) {
                double x = plate.x() + right.x() * halfWidth * ix + down.x() * halfHeight * iy;
                double y = plate.y() + right.y() * halfWidth * ix + down.y() * halfHeight * iy;
                double z = plate.z() + right.z() * halfWidth * ix + down.z() * halfHeight * iy;
                NameplateLayout.ScreenPoint screenPoint;
                if (ortho) {
                    double dx = x - camera.x();
                    double dy = y - camera.y();
                    double dz = z - camera.z();
                    double offsetRight = dx * right.x() + dy * right.y() + dz * right.z();
                    double offsetUp = -(dx * down.x() + dy * down.y() + dz * down.z());
                    screenPoint = NameplateLayout.orthoProject(offsetRight, offsetUp,
                            frameOrthoHalfHeight, aspect, camera.screenWidth(), camera.screenHeight());
                } else {
                    ScreenProjector.Projected projected = ScreenProjector.project(camera, x, y, z);
                    if (projected == null) {
                        return null;
                    }
                    screenPoint = new NameplateLayout.ScreenPoint(projected.screenX(), projected.screenY());
                }
                minX = Math.min(minX, screenPoint.screenX());
                minY = Math.min(minY, screenPoint.screenY());
                maxX = Math.max(maxX, screenPoint.screenX());
                maxY = Math.max(maxY, screenPoint.screenY());
            }
        }
        int rank = plate.kind() == KIND_CITY ? plate.population() : plate.troops();
        return new NameplateLayout.ScreenBox(plate.kind(), plate.id(),
                (minX + maxX) / 2.0, (minY + maxY) / 2.0,
                maxX - minX, maxY - minY, rank, plate.selected());
    }

    /** 一个牌面像素占多少世界格：正交段是常数，透视段按距离走（与 {@link #transform} 同一份公式）。 */
    private static double plateWorldPerPixel(double distance) {
        if (frameOrthoHalfHeight > 0.0) {
            return 2.0 * frameOrthoHalfHeight
                    / Math.max(1, minecraft().getWindow().getHeight()) * NameplateLayout.SCREEN_SCALE;
        }
        return NameplateLayout.worldPerPixel(distance, mode, frameWorldPerPixel);
    }

    /**
     * 一块牌本帧的整牌透明度（item 188 距离淡出）。
     *
     * <p>两段串联，都是纯函数、单测直接喂数字：</p>
     * <ol>
     *   <li>{@link NameplateLayout#fadeAlpha}：相机到牌子的欧氏距离 → 透视段 alpha
     *       （{@code nameplateFadeNearBlocks} 内全实、{@code nameplateFadeFarBlocks} 外
     *       降到 {@code nameplateFadeMinAlpha}，中间线性）；</li>
     *   <li>{@link NameplateLayout#viewAlpha}：再按本帧正交权重混合——<b>沙盘俯瞰段恒 1.0</b>
     *       （主人 2026-12-10「沙盘模式不做透明度衰减」），近景 ↔ 俯瞰过渡途中线性过渡不硬跳。</li>
     * </ol>
     *
     * <p>三个阈值读 {@code worldbox-common.toml}（{@code Config.NAMEPLATE_FADE_*}），每帧读一次，
     * 改配置文件不用重开游戏。</p>
     */
    private static float plateAlpha(double distance) {
        float perspective = NameplateLayout.fadeAlpha(distance,
                Config.NAMEPLATE_FADE_NEAR_BLOCKS.get(),
                Config.NAMEPLATE_FADE_FAR_BLOCKS.get(),
                Config.NAMEPLATE_FADE_MIN_ALPHA.get());
        return NameplateLayout.viewAlpha(perspective, lastOrthoWeight);
    }

    private static Matrix4f transform(Job job, Vector3f right, Vector3f down, float localZ) {
        float wpp = (float) plateWorldPerPixel(job.distance());
        float offsetY = (float) job.offsetY();
        Vector3f normal = new Vector3f(down).cross(right);
        normal.normalize();
        // 基向量摆进矩阵的坑（按列还是按行）与单测都在 NameplateLayout.basisMatrix 那边。
        // 正交段也走这一份：job.origin() 已经是本帧 modelview 下的视图空间位置，
        // 正交投影矩阵自己会把视图空间映射到裁剪空间，不能再自己拼一套屏幕轴变换（G127 修）。
        Matrix4f basis = NameplateLayout.basisMatrix(right, down, normal, wpp);
        return new Matrix4f(job.origin()).mul(basis).translate(0F, offsetY, localZ);
    }

    private static void quad(VertexConsumer consumer, Matrix4f matrix, float x0, float y0, float x1, float y1,
            int argb) {
        consumer.addVertex(matrix, x0, y0, 0F).setColor(argb);
        consumer.addVertex(matrix, x0, y1, 0F).setColor(argb);
        consumer.addVertex(matrix, x1, y1, 0F).setColor(argb);
        consumer.addVertex(matrix, x1, y0, 0F).setColor(argb);
    }

    /** 上下边各一个 x 区间的梯形（飘带的横切条）：上边 {@code [xl0, xr0]}、下边 {@code [xl1, xr1]}。 */
    private static void trapezoid(VertexConsumer consumer, Matrix4f matrix, float xl0, float y0, float xr0,
            float xl1, float y1, float xr1, int argb) {
        consumer.addVertex(matrix, xl0, y0, 0F).setColor(argb);
        consumer.addVertex(matrix, xl1, y1, 0F).setColor(argb);
        consumer.addVertex(matrix, xr1, y1, 0F).setColor(argb);
        consumer.addVertex(matrix, xr0, y0, 0F).setColor(argb);
    }

    /**
     * 纯色四边形用的渲染类型：顶点格式同 {@link RenderType#debugQuads()}，但
     * <b>只写颜色不写深度</b>——牌面内部靠绘制顺序叠，写深度会把后面的层挡住。
     */
    private static RenderType solidType(boolean seeThrough) {
        return SOLID_TYPES.computeIfAbsent(seeThrough, key -> RenderType.create(
                "worldbox_plate_solid",
                DefaultVertexFormat.POSITION_COLOR,
                VertexFormat.Mode.QUADS,
                8192,
                false,
                false,
                RenderType.CompositeState.builder()
                        .setShaderState(RenderStateShard.POSITION_COLOR_SHADER)
                        .setTransparencyState(RenderStateShard.TRANSLUCENT_TRANSPARENCY)
                        .setCullState(RenderStateShard.NO_CULL)
                        .setWriteMaskState(RenderStateShard.COLOR_WRITE)
                        .setDepthTestState(key ? RenderStateShard.NO_DEPTH_TEST
                                : RenderStateShard.LEQUAL_DEPTH_TEST)
                        .createCompositeState(false)));
    }

    // ---------------------------------------------------------------- 杂项

    private static int key(Plate plate) {
        return key(plate.kind(), plate.id());
    }


    /**
     * 挤不下时退化的纹章点（item 296 §5）：王国色 + 名字首字。
     *
     * <p>位置就是这块牌本该待着的屏幕中心，不挪 —— 挪开就跟城对不上了。颜色取所属王国的
     * 王国色（和牌面同色），军牌取「军」字。画在 GUI 层（飘带画不出来、也不能占世界几何）。</p>
     */
    private static NameplateOverlay.Badge badgeOf(NameplateLayout.ScreenBox box) {
        return badgeAt(box.kind(), box.id(), box.centerX(), box.centerY());
    }

    /**
     * 探针入口（item 296）：给定牌面种类/编号/屏幕中心，直接走一遍「挤不下」那条分支，
     * 看退化出来的纹章点长啥样。门禁靠它取读数 —— 固定机位下三块牌未必真撞上。
     */
    public static NameplateOverlay.Badge probeBadge(int kind, int id, double centerX, double centerY) {
        return badgeAt(kind, id, centerX, centerY);
    }

    /** 本帧参与避让的屏幕框数量（探针报数用）。 */
    public static int lastScreenBoxCount() {
        return lastScreenBoxes.size();
    }

    /** 被挤掉的牌 → 纹章点；渲染与探针共用这一条路，门禁读的就是真路径。 */
    private static List<NameplateOverlay.Badge> badgesForDropped(List<NameplateLayout.ScreenBox> boxes,
                                                                 java.util.function.Predicate<NameplateLayout.ScreenBox> dropped) {
        List<NameplateOverlay.Badge> out = new ArrayList<>();
        for (NameplateLayout.ScreenBox box : boxes) {
            if (dropped.test(box)) {
                out.add(badgeOf(box));
            }
        }
        return out;
    }

    /** 探针注入的拥挤份数（0 = 没注入）。渲染路径每帧读它，探针命令置它 / 清它。 */
    private static int probeCrowdCopies;

    /**
     * 探针：让<b>生产路径</b>下一帧起真的挤起来（item 296 §5 门禁用）。
     *
     * <p>探针自己不发纹章点：它只把份数塞进渲染路径，由渲染路径自己算避让、走
     * {@link #badgesForDropped}、再 {@link NameplateOverlay#publishBadges} 发出去。门禁读到的
     * 「当帧活点」只可能来自生产发布这条线 —— 谁把发布掐了，读数立刻变 0（不许拿探针合成
     * 的结果冒充存活证据）。</p>
     *
     * <p>份数留到下一次 {@code probe296 badges} 读完，由 {@link #probeClearCrowd()} 撤掉。</p>
     */
    public static void probeInjectCrowd(int copies) {
        probeCrowdCopies = Math.max(0, Math.min(64, copies));
    }

    /** 当前注入的份数（探针报数用）。 */
    public static int probeCrowdCopies() {
        return probeCrowdCopies;
    }

    /** 读完就撤掉注入，免得后面几帧画面上还挂着叠起来的牌。 */
    public static void probeClearCrowd() {
        probeCrowdCopies = 0;
    }

    private static NameplateOverlay.Badge badgeAt(int kind, int id, double centerX, double centerY) {
        com.yumo233.worldbox.net.SimSnapshot snapshot = SimClientState.snapshot();
        int color = 0xFFFFFF;
        String label = "?";
        if (snapshot != null) {
            if (kind == KIND_CITY) {
                com.yumo233.worldbox.net.SimSnapshot.CityInfo city = snapshot.city(id);
                if (city != null) {
                    color = snapshot.polityColor(city.polityId());
                    label = firstChar(city.name());
                }
            } else {
                com.yumo233.worldbox.net.SimSnapshot.ArmyInfo army = snapshot.army(id);
                if (army != null) {
                    color = snapshot.polityColor(army.polityId());
                    label = "军";
                }
            }
        }
        return new NameplateOverlay.Badge((int) Math.round(centerX),
                (int) Math.round(centerY), color, label, kind, id);
    }

    private static String firstChar(String name) {
        if (name == null || name.isEmpty()) {
            return "?";
        }
        return name.substring(0, name.offsetByCodePoints(0, 1));
    }

    private static int key(int kind, int id) {
        return (kind << 24) | (id & 0xFFFFFF);
    }

    private static boolean onScreen(ScreenProjector.Camera camera, Plate plate) {
        ScreenProjector.Projected projected = ScreenProjector.project(camera, plate.x(), plate.y(), plate.z());
        if (projected == null) {
            return false;
        }
        double marginX = plate.plateWidth() * 0.5;
        double marginY = PLATE_H * 0.5;
        return projected.screenX() >= -marginX && projected.screenX() <= camera.screenWidth() + marginX
                && projected.screenY() >= -marginY && projected.screenY() <= camera.screenHeight() + marginY;
    }

    private static Minecraft minecraft() {
        return Minecraft.getInstance();
    }

    /** 王国色压到 25% 亮度当牌底（工单 §3.5）。 */
    private static int darken(int argb, int alpha) {
        int r = (int) (((argb >> 16) & 0xFF) * 0.25F);
        int g = (int) (((argb >> 8) & 0xFF) * 0.25F);
        int b = (int) ((argb & 0xFF) * 0.25F);
        return (alpha << 24) | (r << 16) | (g << 8) | b;
    }

    private static double sq(double value) {
        return value * value;
    }

    private static double clamp(double value, double min, double max) {
        return value < min ? min : Math.min(value, max);
    }

    private static void reset() {
        lastDrawn = 0;
        lastTooSmall = 0;
        lastAvoidMoved = 0;
        lastAvoidDropped = 0;
        lastPlates = 0;
        lastCulled = 0;
        lastCandidates = 0;
        lastScreenBoxes = List.of();
        lastRects = "";
        lastCapitals = "";
        lastAllyBlocks = "";
        lastAllySlots = "";
        lastAllyAnchors = "";
        lastCrowns = "";
        lastAllyCellKinds = "";
        lastPolityColors = "";
        ALLY_CELL_LINES.clear();
        mode = NameplateLayout.Mode.PERSPECTIVE;
        NameplateOverlay.clear();
    }

    public static int lastDrawn() {
        return lastDrawn;
    }

    public static int lastCulled() {
        return lastCulled;
    }

    public static int lastTooSmall() {
        return lastTooSmall;
    }

    public static NameplateLayout.Mode mode() {
        return mode;
    }
}
