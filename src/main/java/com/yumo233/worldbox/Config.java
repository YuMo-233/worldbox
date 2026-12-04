package com.yumo233.worldbox;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.neoforge.common.ModConfigSpec;

// An example config class. This is not required, but it's a good idea to have one to keep your config organized.
// Demonstrates how to use Neo's config APIs
public class Config {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    public static final ModConfigSpec.BooleanValue LOG_DIRT_BLOCK = BUILDER
            .comment("Whether to log the dirt block on common setup")
            .define("logDirtBlock", true);

    public static final ModConfigSpec.IntValue MAGIC_NUMBER = BUILDER
            .comment("A magic number")
            .defineInRange("magicNumber", 42, 0, Integer.MAX_VALUE);

    public static final ModConfigSpec.ConfigValue<String> MAGIC_NUMBER_INTRODUCTION = BUILDER
            .comment("What you want the introduction message to be for the magic number")
            .define("magicNumberIntroduction", "The magic number is... ");

    // a list of strings that are treated as resource locations for items
    public static final ModConfigSpec.ConfigValue<List<? extends String>> ITEM_STRINGS = BUILDER
            .comment("A list of items to log on common setup.")
            .defineListAllowEmpty("items", List.of("minecraft:iron_ingot"), () -> "", Config::validateItemName);

        // ---- 沙盘（WorldBox M1）----
    // 沙盘边长：只在世界创建时读一次，改这个数字不会重生成已有世界的棋盘。
    public static final ModConfigSpec.IntValue SANDBOX_SIZE = BUILDER
            .comment("沙盘边长（方块），默认 1024 -> 1024x1024 的棋盘。范围 128 ~ 2048。",
                    "Sandbox side length in blocks (default 1024 -> a 1024x1024 board). Range 128 ~ 2048.",
                    "只在新建世界时生效，改大小不会重生成已有世界。",
                    "Only applied when a world is created; changing it does not regenerate existing worlds.")
            .defineInRange("sandbox.size", 1024, 128, 2048);

    static final ModConfigSpec SPEC = BUILDER.build();

    // ---- 客户端（只管画面，服务端不读）----
    private static final ModConfigSpec.Builder CLIENT_BUILDER = new ModConfigSpec.Builder();

    // 沙盘远景层的像素缩放：艺术分辨率 = 窗口分辨率 / N。N 越大像素格越粗。
    public static final ModConfigSpec.IntValue SANDBOX_PIXEL_SCALE = CLIENT_BUILDER
            .comment("沙盘远景层的像素风缩放系数：艺术分辨率 = 窗口分辨率 / N，放大用最近邻。",
                    "Sandbox far-layer pixel look: art resolution = window resolution / N, upscaled with nearest-neighbour.",
                    "N 越大像素格越粗。范围 2 ~ 6，默认 3。",
                    "Range 2 ~ 6, default 3. Larger N = chunkier pixels.")
            .defineInRange("client.sandboxPixelScale", 3, 2, 6);

    static final ModConfigSpec CLIENT_SPEC = CLIENT_BUILDER.build();

    private static boolean validateItemName(final Object obj) {
        return obj instanceof String itemName && BuiltInRegistries.ITEM.containsKey(ResourceLocation.parse(itemName));
    }
}
