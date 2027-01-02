package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.systems.RenderSystem;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.IrisCompat;
import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.client.ui.ResidentActivityPresentation.Icon;
import com.yumo233.worldbox.client.ui.ResidentBubbleLayout.Anchor;
import com.yumo233.worldbox.client.ui.ResidentBubbleLayout.Bubble;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.sim.ResidentNameplate;
import com.yumo233.yumoai.client.photo.PhotoModeClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RenderFrameEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.event.RenderLivingEvent;

/** 使用本帧画出来的居民真身，气泡画在世界上、普通 HUD 下。 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class ResidentActivityBubbles {
    private static final int CELL_W = 112;
    private static final int CELL_H = 120;
    private static final int ATLAS_HEIGHT = CELL_H * Icon.values().length;
    private static final ResourceLocation ATLAS = ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID,
            "textures/gui/resident_activity/focus.png");
    private static final List<AbstractResident> DRAWN = new ArrayList<>();
    private static boolean collecting;
    private static float partialTick;

    private ResidentActivityBubbles() {}

    @SubscribeEvent
    public static void beginFrame(RenderFrameEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        DRAWN.clear();
        collecting = ViewPhase.near(mc) && mc.screen == null && !mc.options.hideGui && !PhotoModeClient.active();
        partialTick = event.getPartialTick().getGameTimeDeltaPartialTick(false);
    }

    @SubscribeEvent
    public static void residentDrawn(RenderLivingEvent.Post<?, ?> event) {
        if (!collecting || !(event.getEntity() instanceof AbstractResident resident) || IrisCompat.shadowPass()) return;
        if (resident.level() == Minecraft.getInstance().level && resident.isAlive() && !resident.isInvisible()) {
            DRAWN.add(resident);
        }
    }

    @SubscribeEvent
    public static void render(RenderGuiEvent.Pre event) {
        if (!collecting) return;
        collecting = false;
        Minecraft mc = Minecraft.getInstance();
        if (DRAWN.isEmpty() || !ViewPhase.near(mc)) return;
        ScreenProjector.Camera camera = SandboxInputHandler.camera(mc);
        Vec3 eye = new Vec3(camera.x(), camera.y(), camera.z());
        int selectedId = IndividualSelection.residentId();
        var selectedEntity = IndividualSelection.liveEntity();
        List<Anchor> anchors = new ArrayList<>();
        for (AbstractResident resident : DRAWN) {
            Icon icon = ResidentActivityPresentation.icon(resident.getActivity(), resident.isSeekingMeal());
            if (icon == null) continue;
            Vec3 head = resident.getPosition(partialTick).add(0, resident.getBbHeight(), 0);
            var projected = ScreenProjector.project(camera, head.x, head.y, head.z);
            if (!ResidentBubbleLayout.visible(camera, projected)) continue;
            // 实体通过了视锥，也可能被方块挡住。
            if (mc.level.clip(new ClipContext(eye, head, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, resident))
                    .getType() != HitResult.Type.MISS) continue;
            double anchorY = projected.screenY();
            if (ResidentNameplate.shouldShowName(resident.getDuty())) {
                // 原版名牌在头顶再抬半格，随镜头距离投影。
                var name = ScreenProjector.project(camera, head.x, head.y + 0.5, head.z);
                if (name != null) anchorY = Math.min(anchorY, name.screenY() - 10);
            }
            boolean selected = resident == selectedEntity || (selectedId > 0 && resident.getResidentId() == selectedId);
            anchors.add(new Anchor(resident.getId(), projected.screenX(), anchorY, projected.distance(), selected, icon));
        }
        var window = mc.getWindow();
        var mouse = mc.mouseHandler;
        var focus = ResidentBubbleLayout.focus(camera.screenWidth(), camera.screenHeight(),
                mouse.isMouseGrabbed(), mouse.xpos(), mouse.ypos(), window.getScreenWidth(), window.getScreenHeight());
        var bubbles = ResidentBubbleLayout.place(anchors, camera.screenWidth(), camera.screenHeight(), focus);
        if (!bubbles.isEmpty()) draw(event.getGuiGraphics(), bubbles, focus);
    }

    private static void draw(GuiGraphics graphics, List<Bubble> bubbles, ResidentBubbleLayout.Focus focus) {
        // 一枚气泡含图案、底板、边框与尾巴，只混合一次。图集已留四格羽化边距。
        graphics.flush();
        boolean blend = org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_BLEND);
        float[] color = RenderSystem.getShaderColor();
        float r = color[0], g = color[1], b = color[2], a = color[3];
        RenderSystem.enableBlend();
        RenderSystem.defaultBlendFunc();
        try {
            for (Bubble bubble : bubbles) {
                float softness = focus.softness(bubble.left() + ResidentBubbleLayout.SIZE * 0.5,
                        bubble.top() + ResidentBubbleLayout.SIZE * 0.5);
                RenderSystem.setShaderColor(1, 1, 1, ResidentBubbleLayout.opacity(softness));
                graphics.blit(ATLAS, bubble.left() - 4, bubble.top() - 4, CELL_W / 4, CELL_H / 4,
                        (float) (ResidentBubbleLayout.blurColumn(softness) * CELL_W),
                        (float) (bubble.anchor().icon().ordinal() * CELL_H), CELL_W, CELL_H,
                        CELL_W * ResidentBubbleLayout.BLUR_LEVELS, ATLAS_HEIGHT);
            }
        } finally {
            RenderSystem.setShaderColor(r, g, b, a);
            if (!blend) RenderSystem.disableBlend();
        }
    }
}
