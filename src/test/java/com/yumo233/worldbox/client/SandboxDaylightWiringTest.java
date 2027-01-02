package com.yumo233.worldbox.client;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

/** 检查实际配置、客户端太阳角度及按键接线，测试进程无需加载 Minecraft 或 NeoForge。 */
class SandboxDaylightWiringTest {
    private static final Path JAVA = Path.of("src/main/java/com/yumo233/worldbox");
    private static final Path RESOURCES = Path.of("src/main/resources");

    @Test
    void defaultsToNoonInTheClientConfig() throws IOException {
        String config = Files.readString(JAVA.resolve("Config.java"));
        assertTrue(config.contains("SANDBOX_DAYLIGHT_CYCLE = CLIENT_BUILDER"));
        assertTrue(config.contains(".define(\"client.sandboxDaylightCycle\", false)"));
        assertTrue(config.contains("CLIENT_SPEC = CLIENT_BUILDER.build()"));
        String mod = Files.readString(JAVA.resolve("WorldBoxMod.java"));
        assertTrue(mod.contains("registerConfig(ModConfig.Type.CLIENT, Config.CLIENT_SPEC)"));
    }

    @Test
    void readsTheCurrentClockOnEveryCallOutsideFixedDaylight() throws IOException {
        String hook = Files.readString(JAVA.resolve("mixin/ClientLevelMixin.java"));
        assertTrue(hook.contains("@Mixin(ClientLevel.class)"));
        assertTrue(hook.replaceAll("\\s+", "").contains("""
                public float getTimeOfDay(float partialTick) {
                    if (SandboxDimension.isSandbox(this) && !Config.SANDBOX_DAYLIGHT_CYCLE.get()) {
                        return dimensionType().timeOfDay(6000L);
                    }
                    return super.getTimeOfDay(partialTick);
                }
                """.replaceAll("\\s+", "")), "只在当前维度是沙盘且开关关闭时固定正午，其余每次交给原版时钟");
        String dimension = Files.readString(JAVA.resolve("sandbox/SandboxDimension.java"));
        assertTrue(dimension.contains("KEY.equals(lvl.dimension())"), "每次读取当前 Level 的维度键");
    }

    @Test
    void hooksOnlyTheClientAndKeepsTheSandboxDimensionClockFree() throws IOException {
        String metadata = Files.readString(Path.of("src/main/templates/META-INF/neoforge.mods.toml"));
        assertTrue(metadata.contains("config=\"${mod_id}.mixins.json\""));
        JsonObject mixins = JsonParser.parseString(Files.readString(RESOURCES.resolve("worldbox.mixins.json")))
                .getAsJsonObject();
        assertTrue(mixins.getAsJsonArray("client").asList().stream()
                .anyMatch(name -> name.getAsString().equals("ClientLevelMixin")));
        assertFalse(mixins.getAsJsonArray("mixins").asList().stream()
                .anyMatch(name -> name.getAsString().equals("ClientLevelMixin")));

        JsonObject type = JsonParser.parseString(Files.readString(
                RESOURCES.resolve("data/worldbox/dimension_type/sandbox.json"))).getAsJsonObject();
        assertFalse(type.has("fixed_time"), "沙盘维度自身不能锁时，否则客户端切回循环也无法恢复");
    }

    @Test
    void ordinaryPlayersToggleAndSaveOnlyTheirLocalPreference() throws IOException {
        String input = Files.readString(JAVA.resolve("client/ui/SandboxInputHandler.java"));
        assertTrue(input.contains("GodPanel.tap(guiX, guiY)"));

        String panel = Files.readString(JAVA.resolve("client/ui/GodPanel.java"));
        assertTrue(panel.contains("cacheBoxes(full, godActions);"));
        assertTrue(panel.contains("String id = SetupHitTest.hit(BOXES, AuiHud.toLayout(guiX), AuiHud.toLayout(guiY));"),
                "点击应先把 GUI 坐标换算成面板布局坐标，再查命中框");
        assertTrue(panel.contains("activate(id);"));
        int settingsStart = panel.indexOf("if (!godActions || tray == Tray.SETTINGS)");
        int toolsStart = panel.indexOf("if (godActions && full && !collapsed)", settingsStart);
        assertTrue(settingsStart >= 0 && toolsStart > settingsStart, "找不到独立于上帝工具的显示设置命中分支");
        String settings = panel.substring(settingsStart, toolsStart);
        assertTrue(settings.contains("\"god-toggle-cycle\""), "显示设置应向没有上帝权限的玩家开放");
        assertTrue(panel.replaceAll("\\s+", "").contains("""
                case "god-toggle-cycle" -> {
                    Config.SANDBOX_DAYLIGHT_CYCLE.set(!Config.SANDBOX_DAYLIGHT_CYCLE.get());
                    Config.SANDBOX_DAYLIGHT_CYCLE.save();
                    return;
                }
                """.replaceAll("\\s+", "")), "昼夜按钮就地切换并保存本机偏好，不发送服务端动作");
    }

    @Test
    void serverSpeedAndTimeJumpKeepTheirPermissionChecks() throws IOException {
        String commands = Files.readString(JAVA.resolve("command/WorldBoxCommands.java"));
        assertTrue(commands.contains("gated(\"speed\")"));
        assertTrue(commands.contains("gated(\"time\")"));
        String code = commands.replaceAll("\\s+", "");
        String guard = "{if(!HostCheck.requireHost(source)||!requireRoundMutation(source)){return0;}";
        assertTrue(code.contains("intsimSpeed(CommandSourceStacksource,intspeed)" + guard));
        assertTrue(code.contains("inttimeJump(CommandSourceStacksource,Stringraw)" + guard));
    }
}
