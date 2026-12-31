package com.yumo233.worldbox.client.setup;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.LayeredDraw;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;
import net.neoforged.neoforge.event.level.LevelEvent;

import org.joml.Matrix4f;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.IrisCompat;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.client.pixel.SandboxPixelRenderer;
import com.yumo233.worldbox.client.setup.PlacementWorldRenderer.Surface;
import com.yumo233.worldbox.client.ui.AreaSelectOverlay;
import com.yumo233.worldbox.client.ui.OverviewTilt;
import com.yumo233.worldbox.client.ui.HudText;
import com.yumo233.worldbox.client.ui.NameplateOverlay;
import com.yumo233.worldbox.client.ui.SandboxInputHandler;
import com.yumo233.worldbox.client.ui.ScreenProjector;
import com.yumo233.worldbox.far.OceanPlane;
import com.yumo233.worldbox.net.SetupGridPayload;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SetupSites;

/**
 * 选点模式的方块顶面标色、悬停预览与屏幕下方提示。
 *
 * <p>服务端选点栅格和实际方块的地形与城距共同决定填色，世界渲染沿用各路径的地表、投影和深度。
 * 预览铺满可建的部分，并在实际单击位置加重颜色。</p>
 *
 * <p><b>ADR 0021</b>：左键单击只把预览框钉到悬停格（{@link PlacementConfirm} 进预览态，
 * 之后幽灵营地跟着预览落点走、不跟鼠标），用准星再点同格或点「确定」按钮（{@link PlacementConfirmHud}）
 * 才真正建部落；取消 / ESC / 右键短按撤掉预览。AUI 面板在场时文字与按钮都由它画，
 * 这里只在 AUI 缺席时画纯文字 + 原版风格按钮兜底（命中矩形与 AUI 共用同一套坐标）。</p>
 *
 * <p>本类只在客户端加载；服务端不 import 任何 {@code client.*}（工单硬约束）。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class PlacementOverlay implements LayeredDraw.Layer {

    public static final net.minecraft.resources.ResourceLocation LAYER_ID =
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "setup_placement_hud");

    private static final PlacementOverlay INSTANCE = new PlacementOverlay();

    /** 初始城（tier2）建成区边长：2×BUILD_RADIUS+1 = 33。 */
    public static final int PREVIEW_SIDE = CityPlots.buildRadius(2) * 2 + 1;

    private static ClientLevel owner;

    private PlacementOverlay() {}

    /** 客户端构造时挂 GUI 层（底部提示）。 */
    public static void register(net.neoforged.bus.api.IEventBus modBus) {
        modBus.addListener(PlacementOverlay::onRegisterGuiLayers);
    }

    public static void onRegisterGuiLayers(RegisterGuiLayersEvent event) {
        event.registerAboveAll(LAYER_ID, INSTANCE);
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        SetupClientState.frame();
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            SetupClientState.reset();
        }
    }

    // ------------------------------------------------------------------ 世界几何

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL || !IrisCompat.active() || IrisCompat.shadowPass()) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (!selecting(minecraft)) return;
        refreshHover(minecraft);
        // Iris 已经合成世界。这里使用最终主目标，以及和 Iris 地形一致的矩阵。
        minecraft.getMainRenderTarget().bindWrite(true);
        PlacementWorldRenderer.draw(worldView(event), event.getProjectionMatrix(), Surface.IRIS_FAR, false,
                bounds -> true);
        drawLoadedTerrain(event, minecraft);
    }

    @SubscribeEvent
    public static void onLevelUnload(LevelEvent.Unload event) {
        if (event.getLevel() == owner) {
            owner = null;
            SetupClientState.reset();
            PlacementWorldRenderer.release();
        }
    }

    private static boolean selecting(Minecraft minecraft) {
        if (minecraft.level != owner) {
            PlacementWorldRenderer.release();
            owner = minecraft.level;
        }
        if (!SandboxDimension.isSandbox(minecraft.level) || !SetupClientState.selecting()) {
            PlacementWorldRenderer.release();
            return false;
        }
        return true;
    }

    /** 在普通远景合成前，先给主画面中已经画出来的真实方块标色。 */
    public static void drawRealTerrain(RenderLevelStageEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!selecting(minecraft)) return;
        refreshHover(minecraft);
        drawLoadedTerrain(event, minecraft);
    }

    private static void drawLoadedTerrain(RenderLevelStageEvent event, Minecraft minecraft) {
        if (ViewState.MIXIN_ENABLED && ViewState.HIDE_REAL_BLOCKS && FarTerrainClient.hasMesh()) return;
        if (minecraft.player == null) return;
        Vec3 player = minecraft.player.position();
        int range = (minecraft.options.getEffectiveRenderDistance() + 1) * 16;
        AABB loadedArea = new AABB(player.x - range, -65, player.z - range, player.x + range, 321, player.z + range);
        PlacementWorldRenderer.draw(worldView(event), event.getProjectionMatrix(), Surface.REAL, false,
                loadedArea::intersects);
    }

    /** 在普通远景着色目标上绘制，矩阵由正在绘制地形的路径给出。 */
    public static void drawFarTerrain(Matrix4f modelView, Matrix4f projection, boolean canvas) {
        if (!selecting(Minecraft.getInstance()) || !FarTerrainClient.hasMesh()) return;
        PlacementWorldRenderer.draw(modelView, projection, Surface.FAR, canvas, bounds -> true);
    }

    private static Matrix4f worldView(RenderLevelStageEvent event) {
        Vec3 position = event.getCamera().getPosition();
        return new Matrix4f(event.getModelViewMatrix()).translate((float) -position.x, (float) -position.y, (float) -position.z);
    }

    private static void refreshHover(Minecraft minecraft) {
        if (minecraft.mouseHandler == null) {
            SetupClientState.clearHover();
            return;
        }
        var window = minecraft.getWindow();
        int width = window.getGuiScaledWidth();
        int height = window.getGuiScaledHeight();
        boolean grabbed = minecraft.mouseHandler.isMouseGrabbed();
        double x = grabbed ? width / 2.0 : minecraft.mouseHandler.xpos() * width / window.getScreenWidth();
        double y = grabbed ? height / 2.0 : minecraft.mouseHandler.ypos() * height / window.getScreenHeight();
        updateHover(minecraft, x, y);
    }

    /** 自由鼠标与准星共用这个入口，点击时也用本次坐标重新取地面。 */
    static void updateHover(Minecraft minecraft, double guiX, double guiY) {
        SetupGridPayload grid = SetupClientState.grid();
        if (!PlacementInput.placementActive(minecraft) || grid == null || minecraft.mouseHandler == null) {
            SetupClientState.clearHover();
            return;
        }
        if (minecraft.mouseHandler.isMouseGrabbed() && minecraft.options.getCameraType().isFirstPerson()
                && minecraft.hitResult instanceof BlockHitResult block && block.getType() == HitResult.Type.BLOCK) {
            var pos = block.getBlockPos();
            setHover(grid, pos.getX(), pos.getZ());
            return;
        }
        ScreenProjector.Camera camera = SandboxInputHandler.camera(minecraft);
        ScreenRay.Canvas locked = lockedCanvas(minecraft, camera);
        int[] hit;
        if (locked != null) {
            hit = locked.pick(guiX, guiY);
        } else {
            var map = FarTerrainClient.heightmap();
            var surface = FarTerrainClient.renderedSurface();
            boolean iris = IrisCompat.active();
            boolean far = surface != null && (camera.orthographic() || ViewState.get().overviewCameraLocked());
            hit = ScreenRay.pick(camera, guiX, guiY, grid.size(), (x, z) -> {
                if (far && x < surface.size() && z < surface.size()) {
                    return PlacementWorldRenderer.farTop(surface, x, z, iris);
                }
                if (map == null || x >= map.size() || z >= map.size()) return -1;
                return Math.max(map.surfaceY(x, z), map.seaLevel());
            });
        }
        if (hit == null) SetupClientState.clearHover();
        else setHover(grid, hit[0], hit[1]);
    }

    /** 当前世界锁定画布；其合成坐标和普通投影坐标不同。 */
    public static ScreenRay.Canvas lockedCanvas(Minecraft minecraft, ScreenProjector.Camera camera) {
        var art = SandboxPixelRenderer.readout();
        return !IrisCompat.active() && art != null && art.worldLocked()
                ? canvas(minecraft, camera, art.viewHalfHeight()) : null;
    }

    private static ScreenRay.Canvas canvas(Minecraft minecraft, ScreenProjector.Camera camera, double halfHeight) {
        Camera actual = minecraft.gameRenderer.getMainCamera();
        float pitch = (float) Math.toDegrees(Math.asin(net.minecraft.util.Mth.clamp(-actual.getLookVector().y(), -1.0F, 1.0F)));
        float yaw = (float) Math.toRadians(actual.getYRot());
        float plane = OceanPlane.height(FarTerrainClient.seaLevel());
        double aspect = (double) minecraft.getWindow().getWidth() / Math.max(1, minecraft.getWindow().getHeight());
        return new ScreenRay.Canvas(camera, halfHeight, aspect,
                net.minecraft.util.Mth.cos(yaw), net.minecraft.util.Mth.sin(yaw),
                OverviewTilt.lockedUpScale(pitch), OverviewTilt.lockedUpShift(pitch, (float) camera.y(), plane));
    }

    private static void setHover(SetupGridPayload grid, int x, int z) {
        if (x >= 0 && z >= 0 && x < grid.size() && z < grid.size()) SetupClientState.setHover(x, z);
        else SetupClientState.clearHover();
    }

    static SetupSites.Reason reasonAt(int x, int z) {
        return PlacementWorldRenderer.reasonAt(x, z);
    }

    // ------------------------------------------------------------------ 底部提示

    @Override
    public void render(GuiGraphics graphics, net.minecraft.client.DeltaTracker deltaTracker) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        if (!SetupClientState.selecting()) {
            return;
        }
        drawPin(minecraft, graphics);
        // AUI 放置面板在场时，文字与「确定 / 取消」按钮都由它画，这里不重复画一份
        if (PlacementConfirmHud.auiAvailable()) {
            return;
        }
        drawFallback(minecraft, graphics);
    }

    /** 足迹缩到几个像素时仍有一个中心定位点。准星模式保留原版准星。 */
    private static void drawPin(Minecraft minecraft, GuiGraphics graphics) {
        if (minecraft.mouseHandler.isMouseGrabbed() || !PlacementInput.placementActive(minecraft)) return;
        boolean pinned = PlacementConfirm.previewing();
        if (!pinned && !SetupClientState.hasHover()) return;
        int x = pinned ? PlacementConfirm.x() : SetupClientState.hoverX();
        int z = pinned ? PlacementConfirm.z() : SetupClientState.hoverZ();
        var camera = SandboxInputHandler.camera(minecraft);
        var frame = SandboxPixelRenderer.readout();
        var surface = FarTerrainClient.renderedSurface();
        boolean locked = !IrisCompat.active() && frame != null && frame.worldLocked();
        ScreenProjector.Projected point;
        if (locked) {
            point = canvas(minecraft, camera, frame.viewHalfHeight()).project(x + 0.5, z + 0.5);
        } else {
            boolean far = surface != null && (camera.orthographic() || ViewState.get().overviewCameraLocked());
            double y = far && x >= 0 && z >= 0 && x < surface.size() && z < surface.size()
                    ? PlacementWorldRenderer.farTop(surface, x, z, IrisCompat.active()) : FarTerrainClient.surfaceYAt(x, z);
            point = ScreenProjector.project(camera, x + 0.5, y, z + 0.5);
        }
        if (!ScreenProjector.visible(camera, point, Double.POSITIVE_INFINITY)) return;
        int cx = (int) Math.round(point.screenX());
        int cy = (int) Math.round(point.screenY());
        boolean valid = reasonAt(x, z) == SetupSites.Reason.OK;
        int ink = AreaSelectOverlay.TEXT_PRIMARY;
        int color = (valid ? PlacementSurfaceGeometry.ANCHOR : PlacementSurfaceGeometry.INVALID) | 0xff000000;
        // 悬停是空心菱形，点选后加实心和短针，尖端指向所选方块。
        int r = pinned ? 4 : 3;
        int center = pinned ? cy - r - 2 : cy;
        if (pinned) graphics.fill(cx - 1, center, cx + 2, cy + 1, ink);
        for (int row = -r; row <= r; row++) {
            int half = r - Math.abs(row);
            int py = center + row;
            graphics.fill(cx - half, py, cx + half + 1, py + 1, ink);
            if (half > 0) graphics.fill(cx - half + 1, py, cx + half, py + 1, color);
            if (!pinned && half > 1) graphics.fill(cx - half + 2, py, cx + half - 1, py + 1, ink);
        }
        if (pinned) graphics.fill(cx, center - 1, cx + 1, center + 2, AreaSelectOverlay.BG_RAISED);
    }

    /** 回执层先画。按当前窗口、文案折行和名牌求同一帧的占位，不能沿用上一帧的按钮位置。 */
    public static PlacementHudLayout.Box placementBox(Minecraft minecraft) {
        if (!SetupClientState.selecting()) {
            return null;
        }
        if (!PlacementConfirmHud.auiAvailable()) {
            return drawFallback(minecraft, null);
        }
        var root = PlacementConfirmHud.rootBox();
        double scale = PlacementConfirmHud.guiScale();
        return root == null ? null : new PlacementHudLayout.Box(
                root.x * scale, root.y * scale, root.width * scale, root.height * scale);
    }

    /** graphics 为空时只量版面，不碰按钮命中。 */
    private static PlacementHudLayout.Box drawFallback(Minecraft minecraft, GuiGraphics graphics) {
        int guiWidth = minecraft.getWindow().getGuiScaledWidth();
        int guiHeight = minecraft.getWindow().getGuiScaledHeight();
        boolean preview = PlacementConfirm.previewing();
        String hint;
        boolean legal = true;
        if (preview) {
            int px = PlacementConfirm.x();
            int pz = PlacementConfirm.z();
            SetupGridPayload grid = SetupClientState.grid();
            SetupSites.Reason reason = reasonAt(px, pz);
            legal = reason == SetupSites.Reason.OK;
            hint = SetupHint.drop(px, pz, reason, grid == null ? 0 : grid.settleMinDistance(),
                    grid == null ? 0 : grid.settleMinDistance());
        } else if (SetupClientState.hasHover()) {
            hint = SetupClientState.hoverHint();
            legal = SetupClientState.hoverReason() == SetupSites.Reason.OK;
        } else {
            hint = HudText.tr("worldbox.hud.place.hint_free");
        }
        int color = legal ? 0xFF55FF88 : 0xFFFF7777;
        if (!preview && !SetupClientState.hasHover()) {
            color = 0xFFFFFFFF;
        }
        // 工单 place-confirm-fix A：底框宽 ≤ 视口宽 − 16，文字在框内折行（与 AUI 路径同一套尺寸）；
        // B：整块与名牌矩形相交时一起上下让位，让位量交给 PlacementConfirmHud，按钮命中读的是同一套坐标。
        int panelWidth = PlacementHudLayout.panelWidth(guiWidth);
        int textWidth = PlacementHudLayout.textWidth(guiWidth);
        java.util.List<String> hintLines = PlacementHudLayout.wrap(hint, textWidth, minecraft.font::width);
        String tip = PlacementInput.tip(preview, true);
        java.util.List<String> tipLines = PlacementHudLayout.wrap(tip, textWidth, minecraft.font::width);
        int lineHeight = PlacementHudLayout.FALLBACK_LINE_HEIGHT;
        // 折行多出来的行让整块往上长（最下一行贴底不动）
        int extraUp = (hintLines.size() - 1 + tipLines.size() - 1) * lineHeight;
        int hintTop = guiHeight - 32 - extraUp;
        int tipTop = hintTop + hintLines.size() * lineHeight + 1;
        boolean buttons = preview && !minecraft.mouseHandler.isMouseGrabbed();
        int blockTop = buttons ? guiHeight - 58 - extraUp - 2 : hintTop - 3;
        int blockBottom = tipTop + tipLines.size() * lineHeight + 1;
        int blockHeight = blockBottom - blockTop;
        double resolved = PlacementHudLayout.resolveBottom(guiWidth, guiHeight, panelWidth, blockHeight,
                PlacementHudLayout.plateBoxes(NameplateOverlay.published()), PlacementHudLayout.FALLBACK_BLOCK_BOTTOM);
        int shift = (int) Math.round(PlacementHudLayout.FALLBACK_BLOCK_BOTTOM - resolved); // 正 = 整块往上挪
        int boxLeft = (guiWidth - panelWidth) / 2;
        var box = new PlacementHudLayout.Box(boxLeft, blockTop + shift, panelWidth, blockHeight);
        if (graphics == null) {
            return box;
        }
        // 按钮命中读 fallback*Rect，它只认一个位移量：折行长高与名牌让位一起加进去
        PlacementConfirmHud.setFallbackShift(shift - extraUp);

        graphics.fill(boxLeft, blockTop + shift, boxLeft + panelWidth, blockBottom + shift, 0x90000000);
        for (int i = 0; i < hintLines.size(); i++) {
            String line = hintLines.get(i);
            graphics.drawString(minecraft.font, line, (guiWidth - minecraft.font.width(line)) / 2,
                    hintTop + i * lineHeight + shift, color, true);
        }
        for (int i = 0; i < tipLines.size(); i++) {
            String line = tipLines.get(i);
            graphics.drawString(minecraft.font, line, (guiWidth - minecraft.font.width(line)) / 2,
                    tipTop + i * lineHeight + shift, 0xFFCCCCCC, true);
        }
        if (buttons) {
            // AUI 缺席时的原版风格按钮：命中走 PlacementConfirmHud.fallback*Rect 同一套矩形
            drawFallbackButton(graphics, minecraft, PlacementConfirmHud.fallbackConfirmRect(guiWidth, guiHeight),
                    HudText.tr("worldbox.hud.place.confirm"), legal, true);
            drawFallbackButton(graphics, minecraft, PlacementConfirmHud.fallbackCancelRect(guiWidth, guiHeight),
                    HudText.tr("worldbox.hud.place.cancel"), true, false);
        }
        return box;
    }

    private static void drawFallbackButton(GuiGraphics graphics, Minecraft minecraft,
            PlacementConfirmHud.ButtonRect rect, String label, boolean enabled, boolean primary) {
        int x = (int) rect.x();
        int y = (int) rect.y();
        int w = (int) rect.width();
        int h = (int) rect.height();
        graphics.fill(x - 1, y - 1, x + w + 1, y + h + 1, 0xFF000000);
        int background = !enabled ? 0xCC464646 : primary ? 0xCC008C3C : 0xCC2E3646;
        graphics.fill(x, y, x + w, y + h, background);
        int textColor = enabled ? 0xFFFFFFFF : 0xFF9FB0C4;
        graphics.drawString(minecraft.font, label, x + (w - minecraft.font.width(label)) / 2, y + 3, textColor, true);
    }

    /** 调试探针：当前已上传的选点网格四边形数。 */
    public static int gridQuads() {
        return PlacementWorldRenderer.gridQuads();
    }
}
