package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.HumanResident;
import com.yumo233.worldbox.entity.SkeletonResident;
import com.yumo233.worldbox.entity.ZombieResident;
import com.yumo233.worldbox.sim.ResidentDuty;

/**
 * 居民名牌（G333-G340 的 G337）：服务端实体上的真读数。
 *
 * <p>三条断言都按门禁口径走玩家也会用的命令入口（{@code /summon} + {@code /data get entity}），
 * 再加上直接读实体对象：{@code shouldShowName()} / {@code isCustomNameVisible()} / {@code getName()}。
 * 只写单测是查不到这两条的 —— 现有 {@code src/test} 的类路径不带 Minecraft，所以实体行为都在
 * GameTest 里验。</p>
 *
 * <p>命令输出统一以 {@code [g333]} 前缀抄进服务端日志，门禁日志里能直接抠出来贴进报告。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class ResidentNameplateGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    /** 三个种族的确定性中文名（{@code ResidentNames.name(20261206L, 7, 11001..11003)}）。 */
    private static final String NAME_HUMAN = "粟桂玲";
    private static final String NAME_ZOMBIE = "秦杰";
    private static final String NAME_SKELETON = "华梦晨";

    /** 三个普通居民：CITIZEN，即使带名字也不该挂名牌。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g333")
    public static void g333_citizens_never_show_nameplate(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = helper.absolutePos(new BlockPos(0, 1, 0));

        FakeSource source = fakeSource(level, server);

        List<AbstractResident> residents = new ArrayList<>();
        residents.add(summon(level, server, source, base, 0.5d, "human", 11001, ResidentDuty.CITIZEN, NAME_HUMAN));
        residents.add(summon(level, server, source, base, 3.5d, "zombie", 11002, ResidentDuty.CITIZEN, NAME_ZOMBIE));
        residents.add(summon(level, server, source, base, 6.5d, "skeleton", 11003, ResidentDuty.CITIZEN, NAME_SKELETON));

        for (AbstractResident resident : residents) {
            UUID uuid = resident.getUUID();
            logLine("entity", resident.describe() + " uuid=" + uuid);

            check(!resident.shouldShowName(),
                    "CITIZEN 不该挂名牌：" + resident.describe());
            check(!resident.isCustomNameVisible(),
                    "CITIZEN 不该让原版自定义名可见（否则退化成原版名牌路径）：" + resident.describe());
            // 名字字段本身照常存在，不挂名牌不等于没名字
            check(NAME_HUMAN.equals(resident.getName().getString())
                            || NAME_ZOMBIE.equals(resident.getName().getString())
                            || NAME_SKELETON.equals(resident.getName().getString()),
                    "CITIZEN 带名时 getName() 应是该名字：" + resident.describe()
                            + " 实际 " + resident.getName().getString());

            check(resident.getCustomName() == null,
                    "不许走 setCustomName（显示名会被玩家改、污染存档）：" + resident.describe());
            String dutyData = dataGet(server, source, uuid, "duty", "data get duty");
            logLine("citizen display name", resident.getName().getString()
                    + " (shouldShowName=false)");
            check(dutyData.contains("CITIZEN"), "duty 应为 CITIZEN：" + dutyData);
            String nameData = dataGet(server, source, uuid, "residentName", "data get residentName");
            check(nameData.contains("\"" + resident.getName().getString() + "\""),
                    "residentName 该是 " + resident.getName().getString() + "：" + nameData);
            check(!nameData.contains("entity.worldbox."), "NBT 里不该出现裸翻译键：" + nameData);
        }

        for (AbstractResident resident : residents) {
            resident.discard();
        }
        LOGGER.info("[worldbox-gametest] PASS g333_citizens_never_show_nameplate");
        helper.succeed();
    }

    /** 国王 / 首领挂名牌，内容是确定性中文名；改名后字段与 getName() 同步。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g333")
    public static void g333_king_shows_generated_name(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = helper.absolutePos(new BlockPos(0, 1, 0));

        FakeSource source = fakeSource(level, server);

        AbstractResident king = summon(level, server, source, base, 0.5d, "human", 11001,
                ResidentDuty.KING, NAME_HUMAN);
        AbstractResident leader = summon(level, server, source, base, 4.5d, "skeleton", 11003,
                ResidentDuty.LEADER, NAME_SKELETON);

        check(king.shouldShowName(), "KING 该挂名牌：" + king.describe());
        check(!king.isCustomNameVisible(),
                "KING 不靠 setCustomNameVisible，是渲染器层判定挂的：" + king.describe());
        check(NAME_HUMAN.equals(king.getName().getString()),
                "KING 名牌内容应是确定性中文名，实际 " + king.getName().getString());
        check(leader.shouldShowName(), "LEADER 该挂名牌：" + leader.describe());
        check(NAME_SKELETON.equals(leader.getName().getString()),
                "LEADER 名牌内容应是确定性中文名，实际 " + leader.getName().getString());
        logLine("leader display name", leader.getName().getString()
                + " (shouldShowName=" + leader.shouldShowName() + ")");
        check(!king.getName().getString().contains("entity.worldbox."),
                "KING 名牌上不能再出现裸翻译键：" + king.getName().getString());
        logLine("king display name", king.getName().getString()
                + " (shouldShowName=" + king.shouldShowName()
                + ", isCustomNameVisible=" + king.isCustomNameVisible() + ")");

        // /data get entity：居民名是同步字段，能直接读出来
        UUID kingUuid = king.getUUID();
        check(king.getCustomName() == null, "KING 也不许走 setCustomName：" + king.describe());
        String dutyData = dataGet(server, source, kingUuid, "duty", "data get duty");
        check(dutyData.contains("KING"), "duty 应为 KING：" + dutyData);
        String nameData = dataGet(server, source, kingUuid, "residentName", "data get residentName");
        check(nameData.contains("\"" + NAME_HUMAN + "\""),
                "residentName 该是 " + NAME_HUMAN + "：" + nameData);

        // 改名：同步字段与 getName() 必须同时跟新
        king.setResidentName(NAME_ZOMBIE);
        check(NAME_ZOMBIE.equals(king.getResidentName()), "setResidentName 后字段要跟上");
        check(NAME_ZOMBIE.equals(king.getName().getString()),
                "改名后 getName() 必须用新名字，实际 " + king.getName().getString());
        String afterChange = dataGet(server, source, kingUuid, "residentName", "data get residentName (after change)");
        check(afterChange.contains("\"" + NAME_ZOMBIE + "\""),
                "改名后 NBT 读数要同步：" + afterChange);

        king.discard();
        leader.discard();
        LOGGER.info("[worldbox-gametest] PASS g333_king_shows_generated_name");
        helper.succeed();
    }

    // ------------------------------------------------------------ 小工具

    /** 走 {@code /summon} 造一个居民，返回找到的实体对象。 */
    private static AbstractResident summon(ServerLevel level, MinecraftServer server, FakeSource source,
                                           BlockPos base, double x, String race,
                                           int residentId, ResidentDuty duty, String residentName) {
        double posX = base.getX() + x;
        double posY = base.getY() + 0.5d;
        double posZ = base.getZ() + 0.5d;
        String summonCommand = String.format(Locale.ROOT,
                "summon worldbox:%s_resident %.2f %.2f %.2f "
                        + "{residentId:%d,cityId:7,duty:\"%s\",raceKey:\"%s\",residentName:\"%s\"}",
                race, posX, posY, posZ, residentId, duty.name(), race, residentName);
        String summonOutput = run(server, source, summonCommand);
        logLines("summon", summonOutput);
        check(summonOutput.contains("Summoned new"), "summon 没成功：" + summonOutput);

        Class<? extends AbstractResident> type = switch (race) {
            case "human" -> HumanResident.class;
            case "zombie" -> ZombieResident.class;
            default -> SkeletonResident.class;
        };
        AABB box = new AABB(posX - 2.0d, posY - 16.0d, posZ - 2.0d, posX + 2.0d, posY + 16.0d, posZ + 2.0d);
        @SuppressWarnings({"unchecked", "rawtypes"})
        List<AbstractResident> found = new ArrayList<>(level.getEntitiesOfClass(type, box));
        check(found.size() == 1, "世界里应有 1 只 " + race + " 居民，实际 " + found.size());
        return found.get(0);
    }

    private static FakeSource fakeSource(ServerLevel level, MinecraftServer server) {
        Recorder recorder = new Recorder();
        ArmorStand stand = new ArmorStand(EntityType.ARMOR_STAND, level);
        stand.setPos(0.0d, 100.0d, 0.0d);
        CommandSourceStack stack = new CommandSourceStack(recorder, Vec3.ZERO, Vec2.ZERO, level,
                4, "g333", Component.literal("g333"), server, stand);
        return new FakeSource(stack, recorder);
    }

    private static String run(MinecraftServer server, FakeSource source, String command) {
        source.recorder.messages.clear();
        server.getCommands().performPrefixedCommand(source.stack, command);
        return String.join("\n", source.recorder.messages);
    }

    /** {@code /data get entity <uuid> <path>} 的单值读数（一次只给一个路径，多路径会被当成 scale）。 */
    private static String dataGet(MinecraftServer server, FakeSource source, UUID uuid, String path, String what) {
        String out = run(server, source, "data get entity " + uuid + " " + path);
        logLines(what, out);
        return out;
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

    private static void logLine(String what, String line) {
        LOGGER.info("[g333] {}: {}", what, line);
    }

    private static void logLines(String what, String text) {
        for (String line : split(text)) {
            logLine(what, line);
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
