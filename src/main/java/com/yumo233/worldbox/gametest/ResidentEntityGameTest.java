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
import net.minecraft.core.registries.BuiltInRegistries;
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
import com.yumo233.worldbox.entity.ZombieResident;
import com.yumo233.worldbox.sim.ResidentDuty;

/**
 * G211-2：{@code summon worldbox:zombie_resident} 之后它是一个<b>真实体</b>，不是渲染层假人。
 *
 * <p>判据全部走玩家也会用的那两条路：召唤指令 + {@code /data get entity}，再加
 * {@code /worldbox residents list} 的名册对账；不直接读 Java 字段冒充读数。字段值另外用
 * getter 复核一遍，保证「NBT 里有」和「实体真的认这个值」是同一件事。</p>
 *
 * <p>命令输出统一以 {@code [g211]} 前缀抄进服务端日志，门禁日志里能直接抠出来贴进报告。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class ResidentEntityGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");
    private static final int RESIDENT_ID = 4242;
    private static final int CITY_ID = 7;

    /** 僵尸居民带完整自定义字段召唤，逐项核对血量 / 字段 / 名册。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g211")
    public static void g211_zombie_resident_is_real_entity(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos base = helper.absolutePos(new BlockPos(0, 1, 0));
        double x = base.getX() + 0.5d;
        double y = base.getY() + 0.5d;
        double z = base.getZ() + 0.5d;

        FakeSource source = fakeSource(level, server);

        // ---- 1) 召唤：走 /summon，跟门禁 CHECK 命令同一入口 ----
        String summonCommand = String.format(Locale.ROOT,
                "summon worldbox:zombie_resident %.2f %.2f %.2f "
                        + "{residentId:%d,cityId:%d,duty:\"SOLDIER\",raceKey:\"zombie\"}",
                x, y, z, RESIDENT_ID, CITY_ID);
        String summonOutput = run(server, source, summonCommand);
        logLines("summon", summonOutput);
        check(summonOutput.contains("Summoned new"), "summon 没成功：" + summonOutput);

        // ---- 2) 实体真的在世界里（不是只有一条召唤消息）----
        AABB box = new AABB(x - 4.0d, y - 16.0d, z - 4.0d, x + 4.0d, y + 16.0d, z + 4.0d);
        List<ZombieResident> found = level.getEntitiesOfClass(ZombieResident.class, box);
        check(found.size() == 1, "世界里应有 1 只 ZombieResident，实际 " + found.size());
        ZombieResident resident = found.get(0);
        UUID uuid = resident.getUUID();
        logLine("spawned", "uuid=" + uuid + " pos=" + resident.position());

        // ---- 3) 注册 id / 血量 / 四个自定义字段（getter 复核）----
        check("worldbox:zombie_resident".equals(String.valueOf(BuiltInRegistries.ENTITY_TYPE.getKey(resident.getType()))),
                "实体类型应是 worldbox:zombie_resident，实际 "
                        + BuiltInRegistries.ENTITY_TYPE.getKey(resident.getType()));
        check(resident.getHealth() == 20.0F, "召唤后血量应满 20.0，实际 " + resident.getHealth());
        check(resident.getMaxHealth() == 20.0F, "最大血量应 20.0，实际 " + resident.getMaxHealth());
        check(resident.getResidentId() == RESIDENT_ID, "residentId 应为 " + RESIDENT_ID + "，实际 " + resident.getResidentId());
        check(resident.getCityId() == CITY_ID, "cityId 应为 " + CITY_ID + "，实际 " + resident.getCityId());
        check(resident.getDuty() == ResidentDuty.SOLDIER, "duty 应为 SOLDIER，实际 " + resident.getDuty());
        check("zombie".equals(resident.getRaceKey()), "raceKey 应为 zombie，实际 " + resident.getRaceKey());
        check(resident.isPersistenceRequired(), "居民应设置 persistenceRequired（不被原版 despawn）");

        // ---- 4) /data get entity 读数：门禁 G211-2 真正看的输出 ----
        String data = run(server, source, "data get entity " + uuid);
        logLines("data get entity", data);
        check(data.contains("Health: 20.0f"), "/data get 缺 Health: 20.0f：" + data);
        // 1.21.1 的 pretty-print 把属性表写成小写 attributes: [{id: "minecraft:generic.max_health", base: 20.0d}]，
        // 与 G211-2 草稿里沿用的 Name/Base 大写写法不同；两边都认，读数以本条实际输出为准。
        String lower = data.toLowerCase(Locale.ROOT);
        check(lower.contains("generic.max_health"), "/data get 的属性表里没有 max_health：" + data);
        check(lower.contains("base: 20.0"), "/data get 的 max_health 基准不是 20.0：" + data);
        check(data.contains("residentId: " + RESIDENT_ID), "/data get 缺 residentId：" + data);
        check(data.contains("cityId: " + CITY_ID), "/data get 缺 cityId：" + data);
        check(data.contains("duty: \"SOLDIER\""), "/data get 缺 duty：" + data);
        check(data.contains("raceKey: \"zombie\""), "/data get 缺 raceKey：" + data);

        // ---- 5) /worldbox residents list：同一 residentId 能查到 ----
        String list = run(server, source, "worldbox residents list");
        logLines("worldbox residents list", list);
        check(list.contains("#" + RESIDENT_ID), "residents list 里没有 #" + RESIDENT_ID + "：" + list);

        // ---- 6) 走命令再读一次字段（模拟存档后的读档路径，证明不是只在内存里对）----
        String queriedId = run(server, source, "data get entity " + uuid + " residentId");
        logLines("data get residentId", queriedId);
        check(queriedId.contains(String.valueOf(RESIDENT_ID)), "单独查 residentId 读数不对：" + queriedId);

        resident.discard();
        LOGGER.info("[worldbox-gametest] PASS g211_zombie_resident_is_real_entity");
        helper.succeed();
    }

    // ------------------------------------------------------------ 小工具

    private static FakeSource fakeSource(ServerLevel level, MinecraftServer server) {
        Recorder recorder = new Recorder();
        ArmorStand stand = new ArmorStand(EntityType.ARMOR_STAND, level);
        stand.setPos(0.0d, 100.0d, 0.0d);
        CommandSourceStack stack = new CommandSourceStack(recorder, Vec3.ZERO, Vec2.ZERO, level,
                4, "g211", Component.literal("g211"), server, stand);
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

    private static void logLine(String what, String line) {
        LOGGER.info("[g211] {}: {}", what, line);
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
