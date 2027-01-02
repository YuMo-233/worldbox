package com.yumo233.worldbox.client.ui;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import javax.imageio.ImageIO;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.far.VoxelBaseColors;
import com.yumo233.worldbox.game.RealmMapPreset;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import com.yumo233.worldbox.worldgen.SandboxBoardTerrain;

import net.minecraft.Util;

/** 从新棋盘地表投影取样，生成 ApricityUI 可直接读取的地图预览。 */
final class RealmMapPreview {
    private static final int SIDE = 192;
    private static final Map<String, CompletableFuture<String>> RESOURCES = new HashMap<>();

    private RealmMapPreview() {}

    static CompletableFuture<String> resource(RealmMapPreset preset) {
        return RESOURCES.computeIfAbsent(preset.id(), ignored -> {
            Path directory = HudResources.root().resolve("hud");
            return CompletableFuture.supplyAsync(() -> write(preset, directory), Util.backgroundExecutor())
                    .exceptionally(error -> {
                        LogUtils.getLogger().warn("[worldbox] 生成地图 {} 的预览失败", preset.id(), error);
                        return null;
                    });
        });
    }

    private static String write(RealmMapPreset preset, Path directory) {
        String file = "map-preview-" + preset.id() + ".png";
        try {
            Files.createDirectories(directory);
            Path temporary = Files.createTempFile(directory, "map-preview-", ".tmp");
            try {
                if (!ImageIO.write(render(preset.seed(), preset.size()), "png", temporary.toFile())) {
                    throw new IOException("PNG writer unavailable");
                }
                Files.move(temporary, directory.resolve(file), StandardCopyOption.REPLACE_EXISTING);
            } finally {
                Files.deleteIfExists(temporary);
            }
            return "/worldbox/hud/" + file;
        } catch (IOException error) {
            throw new java.io.UncheckedIOException(error);
        }
    }

    static BufferedImage render(long seed, int size) {
        var board = new SandboxBoardTerrain(seed, size);
        var image = new BufferedImage(SIDE, SIDE, BufferedImage.TYPE_INT_RGB);
        for (int row = 0; row < SIDE; row++) {
            int z = coordinate(row, board.size());
            for (int col = 0; col < SIDE; col++) {
                int x = coordinate(col, board.size());
                int top = board.topSolidAt(x, z);
                int color = board.colorAt(x, z, top);
                boolean water = color == TerrainPalette.SEABED;
                int base = water ? VoxelBaseColors.WATER : TerrainPalette.color(color);
                float shade = water ? 1f + (top - SandboxParams.SEA_LEVEL) * 0.018f
                        : 0.91f + (top - SandboxParams.SEA_LEVEL) * 0.008f;
                image.setRGB(col, row, TerrainPalette.rgb(TerrainPalette.shade(base, shade)));
            }
        }
        return image;
    }

    static int coordinate(int pixel, int size) {
        return (2 * pixel + 1) * size / (2 * SIDE);
    }
}
