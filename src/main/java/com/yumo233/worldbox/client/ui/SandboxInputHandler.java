package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.InputEvent;

import org.lwjgl.glfw.GLFW;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.ProjectionMorph;
import com.yumo233.worldbox.client.ViewState;
import com.yumo233.worldbox.net.SimSelectPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.neoforged.neoforge.network.PacketDistributor;

/**
 * 鼠标点选 + Tab 循环切换（M4 的交互）。
 *
 * <p>左键：只在「没有打开任何界面 + 沙盘维度」时生效，把每座城（名牌位置）和每支军队
 * （旗帜位置）投到屏幕上，40 像素内最近的那个胜出；没命中就取消选中。左键不拦截，
 * 游戏本身该收到还收到（沙盘里玩家是旁观模式，本来也没有左键交互）。</p>
 *
 * <p>Tab：按 id 顺序循环切换城市。选中先本地生效（面板立刻变），同时发
 * {@link SimSelectPayload} 给服务端，让 HUD 状态跟着走。</p>
 */
@OnlyIn(Dist.CLIENT)
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class SandboxInputHandler {

    /** 点选判定半径（屏幕像素）。 */
    public static final double PICK_RADIUS_PIXELS = 40.0;

    private SandboxInputHandler() {}

    @SubscribeEvent
    public static void onMouseButton(InputEvent.MouseButton.Pre event) {
        if (event.getAction() != InputConstants.PRESS) {
            return;
        }
        if (event.getButton() != GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        // 选点模式（M6）下左键归 PlacementInput 放部落，不在这里点城
        if (com.yumo233.worldbox.client.setup.SetupClientState.selecting()) {
            return;
        }
        // 中心渐变过渡期间输入全部吃掉（ADR 0017）：这里不查 isCanceled，得自己让路
        if (com.yumo233.worldbox.client.render.ViewTransition.active()) {
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) {
            return;
        }
        double mouseX = minecraft.mouseHandler.xpos() * minecraft.getWindow().getGuiScaledWidth()
                / (double) minecraft.getWindow().getScreenWidth();
        double mouseY = minecraft.mouseHandler.ypos() * minecraft.getWindow().getGuiScaledHeight()
                / (double) minecraft.getWindow().getScreenHeight();
        ScreenProjector.Camera camera = camera(minecraft);
        List<ScreenProjector.Candidate> candidates = pickCandidates(snapshot, camera);
        ScreenProjector.Candidate hit = ScreenProjector.pick(candidates, mouseX, mouseY, PICK_RADIUS_PIXELS);
        if (hit == null) {
            select(SimSnapshot.SELECT_NONE, 0);
        } else {
            select(hit.kind(), hit.id());
        }
    }

    @SubscribeEvent
    public static void onKey(InputEvent.Key event) {
        if (event.getAction() != InputConstants.PRESS || event.getKey() != GLFW.GLFW_KEY_TAB) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.screen != null || minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        if (com.yumo233.worldbox.client.render.ViewTransition.active()) {
            // 过渡期间不切选中（同一条「输入全部吃掉」）
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || snapshot.cities().isEmpty()) {
            return;
        }
        List<SimSnapshot.CityInfo> cities = new ArrayList<>(snapshot.cities());
        cities.sort(Comparator.comparingInt(SimSnapshot.CityInfo::id));
        int current = SimClientState.selectedKind() == SimSnapshot.SELECT_CITY ? SimClientState.selectedId() : -1;
        int nextIndex = 0;
        for (int i = 0; i < cities.size(); i++) {
            if (cities.get(i).id() == current) {
                nextIndex = (i + 1) % cities.size();
                break;
            }
        }
        select(SimSnapshot.SELECT_CITY, cities.get(nextIndex).id());
    }

    private static void select(int kind, int id) {
        SimClientState.setLocalSelection(kind, id);
        PacketDistributor.sendToServer(new SimSelectPayload(kind, id));
    }

    /** 所有可点的城 / 军队候选（屏幕坐标）。 */
    public static List<ScreenProjector.Candidate> pickCandidates(SimSnapshot snapshot, ScreenProjector.Camera camera) {
        List<ScreenProjector.Candidate> candidates = new ArrayList<>(snapshot.cities().size() + snapshot.armies().size());
        for (SimSnapshot.CityInfo city : snapshot.cities()) {
            int groundY = FarTerrainClient.surfaceYAt(city.x(), city.z());
            if (groundY < 0) {
                groundY = TerritoryClaim.FALLBACK_Y;
            }
            ScreenProjector.Projected projected = ScreenProjector.project(camera,
                    city.x() + 0.5, groundY + 6.0, city.z() + 0.5);
            if (projected != null) {
                candidates.add(new ScreenProjector.Candidate(SimSnapshot.SELECT_CITY, city.id(), projected));
            }
        }
        for (SimSnapshot.ArmyInfo army : snapshot.armies()) {
            int groundY = FarTerrainClient.surfaceYAt((int) Math.floor(SimClientState.armyX(army.id())),
                    (int) Math.floor(SimClientState.armyZ(army.id())));
            if (groundY < 0) {
                groundY = TerritoryClaim.FALLBACK_Y;
            }
            ScreenProjector.Projected projected = ScreenProjector.project(camera,
                    SimClientState.armyX(army.id()), groundY + 4.0, SimClientState.armyZ(army.id()));
            if (projected != null) {
                candidates.add(new ScreenProjector.Candidate(SimSnapshot.SELECT_ARMY, army.id(), projected));
            }
        }
        return candidates;
    }

    /** 当前相机 → 纯数学相机。 */
    public static ScreenProjector.Camera camera(Minecraft minecraft) {
        Camera camera = minecraft.gameRenderer.getMainCamera();
        Vec3 position = camera.getPosition();
        double fovYDegrees = minecraft.options.fov().get();
        // 正交段（且没被排障开关关掉）才填半高；渐变中用透视近似，300ms 内点选误差可接受
        double orthoHalfHeight = -1.0;
        if (!ProjectionMorph.isOrthoDisabled()
                && ViewState.get().orthoWeight() >= 1.0f) {
            orthoHalfHeight = ProjectionMorph.viewHalfHeight(
                    position.y, com.yumo233.worldbox.sandbox.SandboxParams.get().seaLevel(), fovYDegrees);
        }
        return new ScreenProjector.Camera(
                position.x, position.y, position.z,
                camera.getLookVector().x(), camera.getLookVector().y(), camera.getLookVector().z(),
                camera.getUpVector().x(), camera.getUpVector().y(), camera.getUpVector().z(),
                fovYDegrees,
                minecraft.getWindow().getGuiScaledWidth(),
                minecraft.getWindow().getGuiScaledHeight(),
                orthoHalfHeight);
    }
}