package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Objects;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.*;
import com.yumo233.worldbox.sim.CivicJob.Kind;
import com.yumo233.worldbox.sim.CivicJob.Stage;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

/** 将已授权的城市需求交给在场居民。发布、取货、签收分别发生在不同的服务端刻。 */
public final class CivicWork {
    private static final int TIMEOUT = SimControl.TRIAL_DAY_TICKS * 3;
    private static final int ROUTE_RETRY = 20;
    private CivicWork() {}

    public static String describe(CivicJob j) {
        String worker = j.lastWorker > 0 ? "居民" + j.lastWorker + "，" : "";
        String status = switch (j.stage) {
            case QUEUED -> "已登记，待核实工地和人手。";
            case OUTBOUND -> worker + "前往工地。";
            case WORKING -> worker + "已到场，正在劳动。";
            case RETURNING -> worker + "携带 " + j.amount + " 份" + item(j.item) + "返城，尚未交清。" + j.reason;
            case BLOCKED -> "暂时受阻。" + j.reason;
            case DONE, CANCELLED -> worker + j.reason;
        };
        return "#" + j.id + " " + j.title() + j.location() + "，" + status;
    }

    private static String item(String item) {
        return switch (item) {
            case "WOOD" -> "木材"; case "STONE" -> "石料"; case "GRAIN" -> "粮食";
            case "IRON" -> "铁"; case "COAL" -> "煤"; case "DIAMOND" -> "钻石"; default -> "物资";
        };
    }

    public static String request(ServerLevel level, SimControl sim, City city, Kind kind, CivicArea site, String clause) {
        if (!sim.usesPhysicalFood() || !SandboxDimension.isSandbox(level) || sim.city(city.id) != city || city.population <= 0)
            throw new IllegalArgumentException("需要选择本局有居民的出发城。");
        if (site == null) site = TimberOrder.direction(city, clause);
        if (site == null) site = CivicArea.near(city);
        if (site.point() && (Math.abs((long) site.x0() - city.x) > HarvestSite.SEARCH_RADIUS
                || Math.abs((long) site.z0() - city.z) > HarvestSite.SEARCH_RADIUS))
            return "目标超过" + city.name + "居民的往返范围，请改选更近的出发城。";
        var book = sim.civic();
        var town = book.manage(city);
        if (kind == Kind.WOOD) town.stopWood = false;
        if (kind == Kind.ORE) town.stopOre = false;
        String preferred = kind != Kind.ORE ? "" : clause.contains("铁") ? "IRON" : clause.contains("煤") ? "COAL"
                : clause.contains("钻石") ? "DIAMOND" : "";
        for (var old : new ArrayList<>(book.jobs())) {
            if (old.cityId != city.id || old.owner != city.polityId || !old.active() || old.kind != kind) continue;
            if (old.area.equals(site) && old.preferred.equals(preferred) && !old.stopAfterDelivery) {
                old.automatic = false;
                return "已有这项安排。" + describe(old);
            }
            if (kind == Kind.FARM || (!site.point() && !clause.matches(".*(?:改|换|别去|重新).*"))) continue;
            if (old.hasCargo()) old.stopAfterDelivery = true;
            else cancel(level, book, old, "改令后已停止原任务。");
        }
        CivicJob j = enqueue(sim, city, kind, site, false, false, preferred);
        if (kind == Kind.FARM && !CivicFarms.available(level, city)) {
            book.retry(j, CivicFarms.status(level, city));
        }
        return describe(j);
    }

    public static String stop(ServerLevel level, SimControl sim, City city, Kind kind, boolean automaticOnly) {
        int stopped = 0, pending = 0;
        for (var j : sim.civic().jobs()) {
            if (!j.active() || j.kind != kind || j.owner != city.polityId || j.cityId != city.id
                    || automaticOnly && !j.automatic) continue;
            if (j.hasCargo()) { j.stopAfterDelivery = true; pending++; }
            else { cancel(level, sim.civic(), j, "已依令停止。"); stopped++; }
        }
        return "已停下 " + stopped + " 项" + (kind == Kind.WOOD ? "伐木" : "采矿") + "。"
                + (pending == 0 ? "" : "另有 " + pending + " 人先把已经采下的货送回。");
    }

