package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

/**
 * GameTest 里跑命令的小工具：套一个不在玩家列表里的 {@link CommandSourceStack}，
 * 把命令输出和失败都收成字符串，再按 {@code [g211]} 前缀写进服务端日志。
 *
 * <p>命令输出本身就是门禁的读数入口（{@code /worldbox residents list}、{@code /data get entity}），
 * 所以这里跑的是跟玩家完全同一条命令、同一套权限，读出来的就是门禁要贴的那行。</p>
 */
public final class GameTestSupport {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    private GameTestSupport() {}

    /** 一个能跑命令、又能收输出的假命令源。 */
    public record FakeSource(CommandSourceStack stack, Recorder recorder) {
    }

    /** 命令输出收集器（实现 {@link CommandSource}，只收不发）。 */
    public static final class Recorder implements CommandSource {
        private final List<String> messages = new ArrayList<>();

        /** 只读视图：给别的测试类读回执，字段本身保持 private。 */
        public List<String> messages() {
            return messages;
        }

        @Override
        public void sendSystemMessage(Component component) {
            messages.add(component.getString());
        }

        @Override
        public boolean acceptsSuccess() {
            return true;
        }

        @Override
        public boolean acceptsFailure() {
            return true;
        }

        @Override
        public boolean shouldInformAdmins() {
            return false;
        }
    }

    /** 造一个空的、权限 4 的假命令源。位置要传成测试现场坐标：{@code @e[...]} 选择器是按命令源位置取最近的。 */
    public static FakeSource fakeSource(ServerLevel level, MinecraftServer server, Vec3 pos) {
        Recorder recorder = new Recorder();
        ArmorStand stand = new ArmorStand(EntityType.ARMOR_STAND, level);
        stand.setPos(pos.x, pos.y + 200.0d, pos.z);
        CommandSourceStack stack = new CommandSourceStack(recorder, pos, Vec2.ZERO, level,
                4, "g211", Component.literal("g211"), server, stand);
        return new FakeSource(stack, recorder);
    }

    /** 跑一条命令，返回它输出的文本（空行删掉）。 */
    public static String run(MinecraftServer server, FakeSource source, String command) {
        source.recorder.messages.clear();
        server.getCommands().performPrefixedCommand(source.stack, command);
        return String.join("\n", source.recorder.messages);
    }

    /** 按延迟执行的断言：失败走 {@link GameTestHelper#fail(String)}，别让异常跑出测试线程。 */
    public static void assertAfterDelay(GameTestHelper helper, int ticks, String what, Runnable assertion) {
        helper.runAfterDelay(ticks, () -> {
            try {
                assertion.run();
                helper.succeed();
            } catch (AssertionError error) {
                helper.fail(what + "：" + error.getMessage());
            }
        });
    }

    public static List<String> split(String text) {
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\n")) {
            if (!line.isBlank()) {
                lines.add(line);
            }
        }
        return lines;
    }

    /** 门禁读数一律以 {@code [g211]} 前缀抄进日志，报告里直接抠。 */
    public static void logLine(String what, String line) {
        LOGGER.info("[g211] {}: {}", what, line);
    }

    public static void logLines(String what, String text) {
        for (String line : split(text)) {
            logLine(what, line);
        }
    }

    /** 断言；不成立就抛，让测试红在消息上。 */
    public static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
