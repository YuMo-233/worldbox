package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.colony.*;
import java.util.*;

/** 每局只保留一份民生任务账。队列索引从存档重建，不再单独保存一套居民或物资。 */
public final class CivicBook {
    public static final int MAX_EXTRA_FIELDS = 32;
    static final int MAX_CAUGHT_FISH = 1024;

    public static final class Town {
        public int owner, fields, coal, iron, diamond, wood, stone, grain, game;
        // 新城自行准备研究用料。读档时沿用已记录的停工决定。
        public boolean industry = true;
        public boolean conserve, stopHunt, stopWood, stopOre, relief;
        public long lastDay = -1L;
        public long reliefUntil = -1L;
        public long toolsUntilDay = -1L;
        public String reliefReason = "";
        public String issue = "";
        // 本次游玩的最近结果只用于回显，跨存档待办仍以 sites 为准。
        public String huntFollowUp = "";
    }

    int nextId = 1;
    final Map<Integer, CivicJob> entries = new LinkedHashMap<>();
    final Map<Integer, Town> towns = new LinkedHashMap<>();
    final Map<Integer, CivicFood.HuntCargo> cargo = new HashMap<>();
    public final CivicSites sites = new CivicSites();
    private final TaskService queue = new TaskService();
    private final Map<Integer, CivicJob> workers = new HashMap<>();
    private long dispatchSequence;
    private static UUID key(int id) { return new UUID(0, id); }

    final Map<Integer, HuntPursuit> pursuits = new LinkedHashMap<>();
    final Map<Integer, FishingOrder> fishing = new LinkedHashMap<>();
    final LinkedHashSet<UUID> caughtFish = new LinkedHashSet<>();

    public Collection<CivicJob> jobs() { return Collections.unmodifiableCollection(entries.values()); }
    public CivicJob worker(int id) { return workers.get(id); }
    public CivicFood.HuntCargo huntCargo(int city) { return cargo.get(city); }
    public HuntPursuit huntPursuit(int city) { return pursuits.get(city); }
    public void clearHuntPursuit(int city) { pursuits.remove(city); }
    public void putHuntPursuit(HuntPursuit item) {
        var prior = pursuits.get(item.cityId());
        if (workers.containsKey(item.worker()) || cargo.containsKey(item.cityId())
                || fishing.containsKey(item.cityId())
                || fishing.values().stream().anyMatch(order -> order.worker() == item.worker())
                || cargo.values().stream().anyMatch(carry -> carry.worker() == item.worker())
                || prior != null && prior.worker() != item.worker()
                || pursuits.values().stream().anyMatch(h -> h.worker() == item.worker() && h.cityId() != item.cityId()))
            throw new IllegalArgumentException("猎人已经有在途任务。");
        pursuits.put(item.cityId(), item);
    }

    public boolean fishCaught(UUID id) { return caughtFish.contains(id); }
    public FishingOrder fishingOrder(int city) { return fishing.get(city); }
    public Collection<FishingOrder> fishingOrders() { return Collections.unmodifiableCollection(fishing.values()); }
    public void clearFishingOrder(int city) { fishing.remove(city); }
    public void putFishingOrder(FishingOrder item) {
        putFishingOrder(item, false);
    }

    /** 只有为同一名居民登记了玩家渔单，才释放原自治追猎。 */
    public void replaceAutonomousHuntWithFishing(HuntPursuit hunt, FishingOrder item) {
        if (hunt == null || hunt.ordered() || !item.ordered() || hunt.cityId() != item.cityId()
                || hunt.owner() != item.owner() || hunt.worker() != item.worker()
                || !hunt.equals(pursuits.get(item.cityId()))) {
            throw new IllegalArgumentException("原自治追猎已变化，本次捕鱼未受理。");
        }
        putFishingOrder(item, true);
    }

    private void putFishingOrder(FishingOrder item, boolean replacePursuit) {
        if (fishCaught(item.fish())) throw new IllegalArgumentException("这条鱼已经捕获。");
        var prior = fishing.get(item.cityId());
        if (workers.containsKey(item.worker()) || cargo.containsKey(item.cityId())
                || !replacePursuit && pursuits.containsKey(item.cityId())
                || prior != null && (prior.worker() != item.worker() || prior.owner() != item.owner())
                || cargo.values().stream().anyMatch(carry -> carry.worker() == item.worker())
                || pursuits.values().stream().anyMatch(hunt -> hunt.worker() == item.worker()
                        && (!replacePursuit || hunt.cityId() != item.cityId()))
                || fishing.values().stream().anyMatch(order -> order.cityId() != item.cityId()
                        && (order.worker() == item.worker() || order.fish().equals(item.fish())))) {
            throw new IllegalArgumentException("渔单与现有任务冲突。");
        }
        if (replacePursuit) pursuits.remove(item.cityId());
        fishing.put(item.cityId(), item);
    }

