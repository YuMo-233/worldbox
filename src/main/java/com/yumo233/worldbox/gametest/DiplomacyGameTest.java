package com.yumo233.worldbox.gametest;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.tree.CommandNode;
import com.yumo233.worldbox.advisor.MailDigest;
import com.yumo233.worldbox.advisor.MailLabeler;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.net.DiplomacyViewPayload;

import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.Alliance;
import com.yumo233.worldbox.sim.AllianceBonuses;
import com.yumo233.worldbox.sim.AlliancePalette;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.DiplomacyMail;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimView;
import com.yumo233.worldbox.sim.Stance;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * 外交系统第一批的 GameTest。
 *
 * <p>七个用例一一对应工单第 2 节：信箱存盘、宣战声望门槛、备战倒计时、
 * 结盟声望与五级联盟、附庸全套规则、求和冷却、指令注册。</p>
 *
 * <p>每个用例独占一个 batch（GameTest 会换空局），用例名逐字对齐 G92~G98 的门禁 grep。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class DiplomacyGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    // ------------------------------------------------------------ 用例

    /** G92：一封 PEACE 信存盘、读回，type/status/createdDay/from/to 全等。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g92")
    public static void diplo_mailbox_persists(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);
        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF0000FF);
        int quarter = sim.size() / 4;
        int threeQuarters = sim.size() * 3 / 4;
        sim.foundCityForce(a, quarter, quarter, 20, "甲城");
        sim.foundCityForce(b, threeQuarters, threeQuarters, 20, "乙城");

        // 求和必须先有战争
        sim.setStance(a, b, Stance.WAR);
        long createdDay = sim.day();
        var sent = sim.diplomacy().send(sim, a, b, MailType.PEACE, "请停战");
        check(sent.ok(), "PEACE 信没发出去：" + sent.message());
        check(sent.mail() != null, "发信成功却没带回信对象");
        long mailId = sent.mail().id;

        // --- 存盘 → 读回
        SimStateRecord state = sim.currentState();
        boolean inState = false;
        for (SimStateRecord.MailRecord record : state.mails) {
            if (record.id() == mailId) {
                inState = true;
            }
        }
        check(inState, "信没进 currentState().mails");
        byte[] bytes = state.encode();
        SimStateRecord back = SimStateRecord.decode(bytes);
        check(back.dataVersion == SimStateRecord.SANDBOX_VERSION, "读回来的普通沙盘存档版本不对：" + back.dataVersion);

        SimStateRecord.MailRecord read = null;
        for (SimStateRecord.MailRecord record : back.mails) {
            if (record.id() == mailId) {
                read = record;
            }
        }
        check(read != null, "读回后找不到信 #" + mailId);
        check(read.typeOrdinal() == MailType.PEACE.ordinal(), "type 对不上");
        check(read.statusOrdinal() == MailStatus.PENDING.ordinal(), "status 对不上");
        check(read.createdDay() == createdDay, "createdDay 对不上：" + read.createdDay() + " vs " + createdDay);
        check(read.fromPolityId() == a && read.toPolityId() == b, "收发方对不上");
        check("请停战".equals(read.note()), "附言丢了：" + read.note());

        // --- 再走一遍 restoreState（真回灌，不只解字节）
        sim.restoreState(back);
        DiplomacyMail mail = sim.diplomacy().mail(mailId);
        check(mail != null, "restoreState 之后信不见了");
        check(mail.type == MailType.PEACE, "restoreState 后 type 对不上：" + mail.type);
        check(mail.status == MailStatus.PENDING, "restoreState 后 status 对不上：" + mail.status);
        check(mail.createdDay == createdDay, "restoreState 后 createdDay 对不上：" + mail.createdDay);
        check(mail.fromPolityId == a && mail.toPolityId == b, "restoreState 后收发方对不上");
        check("请停战".equals(mail.note), "restoreState 后附言丢了");

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "diplo_mailbox_persists");
    }

    /** G93：renown 49 宣战被拒（原因含「声望」），调到 50 后成功。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g93")
    public static void diplo_war_requires_renown(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);
        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF0000FF);
        int quarter = sim.size() / 4;
        int threeQuarters = sim.size() * 3 / 4;
        sim.foundCityForce(a, quarter, quarter, 20, "甲城");
        sim.foundCityForce(b, threeQuarters, threeQuarters, 20, "乙城");

        Polity attacker = sim.polity(a);
        check(attacker != null, "甲国没造出来");

        attacker.renown = 49;
        var denied = sim.diplomacy().send(sim, a, b, MailType.DECLARE_WAR, "");
        check(!denied.ok(), "声望 49 居然宣战成功了");
        check(denied.message().contains("声望"), "拒绝原因里没有「声望」：" + denied.message());
        check(sim.stance(a, b) == Stance.PEACE, "被拒之后 stance 不该动：" + sim.stance(a, b));

        attacker.renown = 50;
        var allowed = sim.diplomacy().send(sim, a, b, MailType.DECLARE_WAR, "");
        check(allowed.ok(), "声望 50 宣战被拒了：" + allowed.message());
        check(sim.stance(a, b) == Stance.TENSION, "宣战后不是 TENSION：" + sim.stance(a, b));
        check(sim.diplomacy().warStartDay(a, b) == sim.day() + SimRules.WAR_PREP_DAYS_DEFAULT,
                "开战日不对：" + sim.diplomacy().warStartDay(a, b));

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "diplo_war_requires_renown");
    }

    /** G94：宣战后 TENSION，第 4 天仍 TENSION，第 5 天 WAR，公告只发一次。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g94")
    public static void diplo_war_prep_countdown(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);
        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF0000FF);
        int quarter = sim.size() / 4;
        int threeQuarters = sim.size() * 3 / 4;
        sim.foundCityForce(a, quarter, quarter, 20, "甲城");
        sim.foundCityForce(b, threeQuarters, threeQuarters, 20, "乙城");
        sim.polity(a).renown = SimRules.WAR_RENOWN_MIN;

        var declared = sim.diplomacy().send(sim, a, b, MailType.DECLARE_WAR, "");
        check(declared.ok(), "宣战失败：" + declared.message());
        long startDay = sim.day() + SimRules.WAR_PREP_DAYS_DEFAULT;
        check(sim.stance(a, b) == Stance.TENSION, "宣战后应立刻 TENSION：" + sim.stance(a, b));
        check(sim.diplomacy().warStartDay(a, b) == startDay, "开战日不对：" + sim.diplomacy().warStartDay(a, b));
        check(sim.diplomacy().countAnnouncementsContaining("宣战") == 1L, "宣战公告应该正好 1 条");

        for (int i = 0; i < SimRules.WAR_PREP_DAYS_DEFAULT - 1; i++) {
            sim.tick();
        }
        check(sim.day() == startDay - 1, "四天后应该是第 " + (startDay - 1) + " 天，实际 " + sim.day());
        check(sim.stance(a, b) == Stance.TENSION, "第 4 天不该开战：" + sim.stance(a, b));

        sim.tick();
        check(sim.day() == startDay, "第五天应该是第 " + startDay + " 天，实际 " + sim.day());
        check(sim.stance(a, b) == Stance.WAR, "第 5 天应该开战：" + sim.stance(a, b));
        check(sim.diplomacy().countAnnouncementsContaining("宣战") == 1L, "宣战公告被重复发了");
        check(sim.diplomacy().countAnnouncementsContaining("正式开战") == 1L, "开战公告应该正好 1 条");

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "diplo_war_prep_countdown");
    }

    /** G95：结盟声望 59 拒 / 60 过；联盟等级随天数 1→5；5 级加成五条齐全。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g95")
    public static void diplo_alliance_renown_and_level(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);
        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF0000FF);
        int quarter = sim.size() / 4;
        int threeQuarters = sim.size() * 3 / 4;
        sim.foundCityForce(a, quarter, quarter, 20, "甲城");
        sim.foundCityForce(b, threeQuarters, threeQuarters, 20, "乙城");

        sim.polity(a).renown = SimRules.ALLIANCE_RENOWN_MIN - 1;
        var denied = sim.diplomacy().send(sim, a, b, MailType.ALLIANCE, "");
        check(!denied.ok(), "声望 59 居然结盟成功了");
        check(denied.message().contains("声望"), "拒绝原因里没有「声望」：" + denied.message());

        sim.polity(a).renown = SimRules.ALLIANCE_RENOWN_MIN;
        var requested = sim.diplomacy().send(sim, a, b, MailType.ALLIANCE, "");
        check(requested.ok(), "声望 60 结盟请求被拒：" + requested.message());
        check(requested.mail() != null, "结盟请求没带回信对象");

        var accepted = sim.diplomacy().respond(
                sim, requested.mail().id, b, MailStatus.ACCEPTED, null);
        check(accepted.ok(), "乙国接受结盟失败：" + accepted.message());
        check(sim.stance(a, b) == Stance.ALLIANCE, "结盟后 stance 不是 ALLIANCE：" + sim.stance(a, b));

        Alliance alliance = sim.diplomacy().allianceOf(a);
        check(alliance != null, "找不到甲国所在的联盟");
        check(alliance.has(a) && alliance.has(b), "联盟成员不对：" + alliance.memberPolityIds);
        check(alliance.level == 1, "刚成立的联盟应该 1 级：" + alliance.level);

        // 等级公式：每 ALLIANCE_LEVEL_UP_DAYS 天升一级，封顶 5
        int perLevel = SimRules.ALLIANCE_LEVEL_UP_DAYS;
        for (int day = 1; day <= perLevel * (SimRules.ALLIANCE_MAX_LEVEL - 1); day++) {
            sim.tick();
            if (day % perLevel == 0) {
                int expected = 1 + day / perLevel;
                check(alliance.level == expected,
                        "第 " + day + " 天联盟应 " + expected + " 级，实际 " + alliance.level);
            }
        }

        check(alliance.level == SimRules.ALLIANCE_MAX_LEVEL, "跑满天数后联盟不是 5 级：" + alliance.level);
        AllianceBonuses bonuses = alliance.allianceBonuses();
        AllianceBonuses five = com.yumo233.worldbox.sim.AllianceBonuses.forLevel(5);
        check(bonuses.maxWarriors() == SimRules.ALLIANCE_WARRIOR_BONUS_1,
                "5 级兵力上限加成不对：" + bonuses.maxWarriors());
        check(bonuses.towerLimit() == SimRules.ALLIANCE_TOWER_BONUS_2,
                "5 级塔上限加成不对：" + bonuses.towerLimit());
        check(bonuses.armorRatio() == SimRules.ALLIANCE_ARMOR_BONUS_3,
                "5 级护甲加成不对：" + bonuses.armorRatio());
        check(bonuses.damageRatio() == SimRules.ALLIANCE_DAMAGE_BONUS_4,
                "5 级伤害加成不对：" + bonuses.damageRatio());
        check(bonuses.unitLevel() == SimRules.ALLIANCE_UNIT_LEVEL_5,
                "5 级单位等级加成不对：" + bonuses.unitLevel());
        check(five.maxWarriors() == 5 && five.towerLimit() == 1
                        && five.armorRatio() == 0.10d && five.damageRatio() == 0.10d && five.unitLevel() == 1,
                "forLevel(5) 五条加成不齐：" + five.describe());

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "diplo_alliance_renown_and_level");
    }

    /** G96：附庸兵力比门槛、附庸不能宣战、宗主开战附庸跟进、按期上缴、rootPolityOf。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g96")
    public static void diplo_vassal_rules(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);
        // 512 的间距让「自动分城」永远找不到合法点，保证这一局的城数不会自己变
        sim.setSettleMinDistance(512);

        int overlord = sim.foundPolity("甲国", 0xFFFF0000);
        int vassal = sim.foundPolity("乙国", 0xFF0000FF);
        int third = sim.foundPolity("丙国", 0xFF00FF00);
        int quarter = sim.size() / 4;
        int threeQuarters = sim.size() * 3 / 4;
        int overlordCity = sim.foundCityForce(overlord, quarter, quarter, 400, "甲城");
        int[] vassalCell = fertileCell(sim, quarter, threeQuarters);
        check(vassalCell != null, "棋盘上找不到肥力 1.15（承载 1380）的缓坡格，附庸城前置不成立");
        int vassalCity = sim.foundCityForce(vassal, vassalCell[0], vassalCell[1], 400, "乙城");
        sim.foundCityForce(third, threeQuarters, quarter, 1200, "丙城");

        // 跑一天把 Polity.troops 按城内驻军汇总出来（400 人口 → 40 兵）
        sim.tick();
        check(sim.polity(overlord).totalTroops() == 40,
                "甲国兵力应为 40，实际 " + sim.polity(overlord).totalTroops());
        check(sim.polity(vassal).totalTroops() == 40,
                "乙国兵力应为 40，实际 " + sim.polity(vassal).totalTroops());

        // --- 比值不达标：40 vs 40，对方必须压到 50% 以下才有资格
        var tooStrong = sim.diplomacy().requestVassal(sim, overlord, vassal, "");
        check(!tooStrong.ok(), "兵力 1:1 居然要求附庸成功了");
        check(tooStrong.message().contains("打不服"), "拒绝原因里没有「打不服」：" + tooStrong.message());

        // --- 把乙国削到 20 人口（2 兵），比值达标
        sim.city(vassalCity).population = 20;
        sim.tick();
        check(sim.polity(vassal).totalTroops() == 2,
                "削完乙国应该 2 兵，实际 " + sim.polity(vassal).totalTroops());

        var request = sim.diplomacy().requestVassal(sim, overlord, vassal, "");
        check(request.ok(), "比值达标后要求附庸还是被拒：" + request.message());
        check(request.mail() != null, "附庸请求没带回信对象");

        var accepted = sim.diplomacy().respond(
                sim, request.mail().id, vassal, MailStatus.ACCEPTED, null);
        check(accepted.ok(), "乙国接受附庸失败：" + accepted.message());
        check(sim.polity(vassal).vassalOf == overlord,
                "vassalOf 不对：" + sim.polity(vassal).vassalOf);
        check(sim.stance(overlord, vassal) == Stance.VASSAL,
                "附庸关系下 stance 不是 VASSAL：" + sim.stance(overlord, vassal));
        check(sim.diplomacy().rootPolityOf(sim, vassal) == overlord,
                "rootPolityOf(附庸) 不是宗主：" + sim.diplomacy().rootPolityOf(sim, vassal));
        check(sim.diplomacy().vassalsOf(sim, overlord).size() == 1, "宗主名下应该正好 1 个附庸");

        // --- 附庸不能自己宣战
        var vassalWar = sim.diplomacy().send(sim, vassal, third, MailType.DECLARE_WAR, "");
        check(!vassalWar.ok(), "附庸居然能宣战");
        check(vassalWar.message().contains("附庸"), "拒绝原因里没有「附庸」：" + vassalWar.message());

        // --- 上缴：把附庸城钉在「承载上限」上（人口正好等于承载，不再涨）、粮食钉在粮库上限。
        //     地形肥力分档后承载不再恒 1200（按所在格肥力算），所以先按实测算出 cap 再断言比例。
        City vc = sim.city(vassalCity);
        int cap = SimRules.capacityFor(sim.foodYieldAt(vc.x, vc.z));
        // 这一格的肥力档位（1.15）与承载写死在判据里：生产公式改错，这里 1380 对不上就红。
        check(cap == 1380, "附庸城所在格承载应为 1380（1.15 档），实际 " + cap
                + "，肥力 " + sim.foodYieldAt(vc.x, vc.z));
        // 上缴量用字面 20% 粮 / 10% 兵换算，不引用 VASSAL_TRIBUTE_*_PERCENT 常量：常量改错这里会红。
        int stock = 1380 * 30;
        int baseGarrison = 138;
        check(SimRules.garrisonForPopulation(cap) == baseGarrison,
                "满编驻军应为 138，实际 " + SimRules.garrisonForPopulation(cap));
        int tributeFood = stock * 20 / 100;
        int tributeTroops = baseGarrison * 10 / 100;
        check(tributeFood == 8280, "粮库上限 41400 的 20% 应为 8280，实际 " + tributeFood);
        check(tributeTroops == 13, "满编 138 的 10% 应为 13，实际 " + tributeTroops);
        vc.population = cap;
        vc.food = stock;
        long acceptDay = sim.day();
        int capitalFoodBefore = sim.city(overlordCity).food;
        long guard = 0L;
        while (sim.day() < acceptDay + SimRules.VASSAL_TRIBUTE_DAYS && guard++ < 200L) {
            // 每天先钉住：人口=承载（room=0 不涨），粮食给个爆仓值，让「最多存 30 天口粮」把它压回
            // pop*30 天 —— 当天的净产出被上限吃掉，缴纳日读数只由 cap 决定，不吃地形肥力波动。
            vc.population = cap;
            vc.food = Integer.MAX_VALUE / 4;
            sim.tick();
        }
        check(sim.day() == acceptDay + SimRules.VASSAL_TRIBUTE_DAYS,
                "没跑到缴纳日：第 " + sim.day() + " 天");
        check(vc.food == stock - tributeFood,
                "缴纳后附庸粮不对：" + vc.food + "（cap=" + cap + " stock=" + stock + "）");
        check(vc.troops == baseGarrison - tributeTroops,
                "缴纳后附庸兵不对：" + vc.troops + "（base=" + baseGarrison + "）");
        check(sim.diplomacy().countAnnouncementsContaining(
                        "上缴粮 " + tributeFood + "、兵 " + tributeTroops) == 1L,
                "上缴公告不对：" + sim.diplomacy().announcements());
        int capitalFoodAfter = sim.city(overlordCity).food;
        check(capitalFoodAfter - capitalFoodBefore >= tributeFood,
                "宗主都城没收到粮：前 " + capitalFoodBefore + " 后 " + capitalFoodAfter);

        // --- 宗主开战，附庸自动跟进
        sim.polity(overlord).renown = SimRules.WAR_RENOWN_MIN;
        var overlordWar = sim.diplomacy().send(sim, overlord, third, MailType.DECLARE_WAR, "");
        check(overlordWar.ok(), "宗主宣战失败：" + overlordWar.message());
        check(sim.stance(overlord, third) == Stance.TENSION,
                "宗主自己没进 TENSION：" + sim.stance(overlord, third));
        check(sim.stance(vassal, third) == Stance.TENSION,
                "附庸没跟着进 TENSION：" + sim.stance(vassal, third));
        check(sim.diplomacy().warStartDay(vassal, third) == sim.diplomacy().warStartDay(overlord, third),
                "附庸和宗主的开战日不一样");

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "diplo_vassal_rules");
    }

    /** Item 318：联盟等级 ≥ 门槛 ALLY_WAR_FOLLOW_MIN_LEVEL 时，一方宣战，同侧盟友一起对目标进入 TENSION、共用开战日。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "item318a")
    public static void diplo_alliance_war_follow(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        sandboxLevel(helper);
        SimControl sim = freshGame(server);
        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF0000FF);
        int c = sim.foundPolity("丙国", 0xFF00AA00);
        int quarter = sim.size() / 4;
        int mid = sim.size() / 2;
        int threeQuarters = sim.size() * 3 / 4;
        sim.foundCityForce(a, quarter, quarter, 20, "甲城");
        sim.foundCityForce(b, threeQuarters, mid, 20, "乙城");
        sim.foundCityForce(c, mid, threeQuarters, 20, "丙城");

        // 甲乙结盟、丙国留盟外；等级直接推到门槛（level 是公开字段，refreshLevel 只升不降）
        sim.diplomacy().formAlliance(a, b, sim.day(), "三国同盟", 0xFF00FF00);
        sim.setStance(a, b, Stance.ALLIANCE);
        // Item 319：盟友之间已经不许宣战，所以这里只让甲乙结盟，丙国留在盟外当靶子 ——
        // 本用例要测的是「盟友跟进」，不是「打盟友」。
        Alliance mine = sim.diplomacy().allianceOf(a);
        check(mine != null && mine.has(b) && !mine.has(c), "甲乙没结成联盟，或丙被误拉进联盟");
        mine.level = SimRules.ALLY_WAR_FOLLOW_MIN_LEVEL;
        check(mine.level >= SimRules.ALLY_WAR_FOLLOW_MIN_LEVEL, "联盟等级没推到门槛");

        sim.polity(a).renown = SimRules.WAR_RENOWN_MIN;
        var declared = sim.diplomacy().send(sim, a, c, MailType.DECLARE_WAR, "");
        check(declared.ok(), "甲对丙宣战被拒：" + declared.message());
        check(sim.stance(a, c) == Stance.TENSION, "宣战后甲对丙不是 TENSION：" + sim.stance(a, c));
        check(sim.stance(b, c) == Stance.TENSION,
                "盟友乙未对丙跟进 TENSION：" + sim.stance(b, c));
        check(sim.diplomacy().warStartDay(b, c) == sim.diplomacy().warStartDay(a, c),
                "盟友乙和甲的开战日不一样：" + sim.diplomacy().warStartDay(b, c)
                        + " vs " + sim.diplomacy().warStartDay(a, c));
        check(sim.diplomacy().countAnnouncementsContaining("作为 甲国 的盟友（联盟 三国同盟）") == 1L,
                "应有一条盟友备战公告：" + sim.diplomacy().announcements());

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "diplo_alliance_war_follow");
    }

    /** Item 318 对照：联盟等级 1（低于门槛）时盟友不跟进、不公告、也不报错。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "item318b")
    public static void diplo_alliance_war_level1_no_follow(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        sandboxLevel(helper);
        SimControl sim = freshGame(server);
        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF0000FF);
        int c = sim.foundPolity("丙国", 0xFF00AA00);
        int quarter = sim.size() / 4;
        int mid = sim.size() / 2;
        int threeQuarters = sim.size() * 3 / 4;
        sim.foundCityForce(a, quarter, quarter, 20, "甲城");
        sim.foundCityForce(b, threeQuarters, mid, 20, "乙城");
        sim.foundCityForce(c, mid, threeQuarters, 20, "丙城");

        sim.diplomacy().formAlliance(a, b, sim.day(), "三国同盟", 0xFF00FF00);
        sim.setStance(a, b, Stance.ALLIANCE);
        // Item 319：盟友之间已经不许宣战，所以这里只让甲乙结盟，丙国留在盟外当靶子 ——
        // 本用例要测的是「盟友跟进」，不是「打盟友」。
        Alliance mine = sim.diplomacy().allianceOf(a);
        check(mine != null && mine.has(b) && !mine.has(c), "甲乙没结成联盟，或丙被误拉进联盟");
        check(mine.level == 1, "新联盟应是 1 级，实际 " + mine.level);

        sim.polity(a).renown = SimRules.WAR_RENOWN_MIN;
        var declared = sim.diplomacy().send(sim, a, c, MailType.DECLARE_WAR, "");
        check(declared.ok(), "1 级联盟宣战被拒：" + declared.message());
        check(sim.stance(a, c) == Stance.TENSION, "宣战后甲对丙不是 TENSION：" + sim.stance(a, c));
        check(sim.stance(b, c) == Stance.PEACE,
                "1 级联盟盟友乙不应对丙跟进，实际 " + sim.stance(b, c));
        check(sim.diplomacy().warStartDay(b, c) == -1L,
                "1 级联盟乙不该有开战日：" + sim.diplomacy().warStartDay(b, c));
        check(sim.diplomacy().countAnnouncementsContaining("作为 甲国 的盟友") == 0L,
                "1 级联盟不应发盟友公告：" + sim.diplomacy().announcements());

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "diplo_alliance_war_level1_no_follow");
    }

    /**
     * Item 319：对盟友宣战被拒（原因里点名联盟、要求「先退盟」），联盟与加成原样保留；
     * 走真实退盟路径断掉联盟后再宣战，成功进 TENSION。全部用真实状态断言，不看返回值就算数。
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "item319")
    public static void diplo_ally_war_requires_leaving_alliance(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        sandboxLevel(helper);
        SimControl sim = freshGame(server);
        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF0000FF);
        int quarter = sim.size() / 4;
        int mid = sim.size() / 2;
        int threeQuarters = sim.size() * 3 / 4;
        sim.foundCityForce(a, quarter, quarter, 20, "甲城");
        sim.foundCityForce(b, threeQuarters, mid, 20, "乙城");
        sim.polity(a).renown = SimRules.ALLIANCE_RENOWN_MIN;

        // 真结盟：请求 → 对方接受（别直接往 memberPolityIds 里塞，走的必须是生产路径）
        var requested = sim.diplomacy().send(sim, a, b, MailType.ALLIANCE, "");
        check(requested.ok(), "结盟请求被拒：" + requested.message());
        var allied = sim.diplomacy().respond(sim, requested.mail().id, b, MailStatus.ACCEPTED, null);
        check(allied.ok(), "接受结盟失败：" + allied.message());
        check(sim.stance(a, b) == Stance.ALLIANCE, "结盟后不是 ALLIANCE：" + sim.stance(a, b));
        Alliance mine = sim.diplomacy().allianceOf(a);
        check(mine != null && mine.has(a) && mine.has(b), "甲乙没结成同一个联盟：" + mine);
        String allianceName = mine.name;
        int sizeBefore = mine.memberPolityIds.size();

        // 对盟友宣战：被拦，且原因里点了联盟名、要求先退盟
        sim.polity(a).renown = SimRules.WAR_RENOWN_MIN;
        var denied = sim.diplomacy().send(sim, a, b, MailType.DECLARE_WAR, "");
        check(!denied.ok(), "对盟友宣战居然成功了：" + denied.message());
        check(denied.message().contains("先退盟"), "拒绝原因里没有「先退盟」：" + denied.message());
        check(denied.message().contains(allianceName), "拒绝原因里没提联盟名：" + denied.message());
        // 真实状态：stance 没被改成 TENSION、没排开战日、联盟原封不动（还在吃加成）
        check(sim.stance(a, b) == Stance.ALLIANCE, "被拦后 stance 被改了：" + sim.stance(a, b));
        check(sim.diplomacy().warStartDay(a, b) == -1L,
                "被拦后居然排了开战日：" + sim.diplomacy().warStartDay(a, b));
        check(sim.diplomacy().allianceOf(a) == mine && sim.diplomacy().allianceOf(b) == mine,
                "被拦后联盟被拆了");
        check(mine.memberPolityIds.size() == sizeBefore, "被拦后联盟成员被改了：" + mine.memberPolityIds);
        check(mine.allianceBonuses() != null, "联盟加成对象不该为 null");

        // 真退盟：发解盟信 → 对方接受（accept 里走 leaveAlliance + 回 PEACE）
        var quit = sim.diplomacy().send(sim, a, b, MailType.BREAK_ALLIANCE, "");
        check(quit.ok(), "退盟请求被拒：" + quit.message());
        var brokeOff = sim.diplomacy().respond(sim, quit.mail().id, b, MailStatus.ACCEPTED, null);
        check(brokeOff.ok(), "接受退盟失败：" + brokeOff.message());
        check(sim.diplomacy().allianceOf(a) == null, "退盟了还在联盟里：" + sim.diplomacy().allianceOf(a));
        check(sim.stance(a, b) == Stance.PEACE, "退盟后不是 PEACE：" + sim.stance(a, b));

        // 退盟后再宣战：这次要成功，stance 真进 TENSION，开战日落在将来
        sim.polity(a).renown = SimRules.WAR_RENOWN_MIN;
        var declared = sim.diplomacy().send(sim, a, b, MailType.DECLARE_WAR, "");
        check(declared.ok(), "退盟后宣战被拒：" + declared.message());
        check(sim.stance(a, b) == Stance.TENSION, "宣战后不是 TENSION：" + sim.stance(a, b));
        long startDay = sim.diplomacy().warStartDay(a, b);
        check(startDay > sim.day(), "开战日没落在将来：" + startDay + " vs 今天 " + sim.day());

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "diplo_ally_war_requires_leaving_alliance");
    }

    /** G97：接受求和后回 PEACE，冷却期内宣战被拒（含「冷却」），过了冷却期可以。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g97")
    public static void diplo_peace_cooldown(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);
        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF0000FF);
        int quarter = sim.size() / 4;
        int threeQuarters = sim.size() * 3 / 4;
        sim.foundCityForce(a, quarter, quarter, 20, "甲城");
        sim.foundCityForce(b, threeQuarters, threeQuarters, 20, "乙城");
        sim.polity(a).renown = SimRules.WAR_RENOWN_MIN;

        var declared = sim.diplomacy().send(sim, a, b, MailType.DECLARE_WAR, "");
        check(declared.ok(), "宣战失败：" + declared.message());
        for (int i = 0; i < SimRules.WAR_PREP_DAYS_DEFAULT; i++) {
            sim.tick();
        }
        check(sim.stance(a, b) == Stance.WAR, "备战期结束没开战：" + sim.stance(a, b));

        var peace = sim.diplomacy().send(sim, a, b, MailType.PEACE, "");
        check(peace.ok(), "求和信发不出去：" + peace.message());
        var accepted = sim.diplomacy().respond(
                sim, peace.mail().id, b, MailStatus.ACCEPTED, null);
        check(accepted.ok(), "接受求和失败：" + accepted.message());
        check(sim.stance(a, b) == Stance.PEACE, "求和后不是 PEACE：" + sim.stance(a, b));
        long cooldownUntil = sim.diplomacy().peaceCooldownUntil(a, b);
        check(cooldownUntil == sim.day() + SimRules.PEACE_COOLDOWN_DAYS,
                "冷却截止日不对：" + cooldownUntil);

        sim.polity(a).renown = SimRules.WAR_RENOWN_MIN;
        var duringCooldown = sim.diplomacy().send(sim, a, b, MailType.DECLARE_WAR, "");
        check(!duringCooldown.ok(), "冷却期内居然能宣战");
        check(duringCooldown.message().contains("冷却"), "拒绝原因里没有「冷却」：" + duringCooldown.message());
        check(sim.stance(a, b) == Stance.PEACE, "被拒后 stance 不该动：" + sim.stance(a, b));

        long guard = 0L;
        while (sim.day() <= cooldownUntil && guard++ < 100L) {
            sim.tick();
        }
        check(sim.day() == cooldownUntil + 1, "冷却结束日算错了：第 " + sim.day() + " 天");
        sim.polity(a).renown = SimRules.WAR_RENOWN_MIN;
        var afterCooldown = sim.diplomacy().send(sim, a, b, MailType.DECLARE_WAR, "");
        check(afterCooldown.ok(), "冷却过了还是宣战不了：" + afterCooldown.message());
        check(sim.stance(a, b) == Stance.TENSION, "冷却后宣战没进 TENSION：" + sim.stance(a, b));

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "diplo_peace_cooldown");
    }

    /** G98：/worldbox diplo 及 inbox/send/respond/alliance/vassal 子节点都在 dispatcher 里。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g98")
    public static void diplo_commands_registered(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);

        CommandDispatcher<CommandSourceStack> dispatcher = server.getCommands().getDispatcher();
        CommandNode<CommandSourceStack> worldbox = dispatcher.getRoot().getChild("worldbox");
        check(worldbox != null, "dispatcher 里没有 /worldbox");
        CommandNode<CommandSourceStack> diplo = worldbox.getChild("diplo");
        check(diplo != null, "/worldbox 下没有 diplo");
        for (String name : new String[]{"inbox", "send", "respond", "alliance", "vassal"}) {
            check(diplo.getChild(name) != null, "/worldbox diplo 缺子节点：" + name);
        }
        CommandNode<CommandSourceStack> alliance = diplo.getChild("alliance");
        check(alliance != null && alliance.getChild("list") != null, "/worldbox diplo alliance list 没挂上");
        CommandNode<CommandSourceStack> vassal = diplo.getChild("vassal");
        check(vassal != null && vassal.getChild("list") != null, "/worldbox diplo vassal list 没挂上");

        // 真跑一次裸指令，确认执行链通到 SimControl
        FakeSource op = fakeSource(server, sandbox, 4, false);
        String out = run(server, op, "worldbox diplo");
        check(out.contains("外交办公室"), "裸 /worldbox diplo 没回简报，实际：" + out);
        check(sim != null, "沙盘没起来");

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "diplo_commands_registered");
    }

    /**
     * G514（item 208）：上缴的兵是真扣的 —— 缴纳日少 12 兵，之后几天**不回满**；
     * 宗主都城那边收到的 13 兵同样留着。附庸城所在格肥力 1.15 → 承载 1380、粮库上限 41400，
     * 所以 10% 兵 = 13、20% 粮 = 8280 都是写死的、与生产常量无关的可断言数。
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g514a")
    public static void diplo_vassal_tribute_persists(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        sandboxLevel(helper);
        SimControl sim = freshGame(server);
        sim.setSettleMinDistance(512);
        int overlord = sim.foundPolity("甲国", 0xFFFF0000);
        int vassal = sim.foundPolity("乙国", 0xFF0000FF);
        int quarter = sim.size() / 4;
        int threeQuarters = sim.size() * 3 / 4;
        int overlordCity = sim.foundCityForce(overlord, quarter, quarter, 400, "甲城");
        int[] vassalCell = fertileCell(sim, quarter, threeQuarters);
        check(vassalCell != null, "棋盘上找不到肥力 1.15（承载 1380）的缓坡格，附庸城前置不成立");
        int vassalCity = sim.foundCityForce(vassal, vassalCell[0], vassalCell[1], 400, "乙城");
        sim.tick();

        // 削到 20 人口（2 兵），压到宗主的 50% 以下才有资格要求附庸
        sim.city(vassalCity).population = 20;
        sim.tick();
        var request = sim.diplomacy().requestVassal(sim, overlord, vassal, "");
        check(request.ok(), "要求附庸被拒：" + request.message());
        check(sim.diplomacy().respond(sim, request.mail().id, vassal, MailStatus.ACCEPTED, null).ok(),
                "接受附庸失败");

        City vc = sim.city(vassalCity);
        int cap = SimRules.capacityFor(sim.foodYieldAt(vc.x, vc.z));
        check(cap == 1380, "附庸城所在格承载应为 1380（1.15 档），实际 " + cap
                + "，肥力 " + sim.foodYieldAt(vc.x, vc.z));
        int baseGarrison = 138;
        check(SimRules.garrisonForPopulation(cap) == baseGarrison,
                "满编驻军应为 138，实际 " + SimRules.garrisonForPopulation(cap));
        // 字面 10%（不引用 VASSAL_TRIBUTE_TROOPS_PERCENT 常量）：常量改错这里会红。
        int tributeTroops = baseGarrison * 10 / 100;
        check(tributeTroops == 13, "满编 138 的 10% 应为 13，实际 " + tributeTroops);
        vc.population = cap;
        vc.food = cap * SimRules.FOOD_STORE_MAX_DAYS;
        long acceptDay = sim.day();
        long guard = 0L;
        while (sim.day() < acceptDay + SimRules.VASSAL_TRIBUTE_DAYS && guard++ < 200L) {
            // 人口钉在承载上限（room=0 不涨）、粮食给爆仓值让上限压回 pop*30，缴纳日读数只由 cap 定。
            vc.population = cap;
            vc.food = Integer.MAX_VALUE / 4;
            sim.tick();
        }
        check(sim.day() == acceptDay + SimRules.VASSAL_TRIBUTE_DAYS,
                "没跑到缴纳日：第 " + sim.day() + " 天");
        int tributeDayTroops = vc.troops;
        check(tributeDayTroops == 138 - 13,
                "缴纳日附庸驻军应为 138-13=125，实际 " + tributeDayTroops);
        check(sim.diplomacy().tributeDeltaOf(sim, vassal) == -13,
                "上缴扣减没记账：" + sim.diplomacy().tributeDeltaOf(sim, vassal));
        check(sim.diplomacy().tributeDeltaOf(sim, overlord) == 13,
                "宗主那边没记收到：" + sim.diplomacy().tributeDeltaOf(sim, overlord));
        LOGGER.info("[worldbox-gametest] 上缴日读数：附庸城兵={}（基准 120） 扣减={} 宗主扣减={}",
                tributeDayTroops, sim.diplomacy().tributeDeltaOf(sim, vassal),
                sim.diplomacy().tributeDeltaOf(sim, overlord));

        // 之后三天：兵必须还是 108（修之前第二天就按人口长回 120）
        for (int i = 0; i < 3; i++) {
            vc.population = cap;
            vc.food = Integer.MAX_VALUE / 4;
            sim.tick();
            check(vc.troops == 125,
                    "第 " + (i + 1) + " 天后附庸驻军回满了：" + vc.troops + "（应是 125）");
            check(sim.city(overlordCity).troops >= 40 + 13,
                    "宗主都城的兵第 " + (i + 1) + " 天就没了：" + sim.city(overlordCity).troops);
        }
        LOGGER.info("[worldbox-gametest] 缴纳后连跑 3 天：附庸城兵恒 {}，宗主都城兵 {}",
                vc.troops, sim.city(overlordCity).troops);

        // 面板读数：外交面板拿到的就是这两份视图（服务端现算）
        com.yumo233.worldbox.net.DiplomacyViewPayload overlordView =
                com.yumo233.worldbox.net.DiplomacyService.view(sim, overlord, true, "");
        check(overlordView.vassals().size() == 1, "宗主视图里附庸数不对：" + overlordView.vassals().size());
        com.yumo233.worldbox.net.DiplomacyViewPayload.VassalView vv = overlordView.vassals().get(0);
        LOGGER.info("[worldbox-gametest] 宗主面板附庸行：name={} troops={} cities={} 距下次上缴={}天 已上缴兵={}",
                vv.name(), vv.troops(), vv.cities(), vv.daysUntilTribute(), vv.tributeTroops());
        check(vv.tributeTroops() == 13, "面板上缴读数不对：" + vv.tributeTroops());

        com.yumo233.worldbox.net.DiplomacyViewPayload vassalView =
                com.yumo233.worldbox.net.DiplomacyService.view(sim, vassal, false, "");
        check(vassalView.overlord().present(), "附庸视图里没有宗主");
        LOGGER.info("[worldbox-gametest] 附庸面板宗主行：name={} troops={} 距下次上缴={}天 已上缴兵={}",
                vassalView.overlord().name(), vassalView.overlord().troops(),
                vassalView.overlord().daysUntilTribute(), vassalView.overlord().tributeTroops());
        check(vassalView.overlord().polityId() == overlord, "附庸视图的宗主 id 不对");

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "diplo_vassal_tribute_persists");
    }

    /**
     * G515（item 208）：和平解除附庸两条路都通 —— 附庸「请求解除」、宗主「解放附庸」，
     * 接受后 vassalOf 归 0、双方回 PEACE、**声望一点没掉**（跟造反区别就在这）。
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g514b")
    public static void diplo_vassal_release_peaceful(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        sandboxLevel(helper);
        SimControl sim = freshGame(server);
        sim.setSettleMinDistance(512);
        int overlord = sim.foundPolity("甲国", 0xFFFF0000);
        int vassal = sim.foundPolity("乙国", 0xFF0000FF);
        int quarter = sim.size() / 4;
        int threeQuarters = sim.size() * 3 / 4;
        sim.foundCityForce(overlord, quarter, quarter, 400, "甲城");
        int[] vassalCell = fertileCell(sim, quarter, threeQuarters);
        check(vassalCell != null, "棋盘上找不到肥力 1.15（承载 1380）的缓坡格，附庸城前置不成立");
        int vassalCity = sim.foundCityForce(vassal, vassalCell[0], vassalCell[1], 400, "乙城");
        sim.tick();
        sim.city(vassalCity).population = 20;
        sim.tick();

        // --- 第一次：附庸递「请求解除」，宗主接受
        makeVassal(sim, overlord, vassal);
        check(sim.stance(overlord, vassal) == Stance.VASSAL, "称臣后 stance 不是 VASSAL");
        int renownBefore = sim.polity(vassal).renown;
        var ask = sim.diplomacy().send(sim, vassal, overlord,
                MailType.RELEASE_VASSAL, "");
        check(ask.ok(), "附庸请求解除被拒：" + ask.message());
        var freed = sim.diplomacy().respond(
                sim, ask.mail().id, overlord, MailStatus.ACCEPTED, null);
        check(freed.ok(), "宗主接受解除失败：" + freed.message());
        check(sim.polity(vassal).vassalOf == 0, "解除后 vassalOf 不是 0：" + sim.polity(vassal).vassalOf);
        check(sim.stance(overlord, vassal) == Stance.PEACE,
                "解除后不是 PEACE：" + sim.stance(overlord, vassal));
        check(sim.polity(vassal).renown == renownBefore,
                "和平解除不该掉声望：" + renownBefore + " → " + sim.polity(vassal).renown);
        LOGGER.info("[worldbox-gametest] 附庸请求解除：vassalOf={} stance={} 声望 {}→{}",
                sim.polity(vassal).vassalOf, sim.stance(overlord, vassal), renownBefore,
                sim.polity(vassal).renown);

        // --- 第二次：宗主「解放附庸」，附庸接受
        makeVassal(sim, overlord, vassal);
        check(sim.polity(vassal).vassalOf == overlord, "重新称臣失败");
        int renownBefore2 = sim.polity(vassal).renown;
        var free = sim.diplomacy().send(sim, overlord, vassal,
                MailType.RELEASE_VASSAL, "");
        check(free.ok(), "宗主解放附庸被拒：" + free.message());
        check(sim.diplomacy().respond(sim, free.mail().id, vassal, MailStatus.ACCEPTED, null).ok(),
                "附庸接受解放失败");
        check(sim.polity(vassal).vassalOf == 0, "解放后 vassalOf 不是 0");
        check(sim.stance(overlord, vassal) == Stance.PEACE, "解放后不是 PEACE");
        check(sim.polity(vassal).renown == renownBefore2, "解放不该掉声望");
        LOGGER.info("[worldbox-gametest] 宗主解放附庸：vassalOf={} stance={} 声望 {}→{}",
                sim.polity(vassal).vassalOf, sim.stance(overlord, vassal), renownBefore2,
                sim.polity(vassal).renown);

        // --- 没有附庸关系时这两条要被拒
        var nonsense = sim.diplomacy().send(sim, vassal, overlord,
                MailType.RELEASE_VASSAL, "");
        check(!nonsense.ok(), "没有附庸关系居然能发解除信");
        check(nonsense.message().contains("附庸"), "拒绝原因里没有「附庸」：" + nonsense.message());

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "diplo_vassal_release_peaceful");
    }

    /**
     * G516（item 214 M10）：联盟改名入口 —— 命令改完，外交面板那份视图读到的是新名字
     * （面板 / 联盟列表 / 名牌都读同一个 {@code Alliance.name}）。
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g514c")
    public static void diplo_alliance_rename(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);
        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF0000FF);
        joinAlliance(sim, a, b);

        // 地图图层的盟色走快照（item238）：sim.snapshot() 得带着这个盟和它的颜色，
        // 否则客户端只拿到一张空表，联盟图层退回王国色。
        SimView snap = sim.snapshot();
        check(snap.allianceId(a) == sim.diplomacy().allianceOf(a).id,
                "快照视图里的盟 id 对不上：" + snap.allianceId(a));
        check(snap.alliances().size() == 1, "快照视图里没有联盟取色：" + snap.alliances().size());
        check(snap.alliances().get(0).colorArgb() == AlliancePalette.colorOf(snap.alliances().get(0).id()),
                "快照视图里的盟色不是色板按编号给的那个："
                        + Integer.toHexString(snap.alliances().get(0).colorArgb()));
        // 指令走「调用者自己的国」：假指令源没有玩家身份，只能靠 sim 上的玩家王国
        sim.setPlayerPolity(a);
        String before = sim.diplomacy().allianceOf(a).name;

        FakeSource op = fakeSource(server, sandbox, 4, false);
        String out = run(server, op, "worldbox diplo alliance rename 铁血同盟");
        check(out.contains("铁血同盟"), "改名回执里没有新名字：" + out);
        check("铁血同盟".equals(sim.diplomacy().allianceOf(a).name),
                "模拟里联盟名没改成：" + sim.diplomacy().allianceOf(a).name);

        // 面板读的那份视图（服务端现算）
        com.yumo233.worldbox.net.DiplomacyViewPayload view =
                com.yumo233.worldbox.net.DiplomacyService.view(sim, a, false, "");
        check(!view.alliances().isEmpty(), "视图里没有联盟");
        check("铁血同盟".equals(view.alliances().get(0).name()),
                "面板视图里还是旧名字：" + view.alliances().get(0).name());

        // 空名字 / 没联盟 要被拒（走模拟层，免得被 Brigadier 的空格解析干扰）
        var empty = sim.diplomacy().renameAlliance(a, "   ");
        check(!empty.ok() && empty.message().contains("不能为空"), "空名字没被拒：" + empty.message());
        var noAlliance = sim.diplomacy().renameAlliance(999, "随便");
        check(!noAlliance.ok(), "不在联盟里居然改名成功了：" + noAlliance.message());
        LOGGER.info("[worldbox-gametest] 联盟改名：{} → {}，面板视图={}", before,
                sim.diplomacy().allianceOf(a).name, view.alliances().get(0).name());

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "diplo_alliance_rename");
    }

    /**
     * G517（item 209）：1、2 级的加成是 N/A，不许当成已生效的加成摆出来。
     * 1 级列表写「本作未实现」，5 级的五条原样保留（一个字节都不改）。
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g514d")
    public static void diplo_alliance_na_bonus_display(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);
        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF0000FF);
        joinAlliance(sim, a, b);
        Alliance alliance = sim.diplomacy().allianceOf(a);
        check(alliance != null, "联盟没建起来");
        alliance.level = 1;

        FakeSource op = fakeSource(server, sandbox, 4, false);
        String lv1 = run(server, op, "worldbox diplo alliance list");
        check(lv1.contains("本作未实现"), "1 级列表没标「本作未实现」：" + lv1);
        check(!lv1.contains("护甲+10%"), "1 级不该出现 3 级才有的护甲加成：" + lv1);
        LOGGER.info("[worldbox-gametest] 1 级联盟列表：{}", lv1.replace('\n', ' '));

        alliance.level = 2;
        String lv2 = run(server, op, "worldbox diplo alliance list");
        check(lv2.contains("本作未实现"), "2 级列表没标「本作未实现」：" + lv2);

        alliance.level = 5;
        String lv5 = run(server, op, "worldbox diplo alliance list");
        for (String part : new String[]{"兵力上限+5", "塔上限+1", "护甲+10%", "伤害+10%", "单位等级+1"}) {
            check(lv5.contains(part), "5 级的展示变了，缺 " + part + "：" + lv5);
        }
        check(!lv5.contains("本作未实现"), "5 级不该再标 N/A：" + lv5);
        LOGGER.info("[worldbox-gametest] 5 级联盟列表：{}", lv5.replace('\n', ' '));

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "diplo_alliance_na_bonus_display");
    }

    /**
     * G282：反提带附言——类型和附言都是玩家当场选的，不是跟着收到的那封走。
     *
     * <p>钉三件事：新信的类型 = 传进来的类型（且不等于原来那封）；新信的附言 = 传进来的字符串；
     * 信箱摘要行里真能看见这行附言（不是只存在字段里）。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g282")
    public static void diplomacy_counter_carries_note(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        SimControl sim = freshGame(server);
        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF0000FF);
        int quarter = sim.size() / 4;
        int threeQuarters = sim.size() * 3 / 4;
        sim.foundCityForce(a, quarter, quarter, 20, "甲城");
        sim.foundCityForce(b, threeQuarters, threeQuarters, 20, "乙城");

        sim.setStance(a, b, Stance.WAR);
        var sent = sim.diplomacy().send(sim, a, b, MailType.PEACE, "");
        check(sent.ok(), "求和信发不出去：" + sent.message());
        DiplomacyMail parent = sent.mail();
        check(parent != null, "发信没带回信对象");

        String note = "CTR-NOTE-7139";
        check(MailType.VASSAL != MailType.PEACE, "反提类型得跟原来那封不一样");
        var countered =
                sim.diplomacy().respond(sim, parent.id, b, MailStatus.COUNTERED, MailType.VASSAL, note);
        check(countered.ok(), "反提被拒：" + countered.message());
        DiplomacyMail fresh = countered.mail();
        check(fresh != null, "反提没带回新信对象");
        check(fresh.type == MailType.VASSAL, "反提类型没跟着传进来的走：" + fresh.type);
        check(fresh.type != parent.type, "反提类型跟原来那封一样了：" + fresh.type);
        check(note.equals(fresh.note), "附言丢了：" + fresh.note);
        check(fresh.fromPolityId == b && fresh.toPolityId == a, "反提的收发方反了");

        MailLabeler labels = new MailLabeler() {
            @Override
            public String kind(int typeOrdinal) {
                return "事项" + typeOrdinal;
            }

            @Override
            public String status(int statusOrdinal) {
                return "状态" + statusOrdinal;
            }

            @Override
            public String phrase(String key, Object... args) {
                return key + java.util.Arrays.toString(args);
            }
        };
        DiplomacyViewPayload.MailView view = new DiplomacyViewPayload.MailView(
                fresh.id, fresh.fromPolityId, "乙国（2 号）", fresh.toPolityId, "甲国（1 号）",
                fresh.createdDay, fresh.type.ordinal(), fresh.status.ordinal(), 3, fresh.note);
        String line = MailDigest.line(view, labels);
        String outline = MailDigest.outline(view, labels);
        check(line.contains(note), "收件箱行里没有附言：" + line);
        check(outline.contains(note), "发件箱行里没有附言：" + outline);

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "diplomacy_counter_carries_note");
    }


    /**
     * Item 312：回复窗口按真实 tick 计——4× 与 1× 下都是 1800 tick（90 秒 @20tps）才作废。
     * 判据用 tick 计数断言，不用天数自证。
     */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "g312")
    public static void diplo_reply_window_counts_ticks(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        sandboxLevel(helper);

        // 4×：90 秒（1800 tick）才作废，不是旧口径的 15 秒（30 游戏日）。
        long atFour = expireTicksAt(server, 4);
        check(atFour == SimRules.REPLY_WINDOW_TICKS,
                "4× 下应正好 " + SimRules.REPLY_WINDOW_TICKS + " tick 作废，实际：" + atFour);

        cleanup(server);

        // 1×：同样 1800 tick 作废——窗口与游戏速度无关。
        long atOne = expireTicksAt(server, 1);
        check(atOne == SimRules.REPLY_WINDOW_TICKS,
                "1× 下应正好 " + SimRules.REPLY_WINDOW_TICKS + " tick 作废，实际：" + atOne);

        cleanup(server);
        helper.succeed();
        LOGGER.info("[worldbox-gametest] PASS {}", "diplo_reply_window_counts_ticks");
    }

    /**
     * 给定速度开一局、递一封没人会自动答复的 THREAT 信，用 pollAdvance 逐 tick 数到作废。
     * 返回作废那一刻的 tickCount。
     */
    private static long expireTicksAt(MinecraftServer server, int speed) {
        SimControl sim = freshGame(server);
        int a = sim.foundPolity("甲国", 0xFFFF0000);
        int b = sim.foundPolity("乙国", 0xFF0000FF);
        sim.foundCityForce(a, sim.size() / 4, sim.size() / 4, 20, "甲城");
        sim.foundCityForce(b, sim.size() * 3 / 4, sim.size() * 3 / 4, 20, "乙城");
        sim.setSpeed(speed);

        var sent = sim.diplomacy().send(sim, a, b, MailType.THREAT, "窗口测试");
        check(sent.ok(), "THREAT 信没发出去：" + sent.message());
        DiplomacyMail mail = sent.mail();
        check(mail != null && mail.pending(), "信应待答复");
        check(mail.createdTick == sim.diplomacy().tickCount, "新信应记下创建时的 tick");

        int limit = SimRules.REPLY_WINDOW_TICKS + 40;
        int ticks = 0;
        while (mail.pending() && ticks < limit) {
            if (sim.pollAdvance()) {
                sim.tick();
            }
            ticks++;
        }
        check(mail.status == MailStatus.EXPIRED,
                speed + "× 下信应在窗口内作废，实际状态：" + mail.status);
        return sim.diplomacy().tickCount;
    }


    // ------------------------------------------------------------ 工具

    /** 走完「要求附庸 → 对方接受」。 */
    private static void makeVassal(SimControl sim, int overlord, int vassal) {
        var request = sim.diplomacy().requestVassal(sim, overlord, vassal, "");
        check(request.ok(), "要求附庸被拒：" + request.message());
        check(sim.diplomacy().respond(sim, request.mail().id, vassal, MailStatus.ACCEPTED, null).ok(),
                "接受附庸失败");
    }

    /** 直接结盟（不经过声望门槛）。 */
    private static void joinAlliance(SimControl sim, int a, int b) {
        Alliance alliance = sim.diplomacy().formAlliance(a, b, sim.day(), "临时同盟", 0xFF00FF00);
        sim.setStance(a, b, Stance.ALLIANCE);
        check(alliance.has(a) && alliance.has(b), "结盟没成功");
    }

    /**
     * 附庸城所在格的承载判据写死为 1380（肥力 1.15 = 高出海平面 4~12 格的「缓坡」档）。
     * 棋盘按对局种子生成，同一个相对坐标在 512 / 1024 或不同种子下会落到别的高度档，
     * 所以按实测肥力在棋盘里挑一个承载恰为 1380 的格（优先靠近原定的对角点，保持用例几何不变）。
     * 找不到返回 null，由调用方报「前置不成立」，不退让判据。
     */
    private static int[] fertileCell(SimControl sim, int nearX, int nearZ) {
        int n = sim.size();
        int[] best = null;
        long bestD = Long.MAX_VALUE;
        for (int x = 0; x < n; x++) {
            for (int z = 0; z < n; z++) {
                if (SimRules.capacityFor(sim.foodYieldAt(x, z)) != 1380) {
                    continue;
                }
                long dx = x - nearX;
                long dz = z - nearZ;
                long d = dx * dx + dz * dz;
                if (d < bestD) {
                    bestD = d;
                    best = new int[]{x, z};
                }
            }
        }
        return best;
    }

    private static SimControl freshGame(MinecraftServer server) {
        GameService.resetForTesting(server);
        SimHost.clearSaved(server);
        SimHost.startEmpty(server);
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.clearAll(server);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        SimControl sim = SimHost.control(server);
        if (sim == null) {
            throw new AssertionError("沙盘维度没准备好，SimHost.get 返回 null");
        }
        return sim;
    }

    private static void cleanup(MinecraftServer server) {
        // 世界是跨用例共用的：先把本用例铺进世界的东西还原，别把地形类门禁踩红。
        CityBuilder.clearAll(server);
        GameService.resetForTesting(server);
        GameService.resetClockForTesting();
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimHost.control(server);
    }

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel level = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (level == null) {
            throw new AssertionError("沙盘维度 " + SandboxDimension.ID + " 没注册出来");
        }
        return level;
    }

    private static FakeSource fakeSource(MinecraftServer server, ServerLevel level, int permission, boolean godTag) {
        Recorder recorder = new Recorder();
        ArmorStand stand = new ArmorStand(EntityType.ARMOR_STAND, level);
        stand.setPos(0.0d, 100.0d, 0.0d);
        if (godTag) {
            stand.addTag("god");
        }
        CommandSourceStack stack = new CommandSourceStack(recorder, Vec3.ZERO, Vec2.ZERO, level,
                permission, "gametest", Component.literal("gametest"), server, stand);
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