    public static String requestFood(ServerLevel level, SimControl sim, City city, boolean emergency) {
        if (!emergency) return request(level, sim, city, Kind.FARM, null, "种地");
        var town = sim.civic().manage(city);
        town.relief = true;
        if (CivicFarms.available(level, city)) return request(level, sim, city, Kind.FARM, null, "救荒");
        if (FoodOrder.hunting(sim, city)) return FoodOrder.report(sim, city);
        if (!town.stopHunt) {
            try { return CivicFarms.status(level, city) + FoodOrder.run(level, sim, city, "hunt"); }
            catch (IllegalArgumentException unavailable) { town.issue = unavailable.getMessage(); }
        }
        return CivicFarms.status(level, city) + (town.stopHunt ? "遵照停猎令。" : town.issue) + "已在跟进粮食缺口。";
    }

    static CivicJob enqueue(SimControl sim, City city, Kind kind, CivicArea area, boolean automatic, boolean urgent, String preferred) {
        var j = sim.civic().post(city, kind, area, automatic, urgent);
        j.preferred = Objects.requireNonNullElse(preferred, "");
        if (kind == Kind.FARM) j.item = "GRAIN";
        WorldBoxMod.LOGGER.info("[worldbox] 民生登记 工单={} 城={} 类别={} 范围={} 自动={}", j.id, city.id, kind, area, automatic);
        return j;
    }

    static void stock(ServerLevel level, SimControl sim, City city, boolean wood, boolean stone, boolean urgent) {
        var book = sim.civic();
        var t = book.town(city.id);
        if (t == null || t.owner != city.polityId || t.conserve && !urgent || sim.speed() == 0) return;
        if (wood && !t.stopWood && !busy(book, city, Kind.WOOD)) {
            enqueue(sim, city, Kind.WOOD, CivicArea.near(city), true, urgent, "");
        } else if (stone && !busy(book, city, Kind.STONE)) {
            enqueue(sim, city, Kind.STONE, CivicArea.near(city), true, urgent, "");
        }
    }

    private static boolean busy(CivicBook book, City c, Kind kind) {
        int count = 0;
        for (CivicJob job : book.jobs()) if (job.cityId == c.id && job.active()) {
            if (job.kind == kind || ++count >= 20) return true;
        }
        return false;
    }

    @SubscribeEvent
    public static void onTick(ServerTickEvent.Post event) {
        var server = event.getServer();
        SimControl sim = SimHost.peek(server);
        if (sim == null || !sim.usesPhysicalFood() || sim.speed() <= 0 || sim.ending() != null
                || GameService.state(server).phase() != GamePhase.RUNNING) return;
        ServerLevel level = server.getLevel(SandboxDimension.KEY);
        if (level != null) tick(level, sim);
    }

    static void tick(ServerLevel level, SimControl sim) {
        var book = sim.civic();
        long now = level.getGameTime();
        FoodOrder.tickHunts(level, sim);
        CivicPresence.tick(level, sim);
        for (var j : book.jobs()) {
            if (!j.active()) continue;
            var city = sim.city(j.cityId);
            if (city == null || city.polityId != j.owner || city.population < 1) {
                cancel(level, book, j, "出发城已失效，原任务结束。");
            } else if (j.assigned()) {
                advance(level, sim, city, j, now);
            } else if (j.waitTicks > 0) j.waitTicks--;
        }
        if (now % 5 != 0) return;
        int budget = 2;
        for (var city : sim.cities()) {
            if (!book.managed(city.id) || city.population <= 0) continue;
            var town = book.manage(city);
            if (town.lastDay != sim.day() || sim.trialTime() % SimControl.TRIAL_HOUR_TICKS < 5 * sim.speed()) {
                if (town.lastDay != sim.day()) {
                    WorldBoxMod.LOGGER.info("[worldbox] 经营日账 日={} 城={} 人口={} 存粮={} 日耗={} 木={} 煤={} 铁={} 钻石={} 科技={} 累计交货木={} 煤={} 铁={} 钻石={} 麦={} 猎={} 保粮={}",
                            sim.day(), city.id, city.population, city.food, CivicFood.dailyNeed(city), city.wood, city.coal, city.iron, city.diamond, city.tech,
                            town.wood, town.coal, town.iron, town.diamond, town.grain, town.game, town.conserve);
                }
                if (book.jobs().stream().filter(j -> j.cityId == city.id && j.active()).count() < 22)
                    CivicPlanner.tick(level, sim, city, town);
            }
            if (budget <= 0) continue;
            for (var j : book.available(city.id)) {
                if (j.automatic && j.kind == Kind.ORE && (town.conserve || town.stopOre || !town.industry
                        || city.food < 3L * CivicFood.dailyNeed(city))) continue;
                if (budget-- <= 0) break;
                start(level, sim, city, j);
            }
        }
    }

