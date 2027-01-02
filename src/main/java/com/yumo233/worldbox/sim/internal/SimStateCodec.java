package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import com.yumo233.worldbox.sim.Alliance;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureRaid;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.CreatureState;
import com.yumo233.worldbox.sim.DiplomacyMail;
import com.yumo233.worldbox.sim.MailStatus;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.SimEnding;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.Stance;

/**
 * 存档编解码（ADR 0028 S7）：把 {@link SandboxSim} 的读档 / 存档两段整体搬到这里。
 *
 * <p>方法体与原来逐行一致，只把对 {@link SandboxSim} 的调用改成 {@code this.sim.*} 或静态直调；
 * 存档字段语义与 {@link SimStateRecord} 的编码顺序不变。</p>
 */
final class SimStateCodec {

    private final SandboxSim sim;
    private final SimState state;
    private final SimConfig config;

    SimStateCodec(SandboxSim sim) {
        this.sim = sim;
        this.state = sim.state;
        this.config = sim.config;
    }

    /**
     * 按快照整体恢复。先 {@link SandboxSim#resetToEmpty()}，再原样建回王国/城/军队。
     *
     * <p>城的 {@code tier} / {@code walls} / {@code troops} 在 {@link City} 的构造里是按人口重算的，
     * 存档记的是当时的值，所以建完还要按快照覆盖回去 —— 不然一座正在施工的城重进后会莫名其妙变级。
     * 王国的 {@code cityIds} 从城的归属重新拼。
     */
    void restoreState(SimStateRecord state) {
        if (state == null) {
            this.sim.resetToEmpty();
            return;
        }
        // v2（外交第一批）存档照样能灌：城策字段缺了按 expand 补，见 CityRecord.policyId()。
        if (state.dataVersion < 2
                || state.dataVersion > SimStateRecord.DATA_VERSION) {
            throw new IllegalArgumentException("存档版本 " + state.dataVersion + " 不认识（当前 "
                    + SimStateRecord.DATA_VERSION + "）");
        }
        int nextResidentId = ResidentRoster.nextIdForRestore(state);
        this.sim.resetToEmpty();

        this.state.day = Math.max(0L, state.day);
        if (SandboxSim.speedPeriodMillis(state.speed) >= 0L) {
            this.state.speed = state.speed;
        }
        this.state.settleMinDistance = SandboxSim.clamp(state.settleMinDistance, SandboxSim.MIN_SETTLE_DISTANCE, SandboxSim.MAX_SETTLE_DISTANCE);
        this.state.marchSpeed = Math.max(SimRules.MARCH_SPEED_MIN, state.marchSpeedBlocksPerDay);
        this.state.techFoodThreshold = Math.max(1, state.techFoodThreshold);
        this.state.playerPolityId = state.playerPolityId;

        for (SimStateRecord.PolityRecord record : state.polities) {
            Polity polity = new Polity(record.id(), record.name(), record.colorArgb(), record.capitalCityId());
            polity.renown = Math.max(0, Math.min(SimRules.RENOWN_MAX, record.renown()));
            polity.vassalOf = Math.max(0, record.vassalOf());
            polity.expansionPaused = state.expansionPauses.contains(polity.id);
            this.state.polities.put(polity.id, polity);
        }

        for (SimStateRecord.CityRecord record : state.cities) {
            int x = SandboxSim.clamp(record.x(), 0, config.size() - 1);
            int z = SandboxSim.clamp(record.z(), 0, config.size() - 1);
            City city = new City(record.id(), record.polityId(), x, z, record.name(),
                    record.population(), record.food(), record.happiness(), record.tech(),
                    record.foundedDay());
            city.population = Math.max(0, record.population());
            city.troops = Math.max(0, record.troops());
            city.tier = SandboxSim.clamp(record.tier(), 1, 4);
            city.walls = Math.max(0, Math.min(SimRules.MAX_WALLS, record.walls()));
            // v2 老档没有政策字段（policyId() 回 expand），读不出来也按默认档补，不报错。
            city.policy = CityPolicy.fromIdOrDefault(record.policyId());
            // v5 之前没有上缴扣减，record 侧已补 0。
            city.tributeDelta = record.tributeDelta();
            // v8 之前没有增长余量，record 侧已补 0；坏档也不能让余量超过一天的量。
            city.growthResidue = Math.max(0.0d, Math.min(0.999d, record.growthResidue()));
            city.developmentFocus = record.developmentFocus();
            if (state.dataVersion >= SimStateRecord.CITY_STOCK_VERSION) {
                city.wood = record.wood();
                city.stone = record.stone();
                city.coal = record.coal();
                city.iron = record.iron();
                city.diamond = record.diamond();
                city.hasSavedMaterials = true;
            }
            city.pass = SimRules.isPassTile(this.config.terrain(), city.x, city.z);
            this.state.cities.put(city.id, city);
            Polity owner = this.state.polities.get(city.polityId);
            if (owner != null) {
                owner.cityIds.add(city.id);
                if (owner.capitalCityId == 0) {
                    owner.capitalCityId = city.id;
                }
            }
        }

        for (SimStateRecord.ArmyRecord record : state.armies) {
            Army army = new Army(record.id(), record.polityId(), record.homeCityId(),
                    record.x(), record.z(), record.strength(), Math.max(0, record.targetCityId()));
            army.reinforcing = record.reinforcing() && army.targetCityId != 0;
            army.marching = record.marching() && army.targetCityId != 0;
            this.state.armies.put(army.id, army);
        }

        // next*Id 必须用存档值，且不能小于现有最大 id + 1（防止手改档把 id 撞了）
        this.state.nextCityId = Math.max(state.nextCityId, maxId(this.state.cities.keySet()));
        this.state.nextArmyId = Math.max(state.nextArmyId, maxId(this.state.armies.keySet()));
        this.state.nextPolityId = Math.max(state.nextPolityId, maxId(this.state.polities.keySet()));
        restoreDiplomacy(state);
        this.state.nextResidentId = nextResidentId;
        this.sim.restoreResidents(state);
        if (state.dataVersion >= SimStateRecord.WORLD_PROGRESS_VERSION) {
            for (var entry : this.state.residentsByCity.entrySet()) {
                for (Resident resident : entry.getValue()) {
                    restoreResidentProgress(resident, state.residentProgress.get(resident.id));
                    if (resident.socialCode != 0) {
                        resident.assignJob(this.state.day, this.state.cities.get(entry.getKey()).tier);
                    }
                }
            }
        }
        RoyalSuccession.restore(this.sim);
        this.state.royalSuccession.restoreVacancies(state, this.state);
        this.state.royalSuccession.restoreLostCapitals(state, this.state);
        restoreColonyTarget(state);
        restoreEmperorOrders(state);
        restoreCreatures(state);
        restoreEnding(state);
        this.sim.missions.restore(state);
        for (Army army : this.state.armies.values()) {
            if (army.settling && this.sim.missions.expeditionPaused(army.id)) army.marching = false;
        }
        this.sim.army.field.restore(state.fieldReports);
        if (state.trialTime >= 0) {
            sim.setTrialFrontier(true);
            this.state.advanceUnits = state.trialTime;
        }
        this.sim.deliveries.clear();
        for (var item : state.deliveries) {
            var city = this.state.cities.get(item.cityId());
            if (city != null && city.polityId == item.owner()) this.sim.deliveries.put(city.id, item);
        }
        if (state.dataVersion >= SimStateRecord.CITY_TREND_VERSION) {
            this.state.cityTrends.restore(state.cityTrends, this.state.cities, this.state.day);
        }
        if (state.dataVersion >= SimStateRecord.CIVIC_JOBS_VERSION) {
            this.sim.civic().restore(state.civicJobs);
        }
        if (sim.usesPhysicalFood()) {
            for (City city : this.state.cities.values()) {
                var cargo = sim.civic().huntCargo(city.id);
                if (cargo != null) this.state.nearby.restoreHuntCarrier(city, sim.resident(cargo.worker()), cargo);
            }
        }
        if (state.dataVersion >= SimStateRecord.TRIAL_LIFE_VERSION) {
            this.state.life.restore(state.trialLife, this.state.cities.keySet());
            for (var journey : this.state.life.refuges().values()) {
                City origin = this.state.cities.get(journey.cityId());
                if (origin.polityId != journey.polityId()
                        || !withinBoard(journey.currentX(), journey.currentZ())
                        || !withinBoard(journey.targetX(), journey.targetZ())) {
                    this.state.life.removeRefuge(journey.cityId());
                }
            }
        }
        sim.realmDecisions().restore(state.realmDecisions);
        ResidentMealCodec.restore(sim, state.meals);
        sim.army.fronts.restore(state.engagements);
        state.manpowerDebt.forEach((city, debt) -> {
            if (debt > 0 && this.state.cities.containsKey(city)) this.state.manpowerDebt.put(city, debt);
        });
        if (state.dataVersion >= SimStateRecord.WORLD_PROGRESS_VERSION) {
            restoreWorldProgress(state.worldProgress);
            this.state.diplomacy.grainShipments.restore(state.grainShipments.stream()
                    .filter(shipment -> withinBoard(shipment.currentX(), shipment.currentZ())).toList());
        }
        this.sim.recomputePolityTroops();
        this.state.lastAdvanceMillis = System.currentTimeMillis();
    }

