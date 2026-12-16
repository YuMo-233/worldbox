package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/**
 * G200-7 / G200-8：把 {@code /worldbox sim residents} 和 {@code /worldbox sim city list} 真的跑一遍，
 * 读它们吐出来的那一行，确认「人口之和 == 名册总人数」在 tick 前后都成立，不存在的城回中文拒绝。
 *
 * <p>命令输出统一以 {@code [g200]} 前缀抄进服务端日志，门禁日志里能直接抠出来贴进报告。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class ResidentCommandsGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");
    private static final Pattern RESIDENTS_TOTAL = Pattern.compile("居民(\\d+)人 · 城(\\d+)座");
    private static final Pattern RESIDENTS_MAX_ID = Pattern.compile("最大编号#(\\d+)");
    private static final Pattern CITY_POPULATION = Pattern.compile("人口(\\d+)");
    private static final Pattern CITY_RESIDENTS = Pattern.compile("人口(\\d+) · 居民(\\d+)人");
    private static final Pattern RESIDENT_LINE = Pattern.compile("#(\\d+) (\\S+) 生于第(\\d+)天");

    /** 自动开局至少有一座玩家城，读数不会空对空。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g200")
    public static void g200_resident_command_readings(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        SimControl sim = SimHost.control(server);
        check(sim != null, "沙盘模拟核心没起来，SimHost.get 返回 null");
        check(!sim.cities().isEmpty(), "自动开局应至少有一座城");

        FakeSource source = fakeSource(helper.getLevel(), server);

        // ---- G200-7 第一段：全局读数 + 城列表对账 ----
        String global = run(server, source, "worldbox sim residents");
        logLines("sim residents", global);
        Matcher total = RESIDENTS_TOTAL.matcher(global);
        check(total.find(), "`sim residents` 没打出「居民N人 · 城N座」：" + global);
        int totalResidents = Integer.parseInt(total.group(1));
        int cityCount = Integer.parseInt(total.group(2));
        check(cityCount == sim.cities().size(), "命令报的城数应等于模拟里的城数");
        check(totalResidents == sim.residentCount(), "命令报的总人数应等于 residentCount()");
        Matcher maxId = RESIDENTS_MAX_ID.matcher(global);
        check(maxId.find(), "`sim residents` 没打出最大编号：" + global);
        check(Integer.parseInt(maxId.group(1)) == sim.maxResidentId(), "命令报的最大编号应等于 maxResidentId()");

        int sumByCityList = 0;
        String cityList = run(server, source, "worldbox sim city list");
        logLines("sim city list", cityList);
        int lines = 0;
        for (String line : split(cityList)) {
            Matcher population = CITY_POPULATION.matcher(line);
            if (population.find()) {
                sumByCityList += Integer.parseInt(population.group(1));
                lines++;
            }
        }
        check(lines == sim.cities().size(), "`sim city list` 每座城一行，实际 " + lines + " 行");
        check(sumByCityList == totalResidents,
                "各城人口之和 " + sumByCityList + " 应等于居民总人数 " + totalResidents);

        // ---- 单城读数：前 10 个居民 ----
        int firstCityId = sim.cities().iterator().next().id;
        City firstCity = sim.city(firstCityId);
        String oneCity = run(server, source, "worldbox sim residents " + firstCityId);
        logLines("sim residents " + firstCityId, oneCity);
        Matcher cityHead = CITY_RESIDENTS.matcher(oneCity);
        check(cityHead.find(), "单城读数没打出「人口N · 居民N人」：" + oneCity);
        check(Integer.parseInt(cityHead.group(1)) == firstCity.population, "单城读数的入口 = city.population");
        check(Integer.parseInt(cityHead.group(2)) == sim.residentsOf(firstCityId).size(),
                "单城读数的居民数 = 该城名册长度");
        int residentLines = 0;
        for (String line : split(oneCity)) {
            Matcher resident = RESIDENT_LINE.matcher(line);
            if (resident.find()) {
                residentLines++;
                Resident actual = sim.residentsOf(firstCityId).get(residentLines - 1);
                check(Integer.parseInt(resident.group(1)) == actual.id, "第 " + residentLines + " 行编号应连续");
                check(resident.group(2).equals(actual.name), "第 " + residentLines + " 行名字应与名册一致");
                check(Long.parseLong(resident.group(3)) == actual.bornDay, "第 " + residentLines + " 行生日应与名册一致");
            }
        }
        check(residentLines == Math.min(10, sim.residentsOf(firstCityId).size()),
                "单城读数只打前 10 个居民，实际 " + residentLines);

        // ---- G200-7 第二段：tick 10 天后再对一次账 ----
        long dayBefore = sim.day();
        String tick = run(server, source, "worldbox sim tick 10");
        logLines("sim tick 10", tick);
        check(sim.day() == dayBefore + 10, "tick 10 后应正好过去 10 天");

        String globalAfter = run(server, source, "worldbox sim residents");
        logLines("sim residents (after tick 10)", globalAfter);
        Matcher totalAfter = RESIDENTS_TOTAL.matcher(globalAfter);
        check(totalAfter.find(), "tick 后 `sim residents` 读数缺失：" + globalAfter);
        int residentsAfter = Integer.parseInt(totalAfter.group(1));
        check(residentsAfter == sim.residentCount(), "tick 后总人数应等于 residentCount()");

        int sumAfter = 0;
        String cityListAfter = run(server, source, "worldbox sim city list");
        logLines("sim city list (after tick 10)", cityListAfter);
        for (String line : split(cityListAfter)) {
            Matcher population = CITY_POPULATION.matcher(line);
            if (population.find()) {
                sumAfter += Integer.parseInt(population.group(1));
            }
        }
        check(sumAfter == residentsAfter,
                "tick 10 天后各城人口之和 " + sumAfter + " 仍应等于居民总人数 " + residentsAfter);

        // ---- G200-8 不存在的城：一行中文拒绝，不抛异常 ----
        String missing = run(server, source, "worldbox sim residents 9999");
        logLines("sim residents 9999", missing);
        List<String> missingLines = split(missing);
        check(missingLines.size() == 1, "不存在的城应只回一行，实际 " + missingLines.size() + " 行：" + missing);
        check(missingLines.get(0).contains("没有城 #9999"), "拒绝文案不对：" + missing);
        check(missingLines.get(0).contains("/worldbox sim city list"), "拒绝文案应指路 sim city list：" + missing);

        LOGGER.info("[worldbox-gametest] PASS g200_resident_command_readings");
        helper.succeed();
    }

    // ------------------------------------------------------------ 小工具

    private static FakeSource fakeSource(ServerLevel level, MinecraftServer server) {
        Recorder recorder = new Recorder();
        ArmorStand stand = new ArmorStand(EntityType.ARMOR_STAND, level);
        stand.setPos(0.0d, 100.0d, 0.0d);
        CommandSourceStack stack = new CommandSourceStack(recorder, Vec3.ZERO, Vec2.ZERO, level,
                4, "g200", Component.literal("g200"), server, stand);
        return new FakeSource(stack, recorder);
    }

    private static String run(MinecraftServer server, FakeSource source, String command) {
        source.recorder.messages.clear();
        server.getCommands().performPrefixedCommand(source.stack, command);
        return String.join("\n", source.recorder.messages);
    }

    private static List<String> split(String text) {
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\n")) {
            if (!line.isBlank()) {
                lines.add(line);
            }
        }
        return lines;
    }

    private static void logLines(String what, String text) {
        for (String line : split(text)) {
            LOGGER.info("[g200] {}: {}", what, line);
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private record FakeSource(CommandSourceStack stack, Recorder recorder) {
    }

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