    private static void start(ServerLevel level, SimControl sim, City city, CivicJob job) {
        var book = sim.civic();
        boolean found = job.kind == Kind.FARM ? CivicFarms.locate(level, sim, city, job)
                : CivicHarvest.locate(level, sim, city, job);
        if (!found) { delay(level, book, job, job.reason); return; }
        job.locked = true;
        if (book.reserved(job.x, job.z, job.id)) { delay(level, book, job, "这里已有居民在工作。"); return; }
        var resident = CivicLabour.choose(level, sim, city, job);
        if (resident == null || !book.claim(job, resident.getResidentId())) {
            delay(level, book, job, "正在等能安全接活的居民。");
            return;
        }
        remember(resident, job);
        WorldBoxMod.LOGGER.info("[worldbox] 居民接单 工单={} 居民={} 从={} 目标={} 站位={} 物资={}",
                job.id, job.worker, resident.blockPosition(), new BlockPos(job.x,job.y,job.z), foot(job), job.item);
        CivicLabour.move(resident, foot(job), job.kind == Kind.WOOD);
    }

    private static void remember(AbstractResident r, CivicJob job) {
        if (!r.onGround() && Double.isFinite(job.lastY)) return;
        job.lastX = r.getX(); job.lastY = r.getY(); job.lastZ = r.getZ();
    }
    private static BlockPos foot(CivicJob j) { return new BlockPos(j.footX, j.footY, j.footZ); }
    private static boolean arrived(AbstractResident r, BlockPos p) {
        return r.onGround() && ConstructionCrewRules.arrived(r.getX() - p.getX() - 0.5,
                r.getY() - p.getY(), r.getZ() - p.getZ() - 0.5);
    }

    private static void release(ServerLevel level, CivicJob job) {
        var worker = job.worker > 0 ? CivicPresence.find(level, job.worker) : null;
        if (worker != null) CivicLabour.release(worker);
    }
    private static void cancel(ServerLevel level, CivicBook book, CivicJob job, String why) {
        release(level, job);
        if (job.hasCargo()) {
            why += "未送达的" + job.amount + "份" + item(job.item) + "未入库。";
            job.amount = 0;
        }
        book.close(job, false, why);
        WorldBoxMod.LOGGER.info("[worldbox] 工单结束 {}", describe(job));
    }
    private static void delay(ServerLevel level, CivicBook book, CivicJob job, String why) {
        release(level, job);
        if (job.failures >= (job.automatic ? 3 : 7)) {
            cancel(level, book, job, "多次尝试仍未办成。" + why);
        } else {
            book.retry(job, why);
            if (job.failures == 1) WorldBoxMod.LOGGER.info("[worldbox] 工单暂缓 {}", describe(job));
        }
    }