    private void restoreWorldProgress(SimStateRecord.WorldProgress saved) {
        this.state.creatureTicks = saved.creatureTicks();
        saved.lastAttackDays().forEach((polity, day) -> {
            if (this.state.polities.containsKey(polity)) this.state.lastAttackDay.put(polity, day);
        });
        if (this.state.cities.containsKey(saved.alertCityId())) {
            this.state.alertCityId = saved.alertCityId();
            this.state.alertUntilDay = saved.alertUntilDay();
        }
        this.state.lastAlertDay = saved.lastAlertDay();
        for (int city : saved.expansionRequests()) {
            if (this.state.cities.containsKey(city)) this.state.expandRequested.add(city);
        }
        this.sim.autoDisasters.restore(saved.disasters(), this.state);
    }

    private static void restoreResidentProgress(Resident resident, SimStateRecord.ResidentProgress saved) {
        if (saved != null) {
            resident.hazardHealth = saved.hazardHealth();
            resident.socialCode = saved.socialCode();
        }
    }

    /** 将结局和王国年表写入存档记录。 */
    private void exportEnding(SimStateRecord state) {
        if (this.state.ending == null) {
            state.endingKind = -1;
        } else {
            state.endingKind = this.state.ending.kind().ordinal();
            state.endingDay = this.state.ending.day();
            state.endingVictorPolityId = this.state.ending.victorPolityId();
            state.endingVictorName = this.state.ending.victorName();
            state.endingLastRivalPolityId = this.state.ending.lastRivalPolityId();
            state.endingLastRivalName = this.state.ending.lastRivalName();
            state.endingTopScore = this.state.ending.topScore();
            List<SimStateRecord.ScoreRowRecord> rows =
                    new ArrayList<>(this.state.ending.scoreboard().size());
            for (SimEnding.ScoreRow row : this.state.ending.scoreboard()) {
                rows.add(new SimStateRecord.ScoreRowRecord(row.rank(), row.polityId(), row.name(),
                        row.score(), row.population(), row.cityCount()));
            }
            state.scoreboard = rows;
        }
        var history = this.state.ending == null ? this.state.chronicle : this.state.ending.chronicle();
        state.chronicle = new ArrayList<>(history.size());
        for (var row : history) {
            state.chronicle.add(new SimStateRecord.ChronicleRowRecord(row.day(), row.kind(),
                    row.polityId(), row.name()));
        }
    }

