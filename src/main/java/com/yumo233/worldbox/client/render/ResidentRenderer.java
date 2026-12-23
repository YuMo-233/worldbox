package com.yumo233.worldbox.client.render;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.sprite.SpriteMath;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.RaceProfile;
import com.yumo233.worldbox.far.SeamMask;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 居民图层的统计 / 生命周期 —— 手搓纸片人形层（Item 384 / 384b 的 quad 纸片）已在 Item 526 彻底删除。
 *
 * <p>沙盘里的人不再由本层画：相机附近的人由真身渲染器
 * {@link ResidentMobRenderer}（原版 LivingEntityRenderer 链，贴图方向 / 模型比例由原版保证）
 * 1:1 画，再远只由 {@link com.yumo233.worldbox.client.pixel.PixelDotLayer} 的像素点层兜底。
 * 本类只剩两件事：</p>
 *
 * <ul>
 *   <li>逐人档位统计（活跃 / 近景 / 跳过 / 皮肤数），给 {@code /worldbox view residents} 的诊断
 *       读数与三档对账用；</li>
 *   <li>实体扫描缓存：{@link #farEntityResidents()} 给 FAR 像素点层补齐实体型居民。</li>
 * </ul>
 *
 * <p>口径：{@link #statMid}（原「纸片档人数」）恒为 0 —— 本层不再画任何人形；
 * 三档对账仍成立：活跃 = 近景 + 纸片(0) + 跳过（跳过 = 没进近景档、交给真身 / 像素点层接走的人）。</p>
 */
public final class ResidentRenderer {

    /** 近景半径（格）：和 ADR 0018 的活跃半径同一个数。 */
    public static final float NEAR_RADIUS = 96.0f;
    /** 近景最低屏幕高度（艺术缓冲像素）。 */
    public static final float NEAR_MIN_PIXELS = 24.0f;
    /** 人物的世界高度（格）：判屏幕大小用（和玩家碰撞箱一样高）。 */
    public static final float PERSON_HEIGHT = 1.8f;

    /** 上一帧的统计（{@code /worldbox view residents} 读数、三档对账都看它，换世界时清 0）。 */
    private static int statActive;
    private static int statNear;
    /** 本层画的纸片人数 —— 恒 0，手搓人形层已删。保留字段只为读数格式与三档对账。 */
    private static int statMid;
    private static int statSkipped;
    private static int statPlayerSkin;
    private static int statDefaultSkin;

    /** 上一帧统计是否有效（沙盘可见、快照已到）。 */
    private static boolean lastFrameValid;
    /** 上一帧是不是俯瞰段（{@link #overviewDistributionLine()} 只在俯瞰段报数）。 */
    private static boolean lastFrameOverview;
    /** 上一帧算出的近景半径（格）：图标点层用它把「已由真身渲染器画的人」让出来，别拿点盖人。 */
    private static float lastNearRadius;
    /** 本帧图标点数（中景 / 远景由像素点层画的人）—— 人形 quad 已删，这就是「纸片」的新形态。 */
    private static int statIcon;

    /** 活跃集里玩家皮肤 / 默认皮肤的总数（快照变化时算一次，每帧抄进 stat 里）。 */
    private static int skinTotalPlayer;
    private static int skinTotalDefault;

    /** 每帧统计口径都要把脚底抬到方块顶面之上，保证和旧读数可比（贴地偏移）。 */
    private static final float LIFT = 0.03f;
    /** 俯瞰段扫实体居民的半径（格）：和快照活跃半径同一个数。 */
    private static final double ENTITY_SCAN_RADIUS = 96.0d;
    /** 实体居民位置的变化检测量化（格）：小于这个的抖动不重扫。 */
    private static final double ENTITY_STAMP_STEP = 0.25d;
    /** 实体居民重扫的最小间隔（毫秒）。 */
    private static final long ENTITY_SCAN_MILLIS = 250L;

    public static int active() {
        return statActive;
    }

    public static int nearCount() {
        return statNear;
    }

    public static int midCount() {
        return statMid;
    }

    public static int skipped() {
        return statSkipped;
    }

    public static int playerSkinCount() {
        return statPlayerSkin;
    }

    public static int defaultSkinCount() {
        return statDefaultSkin;
    }

    /** 图标点层用：上一帧的近景半径（格），0 表示这一帧没算过。 */
    public static float nearRadiusBlocks() {
        return lastNearRadius;
    }

    /** 图标点层画完点之后回填，进 {@link #statsLine()} 的「图标」位。 */
    public static void noteIconDots(int dots) {
        statIcon += dots;
    }

    public static int iconCount() {
        return statIcon;
    }

    /** 一行对账用的话，字段和工单 §4 的顺序一致。 */
    public static String statsLine() {
        return String.format(java.util.Locale.ROOT,
                "居民 活跃=%d 近景=%d 纸片=%d 跳过=%d 皮肤=玩家x%d/默认x%d 图标=%d",
                statActive, statNear, statMid, statSkipped, statPlayerSkin, statDefaultSkin, statIcon);
    }

    /**
     * 近景档距离读数：纸片档已删，本层不再画人，恒为 0（保留这条读数只为对齐老诊断口径）。
     */
    public static String midDistanceLine() {
        return "居民距离 纸片=0 远段=0 最近=- 最远=-";
    }

    /**
     * 俯瞰段「居民点分布」读数：这批人分属几座城、每座城各多少人、一共多少点。
     *
     * <p>点 = 本帧纳入近景档的人（正交俯瞰下就是整盘活跃集）。门禁用它证明俯瞰画面里的
     * 居民点成批且跨城；每家城的点由真身渲染器 / FAR 像素点层画，本层不再画人形。</p>
     */
    public static String overviewDistributionLine() {
        if (!lastFrameValid || !lastFrameOverview || lastViews.length == 0) {
            return "居民分布 城=0 各城=- 点=0";
        }
        java.util.TreeMap<Integer, Integer> byCity = new java.util.TreeMap<>();
        for (View view : lastViews) {
            byCity.merge(view.cityId, 1, Integer::sum);
        }
        StringBuilder per = new StringBuilder();
        for (Integer count : byCity.values()) {
            if (per.length() > 0) {
                per.append('/');
            }
            per.append(count);
        }
        if (per.length() == 0) {
            per.append('-');
        }
        return "居民分布 城=" + byCity.size() + " 各城=" + per + " 点=" + lastViews.length;
    }

    /** 居民开关（{@code /worldbox view residents off}）只影响 FAR 像素点层：关掉时点层只画城点。 */
    private static boolean enabled = true;

    public static boolean enabled() {
        return enabled;
    }

    public static void setEnabled(boolean on) {
        enabled = on;
    }

    /** 过渡帧 / FAR 帧只清统计，不画任何东西。 */
    public static void clearStats() {
        resetStats();
    }

    // ---------------------------------------------------------------- 入口：逐档统计（不再画人形）

    /**
     * 算三档统计 + 俯瞰绘制清单。透视 / 正交 / 俯瞰都调这一个；本方法不画任何东西。
     *
     * @param viewWidth  / {@code viewHeight} 这一遍渲染的画布尺寸（像素管线开着时是艺术分辨率）
     */
    public static void frame(int viewWidth, int viewHeight) {
        resetStats();

        Minecraft minecraft = Minecraft.getInstance();
        SimSnapshot snapshot = SimClientState.snapshot();
        lastFrameValid = false;
        if (snapshot == null || minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            releaseCache();
            return;
        }
        statActive = snapshot.residents().size();

        float seamRadius = SeamMask.radiusInBlocks(minecraft.options.renderDistance().get());
        ViewState.Snapshot view = ViewState.get().snapshot(Util.getMillis(), seamRadius);
        boolean overview = view.progress() >= 1.0f;

        Vec3 cameraPos = minecraft.gameRenderer.getMainCamera().getPosition();
        ensureViews(snapshot, minecraft.level, overview, Util.getMillis(), cameraPos);
        statPlayerSkin = skinTotalPlayer;
        statDefaultSkin = skinTotalDefault;
        if (views.length == 0) {
            lastFrameValid = false;
            return;
        }

        float pixelsPerBlock = SpriteMath.pixelsPerBlock(Math.max(1, viewHeight), FarTerrainClient.fovY(minecraft));
        // 近景半径：人缩到 NEAR_MIN_PIXELS 以下的距离；屏幕越高半径越大，和 96 格取小。
        float nearRadius = Math.min(NEAR_RADIUS,
                pixelsPerBlock * PERSON_HEIGHT / Math.max(1.0f, NEAR_MIN_PIXELS));
        lastNearRadius = nearRadius;
        if (!overview) {
            for (View resident : views) {
                float dx = (float) (resident.x - cameraPos.x);
                float dz = (float) (resident.z - cameraPos.z);
                float dy = (float) (resident.feetY - cameraPos.y);
                float distSq = dx * dx + dy * dy + dz * dz;
                float dist = (float) Math.sqrt(distSq);
                float px = pixelsPerBlock * PERSON_HEIGHT / Math.max(1.0f, dist);
                float dxz = (float) Math.sqrt(dx * dx + dz * dz);
                if (dist <= nearRadius && px >= NEAR_MIN_PIXELS) {
                    // 近景档：由真身渲染器（原版实体链）画，本层只计数。
                    statNear++;
                } else {
                    // 其余人本层不画：近的由真身渲染器接走，远的归 FAR 像素点层。三档对账里记「跳过」。
                    statSkipped++;
                }
            }
        } else {
            // 俯瞰段：整盘活跃集都算近景档（由真身 / 像素点层画），本层不画人形。
            statActive += entityViewCount;
            statNear = views.length;
            statSkipped = 0;
        }

        lastViews = views;
        lastFrameOverview = overview;
        lastFrameValid = true;
    }

    /**
     * 相机附近扫一遍居民实体，返回「实体集合 + 位置」的指纹（位置量化到 {@link #ENTITY_STAMP_STEP} 格）。
     * 250 ms 一次，扫描结果缓存在 {@link #scannedResidents} 里给 FAR 像素点层补齐用。
     */
    private static long refreshEntityScan(ClientLevel level, Vec3 cameraPos, long nowMillis) {
        if (scannedStamp != Long.MIN_VALUE && nowMillis - scannedAt < ENTITY_SCAN_MILLIS) {
            return scannedStamp;
        }
        scannedAt = nowMillis;
        if (level == null) {
            scannedResidents = List.of();
            scannedStamp = Long.MIN_VALUE;
            return scannedStamp;
        }
        AABB box = new AABB(cameraPos.x - ENTITY_SCAN_RADIUS, cameraPos.y - ENTITY_SCAN_RADIUS,
                cameraPos.z - ENTITY_SCAN_RADIUS, cameraPos.x + ENTITY_SCAN_RADIUS,
                cameraPos.y + ENTITY_SCAN_RADIUS, cameraPos.z + ENTITY_SCAN_RADIUS);
        List<AbstractResident> found = level.getEntitiesOfClass(AbstractResident.class, box);
        long stamp = 1123L;
        for (AbstractResident resident : found) {
            stamp = stamp * 31L + resident.getResidentId();
            stamp = stamp * 31L + Math.round(resident.getX() / ENTITY_STAMP_STEP);
            stamp = stamp * 31L + Math.round(resident.getY() / ENTITY_STAMP_STEP);
            stamp = stamp * 31L + Math.round(resident.getZ() / ENTITY_STAMP_STEP);
        }
        scannedResidents = found;
        scannedStamp = stamp;
        return stamp;
    }

    /** FAR 像素点层用的实体型居民清单（相机附近实体化、快照名册里还没列到的人）。 */
    public static List<AbstractResident> farEntityResidents() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return List.of();
        }
        Vec3 cameraPos = minecraft.gameRenderer.getMainCamera().getPosition();
        refreshEntityScan(minecraft.level, cameraPos, Util.getMillis());
        return scannedResidents;
    }

    private static void resetStats() {
        statActive = 0;
        statNear = 0;
        statMid = 0;
        statSkipped = 0;
        statPlayerSkin = 0;
        statDefaultSkin = 0;
        statIcon = 0;
        lastNearRadius = 0.0f;
        lastFrameValid = false;
        lastFrameOverview = false;
    }

    /** 换世界 / 重进时把缓存扔掉（下一次 frame 重建）。 */
    public static void reset() {
        releaseCache();
        resetStats();
    }

    private static void releaseCache() {
        views = new View[0];
        lastViews = new View[0];
        cachedSnapshot = null;
        cachedHeightmapStamp = Long.MIN_VALUE;
        cachedEntityStamp = Long.MIN_VALUE;
        viewsBuilt = false;
        entityViewCount = 0;
        scannedResidents = List.of();
        scannedAt = Long.MIN_VALUE;
        scannedStamp = Long.MIN_VALUE;
    }

    // ---------------------------------------------------------------- 数据结构

    /** 一个人的档位信息：活跃居民 + 世界坐标 + 是否玩家皮肤。快照变化时重建，之后只读。 */
    private static final class View {
        final int id;
        final int cityId;
        final float x;
        final float z;
        final float feetY;
        final boolean playerSkin;

        View(int id, int cityId, float x, float z, float feetY, boolean playerSkin) {
            this.id = id;
            this.cityId = cityId;
            this.x = x;
            this.z = z;
            this.feetY = feetY;
            this.playerSkin = playerSkin;
        }
    }

    private static View[] views = new View[0];
    private static View[] lastViews = new View[0];

    /** 活跃集 + 世界坐标（快照变化时重建，之后只读）。 */
    private static SimSnapshot cachedSnapshot;
    private static long cachedHeightmapStamp = Long.MIN_VALUE;
    private static long cachedEntityStamp = Long.MIN_VALUE;
    private static boolean viewsBuilt = false;
    /** 俯瞰段「只有实体、快照里还没有」的人数（只用于统计对账）。 */
    private static int entityViewCount;

    /** 实体扫描缓存：相机附近扫到的实体居民，给 FAR 像素点层补齐用。 */
    private static List<AbstractResident> scannedResidents = List.of();
    private static long scannedAt = Long.MIN_VALUE;
    private static long scannedStamp = Long.MIN_VALUE;

    private ResidentRenderer() {}

    /**
     * 重建「活跃居民 → 世界坐标 + 皮肤口径」表（快照 / 高度图 / 俯瞰实体集合变了才重建）。
     * 与旧版同源：快照名册 ∪ 俯瞰段相机附近的实体居民，后者是「已实体化但快照还没列上」的人。
     */
    private static void ensureViews(SimSnapshot snapshot, ClientLevel level,
                                    boolean overview, long nowMillis, Vec3 cameraPos) {
        long stamp = FarTerrainClient.heightmapStamp();
        long entityStamp = overview ? refreshEntityScan(level, cameraPos, nowMillis) : Long.MIN_VALUE;
        if (viewsBuilt && snapshot == cachedSnapshot && stamp == cachedHeightmapStamp
                && entityStamp == cachedEntityStamp) {
            return;
        }
        cachedSnapshot = snapshot;
        cachedHeightmapStamp = stamp;
        cachedEntityStamp = entityStamp;
        viewsBuilt = true;

        Map<Integer, Boolean> playerByCity = new HashMap<>();
        for (SimSnapshot.CityInfo city : snapshot.cities()) {
            SimSnapshot.PolityInfo polity = snapshot.polity(city.polityId());
            String uuidText = polity == null ? "" : polity.playerUuid();
            playerByCity.put(city.id(), uuidText != null && !uuidText.isBlank());
        }
        List<View> out = new ArrayList<>(snapshot.residents().size() + (overview ? scannedResidents.size() : 0));
        Set<Integer> known = new HashSet<>();
        for (SimSnapshot.ResidentInfo resident : snapshot.residents()) {
            Boolean playerSkin = playerByCity.get(resident.cityId());
            if (playerSkin == null) {
                continue; // 城没了的人：不统计
            }
            int groundY = FarTerrainClient.surfaceYAt((int) Math.floor(resident.x()), (int) Math.floor(resident.z()));
            if (groundY < 0) {
                continue; // 高度图还没到
            }
            out.add(new View(resident.id(), resident.cityId(), (float) resident.x(), (float) resident.z(),
                    groundY + 1.0f + LIFT, playerSkin));
            known.add(resident.id());
        }
        int entityOnly = 0;
        if (overview) {
            for (AbstractResident resident : scannedResidents) {
                if (known.contains(resident.getResidentId())) {
                    continue; // 快照里已经有这个人：按名册的位置，不重复
                }
                RaceProfile profile = resident.getRaceProfile();
                boolean playerSkin = profile.usesPlayerSkin();
                out.add(new View(resident.getResidentId(), resident.getCityId(), (float) resident.getX(),
                        (float) resident.getZ(), (float) resident.getY() + LIFT, playerSkin));
                entityOnly++;
            }
        }
        entityViewCount = entityOnly;
        skinTotalPlayer = 0;
        skinTotalDefault = 0;
        for (View view : out) {
            if (view.playerSkin) {
                skinTotalPlayer++;
            } else {
                skinTotalDefault++;
            }
        }
        views = out.toArray(new View[0]);
    }
}