    public void putHuntCargo(CivicFood.HuntCargo item) {
        var prior = cargo.get(item.cityId());
        var order = fishing.get(item.cityId());
        if (order != null && fishCaught(order.fish())) throw new IllegalArgumentException("这条鱼已经捕获。");
        if (item.worker() <= 0 || workers.containsKey(item.worker())
                || prior != null && prior.worker() != item.worker()
                || order != null && (order.worker() != item.worker() || order.owner() != item.owner() || item.amount() <= 0)
                || fishing.values().stream().anyMatch(fish -> fish.worker() == item.worker() && fish.cityId() != item.cityId())
                || cargo.values().stream().anyMatch(h -> h.worker() == item.worker() && h.cityId() != item.cityId()))
            throw new IllegalArgumentException("猎人已经有在途任务。");
        cargo.put(item.cityId(), item);
        if (order != null) {
            // 鱼实体可能随区块回滚，捕获记录与在途货物一起保存。
            caughtFish.add(order.fish());
            if (caughtFish.size() > MAX_CAUGHT_FISH) caughtFish.removeFirst();
            clearFishingOrder(item.cityId());
        }
    }
    /** 易主不抹掉已取货的劳动。货物随本城名册交仓，旧主还没开工的指令全部停止。 */
    public void transferCity(City city, int previous) {
        if (previous == city.polityId) return;
        sites.stopCity(city.id, "城市易主，原有矿场已停工。");
        if (managed(city.id)) manage(city);
        for (var job : entries.values()) {
            if (!job.active() || job.cityId != city.id || job.owner != previous) continue;
            if (job.hasCargo()) {
                job.owner = city.polityId;
                job.stopAfterDelivery = true;
                change(job, CivicJob.Stage.RETURNING, "城市易主，携带的物资随本城交仓。");
            } else close(job, false, "城市易主，原有派工结束。");
        }
        var pursuit = pursuits.get(city.id);
        if (pursuit != null && pursuit.owner() == previous) {
            pursuits.put(city.id, new HuntPursuit(city.id, city.polityId, pursuit.worker(), 0, pursuit.deadline(),
                    pursuit.ordered(), true, pursuit.fixedPrey(), pursuit.lastX(), pursuit.lastY(), pursuit.lastZ()));
        }
        var order = fishing.get(city.id);
        if (order != null && order.owner() == previous) clearFishingOrder(city.id);
        var hunter = cargo.get(city.id);
        if (hunter != null && hunter.owner() == previous) {
            cargo.put(city.id, new CivicFood.HuntCargo(city.id, city.polityId, hunter.worker(), hunter.amount(),
                    true, hunter.lastX(), hunter.lastY(), hunter.lastZ(),
                    hunter.returnDeadline(), hunter.reachedDepot(), hunter.delivered()));
        }
    }

    public void clearHuntCargo(int city) { cargo.remove(city); }
    /** 保留原有运输链，携货者实际交货以后才容许迁走。 */
    public boolean readyToRelocate(int cityId) {
        if (cargo.containsKey(cityId)) return false;
        for (CivicJob job : entries.values()) {
            if (job.cityId == cityId && job.active() && job.hasCargo()) return false;
        }
        return true;
    }