    /** 恢复结局和王国年表。v8 及以前的档默认视为进行中。 */
    private void restoreEnding(SimStateRecord state) {
        if (state.dataVersion < SimStateRecord.ENDING_VERSION) {
            this.state.ending = null;
            return;
        }
        if (state.endingKind == -1 && state.chronicle != null) {
            int start = Math.max(0, state.chronicle.size() - SandboxSim.CHRONICLE_ROWS);
            for (var row : state.chronicle.subList(start, state.chronicle.size())) {
                if (row.day() >= 0 && row.day() <= this.state.day) {
                    this.state.chronicle.addLast(new SimEnding.ChronicleRow(row.day(), row.kind(),
                            row.polityId(), row.name()));
                }
            }
        }
        SimEnding.Kind[] kinds = SimEnding.Kind.values();
        if (state.endingKind < 0 || state.endingKind >= kinds.length) {
            this.state.ending = null;
            return;
        }
        List<SimEnding.ScoreRow> board = new ArrayList<>();
        if (state.scoreboard != null) {
            for (SimStateRecord.ScoreRowRecord row : state.scoreboard) {
                board.add(new SimEnding.ScoreRow(row.rank(), row.polityId(), row.name(), row.score(),
                        row.population(), row.cityCount()));
            }
        }
        List<SimEnding.ChronicleRow> lines = new ArrayList<>();
        if (state.chronicle != null) {
            for (SimStateRecord.ChronicleRowRecord row : state.chronicle) {
                lines.add(new SimEnding.ChronicleRow(row.day(), row.kind(), row.polityId(), row.name()));
            }
        }
        this.state.ending = new SimEnding(kinds[state.endingKind], state.endingDay, state.endingVictorPolityId,
                state.endingVictorName, state.endingLastRivalPolityId, state.endingLastRivalName,
                state.endingTopScore, board, lines);
    }

    /**
     * 把存档里的落点灌回来。老档（v4 及以前）没有这一段，读出来 {@code colonyPolityId <= 0}，
     * 按「没有落点」处理 = 维持原来的自动选点。
     */
    private void restoreColonyTarget(SimStateRecord state) {
        if (state.dataVersion >= SimStateRecord.EMPEROR_ORDERS_VERSION && !state.colonyTargets.isEmpty()) {
            for (SimStateRecord.ColonyTargetRecord target : state.colonyTargets) {
                restoreColonyTarget(target.polityId(), target.x(), target.z(), target.setDay());
            }
        } else {
            restoreColonyTarget(state.colonyPolityId, state.colonyX, state.colonyZ, state.colonySetDay);
        }
    }

    private void restoreColonyTarget(int polityId, int x, int z, long setDay) {
        if (this.state.polities.containsKey(polityId)) {
            // 手改档的坐标也限制在本局棋盘内。
            this.state.colonyTargets.put(polityId, new SandboxSim.ColonyTarget(polityId,
                    SandboxSim.clamp(x, 0, config.size() - 1), SandboxSim.clamp(z, 0, config.size() - 1), setDay));
        }
    }

