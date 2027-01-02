package com.yumo233.worldbox.sim;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/** 民生账本的内部格式，随外层存档一起保存。 */
final class CivicCodec {
    private static final int HUNT_POSITION_VERSION = 2;
    private static final int SITES_VERSION = 3;
    private static final int PENDING_HUNT_VERSION = 4;
    private static final int HUNT_RETURN_VERSION = 5;
    private static final int FARM_LOGISTICS_VERSION = 6;
    private static final int FISHING_VERSION = 7;
    private static final int RESEARCHED_HARVEST_VERSION = 8;
    private static final int VERSION = RESEARCHED_HARVEST_VERSION;
    private static final int MAX_ENTRIES = 4096;
    private static final int MAX_SOURCE_BLOCKS = 4096;
    private static final int WORKSHOP_SECTION = 0x544F4F4C;

    private CivicCodec() {}

    static byte[] encode(CivicBook book) {
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(VERSION);
            out.writeInt(book.nextId);
            out.writeInt(count(book.entries.size(), MAX_ENTRIES));
            for (CivicJob job : book.entries.values()) {
                writeJob(out, job);
                checkSize(out.size());
            }
            out.writeInt(count(book.towns.size(), MAX_ENTRIES));
            for (var entry : book.towns.entrySet()) {
                out.writeInt(entry.getKey());
                writeTown(out, entry.getValue());
                checkSize(out.size());
            }
            out.writeInt(count(book.cargo.size(), MAX_ENTRIES));
            for (var cargo : book.cargo.values()) {
                out.writeInt(cargo.cityId());
                out.writeInt(cargo.owner());
                out.writeInt(cargo.worker());
                out.writeInt(cargo.amount());
                out.writeBoolean(cargo.recalled());
                out.writeDouble(cargo.lastX());
                out.writeDouble(cargo.lastY());
                out.writeDouble(cargo.lastZ());
                out.writeLong(cargo.returnDeadline());
                out.writeBoolean(cargo.reachedDepot());
                out.writeInt(cargo.delivered());
            }
            writeSites(out, book);
            writePursuits(out, book);
            writeCaughtFish(out, book);
            writeFishingOrders(out, book);
            writeWorkshops(out, book);
            checkSize(out.size());
        } catch (IOException e) {
            throw new IllegalArgumentException("无法编码民生账本", e);
        }
        return bytes.toByteArray();
    }

    /** 解码到新建的账本。调用方在成功后接管数据并重建索引。 */
    static void restore(CivicBook fresh, byte[] bytes) {
        checkSize(bytes.length);
        if (bytes.length == 0) return;
        try (var in = new DataInputStream(new ByteArrayInputStream(bytes))) {
            readBook(in, fresh);
        } catch (IOException e) {
            throw new IllegalArgumentException("民生账本内容损坏", e);
        }
    }

    private static void readBook(DataInputStream in, CivicBook book) throws IOException {
        int version = in.readInt();
        if (version < 1 || version > VERSION) throw new IllegalArgumentException("未知的民生账本版本");
        book.nextId = positive(in.readInt());
        Set<Integer> workers = new HashSet<>();
        int jobs = count(in.readInt(), MAX_ENTRIES);
        for (int i = 0; i < jobs; i++) {
            CivicJob job = readJob(in, version);
            if (job.id >= book.nextId) throw new IllegalArgumentException("民生工单编号越过分配位置");
            if (book.entries.putIfAbsent(job.id, job) != null) {
                throw new IllegalArgumentException("民生工单编号重复");
            }
            if (job.active()) registerWorker(workers, job.worker, job.amount);
        }
        int towns = count(in.readInt(), MAX_ENTRIES);
        for (int i = 0; i < towns; i++) {
            int cityId = positive(in.readInt());
            if (book.towns.putIfAbsent(cityId, readTown(in, version)) != null) {
                throw new IllegalArgumentException("城市民生账目重复");
            }
        }
        int hunts = count(in.readInt(), MAX_ENTRIES);
        for (int i = 0; i < hunts; i++) {
            var cargo = readHuntCargo(in, version);
            if (book.cargo.putIfAbsent(cargo.cityId(), cargo) != null) {
                throw new IllegalArgumentException("城市在途猎获重复");
            }
            registerWorker(workers, cargo.worker(), cargo.amount());
        }
        if (version >= SITES_VERSION) readSites(in, book, version);
        if (version >= FARM_LOGISTICS_VERSION) readPursuits(in, book, workers);
        if (version >= FISHING_VERSION) {
            readCaughtFish(in, book);
            readFishingOrders(in, book, workers);
        }
        if (version >= RESEARCHED_HARVEST_VERSION && in.available() > 0) readWorkshops(in, book);
        if (in.read() != -1) throw new IllegalArgumentException("民生账本末尾有多余数据");
    }

    // 原有 v8 也可直接结束，只有实际打造过工具的城才附记截止日。
    private static void writeWorkshops(DataOutputStream out, CivicBook book) throws IOException {
        var equipped = book.towns.entrySet().stream().filter(entry -> entry.getValue().toolsUntilDay >= 0).toList();
        if (equipped.isEmpty()) return;
        out.writeInt(WORKSHOP_SECTION);
        out.writeInt(count(equipped.size(), MAX_ENTRIES));
        for (var entry : equipped) {
            out.writeInt(entry.getKey());
            out.writeLong(entry.getValue().toolsUntilDay);
        }
    }

    private static void readWorkshops(DataInputStream in, CivicBook book) throws IOException {
        if (in.readInt() != WORKSHOP_SECTION) throw new IllegalArgumentException("民生账本末尾有多余数据");
        int entries = count(in.readInt(), book.towns.size());
        for (int i = 0; i < entries; i++) {
            var town = book.towns.get(in.readInt());
            long untilDay = in.readLong();
            if (town == null || town.toolsUntilDay >= 0 || untilDay < 0) {
                throw new IllegalArgumentException("城市工坊记录无效");
            }
            town.toolsUntilDay = untilDay;
        }
    }

    private static void writePursuits(DataOutputStream out, CivicBook book) throws IOException {
        out.writeInt(count(book.pursuits.size(), MAX_ENTRIES));
        for (var pursuit : book.pursuits.values()) {
            out.writeInt(pursuit.cityId());
            out.writeInt(pursuit.owner());
            out.writeInt(pursuit.worker());
            out.writeInt(pursuit.prey());
            out.writeLong(pursuit.deadline());
            out.writeBoolean(pursuit.ordered());
            out.writeBoolean(pursuit.recalled());
            out.writeBoolean(pursuit.fixedPrey());
            out.writeDouble(pursuit.lastX());
            out.writeDouble(pursuit.lastY());
            out.writeDouble(pursuit.lastZ());
        }
    }

    private static void readPursuits(DataInputStream in, CivicBook book, Set<Integer> workers) throws IOException {
        int count = count(in.readInt(), MAX_ENTRIES);
        for (int i = 0; i < count; i++) {
            var pursuit = new HuntPursuit(in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readLong(),
                    in.readBoolean(), in.readBoolean(), in.readBoolean(), in.readDouble(), in.readDouble(), in.readDouble());
            registerWorker(workers, pursuit.worker(), 0);
            if (book.cargo.containsKey(pursuit.cityId()) || book.pursuits.putIfAbsent(pursuit.cityId(), pursuit) != null) {
                throw new IllegalArgumentException("城市追猎阶段重复");
            }
        }
    }

    private static void writeCaughtFish(DataOutputStream out, CivicBook book) throws IOException {
        out.writeInt(count(book.caughtFish.size(), CivicBook.MAX_CAUGHT_FISH));
        for (UUID fish : book.caughtFish) {
            out.writeLong(fish.getMostSignificantBits());
            out.writeLong(fish.getLeastSignificantBits());
        }
    }

    private static void readCaughtFish(DataInputStream in, CivicBook book) throws IOException {
        int count = count(in.readInt(), CivicBook.MAX_CAUGHT_FISH);
        for (int i = 0; i < count; i++) {
            UUID fish = new UUID(in.readLong(), in.readLong());
            if (!book.caughtFish.add(fish)) throw new IllegalArgumentException("捕获记录重复");
        }
    }

    private static void writeFishingOrders(DataOutputStream out, CivicBook book) throws IOException {
        var orders = book.fishingOrders();
        out.writeInt(count(orders.size(), MAX_ENTRIES));
        for (var order : orders) {
            out.writeInt(order.cityId());
            out.writeInt(order.owner());
            out.writeInt(order.worker());
            out.writeLong(order.fish().getMostSignificantBits());
            out.writeLong(order.fish().getLeastSignificantBits());
            out.writeInt(order.bankX());
            out.writeInt(order.bankY());
            out.writeInt(order.bankZ());
            out.writeInt(order.waterX());
            out.writeInt(order.waterY());
            out.writeInt(order.waterZ());
            out.writeLong(order.deadline());
            out.writeBoolean(order.ordered());
            out.writeDouble(order.lastX());
            out.writeDouble(order.lastY());
            out.writeDouble(order.lastZ());
            out.writeInt(order.windup());
        }
    }

    private static void readFishingOrders(DataInputStream in, CivicBook book, Set<Integer> workers) throws IOException {
        Set<UUID> fishIds = new HashSet<>();
        int count = count(in.readInt(), MAX_ENTRIES);
        for (int i = 0; i < count; i++) {
            int city = in.readInt();
            int owner = in.readInt();
            int worker = in.readInt();
            UUID fish = new UUID(in.readLong(), in.readLong());
            var order = new FishingOrder(city, owner, worker, fish,
                    in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readInt(), in.readInt(),
                    in.readLong(), flag(in), in.readDouble(), in.readDouble(), in.readDouble(), in.readInt());
            registerWorker(workers, worker, 0);
            if (book.fishCaught(fish)) throw new IllegalArgumentException("已捕活鱼仍有预约");
            if (!fishIds.add(fish)) throw new IllegalArgumentException("活鱼预约重复");
            if (book.cargo.containsKey(city) || book.pursuits.containsKey(city) || book.fishing.putIfAbsent(city, order) != null) {
                throw new IllegalArgumentException("城市猎渔阶段重复");
            }
        }
    }

    private static void writeSites(DataOutputStream out, CivicBook book) throws IOException {
        var sites = book.sites;
        out.writeInt(positive(sites.nextMineId));
        out.writeInt(count(sites.mineSites.size(), CivicSites.MAX_ENTRIES));
        Set<Integer> mineIds = new HashSet<>();
        Set<Integer> mineJobs = new HashSet<>();
        for (var entry : sites.mineSites.entrySet()) {
            var mine = entry.getValue();
            registerMine(book, mine, mineIds, mineJobs);
            if (entry.getKey() != CivicSites.column(mine.x, mine.z)) {
                throw new IllegalArgumentException("矿场绑定的露头已变化");
            }
            out.writeInt(mine.id);
            out.writeInt(mine.cityId);
            out.writeInt(mine.owner);
            out.writeInt(mine.x);
            out.writeInt(mine.z);
            out.writeInt(mine.baseX);
            out.writeInt(mine.baseY);
            out.writeInt(mine.baseZ);
            out.writeInt(mine.turn);
            out.writeInt(mine.progress);
            out.writeInt(mine.jobId);
            out.writeBoolean(mine.paid);
            out.writeBoolean(mine.complete);
            out.writeBoolean(mine.stopped);
            out.writeUTF(mine.issue);
            checkSize(out.size());
        }
        out.writeInt(count(sites.waits.size(), CivicSites.MAX_ENTRIES));
        for (var entry : sites.waits.entrySet()) {
            var wait = entry.getValue();
            CivicSites.validateWaiting(wait);
            if (entry.getKey() != wait.cityId) throw new IllegalArgumentException("等待所绑定的城市已变化");
            out.writeInt(wait.cityId);
            out.writeInt(wait.owner);
            out.writeInt(wait.worker);
            out.writeUTF(wait.action);
            out.writeBoolean(wait.delivered);
            out.writeInt(wait.prey);
            out.writeLong(wait.deadline);
        }
    }

    private static void readSites(DataInputStream in, CivicBook book, int version) throws IOException {
        var sites = book.sites;
        sites.nextMineId = positive(in.readInt());
        Set<Integer> mineIds = new HashSet<>();
        Set<Integer> mineJobs = new HashSet<>();
        int mines = count(in.readInt(), CivicSites.MAX_ENTRIES);
        for (int i = 0; i < mines; i++) {
            var mine = new CivicSites.Mine();
            mine.id = in.readInt();
            mine.cityId = in.readInt();
            mine.owner = in.readInt();
            mine.x = in.readInt();
            mine.z = in.readInt();
            mine.baseX = in.readInt();
            mine.baseY = in.readInt();
            mine.baseZ = in.readInt();
            mine.turn = in.readInt();
            mine.progress = in.readInt();
            mine.jobId = in.readInt();
            mine.paid = flag(in);
            mine.complete = flag(in);
            mine.stopped = flag(in);
            mine.issue = in.readUTF();
            registerMine(book, mine, mineIds, mineJobs);
            sites.insertMine(mine);
        }
        int waits = count(in.readInt(), CivicSites.MAX_ENTRIES);
        for (int i = 0; i < waits; i++) {
            var wait = new CivicSites.Waiting();
            wait.cityId = in.readInt();
            wait.owner = in.readInt();
            wait.worker = in.readInt();
            wait.action = in.readUTF();
            wait.delivered = flag(in);
            if (version >= PENDING_HUNT_VERSION) {
                wait.prey = in.readInt();
                wait.deadline = in.readLong();
            }
            CivicSites.validateWaiting(wait);
            if (sites.waits.putIfAbsent(wait.cityId, wait) != null) {
                throw new IllegalArgumentException("城市交粮等待重复");
            }
        }
    }

    private static void registerMine(CivicBook book, CivicSites.Mine mine, Set<Integer> ids, Set<Integer> jobs) {
        CivicSites.validateMine(mine);
        if (mine.id >= book.sites.nextMineId || !ids.add(mine.id)) {
            throw new IllegalArgumentException("矿场编号重复或越界");
        }
        if (mine.jobId == 0) return;
        var job = book.entries.get(mine.jobId);
        if (!mine.complete || mine.jobId >= book.nextId || !jobs.add(mine.jobId)
                || job != null && (job.kind != CivicJob.Kind.ORE || job.cityId != mine.cityId
                        || !mine.stopped && job.owner != mine.owner)) {
            throw new IllegalArgumentException("矿场关联工单无效");
        }
    }

    private static boolean flag(DataInputStream in) throws IOException {
        int value = in.readUnsignedByte();
        if (value > 1) throw new IllegalArgumentException("民生账本状态标记无效");
        return value == 1;
    }

    private static CivicFood.HuntCargo readHuntCargo(DataInputStream in, int version) throws IOException {
        int cityId = positive(in.readInt());
        int owner = positive(in.readInt());
        int worker = nonnegative(in.readInt());
        int amount = nonnegative(in.readInt());
        boolean recalled = in.readBoolean();
        if (version < HUNT_POSITION_VERSION) return new CivicFood.HuntCargo(cityId, owner, worker, amount, recalled);
        double x = position(in.readDouble());
        double y = position(in.readDouble());
        double z = position(in.readDouble());
        if (version < HUNT_RETURN_VERSION) {
            return new CivicFood.HuntCargo(cityId, owner, worker, amount, recalled, x, y, z);
        }
        long deadline = in.readLong();
        if (deadline < 0) throw new IllegalArgumentException("猎获归仓期限无效");
        boolean reachedDepot = flag(in);
        int delivered = nonnegative(in.readInt());
        if ((long) delivered + amount > Integer.MAX_VALUE) throw new IllegalArgumentException("猎获总量越界");
        return new CivicFood.HuntCargo(cityId, owner, worker, amount, recalled,
                x, y, z, deadline, reachedDepot, delivered);
    }

    private static void writeJob(DataOutputStream out, CivicJob job) throws IOException {
        out.writeInt(job.id);
        out.writeInt(job.cityId);
        out.writeInt(job.owner);
        out.writeInt(job.worker);
        out.writeUTF(job.kind.name());
        out.writeUTF(job.stage.name());
        out.writeUTF(job.area.source());
        out.writeInt(job.area.x0());
        out.writeInt(job.area.z0());
        out.writeInt(job.area.x1());
        out.writeInt(job.area.z1());
        out.writeInt(job.x);
        out.writeInt(job.y);
        out.writeInt(job.z);
        out.writeInt(job.footX);
        out.writeInt(job.footY);
        out.writeInt(job.footZ);
        out.writeInt(job.amount);
        out.writeInt(job.progress);
        out.writeInt(job.waitTicks);
        out.writeInt(job.remaining);
        out.writeInt(job.revision);
        out.writeInt(job.delivered);
        out.writeInt(job.failures);
        out.writeInt(job.lastWorker);
        out.writeUTF(job.item);
        out.writeUTF(job.preferred);
        out.writeUTF(job.reason);
        out.writeBoolean(job.locked);
        out.writeBoolean(job.automatic);
        out.writeBoolean(job.stopAfterDelivery);
        out.writeBoolean(job.urgent);
        out.writeInt(count(job.sourceBlocks.length, MAX_SOURCE_BLOCKS));
        for (long block : job.sourceBlocks) out.writeLong(block);
        out.writeDouble(job.lastX);
        out.writeDouble(job.lastY);
        out.writeDouble(job.lastZ);
        validateReplanted(job);
        out.writeInt(count(job.replantedBlocks.length, MAX_SOURCE_BLOCKS));
        for (long block : job.replantedBlocks) out.writeLong(block);
        validateResearchedHarvest(job);
        out.writeBoolean(job.researchedHarvest);
    }

    private static CivicJob readJob(DataInputStream in, int version) throws IOException {
        var job = new CivicJob();
        job.id = positive(in.readInt());
        job.cityId = positive(in.readInt());
        job.owner = positive(in.readInt());
        job.worker = nonnegative(in.readInt());
        job.kind = CivicJob.Kind.valueOf(in.readUTF());
        job.stage = CivicJob.Stage.valueOf(in.readUTF());
        job.area = new CivicArea(in.readUTF(), in.readInt(), in.readInt(), in.readInt(), in.readInt());
        job.x = in.readInt();
        job.y = in.readInt();
        job.z = in.readInt();
        job.footX = in.readInt();
        job.footY = in.readInt();
        job.footZ = in.readInt();
        job.amount = nonnegative(in.readInt());
        job.progress = nonnegative(in.readInt());
        job.waitTicks = nonnegative(in.readInt());
        job.remaining = nonnegative(in.readInt());
        job.revision = positive(in.readInt());
        job.delivered = nonnegative(in.readInt());
        job.failures = nonnegative(in.readInt());
        job.lastWorker = nonnegative(in.readInt());
        job.item = in.readUTF();
        job.preferred = in.readUTF();
        job.reason = in.readUTF();
        job.locked = in.readBoolean();
        job.automatic = in.readBoolean();
        job.stopAfterDelivery = in.readBoolean();
        job.urgent = in.readBoolean();
        job.sourceBlocks = new long[count(in.readInt(), MAX_SOURCE_BLOCKS)];
        for (int i = 0; i < job.sourceBlocks.length; i++) job.sourceBlocks[i] = in.readLong();
        job.lastX = position(in.readDouble());
        job.lastY = position(in.readDouble());
        job.lastZ = position(in.readDouble());
        if (version >= FARM_LOGISTICS_VERSION) {
            job.replantedBlocks = new long[count(in.readInt(), Math.min(MAX_SOURCE_BLOCKS, job.sourceBlocks.length))];
            for (int i = 0; i < job.replantedBlocks.length; i++) job.replantedBlocks[i] = in.readLong();
            validateReplanted(job);
        }
        if (version >= RESEARCHED_HARVEST_VERSION) {
            job.researchedHarvest = flag(in);
            validateResearchedHarvest(job);
        }
        return job;
    }

    private static void validateResearchedHarvest(CivicJob job) {
        if (job.researchedHarvest && job.kind != CivicJob.Kind.FARM) {
            throw new IllegalArgumentException("研究增产凭据只能绑定农务");
        }
    }

    private static void validateReplanted(CivicJob job) {
        if (job.replantedBlocks.length == 0) return;
        if (job.kind != CivicJob.Kind.FARM) throw new IllegalArgumentException("补种凭据只能绑定农务");
        Set<Long> sources = new HashSet<>();
        for (long block : job.sourceBlocks) sources.add(block);
        for (long block : job.replantedBlocks) {
            if (!sources.remove(block)) throw new IllegalArgumentException("补种凭据重复或缺少原收割位置");
        }
    }

    private static void writeTown(DataOutputStream out, CivicBook.Town town) throws IOException {
        out.writeInt(town.owner);
        out.writeInt(count(town.fields, CivicBook.MAX_EXTRA_FIELDS));
        out.writeInt(town.coal);
        out.writeInt(town.iron);
        out.writeInt(town.diamond);
        out.writeInt(town.wood);
        out.writeInt(town.stone);
        out.writeInt(town.grain);
        out.writeInt(town.game);
        out.writeBoolean(town.industry);
        out.writeBoolean(town.conserve);
        out.writeBoolean(town.stopHunt);
        out.writeBoolean(town.stopWood);
        out.writeBoolean(town.stopOre);
        out.writeBoolean(town.relief);
        out.writeLong(town.lastDay);
        out.writeUTF(town.issue);
        out.writeLong(town.reliefUntil);
        out.writeUTF(town.reliefReason);
    }

    private static CivicBook.Town readTown(DataInputStream in, int version) throws IOException {
        var town = new CivicBook.Town();
        town.owner = nonnegative(in.readInt());
        town.fields = count(in.readInt(), CivicBook.MAX_EXTRA_FIELDS);
        town.coal = nonnegative(in.readInt());
        town.iron = nonnegative(in.readInt());
        town.diamond = nonnegative(in.readInt());
        town.wood = nonnegative(in.readInt());
        town.stone = nonnegative(in.readInt());
        town.grain = nonnegative(in.readInt());
        town.game = nonnegative(in.readInt());
        town.industry = in.readBoolean();
        town.conserve = in.readBoolean();
        town.stopHunt = in.readBoolean();
        town.stopWood = in.readBoolean();
        town.stopOre = in.readBoolean();
        town.relief = in.readBoolean();
        town.lastDay = in.readLong();
        if (town.lastDay < -1L) throw new IllegalArgumentException("城市民生结算日无效");
        town.issue = in.readUTF();
        if (version >= FARM_LOGISTICS_VERSION) {
            town.reliefUntil = in.readLong();
            if (town.reliefUntil < -1) throw new IllegalArgumentException("增粮到期时间无效");
            town.reliefReason = in.readUTF();
        }
        return town;
    }

    private static void registerWorker(Set<Integer> workers, int worker, int amount) {
        if (worker == 0 && amount > 0) throw new IllegalArgumentException("在途货物缺少搬运居民");
        if (worker > 0 && !workers.add(worker)) throw new IllegalArgumentException("民生工单居民重复占用");
    }

    private static int positive(int value) {
        if (value <= 0) throw new IllegalArgumentException("民生账本编号无效");
        return value;
    }

    private static int nonnegative(int value) {
        if (value < 0) throw new IllegalArgumentException("民生账本含有负数");
        return value;
    }

    private static int count(int value, int maximum) {
        if (value < 0 || value > maximum) throw new IllegalArgumentException("民生账本条目数越界");
        return value;
    }

    private static double position(double value) {
        if (Double.isInfinite(value)) throw new IllegalArgumentException("居民位置无效");
        return value;
    }

    private static void checkSize(int size) {
        if (size > SimStateRecord.MAX_CIVIC_JOBS_BYTES) throw new IllegalArgumentException("民生账本过大");
    }
}