    public void leaveWorksites(int cityId) {
        if (!readyToRelocate(cityId)) throw new IllegalStateException("在途货物还未归仓");
        sites.stopCity(cityId, "城里正在搬迁，原址矿场已停工。");
        clearHuntPursuit(cityId);
        clearFishingOrder(cityId);
        for (CivicJob job : entries.values()) {
            if (job.cityId == cityId && job.active()) close(job, false, "城里正在搬迁，已结束原址工作。");
        }
    }
    public void retireCity(int cityId, String issue) {
        sites.stopCity(cityId, issue);
        clearHuntPursuit(cityId);
        clearFishingOrder(cityId);
    }
    public Town town(int id) { return towns.get(id); }
    public boolean managed(int id) { return towns.containsKey(id); }
    public Town manage(City c) {
        Town t = towns.computeIfAbsent(c.id, ignored -> new Town());
        if (t.owner != c.polityId && t.owner != 0) {
            int fields = t.fields;
            t = new Town();
            t.fields = fields;
            towns.put(c.id, t);
        }
        t.owner = c.polityId;
        return t;
    }
    public int extraFields(int id) { return managed(id) ? town(id).fields : 0; }
    public void extraFields(int id, int count) {
        if (count < 0 || count > MAX_EXTRA_FIELDS) throw new IllegalArgumentException("扩田数量超出范围。");
        towns.computeIfAbsent(id, ignored -> new Town()).fields = count;
    }
    public boolean reserved(int x, int z) { return reserved(x, z, -1); }
    public boolean reserved(int x, int z, int except) {
        for (var j : entries.values()) {
            if (j.id != except && j.active() && j.locked && !j.hasCargo() && j.x == x && j.z == z) return true;
        }
        return false;
    }

    private static TaskPriority priority(CivicJob j) {
        if (j.kind == CivicJob.Kind.FARM) return TaskPriority.SURVIVAL;
        if (j.urgent || !j.automatic) return TaskPriority.CONSTRUCTION_MATERIAL;
        return TaskPriority.PRODUCTION;
    }
    private void index(CivicJob j) {
        if (!j.active()) return;
        TaskType type = switch (j.kind) {
            case FARM -> TaskType.COLLECT_FOOD;
            case WOOD -> TaskType.COLLECT_WOOD;
            case STONE -> TaskType.COLLECT_STONE;
            case ORE -> TaskType.COLLECT_SURFACE_RESOURCE;
        };
        ResourceType resource = switch (j.kind) {
            case FARM -> ResourceType.GRAIN; case WOOD -> ResourceType.TIMBER;
            case STONE -> ResourceType.ROCK; case ORE -> ResourceType.ORE;
        };
        Task task = queue.create(key(j.id), key(j.cityId), type, priority(j), resource, 1);
        if (j.assigned()) {
            if (workers.putIfAbsent(j.worker, j) != null) throw new IllegalArgumentException("居民已接单。");
            task.reserveFor(key(j.worker));
            task.start();
        }
    }
    public List<CivicJob> available(int city) {
        var jobs = new ArrayList<CivicJob>();
        for (Task task : queue.availableFor(key(city))) {
            var job = entries.get((int) task.id().getLeastSignificantBits());
            if (job.waitTicks == 0) jobs.add(job);
        }
        jobs.sort(Comparator.comparingInt(CivicBook::dispatchPriority)
                .thenComparingLong(job -> job.lastDispatchAttempt).thenComparingInt(job -> job.id));
        return jobs;
    }

    /** 同一优先级先试等待最久的工单，避免暂堵的旧单反复占满每轮探查预算。 */
    public void markDispatchAttempt(CivicJob job) {
        job.lastDispatchAttempt = ++dispatchSequence;
    }

    public static boolean harvest(CivicJob job) {
        return job.kind == CivicJob.Kind.FARM && CivicStrategy.Action.HARVEST.name().equals(job.preferred);
    }

    public static boolean farmMaterial(CivicJob job) {
        return job.urgent && (job.kind == CivicJob.Kind.WOOD || job.kind == CivicJob.Kind.STONE);
    }

    public static int dispatchPriority(CivicJob job) {
        if (job.hasCargo()) return 0;
        if (harvest(job)) return 1;
        if (job.kind == CivicJob.Kind.FARM) return 2;
        if (farmMaterial(job) || !job.automatic) return 3;
        return 4;
    }

    private static final int MAX_OPEN_PER_CITY = 24;
    private static final int MAX_JOBS = 4096;

    /** 只读检查。已有结单可以按 post 的规则腾出位置。 */
    public boolean canPost(City city) {
        return nextId != Integer.MAX_VALUE
                && entries.values().stream().filter(job -> job.cityId == city.id && job.active()).count() < MAX_OPEN_PER_CITY
                && (entries.size() < MAX_JOBS || entries.values().stream().anyMatch(job -> !job.active()));
    }