    private void restoreEmperorOrders(SimStateRecord saved) {
        if (saved.dataVersion < SimStateRecord.EMPEROR_ORDERS_VERSION) {
            return;
        }
        for (SimStateRecord.PendingAttackRecord order : saved.pendingAttacks) {
            int self = order.selfPolityId();
            int enemy = order.targetPolityId();
            if (self != enemy && this.state.polities.containsKey(self) && this.state.polities.containsKey(enemy)
                    && order.warStartDay() >= 0L && order.targetCityId() >= 0) {
                this.state.pendingAttacks.putIfAbsent(self,
                        new ArmyService.PendingAttack(self, enemy, order.targetCityId(), order.warStartDay()));
            }
        }
        for (SimStateRecord.ArmyTargetRecord target : saved.armyTargets) {
            Army army = this.state.armies.get(target.armyId());
            if (army != null && army.targetCityId != 0 && !army.reinforcing && target.targetPolityId() > 0) {
                this.state.orderedEnemyByArmy.put(army.id, target.targetPolityId());
            }
        }
        for (SimStateRecord.ExpansionDayRecord entry : saved.expansionDays) {
            if (this.state.cities.containsKey(entry.cityId()) && entry.day() >= 0L && entry.day() <= this.state.day) {
                this.state.lastExpandDay.put(entry.cityId(), entry.day());
                if (entry.newColony()) {
                    this.state.newColonies.add(entry.cityId());
                }
            }
        }
        boolean hasFrontierState = saved.dataVersion >= SimStateRecord.FRONTIER_EXPEDITION_VERSION;
        boolean hasResidentIdentity = saved.dataVersion >= SimStateRecord.COLONY_RESIDENT_VERSION;
        boolean startedTrial = saved.trialTime >= 0;
        for (SimStateRecord.ColonyExpeditionRecord expedition : saved.colonyExpeditions) {
            Army army = this.state.armies.get(expedition.armyId());
            City home = army == null ? null : this.state.cities.get(army.homeCityId);
            // 试玩返程可能改投另一座同国城，路线不再受原母城供给圈限制。
            long stepLimit = startedTrial && expedition.returning()
                    ? (long) config.size() * config.size() - 1
                    : maxColonySteps(expedition.radius(), hasFrontierState);
            if (army != null && army.strength > 0 && army.targetCityId == 0
                    && this.state.polities.containsKey(army.polityId)
                    && expedition.radius() > 0 && expedition.radius() <= SandboxSim.MAX_SETTLE_DISTANCE * 3 / 2
                    && expedition.remainingSteps() >= 0
                    && expedition.remainingSteps() <= stepLimit
                    && expedition.population() > 0 && expedition.food() >= 0
                    && withinBoard(expedition.homeX(), expedition.homeZ()) && withinBoard(expedition.x(), expedition.z())
                    && withinBoard(army.x, army.z)) {
                boolean validHome = home != null && home.polityId == army.polityId
                        && home.x == expedition.homeX() && home.z == expedition.homeZ();
                // 已出发的实名居民随原队撤返，母城失效时仍须保留其身份和物资。
                boolean trialResidentsInTransit = startedTrial && hasResidentIdentity
                        && !expedition.residents().isEmpty();
                if (!validHome && !trialResidentsInTransit) {
                    this.state.armies.remove(army.id);
                    continue;
                }
                // 目的地可能刚被建城或被另一支队伍选中，是否改道由运行时处理。
                List<Resident> residents = hasResidentIdentity
                        ? expedition.residents().stream().map(ResidentRoster::restoreResident).toList() : List.of();
                if (saved.dataVersion >= SimStateRecord.WORLD_PROGRESS_VERSION) {
                    for (Resident resident : residents) {
                        restoreResidentProgress(resident, saved.residentProgress.get(resident.id));
                    }
                }
                ColonyExpedition restored = new ColonyExpedition(expedition.homeX(), expedition.homeZ(),
                        expedition.radius(), expedition.x(), expedition.z(), expedition.population(), expedition.food(),
                        expedition.returning(), expedition.remainingSteps(), null, residents,
                        hasResidentIdentity && expedition.autonomous(), hasResidentIdentity ? expedition.reason() : "");
                if (saved.dataVersion >= SimStateRecord.WORLD_PROGRESS_VERSION) {
                    restored.voyage = restoreVoyage(restored, saved.colonyVoyages.get(army.id));
                }
                if (hasFrontierState) {
                    if (!restored.returning) {
                        restored.waitMillis = Math.clamp(expedition.waitMillis(), 0L, ColonyExpedition.MAX_WAIT_MILLIS);
                    }
                    restored.warnedPolities.addAll(expedition.warnedPolities());
                }
                if (this.state.colonyExpeditions.putIfAbsent(army.id, restored) == null) {
                    army.settling = true;
                    army.marching = restored.waitMillis == 0;
                }
            }
        }
    }

    private List<SiteSelector.Point> restoreVoyage(ColonyExpedition expedition, List<SimStateRecord.VoyagePoint> saved) {
        if (saved == null || saved.isEmpty() || saved.size() > expedition.radius) return List.of();
        var previous = new SiteSelector.Point(expedition.homeX, expedition.homeZ);
        var seen = new HashSet<SiteSelector.Point>();
        seen.add(previous);
        var route = new ArrayList<SiteSelector.Point>(saved.size());
        for (var point : saved) {
            if (!withinBoard(point.x(), point.z())) return List.of();
            var next = new SiteSelector.Point(point.x(), point.z());
            if (Math.abs((long) next.x() - previous.x()) + Math.abs((long) next.z() - previous.z()) != 1
                    || !seen.add(next)) return List.of();
            route.add(next);
            previous = next;
        }
        if (!expedition.returning && (previous.x() != expedition.siteX || previous.z() != expedition.siteZ)) return List.of();
        return List.copyOf(route);
    }

    private static long maxColonySteps(int radius, boolean hasFrontierState) {
        if (!hasFrontierState) return radius;
        // 改道与返程沿原供给圈寻路。最短路径最多走过外接方框中的每格一次。
        long diameter = 2L * radius + 1;
        return diameter * diameter - 1;
    }

    private boolean withinBoard(int x, int z) {
        return x >= 0 && x < config.size() && z >= 0 && z < config.size();
    }

    /** 把存档里的外交切片灌回 {@link SimState#diplomacy}。ordinal 越界的条目直接丢（手改档不该炸整个存档）。 */
    // 旧档只有无方向的计时器。只认本轮备战期内这两个国家之间已生效的宣战信。
    private static int warAttacker(SimStateRecord.DiploTimerRecord timer, List<DiplomacyMail> mails) {
        int a = DiplomacyOffice.lowIdOf(timer.stanceKey());
        int b = DiplomacyOffice.highIdOf(timer.stanceKey());
        if (timer.attacker() == a || timer.attacker() == b) return timer.attacker();
        for (var mail : mails.reversed()) {
            if (mail.type != MailType.DECLARE_WAR || mail.status != MailStatus.ACCEPTED) continue;
            if (mail.createdDay < timer.warStartDay() - SimRules.WAR_PREP_DAYS_MAX
                    || mail.createdDay > timer.warStartDay() - SimRules.WAR_PREP_DAYS_MIN) continue;
            if (mail.fromPolityId == a && mail.toPolityId == b) return a;
            if (mail.fromPolityId == b && mail.toPolityId == a) return b;
        }
        return a;
    }

