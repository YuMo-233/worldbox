package com.yumo233.worldbox.gametest;

import org.jetbrains.annotations.Nullable;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.entity.AbstractResident;
import com.yumo233.worldbox.entity.ResidentDeaths;
import com.yumo233.worldbox.entity.ResidentEntityService;

import static com.yumo233.worldbox.gametest.GameTestSupport.assertAfterDelay;
import static com.yumo233.worldbox.gametest.GameTestSupport.check;
import static com.yumo233.worldbox.gametest.GameTestSupport.fakeSource;
import static com.yumo233.worldbox.gametest.GameTestSupport.logLine;
import static com.yumo233.worldbox.gametest.GameTestSupport.logLines;
import static com.yumo233.worldbox.gametest.GameTestSupport.run;

/**
 * G211-4 / G211-5 / G211-6 / G211-8 / G211-9：居民真身受原版伤害、死亡记账、
 * 盔甲槽、实体层上限的判定。
 *
 * <p>每条用例都用<b>玩家会敲的那几条命令</b>当读数入口（{@code /summon}、{@code /data get entity}、
 * {@code /item replace entity}、{@code /worldbox residents list / info}），实体侧再用 getter 复核，
 * 保证「命令打印的」和「世界里实际的」是同一件事。读数一律带 {@code [g211]} 前缀抄进日志。</p>
 *
 * <p>不建模拟层：这些用例验的是实体层和账本，名册那条（人口 -1、100 人名册）在云端门禁脚本里验，
 * 因为那需要沙盘维度起模拟核心，GameTest 里捏出来的东西和真机不是一回事。</p>
 *
 * <p>位置一律落在<b>真实地表</b>（{@link Heightmap#MOTION_BLOCKING_NO_LEAVES}）：
 * {@code empty} 模板的结构原点在 y≈-60，直接按结构坐标 summon 会把人埋进石头里，
 * 摔落用例因此踩过坑（setPos(y+40) 只是从地下挪到地表，没有落差）。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class ResidentDamageGameTest {

    private static final int FIRE_ID = 5501;
    private static final int FALL_ID = 5502;
    private static final int ATTACK_ID = 5503;
    private static final int ARMORED_ID = 5504;
    private static final int CAP_ID = 5505;
    private static final int CITY_ID = 7;

    /** G211-4：火能扣居民的血，血条和 {@code /data get entity} 两处读数一起看。 */
    @GameTest(template = "empty", timeoutTicks = 900, batch = "g211")
    public static void g211_fire_damages_resident(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos feet = helper.absolutePos(new BlockPos(0, 1, 0));
        double x = feet.getX() + 0.5d;
        double z = feet.getZ() + 0.5d;
        double y = surfaceY(level, x, z);
        var source = fakeSource(level, server, new Vec3(x, y, z));

        String summonOutput = run(server, source, String.format(java.util.Locale.ROOT,
                "summon worldbox:human_resident %.2f %.2f %.2f {residentId:%d,cityId:%d,duty:\"CITIZEN\",raceKey:\"human\"}",
                x, y, z, FIRE_ID, CITY_ID));
        logLines("summon", summonOutput);
        check(summonOutput.contains("Summoned new"), "summon 没成功：" + summonOutput);

        AbstractResident resident = residentOf(level, x, y, z, FIRE_ID);
        resident.setNoAi(true);
        // 把火放到他脚下（跟门禁的 setblock ~ ~ ~ fire 同一效果），
        // 再补一把火蚀计时，免得火块在空地形上被清掉后读不出读数。
        helper.setBlock(BlockPos.containing(x, y, z), Blocks.FIRE);
        resident.setRemainingFireTicks(200);
        logLine("fire", "uuid=" + resident.getUUID() + " at=" + y + " fireTicks=200 health0=" + resident.getHealth());

        String healthText = run(server, source, "data get entity " + resident.getUUID() + " Health");
        logLines("data get entity before", healthText);

        assertAfterDelay(helper, 80, "火没扣血", () -> {
            check(resident.getHealth() < 20.0F, "站了 4 秒火没扣血，血量还是 " + resident.getHealth());
            String data = run(server, source, "data get entity " + resident.getUUID() + " Health");
            logLines("data get entity after", data);
            logLine("health", "fire=" + resident.getRemainingFireTicks()
                    + " health=" + resident.getHealth());
            resident.clearFire();
            resident.discard();
        });
    }

    /** G211-5：摔死之后实体消失，{@code residents list} 里能看到 died / deathCause=fall。 */
    @GameTest(template = "empty", timeoutTicks = 900, batch = "g211")
    public static void g211_fall_kills_resident(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos feet = helper.absolutePos(new BlockPos(0, 1, 0));
        double x = feet.getX() + 0.5d;
        double z = feet.getZ() + 0.5d;
        double y = surfaceY(level, x, z);
        var source = fakeSource(level, server, new Vec3(x, y, z));

        String summonOutput = run(server, source, String.format(java.util.Locale.ROOT,
                "summon worldbox:zombie_resident %.2f %.2f %.2f {residentId:%d,cityId:%d,duty:\"SOLDIER\",raceKey:\"zombie\"}",
                x, y, z, FALL_ID, CITY_ID));
        logLines("summon", summonOutput);
        check(summonOutput.contains("Summoned new"), "summon 没成功：" + summonOutput);

        AbstractResident resident = residentOf(level, x, y, z, FALL_ID);
        // 不能 setNoAi(true)：Mob.isEffectiveAi() 跟着变 false，LivingEntity.travel()
        // 整段被 isControlledByLocalInstance() 挡住，身体连重力都不吃（踩过坑：悬空不掉）。
        // 从真实地表再抬 40 格：40 格摔落扣 36 血，满血 20 的居民必死。
        resident.setPos(x, y + 40.0d, z);
        logLine("fall", "uuid=" + resident.getUUID() + " from=" + y + " to=" + resident.getY());

        // 每 20 tick 抄一次读数：摔不死时能直接看出是「没掉下去」「掉了不掉血」还是「掉了但没死」。
        for (int t = 20; t <= 120; t += 20) {
            final int at = t;
            helper.runAfterDelay(t, () -> logLine("fall tick", "t=" + at
                    + " y=" + resident.getY()
                    + " fallDistance=" + resident.fallDistance
                    + " onGround=" + resident.onGround()
                    + " health=" + resident.getHealth()
                    + " removed=" + resident.isRemoved()));
        }

        assertAfterDelay(helper, 120, "摔落没把居民打死", () -> {
            check(resident.isRemoved(), "摔了 6 秒真身还在世界里（health=" + resident.getHealth() + "）");
            ResidentDeaths.Death death = ResidentDeaths.get(server).get(FALL_ID);
            check(death != null, "死亡账本里没有 #" + FALL_ID);
            check("fall".equals(death.cause()), "死因应是 fall，实际 " + death.cause());
            String list = run(server, source, "worldbox residents list");
            logLines("worldbox residents list", list);
            check(list.contains("#" + FALL_ID) && list.contains("died=true"),
                    "residents list 里没有 #" + FALL_ID + " 的 died=true 读数：" + list);
            check(list.contains("deathCause=fall"), "residents list 里没有 deathCause=fall：" + list);
        });
    }

    /** G211-6：被玩家打死的居民，账本里记死因 + 凶手名，{@code residents info} 也能读到。 */
    @GameTest(template = "empty", timeoutTicks = 900, batch = "g211")
    public static void g211_player_attack_books_death(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos feet = helper.absolutePos(new BlockPos(0, 1, 0));
        double x = feet.getX() + 0.5d;
        double z = feet.getZ() + 0.5d;
        double y = surfaceY(level, x, z);
        var source = fakeSource(level, server, new Vec3(x, y, z));

        String summonOutput = run(server, source, String.format(java.util.Locale.ROOT,
                "summon worldbox:skeleton_resident %.2f %.2f %.2f {residentId:%d,cityId:%d,duty:\"SOLDIER\",raceKey:\"skeleton\"}",
                x, y, z, ATTACK_ID, CITY_ID));
        logLines("summon", summonOutput);
        check(summonOutput.contains("Summoned new"), "summon 没成功：" + summonOutput);
        AbstractResident resident = residentOf(level, x, y, z, ATTACK_ID);
        resident.setNoAi(true);

        // 造一个玩家当凶手，直接走原版伤害链（playerAttack 会把 Player 塞进 DamageSource 的 getEntity()）。
        // 不用 /damage ... by <玩家>：makeMockPlayer 只 new 了个 Player 对象、没加进 level，
        // 实体选择器按 UUID 找不到它（踩过坑：命令回 "No entity was found"）。命令那条路由云端门禁验。
        Player attacker = helper.makeMockPlayer(GameType.SURVIVAL);
        String attackerName = attacker.getName().getString();
        resident.hurt(level.damageSources().playerAttack(attacker), 30.0F);
        logLine("damage by player", "attacker=" + attackerName + " uuid=" + attacker.getUUID()
                + " health=" + resident.getHealth());

        assertAfterDelay(helper, 20, "玩家击杀没记账", () -> {
            ResidentDeaths.Death death = ResidentDeaths.get(server).get(ATTACK_ID);
            check(death != null, "死亡账本里没有 #" + ATTACK_ID);
            check("player_attack".equals(death.cause()), "死因应是 player_attack，实际 " + death.cause());
            check(attackerName.equals(death.killer()),
                    "凶手应记 " + attackerName + "，实际 " + death.killer());
            String info = run(server, source, "worldbox residents info " + ATTACK_ID);
            logLines("worldbox residents info", info);
            check(info.contains("died=true"), "info 里没有 died=true：" + info);
            check(info.contains("deathCause=player_attack"), "info 里没有 deathCause=player_attack：" + info);
            check(info.contains("killer=" + attackerName), "info 里没有 killer=" + attackerName + "：" + info);
        });
    }

    /** G211-8 + G211-9：盔甲槽能装能查，实体层压上限按「远的先丢」。 */
    @GameTest(template = "empty", timeoutTicks = 900, batch = "g211")
    public static void g211_armor_slot_and_entity_cap(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        MinecraftServer server = level.getServer();
        BlockPos feet = helper.absolutePos(new BlockPos(0, 1, 0));
        double x = feet.getX() + 0.5d;
        double z = feet.getZ() + 0.5d;
        double y = surfaceY(level, x, z);
        var source = fakeSource(level, server, new Vec3(x, y, z));

        String summonOutput = run(server, source, String.format(java.util.Locale.ROOT,
                "summon worldbox:zombie_resident %.2f %.2f %.2f {residentId:%d,cityId:%d,duty:\"SOLDIER\",raceKey:\"zombie\"}",
                x, y, z, ARMORED_ID, CITY_ID));
        logLines("summon", summonOutput);
        check(summonOutput.contains("Summoned new"), "summon 没成功：" + summonOutput);
        AbstractResident resident = residentOf(level, x, y, z, ARMORED_ID);
        resident.setNoAi(true);

        // ---- 盔甲：走门禁那条 item replace，再查 NBT 和 residents info ----
        String replaceOutput = run(server, source, String.format(java.util.Locale.ROOT,
                "item replace entity %s armor.head with minecraft:iron_helmet", resident.getUUID()));
        logLines("item replace", replaceOutput);

        String armorItems = run(server, source, "data get entity " + resident.getUUID() + " ArmorItems");
        logLines("data get entity ArmorItems", armorItems);
        check(armorItems.contains("iron_helmet"), "ArmorItems 里没有 iron_helmet：" + armorItems);

        String info = run(server, source, "worldbox residents info " + ARMORED_ID);
        logLines("worldbox residents info", info);
        check(info.contains("duty=soldier"), "info 里没有 duty=soldier：" + info);
        check(info.contains("armorHead=minecraft:iron_helmet"), "info 里没有 armorHead=minecraft:iron_helmet：" + info);
        check(info.contains("died=false"), "活体读数应是 died=false：" + info);

        // ---- 上限：多捏两个，enforceCap 丢到只剩 cap 个（模拟层不参与，只看丢弃策略）----
        summonTwoMore(server, source, level, x, y, z, CAP_ID);
        int before = ResidentEntityService.residentsIn(level).size();
        logLine("cap", "before=" + before);
        int dropped = ResidentEntityService.enforceCap(level, before - 1);
        int after = ResidentEntityService.residentsIn(level).size();
        logLine("cap", "enforceCap(cap=" + (before - 1) + ") dropped=" + dropped + " after=" + after);
        check(dropped == 1, "压上限应丢 1 个，实际丢 " + dropped);
        check(after == before - 1, "压完应剩 " + (before - 1) + " 个，实际 " + after);

        String count = ResidentEntityService.describeCount(level, null);
        logLine("describeCount", count);
        check(count.contains("实体 ") && count.contains("上限 "), "describeCount 读数不齐：" + count);

        // 活着的那位留到测完再收，别让别的用例捡到
        resident.discard();
        helper.succeed();
    }

    private static void summonTwoMore(MinecraftServer server, GameTestSupport.FakeSource source,
                                      ServerLevel level, double x, double y, double z, int baseId) {
        for (int i = 0; i < 2; i++) {
            int id = baseId + i;
            String output = run(server, source, String.format(java.util.Locale.ROOT,
                    "summon worldbox:human_resident %.2f %.2f %.2f {residentId:%d,cityId:%d,duty:\"CITIZEN\",raceKey:\"human\"}",
                    x + 4.0d * i, y, z + 4.0d * i, id, CITY_ID));
            logLines("summon cap", output);
            check(output.contains("Summoned new"), "补居民 #" + id + " 没成功：" + output);
        }
    }

    /** 该坐标的真实地表（第一个空气方块），实体脚踩在这里就不会被埋。 */
    private static double surfaceY(ServerLevel level, double x, double z) {
        int y = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                net.minecraft.util.Mth.floor(x), net.minecraft.util.Mth.floor(z));
        return y;
    }

    /**
     * 按<b>居民编号</b>捡回自己召出来的那一个。
     *
     * <p>不能用「框里第一个」：{@code g211} 这批五条用例在同一个世界里**同时**跑，结构原点只隔几格，
     * 一个 AABB 会把邻座用例刚召出来的居民也框进来，{@code get(0)} 拿到的是按实体 id 排序的第一个，
     * 经常是别人的（踩过坑：摔落用例把邻座的人扔上天，自己那位还在原地，账本自然对不上）。
     * 编号是写在实体 NBT 里的，跨用例唯一，按它挑才不会串。</p>
     */
    @Nullable
    private static AbstractResident residentOf(ServerLevel level, double x, double y, double z, int residentId) {
        AABB box = new AABB(x - 16.0d, y - 16.0d, z - 16.0d, x + 24.0d, y + 48.0d, z + 24.0d);
        for (AbstractResident resident : level.getEntitiesOfClass(AbstractResident.class, box)) {
            if (resident.getResidentId() == residentId) {
                return resident;
            }
        }
        throw new AssertionError("框里找不到 #" + residentId + "（@" + x + "," + y + "," + z + "）");
    }
}