    public CivicJob post(City city, CivicJob.Kind kind, CivicArea area, boolean automatic, boolean urgent) {
        if (area.legacySelection()) throw new IllegalArgumentException("请在地图上点一下具体位置。");
        manage(city);
        int open = 0, closed = 0;
        for (CivicJob job : entries.values()) if (job.cityId == city.id) {
            if (job.active()) open++; else closed++;
        }
        if (closed >= 12 || entries.size() >= MAX_JOBS) {
            var it = entries.values().iterator();
            while (it.hasNext()) {
                var old = it.next();
                if (!old.active() && (old.cityId == city.id || entries.size() >= MAX_JOBS)) { it.remove(); break; }
            }
        }
        if (open >= MAX_OPEN_PER_CITY || entries.size() >= MAX_JOBS || nextId == Integer.MAX_VALUE)
            throw new IllegalArgumentException("工单已满，请先查看未完成的工作。");
        CivicJob j = new CivicJob();
        j.id = nextId++; j.owner = city.polityId; j.cityId = city.id;
        j.area = area; j.kind = kind; j.automatic = automatic; j.urgent = urgent;
        entries.put(j.id, j);
        index(j);
        return j;
    }
    public boolean claim(CivicJob j, int worker) {
        if (worker <= 0 || workers.containsKey(worker) || j.assigned() || !j.active() || entries.get(j.id) != j
                || cargo.values().stream().anyMatch(h -> h.worker() == worker)
                || pursuits.values().stream().anyMatch(h -> h.worker() == worker)
                || fishing.values().stream().anyMatch(order -> order.worker() == worker)) return false;
        Task task = queue.find(key(j.id)).orElseThrow();
        task.reserveFor(key(worker));
        task.start();
        workers.put(worker, j);
        j.worker = j.lastWorker = worker;
        j.waitTicks = 0; j.progress = 0;
        change(j, CivicJob.Stage.OUTBOUND, "");
        return true;
    }
    public void change(CivicJob j, CivicJob.Stage stage, String why) {
        if (j.stage == stage && why.equals(j.reason)) return;
        j.stage = stage; j.reason = why; j.revision++;
    }
    private void free(CivicJob j) {
        workers.remove(j.worker, j); j.worker = 0;
        j.lastX = j.lastY = j.lastZ = Double.NaN;
    }
    public void yieldForHarvest(CivicJob j) {
        if (!j.assigned() || j.hasCargo()) throw new IllegalArgumentException("只有空手的外勤可暂缓。");
        queue.find(key(j.id)).orElseThrow().release("为抢收让位");
        free(j);
        j.progress = 0;
        j.waitTicks = SimControl.TRIAL_HOUR_TICKS;
        if (!j.area.retainsTarget()) j.locked = false;
        change(j, CivicJob.Stage.BLOCKED, "先让居民抢收，稍后恢复这项工作。");
    }

    public void retry(CivicJob j, String why) {
        if (j.hasCargo()) throw new IllegalStateException("在途货不能重新开采。");
        Task task = queue.find(key(j.id)).orElseThrow();
        if (task.isHeld()) task.release(why);
        free(j);
        j.progress = 0; j.failures = Math.min(8, j.failures + 1);
        j.waitTicks = Math.min(SimControl.TRIAL_DAY_TICKS, 10 << j.failures);
        if (!j.area.retainsTarget()) j.locked = false;
        change(j, CivicJob.Stage.BLOCKED, why);
    }
    public void close(CivicJob j, boolean complete, String why) {
        if (!j.active()) return;
        Task task = queue.find(key(j.id)).orElseThrow();
        if (complete) task.complete(); else task.cancel(why);
        queue.remove(key(j.id));
        free(j);
        change(j, complete ? CivicJob.Stage.DONE : CivicJob.Stage.CANCELLED, why);
    }
    public byte[] encode() { return CivicCodec.encode(this); }
    public void restore(byte[] bytes) {
        CivicBook fresh = new CivicBook();
        if (bytes.length != 0) CivicCodec.restore(fresh, bytes);
        queue.clear(); workers.clear(); entries.clear(); towns.clear(); cargo.clear(); pursuits.clear();
        dispatchSequence = 0;
        nextId = fresh.nextId;
        entries.putAll(fresh.entries); towns.putAll(fresh.towns); cargo.putAll(fresh.cargo);
        pursuits.putAll(fresh.pursuits);
        fishing.clear();
        fishing.putAll(fresh.fishing);
        caughtFish.clear();
        caughtFish.addAll(fresh.caughtFish);
        sites.replaceWith(fresh.sites);
        for (CivicJob job : entries.values()) {
            job.verifySource = job.hasCargo();
            index(job);
            if (job.area.legacySelection() && job.active()) {
                if (job.hasCargo()) job.stopAfterDelivery = true;
                else close(job, false, "原选区已停用，未再派人。请在地图上点一下目标位置。");
            }
        }
    }
}