    private void restoreDiplomacy(SimStateRecord state) {
        List<DiplomacyMail> mails = new ArrayList<>();
        if (state.mails != null) {
            MailType[] types = MailType.values();
            MailStatus[] statuses = MailStatus.values();
            for (SimStateRecord.MailRecord record : state.mails) {
                if (record.typeOrdinal() < 0 || record.typeOrdinal() >= types.length) {
                    continue;
                }
                if (record.statusOrdinal() < 0 || record.statusOrdinal() >= statuses.length) {
                    continue;
                }
                mails.add(new DiplomacyMail(record.id(), record.fromPolityId(), record.toPolityId(),
                        types[record.typeOrdinal()], record.createdDay(), this.state.diplomacy.tickCount,
                        statuses[record.statusOrdinal()], record.counterId(), record.note()));
            }
        }
        List<Alliance> alliances = new ArrayList<>();
        if (state.alliances != null) {
            for (SimStateRecord.AllianceRecord record : state.alliances) {
                Alliance alliance = new Alliance(record.id(), record.name(), record.colorArgb(), record.foundedDay());
                if (record.memberPolityIds() != null) {
                    for (Integer member : record.memberPolityIds()) {
                        if (member != null && member > 0) {
                            alliance.memberPolityIds.add(member);
                        }
                    }
                }
                alliance.level = Math.max(1, Math.min(SimRules.ALLIANCE_MAX_LEVEL, record.level()));
                alliances.add(alliance);
            }
        }
        Map<Long, DiplomacyOffice.WarPreparation> warStart = new LinkedHashMap<>();
        Map<Long, Long> cooldown = new LinkedHashMap<>();
        if (state.diploTimers != null) {
            for (SimStateRecord.DiploTimerRecord record : state.diploTimers) {
                if (record.warStartDay() >= 0L && knownPair(record.stanceKey())) {
                    warStart.put(record.stanceKey(), new DiplomacyOffice.WarPreparation(
                            record.warStartDay(), warAttacker(record, mails)));
                }
                if (record.peaceCooldownUntil() >= 0L) {
                    cooldown.put(record.stanceKey(), record.peaceCooldownUntil());
                }
            }
        }
        Map<Integer, Long> tributes = new LinkedHashMap<>();
        if (state.tributes != null) {
            for (SimStateRecord.VassalTributeRecord record : state.tributes) {
                tributes.put(record.vassalPolityId(), record.lastTributeDay());
            }
        }
        this.state.diplomacy.restore(mails, state.nextMailId, alliances, state.nextAllianceId,
                warStart, cooldown, tributes, state.warPrepDays);
        if (state.dataVersion < SimStateRecord.CAMPAIGN_VERSION) {
            // 旧档只有明确的宗主、联盟成员与停战日，不能从宣战信或备战期限推断正在开战。
            for (Alliance alliance : alliances) {
                for (int a : alliance.memberPolityIds) for (int b : alliance.memberPolityIds) {
                    if (a < b) restorePair(SimRules.stanceKey(a, b), Stance.ALLIANCE);
                }
            }
            cooldown.forEach((key, until) -> {
                if (until >= this.state.day) restorePair(key, Stance.TRUCE);
            });
            for (Polity polity : this.state.polities.values()) {
                if (polity.vassalOf > 0) restorePair(SimRules.stanceKey(polity.id, polity.vassalOf), Stance.VASSAL);
            }
            return;
        }
        for (var relation : state.relations) {
            if (!knownPair(relation.pair())) continue;
            Stance stance = Stance.valueOf(relation.stance());
            this.state.stances.put(relation.pair(), stance);
            if (stance == Stance.TENSION && relation.tensionSince() >= 0) {
                this.state.tensionSince.put(relation.pair(), relation.tensionSince());
                this.state.warDelay.put(relation.pair(), Math.max(0, relation.warDelay()));
            }
        }
        for (var player : state.players) {
            if (this.state.polities.containsKey(player.polityId())) {
                this.sim.bindPlayerPolity(player.uuid(), player.polityId());
            }
        }
        for (var record : state.conflicts) {
            if (!knownPair(record.pair())) continue;
            WarState war = new WarState(record.start());
            war.outcome = WarState.Outcome.valueOf(record.outcome());
            war.endDay = record.end();
            war.battles = Math.max(0, record.battles());
            war.attackerStrength = Math.max(0, record.attackerStrength());
            war.defenderStrength = Math.max(0, record.defenderStrength());
            war.attackerLosses = Math.max(0, record.attackerLosses());
            war.defenderLosses = Math.max(0, record.defenderLosses());
            war.citiesTaken = Math.max(0, record.citiesTaken());
            war.winnerPolityId = Math.max(0, record.winnerPolityId());
            war.reparationsFood = Math.max(0, record.reparationsFood());
            war.reparationsTroops = Math.max(0, record.reparationsTroops());
            this.state.warStates.put(record.pair(), war);
        }
        for (var relation : this.state.stances.entrySet()) {
            if (relation.getValue() == Stance.WAR) this.sim.beginWarLedger(relation.getKey());
        }
    }

    private void restorePair(long pair, Stance stance) {
        if (knownPair(pair)) state.stances.put(pair, stance);
    }

