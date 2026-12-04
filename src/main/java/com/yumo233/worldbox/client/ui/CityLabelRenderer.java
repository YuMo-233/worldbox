package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.util.Mth;
import net.minecraft.world.phys.Vec3;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sandbox.SandboxDimension;

/**
 * 城市人口名牌（M4 的第二样画面）。
 *
 * <p>城名 + 人口，tier ≥ 2 再补一行驻军；离得远于 800 格只留名字（省屏幕也省读）。
 * 投影自己算：GUI 层拿原版矩阵不方便，{@link ScreenProjector} 用相机的前/上基向量 + 视口就够了。
 * 名牌抬高 6 格，背向相机、视口外、>1500 格一律不画。</p>
 *
 * <p>同屏最多 120 个，按距离从近到远取舍；两个名牌在屏幕上撞了就往下错一行，
 * 错满 {@link #MAX_ROWS} 行还撞就干脆不画（总比糊成一团强）。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class CityLabelRenderer {

    /** 同屏最多多少个名牌。 */
    public static final int MAX_LABELS = 120;
    private static final double MAX_DISTANCE = 1500.0;
    private static final double NAME_ONLY_DISTANCE = 800.0;
    /** 名牌相对地表抬高多少格。 */
    private static final double LIFT = 6.0;
    private static final int MAX_ROWS = 6;
    private static final int LINE_HEIGHT = 10;

    private CityLabelRenderer() {}

    /** 由 {@link SandboxHud} 的 GUI 层每帧调。 */
    public static void render(GuiGraphics graphics) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null || !SandboxDimension.isSandbox(minecraft.level)) {
            return;
        }
        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null || !snapshot.labels()) {
            return;
        }
        Camera camera = minecraft.gameRenderer.getMainCamera();
        Vec3 cameraPos = camera.getPosition();
        ScreenProjector.Camera projectorCamera = new ScreenProjector.Camera(
                cameraPos.x, cameraPos.y, cameraPos.z,
                camera.getLookVector().x(), camera.getLookVector().y(), camera.getLookVector().z(),
                camera.getUpVector().x(), camera.getUpVector().y(), camera.getUpVector().z(),
                minecraft.options.fov().get(),
                minecraft.getWindow().getGuiScaledWidth(),
                minecraft.getWindow().getGuiScaledHeight());

        List<Label> labels = new ArrayList<>();
        for (SimSnapshot.CityInfo city : snapshot.cities()) {
            int groundY = FarTerrainClient.surfaceYAt(city.x(), city.z());
            if (groundY < 0) {
                groundY = TerritoryClaim.FALLBACK_Y;
            }
            double worldY = groundY + LIFT;
            ScreenProjector.Projected projected = ScreenProjector.project(projectorCamera,
                    city.x() + 0.5, worldY, city.z() + 0.5);
            if (!ScreenProjector.visible(projectorCamera, projected, MAX_DISTANCE)) {
                continue;
            }
            labels.add(new Label(city, projected));
        }
        labels.sort(Comparator.comparingDouble(label -> label.projected().distance()));
        if (labels.size() > MAX_LABELS) {
            labels = labels.subList(0, MAX_LABELS);
        }

        List<int[]> occupied = new ArrayList<>();
        for (Label label : labels) {
            SimSnapshot.CityInfo city = label.city();
            boolean nameOnly = label.projected().distance() > NAME_ONLY_DISTANCE;
            List<String> lines = new ArrayList<>(2);
            lines.add(city.name() + " · " + city.population() + "人");
            if (!nameOnly && city.tier() >= 2) {
                lines.add("兵力 " + city.troops());
            }
            int width = 0;
            for (String line : lines) {
                width = Math.max(width, minecraft.font.width(line));
            }
            int height = lines.size() * LINE_HEIGHT;
            int left = Mth.floor(label.projected().screenX() - width / 2.0);
            int top = Mth.floor(label.projected().screenY() - height);

            boolean placed = false;
            for (int row = 0; row < MAX_ROWS && !placed; row++) {
                int rectTop = top + row * LINE_HEIGHT;
                int[] rect = new int[] {left, rectTop, left + width, rectTop + height};
                if (!intersectsAny(occupied, rect)) {
                    occupied.add(rect);
                    graphics.fill(rect[0] - 2, rect[1] - 1, rect[2] + 2, rect[3] + 1, 0x80000000);
                    for (int i = 0; i < lines.size(); i++) {
                        graphics.drawString(minecraft.font, lines.get(i), left, rect[1] + i * LINE_HEIGHT, 0xFFFFFFFF, true);
                    }
                    placed = true;
                }
            }
        }
    }

    private static boolean intersectsAny(List<int[]> occupied, int[] rect) {
        for (int[] other : occupied) {
            if (rect[0] < other[2] && rect[2] > other[0] && rect[1] < other[3] && rect[3] > other[1]) {
                return true;
            }
        }
        return false;
    }

    private record Label(SimSnapshot.CityInfo city, ScreenProjector.Projected projected) {}
}