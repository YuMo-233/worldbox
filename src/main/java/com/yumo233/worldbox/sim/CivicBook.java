package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.colony.*;
import java.util.*;

/** 每局只保留一份民生任务账。队列索引从存档重建，不再单独保存一套居民或物资。 */
public final class CivicBook {
    public static final class Town {
        public int owner, fields, coal, iron, diamond, wood, stone, grain, game;
        // 新城自行准备研究用料。读档时沿用已记录的停工决定。
        public boolean industry = true;
        public boolean conserve, stopHunt, stopWood, stopOre, relief;
        public long lastDay = -1L;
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
    private static UUID key(int id) { return new UUID(0, id); }

    public Collection<CivicJob> jobs() { return Collections.unmodifiableCollection(entries.values()); }
    public CivicJob worker(int id) { return workers.get(id); }
    public CivicFood.HuntCargo huntCargo(int city) { return cargo.get(city); }
    public void putHuntCargo(CivicFood.HuntCargo item) {
        var prior = cargo.get(item.cityId());
        if (item.worker() <= 0 || workers.containsKey(item.worker())
                || prior != null && prior.worker() != item.worker()
                || cargo.values().stream().anyMatch(h -> h.worker() == item.worker() && h.cityId() != item.cityId()))
            throw new IllegalArgumentException("猎人已经有在途任务。");
        cargo.put(item.cityId(), item);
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
        for (CivicJob job : entries.values()) {
            if (job.cityId == cityId && job.active()) close(job, false, "城里正在搬迁，已结束原址工作。");
        }
    }
    public void retireCity(int cityId, String issue) { sites.stopCity(cityId, issue); }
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
        if (count < 0 || count > 3) throw new IllegalArgumentException("扩田数量超出范围。");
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
        return jobs;
    }
    public CivicJob post(City city, CivicJob.Kind kind, CivicArea area, boolean automatic, boolean urgent) {
        if (area.legacySelection()) throw new IllegalArgumentException("请在地图上点一下具体位置。");
        manage(city);
        int open = 0, closed = 0;
        for (CivicJob job : entries.values()) if (job.cityId == city.id) {
            if (job.active()) open++; else closed++;
        }
        if (closed >= 12 || entries.size() >= 4096) {
            var it = entries.values().iterator();
            while (it.hasNext()) {
                var old = it.next();
                if (!old.active() && (old.cityId == city.id || entries.size() >= 4096)) { it.remove(); break; }
            }
        }
        if (open >= 24 || entries.size() >= 4096 || nextId == Integer.MAX_VALUE) throw new IllegalArgumentException("工单已满，请先查看未完成的工作。");
        CivicJob j = new CivicJob();
        j.id = nextId++; j.owner = city.polityId; j.cityId = city.id;
        j.area = area; j.kind = kind; j.automatic = automatic; j.urgent = urgent;
        entries.put(j.id, j);
        index(j);
        return j;
    }
    public boolean claim(CivicJob j, int worker) {
        if (worker <= 0 || workers.containsKey(worker) || j.assigned() || !j.active() || entries.get(j.id) != j
                || cargo.values().stream().anyMatch(h -> h.worker() == worker)) return false;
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
    public void retry(CivicJob j, String why) {
        if (j.hasCargo()) throw new IllegalStateException("在途货不能重新开采。");
        Task task = queue.find(key(j.id)).orElseThrow();
        if (task.isHeld()) task.release(why);
        free(j);
        j.progress = 0; j.failures = Math.min(8, j.failures + 1);
        j.waitTicks = Math.min(SimControl.TRIAL_DAY_TICKS, 10 << j.failures);
        if (!j.area.point()) j.locked = false;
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
        queue.clear(); workers.clear(); entries.clear(); towns.clear(); cargo.clear();
        nextId = fresh.nextId;
        entries.putAll(fresh.entries); towns.putAll(fresh.towns); cargo.putAll(fresh.cargo);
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