    private boolean knownPair(long pair) {
        int a = (int) (pair >>> 32), b = (int) pair;
        return a > 0 && a < b && state.polities.containsKey(a) && state.polities.containsKey(b);
    }

    /** 导出当前状态。导的是「现在」，不是开局参数。 */
    SimStateRecord currentState() {
        List<SimStateRecord.PolityRecord> polityRecords = new ArrayList<>(this.state.polities.size());
        for (Polity polity : this.state.polities.values()) {
            polityRecords.add(new SimStateRecord.PolityRecord(
                    polity.id, polity.name, polity.colorArgb, polity.capitalCityId,
                    polity.renown, polity.vassalOf));
        }
        List<SimStateRecord.CityRecord> cityRecords = new ArrayList<>(this.state.cities.size());
        for (City city : this.state.cities.values()) {
            cityRecords.add(new SimStateRecord.CityRecord(
                    city.id, city.polityId, city.x, city.z, city.name, city.population, city.food,
                    city.troops, city.happiness, city.tech, city.tier, city.walls, city.foundedDay,
                    CityPolicy.orDefault(city.policy).id(), city.tributeDelta, city.growthResidue, city.developmentFocus,
                    city.wood, city.stone, city.coal, city.iron, city.diamond));
        }
        List<SimStateRecord.ArmyRecord> armyRecords = new ArrayList<>(this.state.armies.size());
        for (Army army : this.state.armies.values()) {
            armyRecords.add(new SimStateRecord.ArmyRecord(
                    army.id, army.polityId, army.homeCityId, army.x, army.z, army.strength,
                    army.targetCityId, army.marching, army.reinforcing));
        }
        List<SimStateRecord.ResidentRecord> residentRecords =
                new ArrayList<>(this.sim.residentCount());
        for (List<Resident> roster : this.state.residentsByCity.values()) {
            for (Resident resident : roster) {
                residentRecords.add(saveResident(resident));
            }
        }
        SimStateRecord state = new SimStateRecord(
                SimStateRecord.DATA_VERSION,
                config.seed(), this.state.day, this.state.speed, this.state.settleMinDistance, this.state.marchSpeed, this.state.techFoodThreshold, this.state.playerPolityId,
                this.state.nextCityId, this.state.nextArmyId, this.state.nextPolityId, polityRecords, cityRecords, armyRecords);
        exportDiplomacy(state);
        state.residents = residentRecords;
        state.nextResidentId = this.state.nextResidentId;
        // 顺序与 SimStateRecord#encode 一致：先 v5 的殖民落点，再 v7 的野兽表与袭城表。
        exportColonyTarget(state);
        exportEmperorOrders(state);
        exportCreatures(state);
        // 写入结局和王国年表。
        exportEnding(state);
        this.state.royalSuccession.exportLostCapitals(state, this.state);
        this.sim.missions.save(state);
        state.fieldReports = this.sim.army.field.savedReports();
        for (Polity polity : this.state.polities.values()) {
            if (polity.expansionPaused) state.expansionPauses.add(polity.id);
        }
        state.deliveries.addAll(this.sim.deliveries.values());
        state.cityTrends = this.state.cityTrends.save(this.state.cities.values());
        state.captureLife(this.sim.trialTime(), this.sim.civic(),
                this.state.life.snapshot(this.state.cities.keySet()));
        state.realmDecisions = sim.realmDecisions().snapshot();
        state.meals = ResidentMealCodec.capture(sim);
        state.engagements = sim.army.fronts.save();
        this.state.manpowerDebt.forEach((city, debt) -> {
            if (debt > 0 && this.state.cities.containsKey(city)) state.manpowerDebt.put(city, debt);
        });
        if (!state.realmDecisions.equals(RealmDecisions.Snapshot.EMPTY) || state.meals.length != 0
                || !state.engagements.isEmpty() || !state.manpowerDebt.isEmpty()) state.dataVersion = SimStateRecord.REALM_VERSION;
        exportWorldProgress(state);
        for (List<Resident> roster : this.state.residentsByCity.values()) {
            exportResidentProgress(roster, state.residentProgress);
        }
        for (ColonyExpedition expedition : this.state.colonyExpeditions.values()) {
            exportResidentProgress(expedition.residents, state.residentProgress);
        }
        state.grainShipments = this.state.diplomacy.grainShipments.snapshot();
        if (!state.worldProgress.equals(SimStateRecord.WorldProgress.EMPTY) || !state.residentProgress.isEmpty()
                || !state.grainShipments.isEmpty() || !state.colonyVoyages.isEmpty()
                || state.creatures.stream().anyMatch(creature -> creature.herdCityId() > 0)) {
            state.dataVersion = SimStateRecord.WORLD_PROGRESS_VERSION;
        }
        return state;
    }

    private void exportWorldProgress(SimStateRecord saved) {
        boolean hasAlertCity = this.state.cities.containsKey(this.state.alertCityId);
        saved.worldProgress = new SimStateRecord.WorldProgress(this.state.creatureTicks, this.state.lastAttackDay,
                hasAlertCity ? this.state.alertCityId : 0, hasAlertCity ? this.state.alertUntilDay : -1L,
                this.state.lastAlertDay, this.state.expandRequested, this.sim.autoDisasters.snapshot(this.state));
    }

