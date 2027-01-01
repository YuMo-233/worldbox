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

    /** Whether this request can advance an ordered batch. An accepted job may still be waiting for workers. */
    public record Result(boolean accepted, String message) {
        public static Result accepted(String message) { return new Result(true, message); }
        public static Result blocked(String message) { return new Result(false, message); }
    }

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
        return requestResult(level, sim, city, kind, site, clause).message();
    }

    public static Result requestResult(ServerLevel level, SimControl sim, City city, Kind kind, CivicArea site, String clause) {
        return requestResult(level, sim, city, kind, site, clause, "");
    }

    public static Result requestFarm(ServerLevel level, SimControl sim, City city, CivicArea site, boolean harvest) {
        var action = harvest ? CivicStrategy.Action.HARVEST : CivicStrategy.Action.SOW;
        return requestResult(level, sim, city, Kind.FARM, site, "", action.name());
    }

    private static Result requestResult(ServerLevel level, SimControl sim, City city, Kind kind, CivicArea site,
                                        String clause, String farmPreference) {
        if (!sim.usesPhysicalFood() || !SandboxDimension.isSandbox(level) || !validCity(sim, city))
            throw new IllegalArgumentException("需要选择本局有居民的出发城。");
        if (site == null) site = TimberOrder.direction(city, clause);
        if (site == null) site = CivicArea.near(city);
        if (site.point() && (Math.abs((long) site.x0() - city.x) > HarvestSite.SEARCH_RADIUS
                || Math.abs((long) site.z0() - city.z) > HarvestSite.SEARCH_RADIUS))
            return Result.blocked("目标超过" + city.name + "居民的往返范围，请改选更近的出发城。");
        var book = sim.civic();
        var town = book.manage(city);
        if (kind == Kind.WOOD) town.stopWood = false;
        if (kind == Kind.ORE) town.stopOre = false;
        String preferred = kind != Kind.ORE ? farmPreference : clause.contains("铁") ? "IRON" : clause.contains("煤") ? "COAL"
                : clause.contains("钻石") ? "DIAMOND" : "";
        for (var old : new ArrayList<>(book.jobs())) {
            if (old.cityId != city.id || old.owner != city.polityId || !old.active() || old.kind != kind) continue;
            if (old.area.equals(site) && old.preferred.equals(preferred) && !old.stopAfterDelivery) {
                old.automatic = false;
                return jobResult(old, "已有这项安排。");
            }
            if (kind == Kind.FARM || (!site.point() && !clause.matches(".*(?:改|换|别去|重新).*"))) continue;
            if (old.hasCargo()) old.stopAfterDelivery = true;
            else cancel(level, sim, old, "改令后已停止原任务。");
        }
        CivicJob j = enqueue(sim, city, kind, site, false, false, preferred);
        if (kind == Kind.FARM && !CivicFarms.available(level, city, j)) {
            book.retry(j, CivicFarms.unavailable(level, city, j));
        }
        return jobResult(j, "");
    }

    private static Result jobResult(CivicJob job, String prefix) {
        return new Result(job.stage != Stage.BLOCKED, prefix + describe(job));
    }

    public static String stop(ServerLevel level, SimControl sim, City city, Kind kind, boolean automaticOnly) {
        int stopped = 0, pending = 0;
        for (var j : sim.civic().jobs()) {
            if (!j.active() || j.kind != kind || j.owner != city.polityId || j.cityId != city.id
                    || automaticOnly && !j.automatic) continue;
            if (j.hasCargo()) { j.stopAfterDelivery = true; pending++; }
            else { cancel(level, sim, j, "已依令停止。"); stopped++; }
        }
        return "已停下 " + stopped + " 项" + (kind == Kind.WOOD ? "伐木" : "采矿") + "。"
                + (pending == 0 ? "" : "另有 " + pending + " 人先把已经采下的货送回。");
    }

    public static String requestFood(ServerLevel level, SimControl sim, City city, boolean emergency) {
        return requestFoodResult(level, sim, city, emergency).message();
    }

    public static Result requestFoodResult(ServerLevel level, SimControl sim, City city, boolean emergency) {
        if (!emergency) return requestResult(level, sim, city, Kind.FARM, null, "种地");
        if (!sim.usesPhysicalFood() || !SandboxDimension.isSandbox(level) || !validCity(sim, city)) {
            throw new IllegalArgumentException("需要选择本局有居民的出发城。");
        }
        var town = sim.civic().manage(city);
        town.relief = true;
        if (CivicFarms.available(level, city)) return requestResult(level, sim, city, Kind.FARM, null, "救荒");
        if (FoodOrder.hunting(sim, city)) return Result.accepted(FoodOrder.report(sim, city));
        if (!town.stopHunt) {
            try { return Result.accepted(CivicFarms.status(level, city) + FoodOrder.run(level, sim, city, "hunt")); }
            catch (IllegalArgumentException unavailable) { town.issue = unavailable.getMessage(); }
        }
        return Result.blocked(CivicFarms.status(level, city) + (town.stopHunt ? "遵照停猎令。" : town.issue) + "已在跟进粮食缺口。");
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
        if (t == null || t.owner != city.polityId || t.conserve && !urgent || sim.speed() <= 0
                || !validCity(sim, city)) return;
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
        ServerLevel level = server.getLevel(SandboxDimension.KEY);
        if (level == null) return;
        SimControl sim = SimHost.peek(server);
        if (sim == null || !sim.usesPhysicalFood()) {
            CivicPresence.stop(level);
            return;
        }
        if (sim.speed() <= 0 || sim.ending() != null || GameService.state(server).phase() != GamePhase.RUNNING) {
            for (var job : sim.civic().jobs()) if (job.assigned()) releaseEntity(level, sim, job);
            CivicPresence.stop(level);
            return;
        }
        tick(level, sim);
    }

    static boolean validCity(SimControl sim, City city) {
        return city != null && sim.city(city.id) == city && city.population > 0
                && city.polityId > 0 && sim.polity(city.polityId) != null && !sim.relocating(city.id);
    }

    static void tick(ServerLevel level, SimControl sim) {
        var book = sim.civic();
        int ticks = sim.speed();
        if (ticks <= 0) return;
        for (City city : sim.cities()) {
            if (!validCity(sim, city)) continue;
            var old = book.town(city.id);
            if (old == null || old.owner != city.polityId) {
                book.manage(city).industry = true;
            }
        }

        CivicPresence.tick(level, sim);
        FoodOrder.tickHunts(level, sim);
        HuntFollowUp.tick(level, sim);
        int assigned = 0;
        for (var job : book.jobs()) {
            if (!job.active()) continue;
            City city = sim.city(job.cityId);
            if (!validCity(sim, city) || city.polityId != job.owner) {
                String why = city != null && sim.relocating(city.id) ? "出发城正在迁移，原任务结束。"
                        : "出发城已失效，原任务结束。";
                cancel(level, sim, job, why);
            } else if (job.assigned()) {
                advance(level, sim, city, job, ticks);
                if (job.assigned()) assigned++;
            } else if (job.waitTicks > 0) job.waitTicks = Math.max(0, job.waitTicks - ticks);
        }
        int now = level.getServer().getTickCount();
        if (now % 5 != 0) return;
        int budget = Math.min(2, CivicPresence.WORKER_LIMIT - assigned);
        var cities = sim.cities().stream().filter(city -> validCity(sim, city)).toList();
        if (cities.isEmpty()) return;
        int start = Math.floorMod(now / 5, cities.size());
        for (int i = 0; i < cities.size(); i++) {
            City city = cities.get((start + i) % cities.size());
            boolean near = CivicPresence.nearPlayer(level, city.x, city.z);
            if (!near && !CivicPresence.isDispatchCity(level, city.id)) continue;
            var town = book.town(city.id);
            if (town.lastDay != sim.day()) {
                WorldBoxMod.LOGGER.info("[worldbox] 经营日账 日={} 城={} 人口={} 存粮={} 日耗={} 木={} 煤={} 铁={} 钻石={} 科技={} 累计交货木={} 煤={} 铁={} 钻石={} 麦={} 猎={} 保粮={}",
                        sim.day(), city.id, city.population, city.food, CivicFood.dailyNeed(city), city.wood, city.coal, city.iron, city.diamond, city.tech,
                        town.wood, town.coal, town.iron, town.diamond, town.grain, town.game, town.conserve);
            }
            var jobs = book.jobs().stream().filter(j -> j.cityId == city.id && j.active()).toList();
            if (jobs.size() < 22) CivicPlanner.tick(level, sim, city, town);
            if (budget <= 0) continue;
            long cityWorkers = jobs.stream().filter(CivicJob::assigned).count();
            for (var job : book.available(city.id)) {
                int cityLimit = job.kind == Kind.FARM ? 4 : 2;
                if (cityWorkers >= cityLimit) continue;
                if (job.automatic && job.kind == Kind.ORE && (town.stopOre || !town.industry
                        || city.food < 2L * CivicFood.dailyNeed(city))) continue;
                if (start(level, sim, city, job)) budget--;
                break;
            }
        }
    }

    private static boolean start(ServerLevel level, SimControl sim, City city, CivicJob job) {
        var book = sim.civic();
        if (!level.hasChunkAt(new BlockPos(city.x, 0, city.z))) return false;
        if (job.locked || job.area.point()) {
            var target = new BlockPos(job.locked ? job.x : job.area.x0(), 0, job.locked ? job.z : job.area.z0());
            if (!level.hasChunkAt(target)) return false;
        }
        boolean found = job.kind == Kind.FARM ? CivicFarms.locate(level, sim, city, job)
                : CivicHarvest.locate(level, sim, city, job);
        if (!found) { delay(level, sim, job, job.reason); return false; }
        job.locked = true;
        if (book.reserved(job.x, job.z, job.id)) {
            delay(level, sim, job, "这里已有居民在工作。");
            return false;
        }
        var entity = CivicLabour.choose(level, sim, city, job);
        if (entity != null && book.claim(job, entity.getResidentId())) {
            remember(entity, job);
            CivicLabour.move(entity, foot(job), job.kind == Kind.WOOD);
        } else {
            var resident = CivicLabour.chooseFromRoster(level, sim, city, job);
            var departure = resident == null ? null : CivicRemoteRoute.departure(level, sim, city, resident);
            if (departure == null || !book.claim(job, resident.id)) {
                delay(level, sim, job, "正在等能安全接活的居民和出发脚位。");
                return false;
            }
            if (!CivicRemoteRoute.place(sim, city, resident, job, departure, ResidentActivity.SEEKING_WORK)) {
                delay(level, sim, job, "接单时居民状态有变，等待重新派工。");
                return false;
            }
        }
        job.remaining = 1;
        WorldBoxMod.LOGGER.info("[worldbox] 居民接单 工单={} 居民={} 从=({},{},{}) 目标={} 站位={} 物资={}",
                job.id, job.worker, job.lastX, job.lastY, job.lastZ, new BlockPos(job.x, job.y, job.z), foot(job), job.item);
        return true;
    }

    private static boolean remember(AbstractResident worker, CivicJob job) {
        if (!worker.onGround() && Double.isFinite(job.lastY)) return false;
        boolean moved = !Double.isFinite(job.lastX) || Math.hypot(worker.getX() - job.lastX, worker.getZ() - job.lastZ) > 0.02;
        job.lastX = worker.getX();
        job.lastY = worker.getY();
        job.lastZ = worker.getZ();
        return moved;
    }

    private static BlockPos foot(CivicJob job) { return new BlockPos(job.footX, job.footY, job.footZ); }

    private static boolean arrived(AbstractResident worker, BlockPos feet) {
        return worker.onGround() && ConstructionCrewRules.arrived(worker.getX() - feet.getX() - 0.5,
                worker.getY() - feet.getY(), worker.getZ() - feet.getZ() - 0.5);
    }

    private static void releaseEntity(ServerLevel level, SimControl sim, CivicJob job) {
        var worker = CivicPresence.live(level, sim, sim.resident(job.worker));
        if (worker != null) CivicLabour.release(worker);
    }

    private static void release(ServerLevel level, SimControl sim, CivicJob job) {
        releaseEntity(level, sim, job);
        CivicRemoteRoute.release(sim, job);
    }

    private static void cancel(ServerLevel level, SimControl sim, CivicJob job, String why) {
        release(level, sim, job);
        if (job.hasCargo()) {
            why += "未送达的" + job.amount + "份" + item(job.item) + "未入库。";
            job.amount = 0;
        }
        sim.civic().close(job, false, why);
        WorldBoxMod.LOGGER.info("[worldbox] 工单结束 {}", describe(job));
    }

    private static void delay(ServerLevel level, SimControl sim, CivicJob job, String why) {
        if (job.failures >= (job.automatic ? 3 : 7)) {
            cancel(level, sim, job, "多次尝试仍未办成。" + why);
        } else {
            release(level, sim, job);
            sim.civic().retry(job, why);
            if (job.failures == 1) WorldBoxMod.LOGGER.info("[worldbox] 工单暂缓 {}", describe(job));
        }
    }

    private static void advance(ServerLevel level, SimControl sim, City city, CivicJob job, int ticks) {
        var person = sim.resident(job.worker);
        if (!CivicLabour.eligible(sim, city, person)) {
            if (job.hasCargo()) cancel(level, sim, job, "原搬运人已离岗或死亡。");
            else delay(level, sim, job, "原居民离岗或死亡，须重新安排人手。");
            return;
        }
        if (!CivicPresence.isWorking(level, job)) return;
        var worker = CivicPresence.live(level, sim, person);
        if (worker != null && !CivicPresence.nearPlayer(level, worker.getX(), worker.getZ())
                && worker.onGround() && !worker.isPassenger() && CivicLabour.fit(worker)) {
            remember(worker, job);
            CivicLabour.release(worker);
            worker.discard();
            worker = null;
        }
        boolean moved = worker != null && remember(worker, job);
        boolean remote = worker == null && !CivicPresence.nearPlayer(level, job.lastX, job.lastZ);
        if (!Double.isFinite(job.lastY) && remote) {
            var departure = CivicRemoteRoute.departure(level, sim, city, person);
            if (departure == null || job.hasCargo()
                    || !CivicRemoteRoute.place(sim, city, person, job, departure, ResidentActivity.SEEKING_WORK)) {
                waitForWorker(level, sim, job, ticks, "未能核实居民原有脚位。");
                return;
            }
        }
        if ((!remote && worker == null) || (worker != null && !CivicLabour.fit(worker))) {
            if (worker != null) CivicLabour.release(worker);
            waitForWorker(level, sim, job, ticks, "居民在避险、休息或等待恢复原位。");
            return;
        }
        if (job.hasCargo()) {
            deliver(level, sim, city, person, job, worker, moved, ticks);
            return;
        }
        if (worker != null && worker.civicRouteBlocked(foot(job))) {
            delay(level, sim, job, "路上有他国保护区，正在重查路线。");
            return;
        }
        var result = move(level, sim, city, person, job, worker, moved, ResidentActivity.SEEKING_WORK, ticks);
        if (result != CivicRemoteRoute.Movement.ARRIVED) {
            job.progress = 0;
            sim.civic().change(job, Stage.OUTBOUND, job.reason);
            if (result == CivicRemoteRoute.Movement.MOVED) job.waitTicks = 0;
            else waitForWorker(level, sim, job, ticks, "工地通路受阻或仍在加载。");
            if (result == CivicRemoteRoute.Movement.BLOCKED && job.assigned()) {
                // 已完成多轮寻路仍不通，空手者尽快让出抢收名额。带货返仓不走这条分支。
                if (remote && job.waitTicks >= ROUTE_RETRY * 3) {
                    delay(level, sim, job, "去程受阻，改派可达的居民。");
                } else job.remaining = ROUTE_RETRY;
            }
            return;
        }
        job.waitTicks = 0;
        sim.civic().change(job, Stage.WORKING, "");
        if (worker != null) {
            CivicLabour.move(worker, foot(job), job.kind == Kind.WOOD);
            worker.getLookControl().setLookAt(job.x + 0.5, job.y + 0.5, job.z + 0.5);
            if (job.progress / 10 != (job.progress + ticks) / 10 || job.progress == 0) {
                worker.swing(InteractionHand.MAIN_HAND);
                worker.gesture(false);
            }
        }
        job.progress += ticks;
        if (job.progress < (job.kind == Kind.FARM ? 20 : job.kind == Kind.WOOD ? 40 : 50)) return;
        int amount = job.kind == Kind.FARM ? CivicFarms.work(level, sim, city, job) : CivicHarvest.take(level, sim, city, job);
        if (amount <= 0) {
            if (job.kind == Kind.FARM && job.reason.startsWith("已实际补种")) {
                release(level, sim, job);
                sim.civic().close(job, true, job.reason);
            } else delay(level, sim, job, job.reason);
            return;
        }
        job.amount = amount;
        job.waitTicks = 0;
        job.progress = 0;
        job.footY = Integer.MIN_VALUE;
        job.remaining = 1;
        sim.civic().change(job, Stage.RETURNING, "");
        WorldBoxMod.LOGGER.info("[worldbox] 现场取货 工单={} 居民={} 位置=({},{},{}) 目标={} 来源格数={} 数量={} 物资={} 尚未入库",
                job.id, job.worker, job.lastX, job.lastY, job.lastZ, new BlockPos(job.x, job.y, job.z),
                job.sourceBlocks.length, job.amount, job.item);
        if (worker != null) CivicLabour.release(worker);
    }

    private static CivicRemoteRoute.Movement move(ServerLevel level, SimControl sim, City city, Resident person,
            CivicJob job, AbstractResident worker, boolean moved, ResidentActivity activity, int ticks) {
        if (worker != null) {
            if (arrived(worker, foot(job))) return CivicRemoteRoute.Movement.ARRIVED;
            CivicLabour.move(worker, foot(job), job.kind == Kind.WOOD && !job.hasCargo());
            return moved ? CivicRemoteRoute.Movement.MOVED : CivicRemoteRoute.Movement.WAITING;
        }
        if (job.remaining > 1) {
            job.remaining = Math.max(1, job.remaining - ticks);
            return CivicRemoteRoute.Movement.WAITING;
        }
        if (!job.hasCargo() && job.stage == Stage.WORKING) {
            activity = switch (job.kind) {
                case FARM -> ResidentActivity.FARMING;
                case WOOD -> ResidentActivity.WOODCUTTING;
                case STONE, ORE -> ResidentActivity.MINING;
            };
        }
        var result = CivicRemoteRoute.move(level, sim, city, person, job, foot(job), activity, ticks);
        if (result == CivicRemoteRoute.Movement.ARRIVED) {
            CivicRemoteRoute.place(sim, city, person, job, foot(job), activity);
        }
        return result;
    }

    private static void waitForWorker(ServerLevel level, SimControl sim, CivicJob job, int ticks, String why) {
        if (job.hasCargo()) {
            if ((job.progress += ticks) >= TIMEOUT) cancel(level, sim, job, why);
            else sim.civic().change(job, Stage.RETURNING, why);
        } else if ((job.waitTicks += ticks) >= TIMEOUT) {
            delay(level, sim, job, why);
        } else sim.civic().change(job, job.stage, why);
    }

    private static void deliver(ServerLevel level, SimControl sim, City city, Resident person, CivicJob job,
                                AbstractResident worker, boolean moved, int ticks) {
        var book = sim.civic();
        if (job.waitTicks > 0) {
            job.waitTicks = Math.max(0, job.waitTicks - ticks);
            boolean atDepot = job.footY != Integer.MIN_VALUE && (worker == null
                    ? BlockPos.containing(job.lastX, job.lastY + 0.125, job.lastZ).equals(foot(job))
                    : arrived(worker, foot(job)));
            if (atDepot) job.progress = 0;
            else waitForWorker(level, sim, job, ticks, job.reason);
            return;
        }
        if (job.footY == Integer.MIN_VALUE) {
            var home = worker == null ? CivicRemoteRoute.depot(level, sim, city, person, job) : HuntReturn.dropPoint(level, city, worker);
            if (home == null) {
                job.waitTicks = ROUTE_RETRY;
                waitForWorker(level, sim, job, ticks, "等待城内交货点可以通行。");
                return;
            }
            job.footX = home.getX();
            job.footY = home.getY();
            job.footZ = home.getZ();
        }
        if (worker != null && worker.civicRouteBlocked(foot(job))) {
            CivicLabour.release(worker);
            job.footY = Integer.MIN_VALUE;
            job.waitTicks = ROUTE_RETRY;
            waitForWorker(level, sim, job, ticks, "回程遇到他国保护区，等待安全路线。");
            return;
        }
        var result = move(level, sim, city, person, job, worker, moved, ResidentActivity.CARRYING, ticks);
        if (result != CivicRemoteRoute.Movement.ARRIVED) {
            if (result == CivicRemoteRoute.Movement.MOVED) {
                job.progress = 0;
                book.change(job, Stage.RETURNING, "");
            } else {
                if (result == CivicRemoteRoute.Movement.BLOCKED) {
                    job.footY = Integer.MIN_VALUE;
                    job.waitTicks = ROUTE_RETRY;
                }
                waitForWorker(level, sim, job, ticks, "回程待查通路或区块加载。");
            }
            return;
        }
        // 抵达交货点后，核验和卸货的等待不再计作回程受阻。
        job.progress = 0;
        if (job.verifySource && !CivicRecovery.reconcile(level, sim, job)) {
            job.waitTicks = ROUTE_RETRY;
            return;
        }
        job.verifySource = false;
        CivicRecovery.deposit(sim, city, job);
        if (job.hasCargo()) {
            job.waitTicks = ROUTE_RETRY;
            book.change(job, Stage.RETURNING, "仓位不足，剩余货物尚未卸下。");
            return;
        }
        release(level, sim, job);
        book.close(job, true, "已交回 " + job.delivered + " 份" + item(job.item) + "。" + (job.stopAfterDelivery ? "未再出发。" : ""));
    }
}
