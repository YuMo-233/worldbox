package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Item 538 政令级落地（改名三件套 + 弃城）的 GameTest，对应 G538~G542。
 *
 * <p>全部走 {@link SimHost#detachedSandbox}，不起世界、不落方块，只验沙盘状态本身：
 * 改名当场生效、迁都后都城 id 换人、弃城后城数与王国城表都少一座、非法名一律拒绝并给原因。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class CityEdictsGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    private static final long SEED = 20261206L;
    private static final int SIZE = 256;

    // ------------------------------------------------------------ G538

    /** G538：城改名当场生效，之后任何人读到的都是新名字。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g538")
    public static void edict_rename_city_takes_effect(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int polity = sim.foundPolity("测", 0xFFFF0000);
        int city = sim.foundCityForce(polity, 60, 60, 100, "旧城");

        SimControl.MailResult result = sim.renameCity(polity, city, "郁酱王朝");
        check(result.ok(), "改名该成功，实际：" + result.message());
        check("郁酱王朝".equals(sim.city(city).name),
                "城里读到的名字要是新名，实际：" + sim.city(city).name);

        done(helper, "edict_rename_city_takes_effect");
    }

    // ------------------------------------------------------------ G539

    /** G539：国号改名生效。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g539")
    public static void edict_rename_polity_takes_effect(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int polity = sim.foundPolity("测", 0xFFFF0000);
        sim.foundCityForce(polity, 60, 60, 100, "城");

        SimControl.MailResult result = sim.renamePolity(polity, "郁酱王朝");
        check(result.ok(), "改国号该成功，实际：" + result.message());
        check("郁酱王朝".equals(sim.polity(polity).name),
                "国号要是新名，实际：" + sim.polity(polity).name);

        done(helper, "edict_rename_polity_takes_effect");
    }

    // ------------------------------------------------------------ G540

    /** G540：迁都之后都城 id 指向新都。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g540")
    public static void edict_set_capital_moves_capital(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int polity = sim.foundPolity("测", 0xFFFF0000);
        int first = sim.foundCityForce(polity, 60, 60, 100, "甲城");
        int second = sim.foundCityForce(polity, 140, 60, 100, "乙城");
        int before = sim.polity(polity).capitalCityId;
        check(before != second, "乙城本来就不该是都城，否则这条用例白测：" + before);

        SimControl.MailResult result = sim.setCapital(polity, second);
        check(result.ok(), "迁都该成功，实际：" + result.message());
        check(sim.polity(polity).capitalCityId == second,
                "迁都后都城 id 该指向乙城（" + second + "），实际：" + sim.polity(polity).capitalCityId);
        check(sim.city(first).name.equals("甲城"), "迁都不该改城名");

        done(helper, "edict_set_capital_moves_capital");
    }

    // ------------------------------------------------------------ G541

    /** G541：弃城后城数少一座、这座城消失、王国城表清干净、别的城不受牵连。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g541")
    public static void edict_abandon_city_removes_it(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int polity = sim.foundPolity("测", 0xFFFF0000);
        int doomed = sim.foundCityForce(polity, 60, 60, 100, "弃城");
        int keep = sim.foundCityForce(polity, 140, 60, 100, "留城");
        int before = sim.cities().size();

        SimControl.MailResult result = sim.abandonCity(polity, doomed);
        check(result.ok(), "弃城该成功，实际：" + result.message());
        check(sim.city(doomed) == null, "被弃的城该从城表里消失");
        check(sim.city(keep) != null, "别的城不能被牵连");
        check(sim.cities().size() == before - 1,
                "城数该少一座：" + before + " → " + sim.cities().size());
        check(!sim.polity(polity).cityIds.contains(doomed), "王国城表里不该留着被弃的城");

        done(helper, "edict_abandon_city_removes_it");
    }

    // ------------------------------------------------------------ G542

    /** G542：非法名字一律拒绝并说清原因，且不会静默改掉。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g542")
    public static void edict_illegal_name_is_rejected(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int polity = sim.foundPolity("测", 0xFFFF0000);
        int city = sim.foundCityForce(polity, 60, 60, 100, "旧城");

        SimControl.MailResult empty = sim.renameCity(polity, city, "   ");
        check(!empty.ok(), "空名字该被拒绝，实际：" + empty.message());
        check(empty.message().contains("不能为空"), "拒绝理由要说清是空的，实际：" + empty.message());

        SimControl.MailResult tooLong = sim.renameCity(polity, city, "很长很长很长很长很长很长很长很长的名字");
        check(!tooLong.ok(), "超长名字该被拒绝，实际：" + tooLong.message());
        check(tooLong.message().contains("太长"), "拒绝理由要说清太长，实际：" + tooLong.message());

        check("旧城".equals(sim.city(city).name), "被拒绝之后城名不能变，实际：" + sim.city(city).name);

        done(helper, "edict_illegal_name_is_rejected");
    }

    private static void done(GameTestHelper helper, String name) {
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", name);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}