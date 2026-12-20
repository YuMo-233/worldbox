package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.mojang.authlib.GameProfile;

import io.netty.channel.embedded.EmbeddedChannel;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.OnboardHintService;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/**
 * Item 486：开局首次进世界主动广播一次操作引导（含 J 开局设置 / G 切城 / B 外交 等按键），
 * 广播后记标记，玩家再进世界不再重复。
 *
 * <p>用例走真实的进世界路径（{@code worldbox game start} -> {@code sendToOverview} ->
 * {@code enterOverview}），再从假连接的 EmbeddedChannel 里读客户端收到的系统消息，
 * 断言：第一次进世界恰好收到 1 条含 J 的引导，再次触发不再发。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class OnboardHintGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    /** 用例独占一个 batch：它会重建沙盘、换模拟核心，跟别的用例同批并行会互相踩。 */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "item486onboard")
    public static void first_entry_sends_hint_once_and_never_again(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);

        // 真 ServerPlayer + 内存连接：进世界发出的系统消息会落到这条 EmbeddedChannel 上。
        CapturedPlayer cap = detachedPlayer(server, sandbox, "item486-onboard-a");
        GameService.setParticipantsForTesting(server, List.of(cap.player()));

        String out = run(server, fakeSource(server, sandbox, 4, false), "worldbox game start");
        check(out.contains("进入选点阶段"), "game start 应回选点阶段提示，实际：" + out);

        // 第一次进世界：恰好一条含 J 的引导。
        List<String> first = drainSystemChat(cap.channel());
        long firstJ = first.stream().filter(t -> t.contains("J")).count();
        check(firstJ == 1, "首次进世界应恰好收到 1 条含 J 的引导，实际 " + firstJ + " 条：" + first);

        // 再触发一次进世界：已记过标记，不该再发。
        check(!OnboardHintService.hintOnce(cap.player()), "已收过引导的玩家不该再广播");
        List<String> second = drainSystemChat(cap.channel());
        check(second.isEmpty(), "第二次进世界不该再发引导，实际发：" + second);

        cleanup(server, false);
        pass("first_entry_sends_hint_once_and_never_again");
        helper.succeed();
    }

    // ------------------------------------------------------------ 工具

    private static SimControl freshGame(MinecraftServer server) {
        GameService.resetForTesting(server);
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimHost.startEmpty(server);
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.clearAll(server);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        return SimHost.control(server);
    }

    private static void cleanup(MinecraftServer server, boolean rebuiltTerrain) {
        CityBuilder.clearAll(server);
        if (rebuiltTerrain) {
            SandboxLevels.rebuild(server, server.getWorldData().worldGenOptions().seed());
        }
        GameService.resetForTesting(server);
        GameService.resetClockForTesting();
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimHost.control(server);
    }

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel sandbox = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (sandbox == null) {
            throw new AssertionError("沙盘维度 " + SandboxDimension.ID + " 没注册出来");
        }
        return sandbox;
    }

    /** 玩家 + 他能收到包的内存通道。 */
    private record CapturedPlayer(ServerPlayer player, EmbeddedChannel channel) {}

    /**
     * 造一个「脱离玩家列表」的真 ServerPlayer，同时把连接的 EmbeddedChannel 交给调用方读回执。
     *
     * <p>不能走 {@code helper.makeMockServerPlayerInLevel()}：它进 placeNewPlayer 会触发
     * PlayerLoggedInEvent，dev 环境里的 yumoai 会借这个事件推自定义 payload，伪造连接的协议协商
     * 没做过，NeoForge 直接抛异常。这里只建对象、挂 listener。</p>
     */
    private static CapturedPlayer detachedPlayer(MinecraftServer server, ServerLevel level, String name) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = new ServerPlayer(server, level, profile, cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        EmbeddedChannel channel = new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(server, connection, player, cookie);
        return new CapturedPlayer(player, channel);
    }

    /** 把客户端收到的系统消息文本收回来（其他包忽略）。 */
    private static List<String> drainSystemChat(EmbeddedChannel channel) {
        List<String> texts = new ArrayList<>();
        Object message;
        while ((message = channel.readOutbound()) != null) {
            if (message instanceof ClientboundSystemChatPacket packet) {
                texts.add(packet.content().getString());
            }
        }
        return texts;
    }

    private static FakeSource fakeSource(MinecraftServer server, ServerLevel level,
                                          int permission, boolean godTag) {
        Recorder recorder = new Recorder();
        ArmorStand stand = new ArmorStand(EntityType.ARMOR_STAND, level);
        stand.setPos(0.0, 100.0, 0.0);
        if (godTag) {
            stand.addTag("god");
        }
        CommandSourceStack stack = new CommandSourceStack(recorder, Vec3.ZERO, Vec2.ZERO, level, permission,
                "gametest", Component.literal("gametest"), server, stand);
        return new FakeSource(stack, recorder);
    }

    private static String run(MinecraftServer server, FakeSource source, String command) {
        source.recorder.messages.clear();
        server.getCommands().performPrefixedCommand(source.stack, command);
        return String.join("\n", source.recorder.messages);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void pass(String name) {
        LOGGER.info("[worldbox-gametest] PASS {}", name);
    }

    private record FakeSource(CommandSourceStack stack, Recorder recorder) {}

    private static final class Recorder implements CommandSource {
        private final List<String> messages = new ArrayList<>();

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
}
