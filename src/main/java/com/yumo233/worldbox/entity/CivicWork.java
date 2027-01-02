package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.BiFunction;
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
    private static final int FARM_FOOT_ATTEMPTS = 3;
    private static final String WAIT_FOR_WHEAT = "已到田边，等麦子成熟。";
    private static final Map<CivicJob, FarmAttempts> FARM_ATTEMPTS = new WeakHashMap<>();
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
            case OUTBOUND -> worker + (WAIT_FOR_WHEAT.equals(j.reason) ? WAIT_FOR_WHEAT : "前往工地。");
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

    /** 地图命令须先复核现场。登记后原采集点无效时，沿用重试流程。 */
    public static Result requestConfirmed(ServerLevel level, SimControl sim, City city, Kind kind, CivicArea area,
                                          CivicHarvest.Target target) {
        if (!sim.usesPhysicalFood() || !SandboxDimension.isSandbox(level) || !validCity(sim, city))
            return Result.blocked("需要本局有居民的出发城。");
        var book = sim.civic();
        if (book.reserved(target.x(), target.z())) return Result.blocked("所选采集点已有工单。");
        if (!book.canPost(city)) return Result.blocked("工单已满，请先查看未完成的工作。");
        String preferred = switch (kind) {
            case FARM -> CivicStrategy.Action.HARVEST.name();
            case ORE -> target.item();
            case WOOD, STONE -> "";
        };
        var job = enqueue(sim, city, kind, area.confirmed(), false, false, preferred);
        job.x = target.x();
        job.y = target.y();
        job.z = target.z();
        job.item = target.item();
        job.locked = true;
        return jobResult(job, "", restriction(book.manage(city), kind));
    }

    private static String restriction(CivicBook.Town town, Kind kind) {
        return kind == Kind.WOOD && town.stopWood ? "停伐" : kind == Kind.ORE && town.stopOre ? "停采" : "";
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
        String restriction = restriction(book.manage(city), kind);
        String preferred = kind != Kind.ORE ? farmPreference : clause.contains("铁") ? "IRON" : clause.contains("煤") ? "COAL"
                : clause.contains("钻石") ? "DIAMOND" : "";
        for (var old : new ArrayList<>(book.jobs())) {
            if (old.cityId != city.id || old.owner != city.polityId || !old.active() || old.kind != kind) continue;
            if (old.area.equals(site) && old.preferred.equals(preferred) && !old.stopAfterDelivery) {
                old.automatic = false;
                return jobResult(old, "已有这项安排。", restriction);
            }
            if (kind == Kind.FARM || (!site.point() && !clause.matches(".*(?:改|换|别去|重新).*"))) continue;
            if (old.hasCargo()) old.stopAfterDelivery = true;
            else cancel(level, sim, old, "改令后已停止原任务。");
        }
        CivicJob j = enqueue(sim, city, kind, site, false, false, preferred);
        if (kind == Kind.FARM && !CivicFarms.available(level, city, j)) {
            book.retry(j, CivicFarms.unavailable(level, city, j));
        }
        return jobResult(j, "", restriction);
    }

    private static Result jobResult(CivicJob job, String prefix, String restriction) {
        String detail = restriction.isEmpty() ? "" : "本城" + restriction + "禁令仍生效，这是一张手动工单。";
        return new Result(job.stage != Stage.BLOCKED, prefix + describe(job) + detail);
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
        if (!town.relief) {
            town.relief = true;
            town.reliefUntil = -1;
            town.reliefReason = "正在核对熟麦、可播种地、陆地猎物和可捕的活鱼。";
        }
        refreshRelief(sim, city, town);
        return Result.accepted(reliefStatus(sim, city));
    }

    public static String cancelRelief(SimControl sim, City city) {
        if (!validCity(sim, city)) return "请选择本局仍有居民的城市。";
        var town = sim.civic().town(city.id);
        if (town == null || town.owner != city.polityId || !town.relief) return "本城没有正在执行的临时增粮。";
        endRelief(town, "已撤回临时增粮，恢复常规派工。已经采收的粮食仍会实际送回。");
        return town.reliefReason;
    }

    public static Result stopJob(ServerLevel level, SimControl sim, City city, int jobId) {
        if (!validCity(sim, city)) return Result.blocked("请选择本局仍有居民的城市。");
        var job = sim.civic().jobs().stream().filter(entry -> entry.id == jobId && entry.cityId == city.id
                && entry.owner == city.polityId && entry.active()).findFirst().orElse(null);
        if (job == null) return Result.blocked("本城没有这张仍在执行的工单。");
        if (job.hasCargo()) {
            job.stopAfterDelivery = true;
            sim.civic().change(job, Stage.RETURNING, "已收下停工令，先把手中的货交清。");
        } else cancel(level, sim, job, "已依令停止。");
        return Result.accepted(describe(job));
    }

    public static String reliefStatus(SimControl sim, City city) {
        if (!validCity(sim, city)) return "本城没有正在执行的临时增粮。";
        var town = sim.civic().town(city.id);
        if (town == null || town.owner != city.polityId) return "本城没有正在执行的临时增粮。";
        if (!town.relief) return town.reliefReason.isEmpty() ? "本城没有正在执行的临时增粮。" : town.reliefReason;
        long left = Math.max(1, Math.ceilDiv(town.reliefUntil - civicTime(sim), SimControl.TRIAL_DAY_TICKS));
        return "临时增粮，已入仓 " + city.food + " / " + CivicFood.reliefTarget(city, turnoverDays())
                + " 份，日耗 " + CivicFood.dailyNeed(city) + " 份，剩约 " + left + " 天。" + town.reliefReason;
    }

    public static int turnoverDays() { return FarmProduction.daysPerHarvest() + 1; }

    public static double averageDailyDeliveredYield(int cropCount) {
        return FarmProduction.averageDailyYield(cropCount) * FarmProduction.daysPerHarvest() / turnoverDays();
    }

    private static long civicTime(SimControl sim) {
        return sim.day() * SimControl.TRIAL_DAY_TICKS + Math.max(0, sim.trialTime());
    }

    private static void refreshRelief(SimControl sim, City city, CivicBook.Town town) {
        if (!town.relief) return;
        long now = civicTime(sim);
        long target = CivicFood.reliefTarget(city, turnoverDays());
        if (town.reliefUntil < 0) town.reliefUntil = now + 2L * turnoverDays() * SimControl.TRIAL_DAY_TICKS;
        if (city.food >= target) {
            endRelief(town, "增粮目标已达成，实收库存 " + city.food + " 份，恢复常规派工。");
        } else if (now >= town.reliefUntil) {
            endRelief(town, "临时增粮已满两个收获周转周期，到期时实际库存 " + city.food + " / "
                    + target + " 份。" + town.reliefReason + "恢复常规派工。");
        }
    }

    private static void endRelief(CivicBook.Town town, String reason) {
        town.relief = false;
        town.reliefUntil = -1L;
        town.reliefReason = reason;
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
        if (wood && !t.stopWood && !CivicHarvest.woodSurveyCoolingDown(level, city) && !busy(book, city, Kind.WOOD)) {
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
        var metrics = ResidentTickMetrics.current();
        long start = metrics == null ? 0 : System.nanoTime();
        tick(level, sim);
        if (metrics != null) metrics.civic(System.nanoTime() - start);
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
        var cities = sim.cities().stream().filter(city -> validCity(sim, city))
                .sorted(Comparator.comparingInt(city -> city.id)).toList();
        if (cities.isEmpty()) return;
        int start = Math.floorMod(now / 5, cities.size());
        var ready = new ArrayList<City>();
        for (int i = 0; i < cities.size(); i++) {
            City city = cities.get((start + i) % cities.size());
            var town = book.town(city.id);
            refreshRelief(sim, city, town);
            if (!CivicPresence.nearPlayer(level, city.x, city.z)
                    && !CivicPresence.isDispatchCity(level, city.id)) continue;
            ready.add(city);
            if (town.lastDay != sim.day()) {
                WorldBoxMod.LOGGER.info("[worldbox] 经营日账 日={} 城={} 人口={} 存粮={} 日耗={} 木={} 煤={} 铁={} 钻石={} 科技={} 累计交货木={} 煤={} 铁={} 钻石={} 麦={} 猎={} 保粮={}",
                        sim.day(), city.id, city.population, city.food, CivicFood.dailyNeed(city), city.wood, city.coal, city.iron, city.diamond, city.tech,
                        town.wood, town.coal, town.iron, town.diamond, town.grain, town.game, town.conserve);
            }
            if (book.jobs().stream().filter(j -> j.cityId == city.id && j.active()).count() < 22) {
                CivicPlanner.tick(level, sim, city, town);
            }
        }
        int started = 0;
        for (DispatchPass pass : DispatchPass.values()) {
            for (City city : ready) {
                if (started == 2) return;
                var result = dispatch(level, sim, city, assigned, pass);
                if (result.started) started++;
                assigned += result.workerChange;
            }
        }
    }

    private enum Dispatch {
        IDLE(false, 0), STARTED(true, 1), SWITCHED(true, 0), YIELDED(false, -1);

        final boolean started;
        final int workerChange;

        Dispatch(boolean started, int workerChange) {
            this.started = started;
            this.workerChange = workerChange;
        }
    }

    private enum Start { STARTED, BLOCKED, NO_WORKER }

    static final class FarmAttempts {
        final Set<Integer> workers = new LinkedHashSet<>();
        final Set<BlockPos> feet = new HashSet<>();
        boolean routeMiss;

        void assignedWorker(int worker) {
            workers.remove(worker);
            feet.clear();
        }

        void failedWorker(int worker) {
            workers.add(worker);
            feet.clear();
            routeMiss = true;
        }
    }

    private enum DispatchPass {
        MANUAL_HARVEST, URGENT_HARVEST, MANUAL, HARVEST, AUTOMATIC;

        static DispatchPass forJob(SimControl sim, City city, CivicJob job) {
            if (CivicBook.harvest(job)) {
                if (!job.automatic) return MANUAL_HARVEST;
                return CivicShift.urgentHarvest(sim, city) ? URGENT_HARVEST : HARVEST;
            }
            return job.automatic ? AUTOMATIC : MANUAL;
        }
    }

    private static Dispatch dispatch(ServerLevel level, SimControl sim, City city, int assigned, DispatchPass pass) {
        var book = sim.civic();
        var town = book.town(city.id);
        long cityWorkers = book.jobs().stream().filter(job -> job.cityId == city.id && job.assigned()).count();
        boolean yielded = false;
        var available = book.available(city.id);
        boolean harvesting = pass == DispatchPass.HARVEST || pass == DispatchPass.MANUAL_HARVEST
                || pass == DispatchPass.URGENT_HARVEST;
        boolean reserveForRenewal = harvesting && available.stream().anyMatch(job -> CivicBook.farmMaterial(job)
                || job.kind == Kind.FARM && CivicStrategy.Action.SOW.name().equals(job.preferred));
        int tried = 0;
        for (var job : available) {
            if (DispatchPass.forJob(sim, city, job) != pass) continue;
            int cityLimit = job.kind == Kind.FARM || CivicBook.farmMaterial(job) ? 4 : 2;
            if (reserveForRenewal) cityLimit--;
            if (job.automatic && job.kind == Kind.WOOD && town.stopWood) continue;
            if (job.automatic && job.kind == Kind.ORE && (town.stopOre || !town.industry
                    || town.relief || city.food < 2L * CivicFood.dailyNeed(city))) continue;
            boolean localFull = cityWorkers >= cityLimit;
            boolean needsSlot = localFull || assigned >= CivicPresence.WORKER_LIMIT;
            boolean canYield = harvesting || !job.automatic;
            if (needsSlot && (!canYield || yielded)) continue;
            var other = needsSlot ? yieldCandidate(book, city, localFull) : null;
            if (needsSlot && other == null) continue;
            book.markDispatchAttempt(job);
            if (prepare(level, sim, city, job)) {
                Start result = needsSlot ? Start.NO_WORKER : start(level, sim, city, job);
                if (result == Start.NO_WORKER && canYield && !yielded
                        && (needsSlot || pass == DispatchPass.URGENT_HARVEST || !job.automatic)) {
                    // 猎人、工地和矿场会占用居民，实际可接单的人数以派工筛选为准。
                    if (other == null) other = yieldCandidate(book, city, true);
                    if (other != null) {
                        release(level, sim, other);
                        if (harvesting) book.yieldForHarvest(other);
                        else pause(book, other, "先安排手动工单，稍后恢复这项工作。");
                        yielded = true;
                        assigned--;
                        if (other.cityId == city.id) cityWorkers--;
                        result = start(level, sim, city, job);
                    }
                }
                if (result == Start.STARTED) return yielded ? Dispatch.SWITCHED : Dispatch.STARTED;
                if (result == Start.NO_WORKER) defer(book, job, job.automatic
                        ? "正在等待有空且能在本班往返的成年居民。" : "正在等待有空的成年居民接单。");
            }
            if (++tried == 3) break;
        }
        return yielded ? Dispatch.YIELDED : Dispatch.IDLE;
    }

    private static CivicJob yieldCandidate(CivicBook book, City city, boolean local) {
        return book.jobs().stream().filter(job -> job.automatic && job.assigned() && !job.hasCargo()
                && job.kind != Kind.FARM && !CivicBook.farmMaterial(job) && (!local || job.cityId == city.id))
                .max(Comparator.comparingInt(CivicBook::dispatchPriority)
                        .thenComparing(job -> job.cityId == city.id).thenComparingInt(job -> job.id)).orElse(null);
    }


    private static boolean prepare(ServerLevel level, SimControl sim, City city, CivicJob job) {
        var book = sim.civic();
        if (!level.hasChunkAt(new BlockPos(city.x, 0, city.z))) {
            defer(book, job, "等待出发城区块就绪。");
            return false;
        }
        if (job.locked || job.area.point()) {
            var target = new BlockPos(job.locked ? job.x : job.area.x0(), 0, job.locked ? job.z : job.area.z0());
            if (!level.hasChunkAt(target)) {
                defer(book, job, "等待指定工地区块就绪。");
                return false;
            }
        }
        boolean found = job.kind == Kind.FARM ? CivicFarms.locate(level, sim, city, job)
                : CivicHarvest.locate(level, sim, city, job);
        if (!found) {
            if (CivicHarvest.awaitingWoodSurvey(job)) defer(book, job, job.reason);
            else delay(level, sim, job, job.reason);
        }
        return found;
    }

    private static Start start(ServerLevel level, SimControl sim, City city, CivicJob job) {
        var book = sim.civic();
        if (job.kind == Kind.FARM) return startFarm(level, sim, city, job);
        var tried = new LinkedHashSet<Integer>();
        var shift = new CivicShift(level, sim, city, job);
        for (var entity : CivicLabour.localCandidates(level, sim, city, job, tried, shift)) {
            tried.add(entity.getResidentId());
            if (book.reserved(job.x, job.z, job.id) || !book.claim(job, entity.getResidentId())) continue;
            job.locked = true;
            remember(entity, job);
            CivicLabour.move(entity, foot(job), job.kind == Kind.WOOD);
            return started(job);
        }
        for (var resident : CivicLabour.rosterCandidates(level, sim, city, job, tried, shift)) {
            tried.add(resident.id);
            var departure = CivicRemoteRoute.departure(level, sim, city, resident);
            if (departure == null) continue;
            if (book.reserved(job.x, job.z, job.id) || !book.claim(job, resident.id)) continue;
            job.locked = true;
            if (!CivicRemoteRoute.place(sim, city, resident, job, departure, ResidentActivity.SEEKING_WORK)) {
                delay(level, sim, job, "接单时居民状态有变，等待重新派工。");
                return Start.BLOCKED;
            }
            return started(job);
        }
        if (tried.isEmpty()) return Start.NO_WORKER;
        job.lastWorker = tried.getFirst();
        delay(level, sim, job, "当前备选居民进不了工地，稍后换人或位置再试。");
        return Start.BLOCKED;
    }

    private static Start startFarm(ServerLevel level, SimControl sim, City city, CivicJob job) {
        var book = sim.civic();
        var attempts = FARM_ATTEMPTS.computeIfAbsent(job, ignored -> new FarmAttempts());
        var sites = CivicFarms.worksites(level, sim, city, job);
        var shift = new CivicShift(level, sim, city, job);
        int embodiedProbes = 0, rosterProbes = 0;
        for (var entity : CivicLabour.localCandidates(level, sim, city, job, attempts.workers, shift)) {
            embodiedProbes++;
            int id = entity.getResidentId();
            attempts.workers.add(id);
            var departure = BlockPos.containing(entity.getX(), entity.getY() + 0.125, entity.getZ());
            var site = farmSite(level, sim, city, job, sites, attempts, shift,
                    sim.resident(id), departure, entity.getX(), entity.getZ(), true);
            if (site == null || !book.claim(job, id)) continue;
            attempts.assignedWorker(id);
            site.select(job);
            job.locked = true;
            remember(entity, job);
            CivicRemoteRoute.moveFarm(level, sim, city, job, entity, site.feet(), false);
            return started(job);
        }
        for (var resident : CivicLabour.rosterCandidates(level, sim, city, job, attempts.workers, shift)) {
            rosterProbes++;
            attempts.workers.add(resident.id);
            var departure = farmDeparture(level, sim, city, resident);
            if (departure == null) {
                attempts.routeMiss = true;
                continue;
            }
            var site = farmSite(level, sim, city, job, sites, attempts, shift, resident,
                    departure, departure.getX() + 0.5, departure.getZ() + 0.5, false);
            if (site == null || !book.claim(job, resident.id)) continue;
            if (!CivicRemoteRoute.place(sim, city, resident, job, departure, ResidentActivity.SEEKING_WORK)) {
                delay(level, sim, job, "接单时居民状态有变，等待重新派工。");
                return Start.BLOCKED;
            }
            attempts.assignedWorker(resident.id);
            site.select(job);
            job.locked = true;
            return started(job);
        }
        if (embodiedProbes == CivicLabour.ENTITY_PROBES || rosterProbes == CivicLabour.ROSTER_PROBES) {
            defer(book, job, "正在换人核查可通行的田边脚位。");
            return Start.BLOCKED;
        }
        FARM_ATTEMPTS.remove(job);
        if (!attempts.routeMiss) return Start.NO_WORKER;
        delay(level, sim, job, "当前备选居民进不了工地，稍后换人或位置再试。");
        return Start.BLOCKED;
    }

    private static BlockPos farmDeparture(ServerLevel level, SimControl sim, City city, Resident resident) {
        var departure = CivicRemoteRoute.departure(level, sim, city, resident);
        if (departure == null) return null;
        double x = sim.nearby().residentX(city, resident);
        double z = sim.nearby().residentZ(city, resident);
        double y = sim.nearby().residentFeet(resident);
        // 无实体时只核实原来的地面列，有脚底记录时只容许地面相差一格。
        if (departure.getX() != Math.floor(x) || departure.getZ() != Math.floor(z)
                || Double.isFinite(y) && Math.abs(departure.getY() - (int) Math.floor(y + 0.125)) > 1) return null;
        return departure;
    }

    private static CivicFarms.Stand farmSite(ServerLevel level, SimControl sim, City city, CivicJob job,
            CivicFarms.Worksites sites, FarmAttempts attempts, CivicShift shift, Resident resident,
            BlockPos departure, double x, double z, boolean embodied) {
        var route = farmPath(level, sim, city, job, departure);
        var site = sites.find(departure, feet -> true, route);
        if (site == null) {
            attempts.routeMiss = true;
            return null;
        }
        if (Double.isFinite(shift.score(resident, x, z, site.feet(), embodied))) return site;
        return sites.find(departure, feet -> Double.isFinite(shift.score(resident, x, z, feet, embodied)), route);
    }

    private static BiFunction<BlockPos, Set<BlockPos>, BlockPos> farmPath(
            ServerLevel level, SimControl sim, City city, CivicJob job, BlockPos departure) {
        return (focus, candidates) -> CivicRemoteRoute.selectWorkFoot(level, sim, city, job, departure, focus, candidates);
    }

    private static void defer(CivicBook book, CivicJob job, String reason) {
        job.waitTicks = ROUTE_RETRY;
        book.change(job, Stage.BLOCKED, reason);
    }

    private static void pause(CivicBook book, CivicJob job, String reason) {
        // 交回空手工单的预留和工人。正常换班沿用重排流程，保留原有的故障次数。
        int failures = job.failures;
        book.retry(job, reason);
        job.failures = failures;
        job.waitTicks = ROUTE_RETRY;
    }

    private static Start started(CivicJob job) {
        job.remaining = 1;
        WorldBoxMod.LOGGER.info("[worldbox] 居民接单 工单={} 居民={} 从=({},{},{}) 目标={} 站位={} 物资={}",
                job.id, job.worker, job.lastX, job.lastY, job.lastZ, new BlockPos(job.x, job.y, job.z), foot(job), job.item);
        return Start.STARTED;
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
        FARM_ATTEMPTS.remove(job);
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
        if (CivicShift.offShift(level, sim, city, job, person)) {
            release(level, sim, job);
            pause(sim.civic(), job, "本班已结束，空手居民先回家，下一班再派。");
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
        // 新分到近景名额时先给真身一轮接管机会。名册始终只在实体交还位置写权后推进。
        if (worker == null && (sim.nearby().hasResident(person.id)
                || CivicPresence.awaitingSpawn(level, sim, person.id))) return;
        boolean moved = worker != null && remember(worker, job);
        if (worker == null && !CivicPresence.hasRecordedFoot(job)) {
            var departure = job.kind == Kind.FARM ? farmDeparture(level, sim, city, person)
                    : CivicRemoteRoute.departure(level, sim, city, person);
            if (departure == null || job.hasCargo()
                    || !CivicRemoteRoute.place(sim, city, person, job, departure, ResidentActivity.SEEKING_WORK)) {
                waitForWorker(level, sim, job, ticks, "未能核实居民原有脚位。");
                return;
            }
        }
        if (worker != null && !CivicLabour.fit(worker)) {
            CivicLabour.release(worker);
            waitForWorker(level, sim, job, ticks, "居民在避险、休息或等待恢复原位。");
            return;
        }
        if (job.hasCargo()) {
            deliver(level, sim, city, person, job, worker, moved, ticks);
            return;
        }
        if (worker != null && job.kind != Kind.FARM && worker.civicRouteBlocked(foot(job))) {
            delay(level, sim, job, "路上有他国保护区，正在重查路线。");
            return;
        }
        var result = move(level, sim, city, person, job, worker, moved, ResidentActivity.SEEKING_WORK, ticks);
        if (result != CivicRemoteRoute.Movement.ARRIVED) {
            if (job.kind == Kind.FARM && (result == CivicRemoteRoute.Movement.BLOCKED
                    || result == CivicRemoteRoute.Movement.WAITING
                    && job.waitTicks + ticks >= SimControl.TRIAL_DAY_TICKS / 4)) {
                recoverFarmRoute(level, sim, city, job, worker);
                return;
            }
            job.progress = 0;
            sim.civic().change(job, Stage.OUTBOUND, job.reason);
            if (result == CivicRemoteRoute.Movement.MOVED) job.waitTicks = 0;
            else waitForWorker(level, sim, job, ticks, "工地通路受阻或仍在加载。");
            if (result == CivicRemoteRoute.Movement.BLOCKED && job.assigned()) {
                // 已完成多轮寻路仍不通，空手者尽快让出抢收名额。带货返仓不走这条分支。
                if (worker == null && job.waitTicks >= ROUTE_RETRY * 3) {
                    delay(level, sim, job, "去程受阻，改派可达的居民。");
                } else job.remaining = ROUTE_RETRY;
            }
            return;
        }
        FARM_ATTEMPTS.remove(job);
        if (job.kind == Kind.FARM && job.automatic && CivicStrategy.Action.HARVEST.name().equals(job.preferred)
                && FarmProduction.nearlyRipe(level, new BlockPos(job.x, job.y, job.z))) {
            if (!WAIT_FOR_WHEAT.equals(job.reason)) job.waitTicks = 0;
            sim.civic().change(job, Stage.OUTBOUND, WAIT_FOR_WHEAT);
            if (worker != null) CivicLabour.move(worker, foot(job), false);
            job.waitTicks += ticks;
            if (job.waitTicks > SimControl.TRIAL_DAY_TICKS) delay(level, sim, job, "小麦迟迟未熟，重新检查田块。");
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
        if (job.progress < CivicShift.labourTicks(sim, city, job, person)) return;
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

    private static void recoverFarmRoute(ServerLevel level, SimControl sim, City city, CivicJob job,
                                         AbstractResident worker) {
        var attempts = FARM_ATTEMPTS.computeIfAbsent(job, ignored -> new FarmAttempts());
        attempts.feet.add(foot(job));
        if (attempts.feet.size() < FARM_FOOT_ATTEMPTS && (worker == null || worker.onGround())) {
            var departure = BlockPos.containing(job.lastX, job.lastY + 0.125, job.lastZ);
            var site = CivicFarms.worksites(level, sim, city, job).find(departure,
                    feet -> !attempts.feet.contains(feet), farmPath(level, sim, city, job, departure));
            if (site != null) {
                site.select(job);
                if (worker != null) CivicLabour.release(worker);
                job.progress = 0;
                job.waitTicks = 0;
                job.remaining = 1;
                sim.civic().change(job, Stage.OUTBOUND, "原脚位通路受阻，改走田边另一处。");
                return;
            }
        }
        attempts.failedWorker(job.worker);
        delay(level, sim, job, "本居民去程受阻，正在改派其他居民。");
    }

    private static CivicRemoteRoute.Movement move(ServerLevel level, SimControl sim, City city, Resident person,
            CivicJob job, AbstractResident worker, boolean moved, ResidentActivity activity, int ticks) {
        if ((worker == null || job.kind == Kind.FARM) && job.remaining > 1) {
            job.remaining = Math.max(1, job.remaining - ticks);
            return CivicRemoteRoute.Movement.WAITING;
        }
        if (worker != null) {
            if (job.kind == Kind.FARM) return CivicRemoteRoute.moveFarm(level, sim, city, job, worker, foot(job), moved);
            if (arrived(worker, foot(job))) return CivicRemoteRoute.Movement.ARRIVED;
            CivicLabour.move(worker, foot(job), job.kind == Kind.WOOD && !job.hasCargo());
            return moved ? CivicRemoteRoute.Movement.MOVED : CivicRemoteRoute.Movement.WAITING;
        }
        if (!job.hasCargo() && job.stage == Stage.WORKING) {
            activity = switch (job.kind) {
                case FARM -> ResidentActivity.FARMING;
                case WOOD -> ResidentActivity.WOODCUTTING;
                case STONE, ORE -> ResidentActivity.MINING;
            };
        }
        var result = CivicRemoteRoute.move(level, sim, city, person, job, foot(job), activity, ticks);
        if (result == CivicRemoteRoute.Movement.ARRIVED
                && !CivicRemoteRoute.place(sim, city, person, job, foot(job), activity)) {
            return CivicRemoteRoute.Movement.WAITING;
        }
        return result;
    }

    private static void waitForWorker(ServerLevel level, SimControl sim, CivicJob job, int ticks, String why) {
        if (job.hasCargo()) {
            if ((job.progress += ticks) >= TIMEOUT) cancel(level, sim, job, why);
            else sim.civic().change(job, Stage.RETURNING, why);
        } else if ((job.waitTicks += ticks) >= (job.kind == Kind.FARM ? SimControl.TRIAL_DAY_TICKS / 4 : TIMEOUT)) {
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
            var home = worker == null || job.kind == Kind.FARM
                    ? CivicRemoteRoute.depot(level, sim, city, person, job) : HuntReturn.dropPoint(level, city, worker);
            if (home == null) {
                job.waitTicks = ROUTE_RETRY;
                waitForWorker(level, sim, job, ticks, "等待城内交货点可以通行。");
                return;
            }
            job.footX = home.getX();
            job.footY = home.getY();
            job.footZ = home.getZ();
        }
        if (worker != null && job.kind != Kind.FARM && worker.civicRouteBlocked(foot(job))) {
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
        if (job.verifySource) {
            switch (CivicRecovery.reconcile(level, sim, job)) {
                case INVALID -> {
                    cancel(level, sim, job, job.reason);
                    return;
                }
                case WAITING -> {
                    job.waitTicks = ROUTE_RETRY;
                    return;
                }
                case VERIFIED -> job.verifySource = false;
            }
        }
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
