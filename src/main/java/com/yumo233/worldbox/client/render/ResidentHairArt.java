package com.yumo233.worldbox.client.render;

import com.yumo233.worldbox.sim.ResidentAppearance;
import com.yumo233.worldbox.sim.ResidentAppearance.HairStyle;

/** 头发蒙版与明暗，近景头模和远景纸片共用同一组像素。 */
final class ResidentHairArt {
    enum Plane { TOP, FRONT, RIGHT, LEFT, BACK }

    private ResidentHairArt() {}

    static int[] texture(HairStyle style) {
        int[] pixels = new int[64 * 64];
        paint(pixels, style, Plane.TOP, 8, 0);
        paint(pixels, style, Plane.RIGHT, 0, 8);
        paint(pixels, style, Plane.FRONT, 8, 8);
        paint(pixels, style, Plane.LEFT, 16, 8);
        paint(pixels, style, Plane.BACK, 24, 8);
        return pixels;
    }

    private static void paint(int[] pixels, HairStyle style, Plane plane, int u, int v) {
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                int brightness = brightness(style, plane, x, y);
                if (brightness != 0) pixels[(v + y) * 64 + u + x] = 0xff000000 | brightness * 0x010101;
            }
        }
    }

    static int color(ResidentAppearance appearance, Plane plane, int x, int y, int skin) {
        if (appearance == null) return skin;
        int brightness = brightness(appearance.hairStyle(), plane, x, y);
        if (brightness == 0) return skin;
        int tint = appearance.hairColor().rgb();
        int red = (tint >>> 16 & 255) * brightness / 255;
        int green = (tint >>> 8 & 255) * brightness / 255;
        int blue = (tint & 255) * brightness / 255;
        return 0xff000000 | red << 16 | green << 8 | blue;
    }

    private static int brightness(HairStyle style, Plane plane, int x, int y) {
        int depth = plane == Plane.RIGHT ? 7 - x : x;
        int rows = switch (plane) {
            case TOP -> 8;
            case FRONT -> switch (style) {
                case CROPPED -> x == 0 || x == 7 ? 0 : 1;
                case SWEPT -> x < 3 ? 2 : 1;
                case CURLY -> x == 1 || x == 6 ? 2 : 1;
                case LONG -> x == 0 || x == 7 ? 2 : 1;
            };
            case LEFT, RIGHT -> switch (style) {
                case CROPPED -> depth < 2 ? 1 : 3;
                case SWEPT -> depth < 2 ? 2 : 4;
                case CURLY -> depth < 2 ? 2 : 3 + (depth & 1);
                case LONG -> depth < 2 ? 2 : Math.min(7, 3 + depth);
            };
            case BACK -> switch (style) {
                case CROPPED -> 3;
                case SWEPT -> 4 + x / 4;
                case CURLY -> 4 + (x % 3 == 1 ? 1 : 0);
                case LONG -> x == 0 || x == 7 ? 6 : 8;
            };
        };
        if (y >= rows) return 0;
        return switch (style) {
            case CROPPED -> (x + 2 * y) % 4 == 0 ? 216 : 255;
            case SWEPT -> (x + y) % 4 == 0 ? 192 : 255;
            case CURLY -> (x / 2 + y / 2) % 2 == 0 ? 255 : 182;
            case LONG -> x % 3 == 0 ? 187 : 255;
        };
    }
}
