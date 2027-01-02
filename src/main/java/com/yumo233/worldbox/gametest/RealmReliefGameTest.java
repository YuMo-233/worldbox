package com.yumo233.worldbox.gametest;

import java.util.UUID;

import com.mojang.authlib.GameProfile;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.entity.CivicWork;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.TrialLobby;
import com.yumo233.worldbox.game.TrialOpening;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityTrend;
import com.yumo233.worldbox.sim.CivicBook;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 河湖首都的临时增粮对照，日账可与 life4.log 的同城同日逐项核对。 */
@GameTestHolder("realm_relief")
@PrefixGameTestTemplate(false)
public final class RealmReliefGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");
    private static final long SEED = -3494143369340598645L;
    private static final int SIZE = 1024;
    private static final int X = 477;
    private static final int Z = 500;
    private static final int POPULATION = 80;
    private static final int INITIAL_FOOD = 400;
    private static final int MARCH_SPEED = 4;
    private static final int START_DAY = 4;
    private static final int RESTART_DAY = 6;
    private static final int END_DAY = 12;
    private static final int MAX_TICKS = (END_DAY + 2) * SimControl.TRIAL_DAY_TICKS;

    @GameTest(template = "empty", timeoutTicks = MAX_TICKS, batch = "realm_relief")
    public static void realm_relief_river_lakes(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        var previous = SandboxParams.get();
        var opening = new TrialOpening();
        SandboxParams.set(new SandboxParams(SIZE));
        try {
            GameService.resetForTesting(server);
            ServerLevel sandbox = SandboxLevelFixture.get(server);
            check(sandbox != null, "沙盘维度未就绪");
            SimHost.clearSaved(server);
            SimHost.reset(server);
            checkOutcome(GameService.setRule(server, "worldSeed", Long.toString(SEED)));
            checkOutcome(GameService.setRule(server, "startPopulation", Integer.toString(POPULATION)));
            checkOutcome(GameService.setRule(server, "marchSpeedBlocksPerDay", Integer.toString(MARCH_SPEED)));

            UUID id = new UUID(0L, SEED);
            var profile = new GameProfile(id, "TrialLife");
            var cookie = CommonListenerCookie.createInitial(profile, false);
            var host = new ServerPlayer(server, sandbox, profile, cookie.clientInformation());
            var lobby = new TrialLobby(id);
            check(lobby.upsertPlayer(id, profile.getName()), "房主未能报名");
            checkOutcome(opening.open(host, lobby));
            check(lobby.chooseRole(id, TrialLobby.Role.PARTICIPANT), "房主未能参战");
            opening.refreshStarts(server, lobby);
            var start = lobby.snapshot().starts().stream()
                    .filter(option -> option.x() == X && option.z() == Z).findFirst().orElse(null);
            if (start == null) {
                start = new TrialLobby.Start("capital-old", X, Z);
                check(lobby.setStarts(java.util.List.of(start)), "无法在基线首都坐标复测");
            }
            check(lobby.updateProfile(id, "试玩王国", "试玩首都", lobby.snapshot().flagColors().getFirst()),
                    "无法设置试玩王国资料");
            check(lobby.chooseStart(id, start.id()), "无法选择基线首都");
            check(lobby.setReady(id, true), "无法确认准备");
            check(lobby.tick(1L).isEmpty(), "试玩倒数尚未结束");
            checkOutcome(opening.start(server, lobby.tick(1L + TrialLobby.COUNTDOWN_MILLIS).orElseThrow()));
            check(lobby.completeStart(), "试玩大厅未确认开跑");

            SimControl sim = SimHost.control(server);
            check(GameService.isTrial(server) && GameService.state(server).phase() == GamePhase.RUNNING
                    && GameService.state(server).roundSeed() == SEED, "河湖试玩未进入运行状态");
            check(sim != null && sim.size() == SIZE && sim.day() == 0 && sim.seed() == SimHost.seedOf(server)
                    && sim.usesPhysicalFood() && sim.speed() == 1 && sim.marchSpeed() == MARCH_SPEED,
                    "棋盘、种子、日期、实物粮或速度与基线不符");
            int owner = sim.playerPolityId(id.toString());
            check(owner > 0 && sim.polities().size() == 1 && sim.cities().size() == 1, "应从单国单城开局");
            var capital = sim.cities().iterator().next();
            check(capital.polityId == owner && capital.x == X && capital.z == Z
                    && capital.population == POPULATION && capital.food == INITIAL_FOOD, "首都、人口或初始粮食与基线不符");
            LOGGER.info("[realm-relief] open seed={} simSeed={} size={} start={} x={} z={} capital={} clients={} wildlife={} autoDisasters={}",
                    SEED, sim.seed(), SIZE, start.id(), X, Z, capital.id, server.getPlayerList().getPlayerCount(),
                    sim.creatureCount(), SimHost.autoDisastersEnabled(server));
            observe(helper, sandbox, sim, capital, opening, previous);
        } catch (RuntimeException | AssertionError failure) {
            finish(helper, server, opening, previous, failure);
        }
    }

    private static void observe(GameTestHelper helper, ServerLevel sandbox, SimControl sim, City capital,
                                TrialOpening opening, SandboxParams previous) {
        var server = sandbox.getServer();
        var evidence = new Observation(capital);
        evidence.logDay(sim, null, 0);
        helper.startSequence().thenExecuteFor(MAX_TICKS - 1, () -> {
            try {
                check(SimHost.peek(server) == sim && GameService.isTrial(server)
                        && GameService.state(server).phase() == GamePhase.RUNNING, "观察中试玩或模拟实例发生变化");
                check(sim.speed() == 1 && sim.pendingJumpDays() == 0, "观察中速度改变或出现跳日");
                evidence.tick(sandbox, sim);
                if (evidence.day == END_DAY) evidence.verifyResult();
            } catch (RuntimeException | AssertionError failure) {
                finish(helper, server, opening, previous, failure);
                return;
            }
            if (evidence.day == END_DAY) finish(helper, server, opening, previous, null);
        }).thenExecute(() -> finish(helper, server, opening, previous,
                new AssertionError("观察超时，最后日期 " + evidence.day)));
    }

    private static final class Observation {
        private final City city;
        private final int owner;
        private long day;
        private int lastStock = INITIAL_FOOD;
        private int settledStock = INITIAL_FOOD;
        private long lastReceipts;
        private long settledReceipts;
        private long startTick;
        private long startDeadline;
        private long responseTicks = -1;
        private String startReason;
        private FoodReading start;
        private FoodReading completed;
        private long restartTick = -1;
        private String restartReason;
        private long stopDay;
        private FoodReading stop;
        private int minActiveStock = Integer.MAX_VALUE;
        private int minAfterStock = Integer.MAX_VALUE;

        Observation(City city) {
            this.city = city;
            this.owner = city.polityId;
        }

        void tick(ServerLevel sandbox, SimControl sim) {
            check(sim.city(city.id) == city && city.polityId == owner && city.population > 0, "首都失去居民或易主");
            var town = sim.civic().town(city.id);
            long receipts = town == null ? 0 : (long) town.grain + town.game;
            if (sim.day() == day) {
                long delivered = receipts - lastReceipts;
                check(delivered >= 0 && city.food <= stockWithDelivery(lastStock, delivered),
                        "日内库存没有实物入仓凭据，日 " + day + "，库存 " + lastStock + " → " + city.food + "，入仓 " + delivered);
            } else {
                settle(sim, receipts);
            }
            lastStock = city.food;
            lastReceipts = receipts;
            observeRelief(sandbox, sim, town);
        }

        private void observeRelief(ServerLevel sandbox, SimControl sim, CivicBook.Town town) {
            if (start == null) {
                if (day == START_DAY) {
                    start = startRelief(sandbox, sim);
                    var startedTown = sim.civic().town(city.id);
                    startTick = clock(sim);
                    startDeadline = startedTown.reliefUntil;
                    startReason = startedTown.reliefReason;
                    minActiveStock = start.stock();
                }
                return;
            }

            check(town != null && town.owner == owner, "首都增粮状态丢失");
            long target = CivicFood.reliefTarget(city, CivicWork.turnoverDays());
            if (completed == null) {
                minActiveStock = Math.min(minActiveStock, city.food);
                if (!town.relief) {
                    verifyAutomaticCompletion(sim, town, target);
                } else if (responseTicks < 0 && responded(town, startReason)) {
                    responseTicks = clock(sim) - startTick;
                    LOGGER.info("[realm-relief] response day={} tick={} elapsedTicks={} stock={} status={}",
                            day, sim.trialTime(), responseTicks, city.food, CivicWork.reliefStatus(sim, city));
                }
                return;
            }

            if (stop != null) {
                check(!town.relief && town.reliefUntil < 0, "撤回后临时增粮又被激活");
                minAfterStock = Math.min(minAfterStock, city.food);
            } else if (restartTick < 0) {
                check(!town.relief && town.reliefUntil < 0, "达标结束后临时增粮自行重启");
                if (day >= RESTART_DAY && city.food < target) {
                    startRelief(sandbox, sim);
                    restartTick = clock(sim);
                    restartReason = town.reliefReason;
                }
            } else {
                check(town.relief && city.food < target && town.reliefUntil > clock(sim),
                        "第二次增粮必须仍在执行、未到期且未达标，才能验证主动撤回");
                long elapsed = clock(sim) - restartTick;
                check(elapsed <= SimControl.TRIAL_DAY_TICKS, "第二次启动后一天内没有派工或等待状态反馈");
                if (elapsed > 0 && responded(town, restartReason)) cancelRelief(sim);
            }
        }

        private void verifyAutomaticCompletion(SimControl sim, CivicBook.Town town, long target) {
            var reading = FoodReading.capture(sim, city);
            long delivered = reading.receipts() - start.receipts();
            String reason = CivicWork.reliefStatus(sim, city);
            LOGGER.info("[realm-relief] auto-complete day={} tick={} target={} delivered={} reading={} reason={}",
                    day, sim.trialTime(), target, delivered, reading, reason);
            check(town.reliefUntil < 0 && clock(sim) < startDeadline && reason.startsWith("增粮目标已达成"),
                    "第一次增粮没有因达标自动结束：" + reason);
            check(reading.stock() >= target && delivered > 0 && stockWithDelivery(start.stock(), delivered) >= target,
                    "自动结束时未达标，或实物入仓不足以支撑达标库存");
            completed = reading;
        }

        private static boolean responded(CivicBook.Town town, String initialReason) {
            return !town.reliefReason.isBlank() && !town.reliefReason.equals(initialReason);
        }

        private void settle(SimControl sim, long receipts) {
            check(sim.day() == day + 1, "日账缺页：" + day + " → " + sim.day());
            day = sim.day();
            var ledger = sim.cityTrends(owner).stream().filter(trend -> trend.cityId() == city.id)
                    .flatMap(trend -> trend.days().stream()).filter(entry -> entry.day() == day).findFirst()
                    .orElseThrow(() -> new AssertionError("首都缺少第 " + day + " 天日结"));
            int pending = sim.currentState().deliveries.stream()
                    .filter(entry -> entry.cityId() == city.id && entry.owner() == owner)
                    .mapToInt(entry -> entry.crops() + entry.game()).sum();
            settledReceipts += ledger.foodProduced();
            logDay(sim, ledger, pending);
            check(receipts == settledReceipts + pending, "实物入仓累计与已结算加待结算日账不符，日 " + day);
            long supportedStock = (long) Math.max(0, settledStock) + ledger.foodProduced() - ledger.foodConsumed();
            check(ledger.foodConsumed() > 0 && ledger.food() <= supportedStock,
                    "日终库存超出实收扣耗后的余额，日 " + day + "，上限 " + supportedStock);
            check(city.food <= stockWithDelivery(ledger.food(), pending), "日结后出现无凭据库存，日 " + day);
            settledStock = ledger.food();
        }

        private void logDay(SimControl sim, CityTrend.Day ledger, int pending) {
            var reading = FoodReading.capture(sim, city);
            LOGGER.info("[realm-relief] city seed={} day={} id={} population={} stock={} produced={} consumed={} causes={} "
                            + "liveStock={} dailyNeed={} target={} wheatIn={} huntIn={} pending={} cargo={} relief={}",
                    SEED, day, city.id, city.population, ledger == null ? city.food : ledger.food(),
                    ledger == null ? "-" : ledger.foodProduced(), ledger == null ? "-" : ledger.foodConsumed(),
                    ledger == null ? "[]" : ledger.causes(), reading.stock(), CivicFood.dailyNeed(city),
                    CivicFood.reliefTarget(city, CivicWork.turnoverDays()), reading.wheat(), reading.hunt(), pending,
                    reading.cargo(), reading.relief());
        }

        private FoodReading startRelief(ServerLevel sandbox, SimControl sim) {
            var before = FoodReading.capture(sim, city);
            check(!before.relief() && before.stock() < CivicFood.reliefTarget(city, CivicWork.turnoverDays()),
                    "只有未达标且尚未执行临时增粮的首都才能启动");
            var result = CivicWork.requestFoodResult(sandbox, sim, city, true);
            check(result.accepted(), result.message());
            var after = FoodReading.capture(sim, city);
            verifyOrder(sim, before, after, "start", result.message());
            var town = sim.civic().town(city.id);
            check(after.relief() && town.reliefUntil > clock(sim) && !result.message().isBlank(), "临时增粮未启动");
            return before;
        }

        private void cancelRelief(SimControl sim) {
            var before = FoodReading.capture(sim, city);
            String reply = CivicWork.cancelRelief(sim, city);
            var after = FoodReading.capture(sim, city);
            verifyOrder(sim, before, after, "cancel", reply);
            var town = sim.civic().town(city.id);
            check(before.relief() && !after.relief() && town.reliefUntil < 0
                    && reply.startsWith("已撤回临时增粮") && reply.equals(CivicWork.reliefStatus(sim, city)),
                    "未能主动撤回仍在执行的临时增粮：" + reply);
            stop = before;
            stopDay = day;
            minAfterStock = after.stock();
        }

        private void verifyOrder(SimControl sim, FoodReading before, FoodReading after, String action, String reply) {
            LOGGER.info("[realm-relief] order day={} tick={} action={} target={} before={} after={} reply={}",
                    day, sim.trialTime(), action, CivicFood.reliefTarget(city, CivicWork.turnoverDays()), before, after, reply);
            check(before.stock() == after.stock() && before.wheat() == after.wheat() && before.hunt() == after.hunt()
                    && before.cargo() == after.cargo(), "命令即时改动了库存、入仓流水或在途实物");
        }

        void verifyResult() {
            check(completed != null, "观察窗口内未见第一次增粮因实收达标而自动结束");
            check(stop != null, "观察窗口内未完成未达标增粮的主动撤回");
            long activeReceipts = completed.receipts() - start.receipts();
            long afterReceipts = lastReceipts - stop.receipts();
            LOGGER.info("[realm-relief] summary seed={} startDay={} stopDay={} endDay={} responseTicks={} "
                            + "activeReceipts={} afterReceipts={} startStock={} completeStock={} stopStock={} endStock={} "
                            + "minActiveStock={} minAfterStock={}",
                    SEED, START_DAY, stopDay, day, responseTicks, activeReceipts, afterReceipts, start.stock(),
                    completed.stock(), stop.stock(), lastStock, minActiveStock, minAfterStock);
            check(responseTicks > 0 && responseTicks <= SimControl.TRIAL_DAY_TICKS, "启动后一天内没有派工或等待状态反馈");
            check(activeReceipts > 0 && afterReceipts > 0, "增粮或撤回后的观察窗口缺少实际入仓");
        }
    }

    private record FoodReading(int stock, int wheat, int hunt, long cargo, boolean relief) {
        long receipts() { return (long) wheat + hunt; }

        static FoodReading capture(SimControl sim, City city) {
            var town = sim.civic().town(city.id);
            long cargo = sim.civic().jobs().stream()
                    .filter(job -> job.cityId == city.id && job.owner == city.polityId && job.active() && job.item.equals("GRAIN"))
                    .mapToLong(job -> job.amount).sum();
            var huntCargo = sim.civic().huntCargo(city.id);
            if (huntCargo != null && huntCargo.owner() == city.polityId) cargo += huntCargo.amount();
            return new FoodReading(city.food, town == null ? 0 : town.grain, town == null ? 0 : town.game,
                    cargo, town != null && town.relief);
        }
    }

    private static long clock(SimControl sim) {
        return sim.day() * SimControl.TRIAL_DAY_TICKS + sim.trialTime();
    }

    private static long stockWithDelivery(int stock, long delivered) {
        return delivered > 0 ? Math.max(0, stock) + delivered : stock;
    }

    private static void finish(GameTestHelper helper, MinecraftServer server, TrialOpening opening,
                               SandboxParams previous, Throwable failure) {
        try {
            opening.close(server);
            if (GameService.isTrial(server)) GameService.end(server);
        } catch (RuntimeException cleanupFailure) {
            if (failure == null) failure = cleanupFailure;
            else failure.addSuppressed(cleanupFailure);
        } finally {
            GameService.resetForTesting(server);
            CityBuilder.forceActive(server, false);
            SimHost.clearSaved(server);
            SimHost.reset(server);
            SandboxParams.set(previous);
        }
        if (failure == null) helper.succeed();
        else {
            LOGGER.error("[realm-relief] failure seed=" + SEED, failure);
            helper.fail("河湖增粮对照：" + failure.getMessage());
        }
    }

    private static void checkOutcome(GameService.Outcome outcome) {
        check(outcome.ok(), outcome.message());
    }

    private static void check(boolean condition, String reason) {
        if (!condition) throw new AssertionError(reason);
    }
}
