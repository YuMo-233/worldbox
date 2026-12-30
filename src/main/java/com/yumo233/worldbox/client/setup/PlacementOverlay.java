package com.yumo233.worldbox.client.setup;

import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.LayeredDraw;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.phys.Vec3;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RenderLevelStageEvent;

import org.joml.Matrix4f;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.MeshUploader;
import com.yumo233.worldbox.client.VanillaMeshUploader;
import com.yumo233.worldbox.client.ui.HudText;
import com.yumo233.worldbox.client.ui.NameplateOverlay;
import com.yumo233.worldbox.client.ui.SandboxInputHandler;
import com.yumo233.worldbox.client.ui.ScreenProjector;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SetupGridPayload;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SetupSites;

/**
 * 选点模式的画面（M6 + ADR 0021 二次确认）：绿色/红色地表网格 + 鼠标预览框 + 屏幕下方提示。
 *
 * <p>绿/红数据是服务端一次性推下来的 {@link SetupGridPayload}（每 8 格一格，byte[] 原因码），
 * 这里把每个采样格铺成一块贴地四边形：合法绿、非法红，相机看得见就看，看不见自然被剔除。
 * 悬停格用 {@link ScreenRay} 从鼠标反查地面，预览框边长 = 初始城建成区边长
 * （tier2 {@code BUILD_RADIUS=16} → 33×33）。底部提示文案直接来自 {@link SetupSites#hint}。</p>
 *
 * <p><b>ADR 0021</b>：左键单击只把预览框钉到悬停格（{@link PlacementConfirm} 进预览态，
 * 之后幽灵营地跟着预览落点走、不跟鼠标），点「确定」按钮（{@link PlacementConfirmHud}）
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
    private static final MeshUploader UPLOADER = new VanillaMeshUploader();

    /** 初始城（tier2）建成区边长：2×BUILD_RADIUS+1 = 33。 */
    public static final int PREVIEW_SIDE = CityPlots.buildRadius(2) * 2 + 1;

    private static final float LIFT = 0.06F;
    private static final float PREVIEW_LIFT = 0.14F;
    private static final int LEGAL_COLOR = 0x5000E060;   // AABBGGRR：绿
    private static final int ILLEGAL_COLOR = 0x500000E0; // AABBGGRR：红
    private static final int LEGAL_PREVIEW = 0xC000E060;
    private static final int ILLEGAL_PREVIEW = 0xC00000E0;

    private static MeshUploader.MeshHandle gridHandle;
    private static long gridSignature = Long.MIN_VALUE;
    private static MeshUploader.MeshHandle previewHandle;
    private static long previewSignature = Long.MIN_VALUE;
    private static int lastGridQuads = -1;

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

    @SubscribeEvent
    public static void onRenderLevelStage(RenderLevelStageEvent event) {
        if (event.getStage() != RenderLevelStageEvent.Stage.AFTER_LEVEL) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            release();
            return;
        }
        SetupGridPayload grid = SetupClientState.grid();
        if (grid == null) {
            release();
            return;
        }
        updateHover(minecraft);

        long signature = gridSignature(grid);
        if (gridHandle == null || signature != gridSignature) {
            gridHandle = rebuildGrid(grid);
            gridSignature = signature;
        }
        long preview = previewSignature();
        if (previewHandle == null || preview != previewSignature) {
            previewHandle = rebuildPreview();
            previewSignature = preview;
        }

        Camera camera = event.getCamera();
        Vec3 cameraPos = camera.getPosition();
        Matrix4f modelView = new Matrix4f(event.getModelViewMatrix())
                .translate((float) -cameraPos.x, (float) -cameraPos.y, (float) -cameraPos.z);
        RenderType renderType = RenderType.debugQuads();
        renderType.setupRenderState();
        try {
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();
            RenderSystem.depthMask(false);
            RenderSystem.disableCull();
            if (gridHandle != null) {
                UPLOADER.draw(gridHandle, modelView, event.getProjectionMatrix(), RenderSystem.getShader());
            }
            if (previewHandle != null) {
                UPLOADER.draw(previewHandle, modelView, event.getProjectionMatrix(), RenderSystem.getShader());
            }
        } finally {
            RenderSystem.enableCull();
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            renderType.clearRenderState();
        }
    }

    /** 每帧按鼠标位置更新悬停格（只在选点且没开界面时）。 */
    private static void updateHover(Minecraft minecraft) {
        if (minecraft.screen != null || minecraft.mouseHandler == null) {
            SetupClientState.clearHover();
            return;
        }
        double mouseX = minecraft.mouseHandler.xpos() * minecraft.getWindow().getGuiScaledWidth()
                / (double) minecraft.getWindow().getScreenWidth();
        double mouseY = minecraft.mouseHandler.ypos() * minecraft.getWindow().getGuiScaledHeight()
                / (double) minecraft.getWindow().getScreenHeight();
        ScreenProjector.Camera camera = SandboxInputHandler.camera(minecraft);
        int[] hit = ScreenRay.pick(camera, mouseX, mouseY, FarTerrainClient::surfaceYAt);
        if (hit == null) {
            SetupClientState.clearHover();
            return;
        }
        SetupClientState.setHover(hit[0], hit[1]);
    }

    private static long gridSignature(SetupGridPayload grid) {
        long h = 1469598103934665603L;
        h = mix(h, SetupClientState.revision());
        h = mix(h, FarTerrainClient.heightmapStamp());
        h = mix(h, grid.size());
        h = mix(h, grid.step());
        h = mix(h, grid.cells().length);
        return h;
    }

    private static long previewSignature() {
        long h = 1469598103934665603L;
        h = mix(h, SetupClientState.revision());
        if (PlacementConfirm.previewing()) {
            // 预览态：幽灵营地钉在确认落点上，不跟鼠标（点别处才会挪）
            h = mix(h, 2);
            h = mix(h, PlacementConfirm.x());
            h = mix(h, PlacementConfirm.z());
        } else {
            h = mix(h, SetupClientState.hasHover() ? 1 : 0);
            h = mix(h, SetupClientState.hoverX());
            h = mix(h, SetupClientState.hoverZ());
        }
        h = mix(h, FarTerrainClient.heightmapStamp());
        return h;
    }

    private static MeshUploader.MeshHandle rebuildGrid(SetupGridPayload payload) {
        int step = payload.step();
        int size = payload.size();
        int width = (size + step - 1) / step;
        GeometryBuilder builder = new GeometryBuilder(width * width);
        for (int gz = 0; gz < width; gz++) {
            for (int gx = 0; gx < width; gx++) {
                int x0 = gx * step;
                int z0 = gz * step;
                int x1 = Math.min(x0 + step, size);
                int z1 = Math.min(z0 + step, size);
                int h00 = FarTerrainClient.surfaceYAt(x0, z0);
                int h10 = FarTerrainClient.surfaceYAt(x1, z0);
                int h11 = FarTerrainClient.surfaceYAt(x1, z1);
                int h01 = FarTerrainClient.surfaceYAt(x0, z1);
                if (h00 < 0 || h10 < 0 || h11 < 0 || h01 < 0) {
                    continue;
                }
                SetupSites.Reason reason = payload.cells()[gz * width + gx] == SetupSites.Reason.OK.ordinal()
                        ? SetupSites.Reason.OK
                        : SetupSites.Reason.values()[payload.cells()[gz * width + gx]];
                int color = reason == SetupSites.Reason.OK ? LEGAL_COLOR : ILLEGAL_COLOR;
                builder.cell(x0, z0, x1, z1, h00, h10, h11, h01, color);
            }
        }
        FarGeometry geometry = builder.toGeometry();
        lastGridQuads = geometry.quadCount();
        if (geometry.quadCount() == 0) {
            // 高度图还没到（FarTerrainClient.surfaceYAt 全 -1）时一格都画不出来，
            // 空网格交给 VanillaMeshUploader 会在 GL 上传里 NPE 崩客户端；等下一帧
            // 高度图 stamp 变了自然重建。
            return null;
        }
        return UPLOADER.upload(geometry);
    }

    private static MeshUploader.MeshHandle rebuildPreview() {
        int anchorX;
        int anchorZ;
        SetupGridPayload grid = SetupClientState.grid();
        if (grid == null) {
            return null;
        }
        if (PlacementConfirm.previewing()) {
            anchorX = PlacementConfirm.x();
            anchorZ = PlacementConfirm.z();
        } else if (SetupClientState.hasHover()) {
            anchorX = SetupClientState.hoverX();
            anchorZ = SetupClientState.hoverZ();
        } else {
            return null;
        }
        int step = grid.step();
        int centerX = anchorX / step * step + step / 2;
        int centerZ = anchorZ / step * step + step / 2;
        int half = PREVIEW_SIDE / 2; // 16
        int x0 = centerX - half;
        int z0 = centerZ - half;
        int x1 = x0 + PREVIEW_SIDE;
        int z1 = z0 + PREVIEW_SIDE;
        SetupSites.Reason reason = grid.reasonAt(anchorX, anchorZ);
        int color = reason == SetupSites.Reason.OK ? LEGAL_PREVIEW : ILLEGAL_PREVIEW;

        GeometryBuilder builder = new GeometryBuilder(8);
        // 四条 1 格宽的贴地边框
        builder.strip(x0, z0, x1, z0 + 1, color);
        builder.strip(x0, z1 - 1, x1, z1, color);
        builder.strip(x0, z0 + 1, x0 + 1, z1 - 1, color);
        builder.strip(x1 - 1, z0 + 1, x1, z1 - 1, color);
        FarGeometry geometry = builder.toGeometry();
        if (geometry.quadCount() == 0) {
            return null; // 同上：高度图没到时边框一条线也画不出来
        }
        return UPLOADER.upload(geometry);
    }

    private static void release() {
        if (gridHandle != null) {
            UPLOADER.close(gridHandle);
            gridHandle = null;
            gridSignature = Long.MIN_VALUE;
            lastGridQuads = -1;
        }
        if (previewHandle != null) {
            UPLOADER.close(previewHandle);
            previewHandle = null;
            previewSignature = Long.MIN_VALUE;
        }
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
        // AUI 放置面板在场时，文字与「确定 / 取消」按钮都由它画，这里不重复画一份
        if (PlacementConfirmHud.auiAvailable()) {
            return;
        }
        drawFallback(minecraft, graphics);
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
        return root == null ? null : new PlacementHudLayout.Box(root.x, root.y, root.width, root.height);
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
            SetupSites.Reason reason = grid == null ? SetupSites.Reason.OUT_OF_BOUNDS : grid.reasonAt(px, pz);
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
        String tip = HudText.tr(preview ? "worldbox.hud.place.tip_preview_fallback"
                : "worldbox.hud.place.tip_idle_fallback");
        java.util.List<String> tipLines = PlacementHudLayout.wrap(tip, textWidth, minecraft.font::width);
        int lineHeight = PlacementHudLayout.FALLBACK_LINE_HEIGHT;
        // 折行多出来的行让整块往上长（最下一行贴底不动）
        int extraUp = (hintLines.size() - 1 + tipLines.size() - 1) * lineHeight;
        int hintTop = guiHeight - 32 - extraUp;
        int tipTop = hintTop + hintLines.size() * lineHeight + 1;
        int blockTop = (preview ? guiHeight - 58 - extraUp - 2 : hintTop - 3);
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
        if (preview) {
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

    /** 调试探针：当前绿/红网格的四边形数。 */
    public static int gridQuads() {
        return lastGridQuads;
    }

    private static long mix(long h, long value) {
        h ^= value + 0x9E3779B97F4A7C15L + (h << 6) + (h >>> 2);
        return h;
    }

    // ------------------------------------------------------------------ 攒几何

    private static final class GeometryBuilder {
        private float[] positions;
        private int[] colors;
        private int[] quadVerts;
        private int vertices;
        private int quads;

        GeometryBuilder(int quadHint) {
            int vertexHint = Math.max(64, quadHint * 4);
            this.positions = new float[vertexHint * 3];
            this.colors = new int[vertexHint];
            this.quadVerts = new int[Math.max(64, quadHint) * 4];
        }

        int vertex(float x, float y, float z, int color) {
            if ((this.vertices + 1) * 3 > this.positions.length) {
                this.positions = java.util.Arrays.copyOf(this.positions, this.positions.length * 2);
                this.colors = java.util.Arrays.copyOf(this.colors, this.colors.length * 2);
            }
            this.positions[this.vertices * 3] = x;
            this.positions[this.vertices * 3 + 1] = y;
            this.positions[this.vertices * 3 + 2] = z;
            this.colors[this.vertices] = color;
            return this.vertices++;
        }

        void quad(int a, int b, int c, int d) {
            if ((this.quads + 1) * 4 > this.quadVerts.length) {
                this.quadVerts = java.util.Arrays.copyOf(this.quadVerts, this.quadVerts.length * 2);
            }
            this.quadVerts[this.quads * 4] = a;
            this.quadVerts[this.quads * 4 + 1] = b;
            this.quadVerts[this.quads * 4 + 2] = c;
            this.quadVerts[this.quads * 4 + 3] = d;
            this.quads++;
        }

        void cell(int x0, int z0, int x1, int z1, int h00, int h10, int h11, int h01, int color) {
            int a = vertex(x0, h00 + LIFT, z0, color);
            int b = vertex(x1, h10 + LIFT, z0, color);
            int c = vertex(x1, h11 + LIFT, z1, color);
            int d = vertex(x0, h01 + LIFT, z1, color);
            quad(a, b, c, d);
        }

        void strip(int x0, int z0, int x1, int z1, int color) {
            int h00 = FarTerrainClient.surfaceYAt(x0, z0);
            int h10 = FarTerrainClient.surfaceYAt(x1, z0);
            int h11 = FarTerrainClient.surfaceYAt(x1, z1);
            int h01 = FarTerrainClient.surfaceYAt(x0, z1);
            if (h00 < 0 || h10 < 0 || h11 < 0 || h01 < 0) {
                return;
            }
            int a = vertex(x0, h00 + PREVIEW_LIFT, z0, color);
            int b = vertex(x1, h10 + PREVIEW_LIFT, z0, color);
            int c = vertex(x1, h11 + PREVIEW_LIFT, z1, color);
            int d = vertex(x0, h01 + PREVIEW_LIFT, z1, color);
            quad(a, b, c, d);
        }

        FarGeometry toGeometry() {
            return new FarGeometry(
                    java.util.Arrays.copyOf(this.positions, this.vertices * 3),
                    java.util.Arrays.copyOf(this.colors, this.vertices),
                    java.util.Arrays.copyOf(this.quadVerts, this.quads * 4));
        }
    }
}