    private static void advance(ServerLevel level, SimControl sim, City city, CivicJob j, long now) {
        var book = sim.civic();
        var person = sim.resident(j.worker);
        if (person == null || person.cityId != city.id || person.duty != ResidentDuty.CITIZEN || person.childAt(sim.day())) {
            if (j.hasCargo()) cancel(level, book, j, "原搬运人已离岗。");
            else delay(level, book, j, "原居民离岗，须重新安排人手。");
            return;
        }
        var r = CivicPresence.find(level, j.worker);
        if (r == null) {
            if (!j.hasCargo() && ++j.waitTicks >= TIMEOUT) delay(level, book, j, "无法核实居民位置。");
            else if (j.hasCargo()) book.change(j, Stage.RETURNING, "正在核实搬运人位置。");
            return;
        }
        remember(r, j);
        if (!CivicLabour.fit(r)) {
            if (j.hasCargo()) { CivicLabour.release(r); book.change(j, Stage.RETURNING, "避险后继续送回。"); }
            else delay(level, book, j, "现场有危险或居民需要休息。");
            return;
        }
        if (j.hasCargo()) { deliver(level, sim, city, j, r, now); return; }
        if (++j.waitTicks >= TIMEOUT) { delay(level, book, j, "通路受阻，需重查落脚点。"); return; }
        var feet = foot(j);
        if (r.civicRouteBlocked(feet)) {
            delay(level, book, j, "路上有他国保护区，正在重查路线。");
            return;
        }
        if (!arrived(r, feet)) {
            j.progress = 0;
            book.change(j, Stage.OUTBOUND, "");
            CivicLabour.move(r, feet, j.kind == Kind.WOOD);
            return;
        }
        book.change(j, Stage.WORKING, "");
        CivicLabour.move(r, feet, j.kind == Kind.WOOD);
        r.getLookControl().setLookAt(j.x + 0.5, j.y + 0.5, j.z + 0.5);
        if (j.progress % 10 == 0) { r.swing(InteractionHand.MAIN_HAND); r.gesture(false); }
        if (++j.progress < (j.kind == Kind.FARM ? 20 : j.kind == Kind.WOOD ? 40 : 50)) return;
        int amount = j.kind == Kind.FARM ? CivicFarms.work(level, sim, city, j) : CivicHarvest.take(level, sim, city, j);
        if (amount <= 0) {
            if (j.kind == Kind.FARM && j.reason.startsWith("已实际补种")) {
                CivicLabour.release(r); book.close(j, true, j.reason);
            } else delay(level, book, j, j.reason);
            return;
        }
        j.amount = amount; j.waitTicks = 0; j.progress = 0;
        j.footY = Integer.MIN_VALUE;
        book.change(j, Stage.RETURNING, "");
        WorldBoxMod.LOGGER.info("[worldbox] 现场取货 工单={} 居民={} 位置={} 目标={} 来源格数={} 数量={} 物资={} 尚未入库",
                j.id, j.worker, r.blockPosition(), new BlockPos(j.x,j.y,j.z), j.sourceBlocks.length, j.amount, j.item);
        CivicLabour.release(r);
    }

    private static void deliver(ServerLevel level, SimControl sim, City city, CivicJob j, AbstractResident r, long now) {
        var book = sim.civic();
        if (j.waitTicks > 0) { j.waitTicks--; return; }
        if (j.footY == Integer.MIN_VALUE || ++j.progress >= TIMEOUT) {
            var home = HuntReturn.dropPoint(level, city, r);
            j.progress = 0;
            if (home == null) {
                j.footY = Integer.MIN_VALUE; j.waitTicks = ROUTE_RETRY;
                book.change(j, Stage.RETURNING, "等待城内交货点可以通行。"); return;
            }
            j.footX = home.getX(); j.footY = home.getY(); j.footZ = home.getZ();
        }
        if (r.civicRouteBlocked(foot(j))) {
            CivicLabour.release(r);
            j.footY = Integer.MIN_VALUE; j.waitTicks = ROUTE_RETRY;
            book.change(j, Stage.RETURNING, "回程遇到他国保护区，等待安全路线。");
            return;
        }
        if (!arrived(r, foot(j))) { CivicLabour.move(r, foot(j), false); return; }
        if (j.verifySource && !CivicRecovery.reconcile(level, sim, j)) { j.waitTicks = ROUTE_RETRY; return; }
        j.verifySource = false;
        if (CivicRecovery.deposit(sim, city, j) <= 0 || j.hasCargo()) {
            j.waitTicks = ROUTE_RETRY;
            book.change(j, Stage.RETURNING, "仓位不足，剩余货物尚未卸下。"); return;
        }
        CivicLabour.release(r);
        book.close(j, true, "已交回 " + j.delivered + " 份" + item(j.item) + "。" + (j.stopAfterDelivery ? "未再出发。" : ""));
    }
}
