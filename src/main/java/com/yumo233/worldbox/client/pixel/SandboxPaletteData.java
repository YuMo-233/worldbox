package com.yumo233.worldbox.client.pixel;

import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceProvider;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.api.distmarker.OnlyIn;

import com.yumo233.worldbox.WorldBoxMod;

/**
 * Ink Studio 调色板数据的只读视图：{@code assets/worldbox/palette/sandbox.json} 的解析结果。
 *
 * <p>文件里只有「原始数据」——四套调色板（PALETTES）、Moss 那份 PAL_HEX、以及 PixelLook 的
 * tone 参数（cutoff / amount / pattern / bayer 矩阵）。来源、commit、MIT 许可证写在文件的
 * {@code _comment} 头里。这里不做任何取舍，怎么用由 {@link SandboxPixelLook} 决定。</p>
 *
 * <p>纯数据 + Gson，不引用任何客户端的渲染类，Test 也能直接构造。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class SandboxPaletteData {
    /** 调色板文件的资源位置。 */
    public static final ResourceLocation FILE = ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "palette/sandbox.json");

    /** 一套调色板，字段和 Ink Studio {@code PALETTES} 的条目一一对应。 */
    public record Palette(String name, boolean luma, float spread, int[] colors) {
        /** 第 {@code index} 号颜色，{@code 0xRRGGBB}。 */
        public int color(int index) {
            int i = Math.max(0, Math.min(colors.length - 1, index));
            return colors[i];
        }
    }

    private final List<Palette> palettes;
    private final float cutoff;
    private final float amount;
    private final String pattern;
    private final int[] bayer;

    private SandboxPaletteData(List<Palette> palettes, float cutoff, float amount, String pattern, int[] bayer) {
        this.palettes = List.copyOf(palettes);
        this.cutoff = cutoff;
        this.amount = amount;
        this.pattern = pattern;
        this.bayer = bayer;
    }

    /** 从资源包读一份（客户端资源重载时调）。 */
    public static SandboxPaletteData load(ResourceProvider provider) throws IOException {
        Resource resource = provider.getResourceOrThrow(FILE);
        try (Reader reader = resource.openAsReader()) {
            return parse(JsonParser.parseReader(reader).getAsJsonObject());
        }
    }

    static SandboxPaletteData parse(JsonObject root) throws IOException {
        JsonArray palettesJson = root.getAsJsonArray("palettes");
        if (palettesJson == null || palettesJson.isEmpty()) {
            throw new IOException("sandbox.json 里没有 palettes");
        }
        List<Palette> palettes = new ArrayList<>();
        for (JsonElement element : palettesJson) {
            JsonObject paletteJson = element.getAsJsonObject();
            String name = paletteJson.get("name").getAsString();
            boolean luma = paletteJson.has("luma") && paletteJson.get("luma").getAsBoolean();
            float spread = paletteJson.has("spread") ? paletteJson.get("spread").getAsFloat() : 0.3f;
            JsonArray colorsJson = paletteJson.getAsJsonArray("colors");
            if (colorsJson == null || colorsJson.isEmpty()) {
                throw new IOException("调色板 " + name + " 没有颜色");
            }
            int[] colors = new int[colorsJson.size()];
            for (int i = 0; i < colors.length; i++) {
                colors[i] = parseColor(colorsJson.get(i).getAsString());
            }
            palettes.add(new Palette(name, luma, spread, colors));
        }

        JsonObject tone = root.getAsJsonObject("tone");
        if (tone == null) {
            throw new IOException("sandbox.json 里没有 tone");
        }
        float cutoff = tone.has("cutoff") ? tone.get("cutoff").getAsFloat() : 0.18f;
        float amount = tone.has("amount") ? tone.get("amount").getAsFloat() : 0.62f;
        String pattern = tone.has("pattern") ? tone.get("pattern").getAsString() : "bayer";
        int[] bayer = new int[16];
        JsonArray bayerJson = tone.getAsJsonArray("bayer");
        if (bayerJson != null) {
            for (int i = 0; i < 16 && i < bayerJson.size(); i++) {
                bayer[i] = bayerJson.get(i).getAsInt();
            }
        } else {
            // PixelLook 的默认矩阵，文件缺字段时兜底
            int[] fallback = {0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5};
            System.arraycopy(fallback, 0, bayer, 0, 16);
        }
        return new SandboxPaletteData(palettes, cutoff, amount, pattern, bayer);
    }

    /** {@code #rrggbb} / {@code 0xrrggbb} / 十进制都认，统一成 {@code 0xRRGGBB}。 */
    static int parseColor(String text) throws IOException {
        String value = text.trim();
        try {
            if (value.startsWith("#")) {
                return Integer.parseInt(value.substring(1), 16) & 0xFFFFFF;
            }
            if (value.startsWith("0x") || value.startsWith("0X")) {
                return Integer.parseInt(value.substring(2), 16) & 0xFFFFFF;
            }
            return Integer.parseInt(value) & 0xFFFFFF;
        } catch (NumberFormatException e) {
            throw new IOException("颜色写法不认识：" + text, e);
        }
    }

    public List<Palette> palettes() {
        return palettes;
    }

    /** 按名字找一套，找不到返回 {@code null}。 */
    public Palette palette(String name) {
        for (Palette palette : palettes) {
            if (palette.name().equalsIgnoreCase(name)) {
                return palette;
            }
        }
        return null;
    }

    /** Ink Studio 的 tone cutoff（亮度低于它的直接压到最暗一档）。 */
    public float cutoff() {
        return cutoff;
    }

    /** Ink Studio 的 tone amount（bayer 抖动的强度，0 = 不抖，1 = 抖满）。 */
    public float amount() {
        return amount;
    }

    /** {@code bayer} 或 {@code blue-noise}。 */
    public String pattern() {
        return pattern;
    }

    /** 4x4 bayer 矩阵，行优先，{@code [y * 4 + x]}。 */
    public int[] bayer() {
        return bayer;
    }
}