    private static void exportResidentProgress(List<Resident> residents, Map<Integer, SimStateRecord.ResidentProgress> progress) {
        for (Resident resident : residents) {
            if (resident.hazardHealth != SimHazardRules.RESIDENT_ENV_HEALTH || resident.socialCode != 0) {
                progress.put(resident.id, new SimStateRecord.ResidentProgress(resident.hazardHealth, resident.socialCode));
            }
        }
    }

    /** 把落点摊平进存档；没有落点写 0，读档那边按「没有落点」处理。 */
    private void exportColonyTarget(SimStateRecord state) {
        SandboxSim.ColonyTarget target = this.sim.colonyTarget();
        state.colonyPolityId = target == null ? 0 : target.polityId();
        state.colonyX = target == null ? 0 : target.x();
        state.colonyZ = target == null ? 0 : target.z();
        state.colonySetDay = target == null ? 0L : target.setDay();
    }

    private void exportEmperorOrders(SimStateRecord saved) {
        this.state.pendingAttacks.values().forEach(order -> saved.pendingAttacks.add(
                new SimStateRecord.PendingAttackRecord(order.selfPolityId(), order.targetPolityId(),
                        order.targetCityId(), order.warStartDay())));
        this.state.orderedEnemyByArmy.forEach((army, enemy) -> saved.armyTargets.add(
                new SimStateRecord.ArmyTargetRecord(army, enemy)));
        this.state.colonyTargets.values().forEach(target -> saved.colonyTargets.add(
                new SimStateRecord.ColonyTargetRecord(target.polityId(), target.x(), target.z(), target.setDay())));
        this.state.lastExpandDay.forEach((city, day) -> saved.expansionDays.add(
                new SimStateRecord.ExpansionDayRecord(city, day, this.state.newColonies.contains(city))));
        this.state.colonyExpeditions.forEach((army, expedition) -> {
            saved.colonyExpeditions.add(new SimStateRecord.ColonyExpeditionRecord(
                        army, expedition.homeX, expedition.homeZ, expedition.radius,
                        expedition.siteX, expedition.siteZ, expedition.population, expedition.food,
                        expedition.returning, expedition.remainingSteps, expedition.waitMillis,
                        new ArrayList<>(expedition.warnedPolities),
                        expedition.residents.stream().map(SimStateCodec::saveResident).toList(),
                        expedition.autonomous, expedition.reason));
            if (!expedition.voyage.isEmpty()) {
                saved.colonyVoyages.put(army, expedition.voyage.stream()
                        .map(point -> new SimStateRecord.VoyagePoint(point.x(), point.z())).toList());
            }
        });
    }

    private static SimStateRecord.ResidentRecord saveResident(Resident resident) {
        return new SimStateRecord.ResidentRecord(resident.id, resident.cityId, resident.name, resident.duty.ordinal(),
                resident.bornDay, resident.parentA, resident.parentB, resident.lastBirthDay, resident.appearance.packed());
    }

    /** 把野兽表与袭城表摊平进存档（v7 块，放最后）。 */
    private void exportCreatures(SimStateRecord state) {
        List<SimStateRecord.CreatureRecord> creaturesRecords =
                new ArrayList<>(this.state.creatures.count());
        for (Creature creature : this.state.creatures.all()) {
            creaturesRecords.add(new SimStateRecord.CreatureRecord(
                    creature.id, creature.species.key(), creature.x, creature.z, creature.health,
                    creature.state.ordinal(), creature.targetCreatureId, creature.targetCityId,
                    creature.bornDay, creature.herdCityId));
        }
        state.creatures = creaturesRecords;

        List<SimStateRecord.RaidRecord> raidRecords =
                new ArrayList<>(this.state.creatures.raids().size());
        for (CreatureRaid raid : this.state.creatures.raids()) {
            raidRecords.add(new SimStateRecord.RaidRecord(
                    raid.id, raid.targetCityId, raid.startDay, raid.remaining,
                    raid.stage.ordinal(), raid.outcome.ordinal()));
        }
        state.raids = raidRecords;
        state.nextCreatureId = this.state.creatures.nextId();
        state.nextRaidId = this.state.creatures.nextRaidId();
    }

    /**
     * 灌野兽表与袭城表（v7）。v5 及更早的存档没有这两块，读进来就是「世界里还没有野兽」，
     * 不抛异常 —— 老档照常能玩。
     */
    private void restoreCreatures(SimStateRecord state) {
        if (state.dataVersion < SimStateRecord.CREATURE_VERSION) {
            return;
        }
        if (state.creatures != null) {
            for (SimStateRecord.CreatureRecord record : state.creatures) {
                int herdCity = state.dataVersion >= SimStateRecord.WORLD_PROGRESS_VERSION
                        && this.state.cities.containsKey(record.herdCityId()) ? record.herdCityId() : 0;
                this.state.creatures.restoreCreature(record.id(),
                        CreatureSpecies.byKey(record.speciesKey()),
                        record.x(), record.z(), record.health(),
                        CreatureState.fromOrdinal(record.stateOrdinal()),
                        record.targetCreatureId(), record.targetCityId(), record.bornDay(), herdCity);
            }
        }
        if (state.raids != null) {
            for (SimStateRecord.RaidRecord record : state.raids) {
                this.state.creatures.restoreRaid(record.id(), record.targetCityId(), record.startDay(),
                        record.remaining(),
                        CreatureRaid.RaidStage.fromOrdinal(record.stageOrdinal()),
                        CreatureRaid.RaidOutcome.fromOrdinal(record.outcomeOrdinal()));
            }
        }
        this.state.creatures.ensureNextId(state.nextCreatureId);
        this.state.creatures.ensureNextRaidId(state.nextRaidId);
    }

