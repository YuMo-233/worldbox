package com.yumo233.worldbox.gametest;

import io.netty.buffer.Unpooled;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.world.phys.Vec3;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.command.CommandHelp;
import com.yumo233.worldbox.gametest.GameTestSupport.FakeSource;
import com.yumo233.worldbox.net.HelpPayload;

import static com.yumo233.worldbox.gametest.GameTestSupport.check;
import static com.yumo233.worldbox.gametest.GameTestSupport.fakeSource;
import static com.yumo233.worldbox.gametest.GameTestSupport.logLines;
import static com.yumo233.worldbox.gametest.GameTestSupport.run;

/**
 * Item 651：{@code /worldbox help} 的完整正文能不能一条不少地走到客户端。
 *
 * <p>原问题：帮助走回执通道，39 行被截成最后 3 行、6.8 秒后淡掉，玩家读不完（判据不动）。
 * 修法换通道：服务端把整段正文塞进 {@link HelpPayload} 一次发过去，客户端开常驻面板（Esc 关闭）。
 * 这里钉的是服务端这条链：完整正文过网络码元后仍是完整正文，首尾行一个不少；
 * 通道没协商上的环境（GameTest 假玩家没有网络通道）则退回逐行回执，输出仍是全量文本。</p>
 *
 * <p>面板本体的滚动几何在单测 {@code HelpPanelLayoutTest} 里钉（面板要 {@code net.minecraft}，
 * 单测源集跑不了，按 build.gradle 注释落在这条 GameTest 之外）。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class HelpPanelGameTest {

    @GameTest(template = "empty", timeoutTicks = 200, batch = "item651")
    public void help_payload_round_trip_keeps_full_text(GameTestHelper helper) {
        String fullText = CommandHelp.text();
        HelpPayload payload = new HelpPayload(fullText);

        // 走真服务端的类路径，用真码元编/解一遍：正文超过网络上限时写端会截断，
        // 解码端再和原文比就对不上，所以「往返相等」本身就证明了整段正文能装进一条包。
        RegistryFriendlyByteBuf buf = new RegistryFriendlyByteBuf(Unpooled.buffer(), helper.getLevel().registryAccess());
        HelpPayload.STREAM_CODEC.encode(buf, payload);
        HelpPayload decoded = HelpPayload.STREAM_CODEC.decode(buf);

        check(decoded.text().equals(fullText),
                "帮助正文过网络后变了：原文 " + fullText.length() + " 字，解出来 " + decoded.text().length() + " 字");
        check(decoded.text().equals(CommandHelp.text()), "两次取到的帮助正文不一致");

        // 首尾行都还在，才是「读得完」而不是「看着像装了」，抄进日志留证据。
        String first = CommandHelp.LINES.get(0);
        String last = CommandHelp.LINES.get(CommandHelp.LINES.size() - 1);
        check(decoded.text().startsWith(first), "第一行丢了：" + first);
        check(decoded.text().endsWith(last), "最后一行丢了：" + last);

        logLines("[g211] help_payload_round_trip", String.join(" / ",
                "帮助行数=" + CommandHelp.LINES.size(),
                "字节=" + fullText.length(),
                "第一行=" + first,
                "最后一行=" + last));
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, batch = "item651")
    public void help_command_prints_full_text_without_channel(GameTestHelper helper) {
        // 假玩家没有协商过的网络通道（hasChannel 为 false），help 必须退回逐行 sendSuccess，
        // 一条都不能少 —— 这也是没开面板的玩家（老客户端 / 测试环境）能拿到的最终兜底。
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        FakeSource source = fakeSource(level, server, new Vec3(0, 1, 0));

        String output = run(server, source, "worldbox help");
        check(output.equals(CommandHelp.text()),
                "无通道回执路径少行了：输出 " + output.length() + " 字，原文 " + CommandHelp.text().length() + " 字");

        check(output.startsWith(CommandHelp.LINES.get(0)), "回执路径丢了第一行");
        check(output.endsWith(CommandHelp.LINES.get(CommandHelp.LINES.size() - 1)), "回执路径丢了最后一行");
        logLines("[g211] help_command_fallback", String.join(" / ",
                "行数=" + CommandHelp.LINES.size(),
                "第一行=" + CommandHelp.LINES.get(0),
                "最后一行=" + CommandHelp.LINES.get(CommandHelp.LINES.size() - 1)));
        helper.succeed();
    }
}