    /** 把 {@link SimState#diplomacy} 的账本摊平进存档。 */
    private void exportDiplomacy(SimStateRecord state) {
        state.nextMailId = this.state.diplomacy.nextMailId();
        state.nextAllianceId = this.state.diplomacy.nextAllianceId();
        state.warPrepDays = this.state.diplomacy.warPrepDays();

        List<SimStateRecord.MailRecord> mails = new ArrayList<>();
        for (DiplomacyMail mail : this.state.diplomacy.mailList()) {
            mails.add(new SimStateRecord.MailRecord(mail.id, mail.fromPolityId,
                    mail.toPolityId, mail.type.ordinal(), mail.createdDay, mail.status.ordinal(),
                    mail.counterId, mail.note));
        }
        state.mails = mails;

        List<SimStateRecord.AllianceRecord> alliances = new ArrayList<>();
        for (Alliance alliance : this.state.diplomacy.allianceList()) {
            alliances.add(new SimStateRecord.AllianceRecord(alliance.id,
                    alliance.name, alliance.colorArgb, alliance.foundedDay, alliance.level,
                    new ArrayList<>(alliance.memberPolityIds)));
        }
        state.alliances = alliances;

        // 备战倒计时和停战冷却共用一张 key 表，一条记录带两个「没有就是 -1」的日号
        Map<Long, DiplomacyOffice.WarPreparation> warStart = this.state.diplomacy.warStartDayView();
        Map<Long, Long> cooldown = this.state.diplomacy.peaceCooldownView();
        java.util.Set<Long> keys = new java.util.LinkedHashSet<>(warStart.keySet());
        keys.addAll(cooldown.keySet());
        List<SimStateRecord.DiploTimerRecord> timers = new ArrayList<>(keys.size());
        for (Long key : keys) {
            var prep = warStart.get(key);
            timers.add(new SimStateRecord.DiploTimerRecord(key, prep == null ? -1L : prep.day(),
                    cooldown.getOrDefault(key, -1L), prep == null ? 0 : prep.attacker()));
        }
        state.diploTimers = timers;

        List<SimStateRecord.VassalTributeRecord> tributes = new ArrayList<>();
        for (Map.Entry<Integer, Long> entry : this.state.diplomacy.lastTributeDayView().entrySet()) {
            tributes.add(new SimStateRecord.VassalTributeRecord(entry.getKey(), entry.getValue()));
        }
        state.tributes = tributes;
        this.state.stances.forEach((pair, stance) -> {
            if (stance != Stance.PEACE && knownPair(pair)) {
                state.relations.add(new SimStateRecord.RelationRecord(pair, stance.name(),
                        this.state.tensionSince.getOrDefault(pair, -1L),
                        this.state.warDelay.getOrDefault(pair, SimRules.AI_WAR_DELAY_MIN)));
            }
        });
        this.state.warStates.forEach((pair, war) -> {
            if (knownPair(pair)) state.conflicts.add(new SimStateRecord.ConflictRecord(
                    pair, war.startDay, war.endDay, war.outcome.name(), war.battles,
                    war.attackerStrength, war.defenderStrength, war.attackerLosses, war.defenderLosses,
                    war.citiesTaken, war.winnerPolityId, war.reparationsFood, war.reparationsTroops));
        });
        this.state.royalSuccession.exportVacancies(state);
        this.state.playerPolities.forEach((uuid, polity) ->
                state.players.add(new SimStateRecord.PlayerRecord(uuid, polity)));
    }

    /** 集合里最大的 id；空集合返回 1（下一个可用 id）。 */
    private static int maxId(java.util.Collection<Integer> ids) {
        int max = 0;
        for (int id : ids) {
            if (id > max) {
                max = id;
            }
        }
        return max + 1;
    }

public void resetToEmpty(SandboxSim sim) { sim.state.life.clear(); sim.state.cities.clear(); sim.state.armies.clear(); sim.state.polities.clear(); sim.state.stances.clear(); sim.state.tensionSince.clear(); sim.state.warDelay.clear(); sim.state.lastExpandDay.clear(); sim.state.lastAttackDay.clear(); sim.state.expandRequested.clear(); sim.state.colonyTargets.clear(); sim.state.pendingAttacks.clear(); sim.state.orderedEnemyByArmy.clear(); sim.state.colonyExpeditions.clear(); sim.state.newColonies.clear(); sim.state.lastExpansionChoice = SandboxSim.ColonyChoice.NONE; sim.state.lastColonyReject = ""; sim.state.lastColonyRejectDay = 0; sim.state.growthQueue.clear(); sim.state.battleQueue.clear(); sim.state.battleHistory.clear(); sim.state.events.clear(); sim.state.diplomacy.clear(); sim.state.pendingEliminations.clear(); sim.state.manpowerDebt.clear(); sim.state.warStates.clear(); sim.state.ending = null; sim.state.battleTotal = 0; sim.state.nextCityId = 1; sim.state.nextArmyId = 1; sim.state.nextPolityId = 1; sim.state.residentsByCity.clear(); sim.state.nextResidentId = 1; sim.state.creatures.clear(); sim.state.creatureTicks = 0L; sim.state.day = 0L; sim.state.speed = 0; sim.state.advanceUnits = 0; sim.state.pendingJumpDays = 0; sim.state.playerPolityId = 0; sim.state.playerPolities.clear(); sim.state.lastAdvanceMillis = System.currentTimeMillis(); sim.state.diplomacy.clear(); }
}
