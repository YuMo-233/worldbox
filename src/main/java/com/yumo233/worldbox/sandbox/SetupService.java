package com.yumo233.worldbox.sandbox;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.stream.Collectors;

import org.slf4j.Logger;

import com.mojang.logging.LogUtils;
import com.yumo233.worldbox.build.ArchigenxHouses;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.entity.CivicWork;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.TrialFixture;
import com.yumo233.worldbox.game.TrialLobby;
import com.yumo233.worldbox.game.TrialStarts;
import com.yumo233.worldbox.god.GodTools;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.SimView;
import com.yumo233.worldbox.worldgen.SandboxBoardTerrain;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * 开局流程的服务端实现：清自动开局、摆三国、投部落、解除暂停。
 *
 * <p>指令层（{@code command/SandboxSetupCommands}）只做权限与文本，
 * 这里才是真正动世界的地方。工单 §二 与 §三 的每一条都落在这几个方法上。</p>
 */
public final class SetupService {

    /**
     * 外交场景（{@link #diplo}）固定用的城人口：60 → tier 2（{@code TIER2_POPULATION=50} ≤ 60 &lt; 200）。
     *
     * <p>只给外交场景撑面板判据用，不是对局开局人口 —— 玩家投部落 / 野生 AI 王国的人口一律读
     * 对局规则 {@code rules.startPopulation()}（Item 309 收口）。</p>
     */
    public static final int SETUP_POPULATION = 60;

    public static final int TRIAL_MIN_POPULATION = Math.max(SimRules.EXPAND_MIN_POPULATION,
            (SimRules.ATTACK_MIN_STRENGTH + SimRules.MIN_HOME_GARRISON) * SimRules.GARRISON_PER_POPULATION);

    /** 三国开局摆几座。 */
    public static final int THREE_COUNT = 3;

    /** 外交场景摆几个王国（甲 + 乙丙丁戊己），见 {@link #diplo}。 */
    public static final int DIPLO_COUNT = 6;

    /** 外交场景的六个王国名：甲是宗主（玩家），乙丙是甲的附庸，丁与甲交战，戊是己的附庸。 */
    private static final String[] DIPLO_NAMES = {"甲国", "乙国", "丙国", "丁国", "戊国", "己国"};

    /** 外交场景的旗色，与 {@link #DIPLO_NAMES} 一一对应。 */
    private static final int[] DIPLO_COLORS = {
            0xFFFF6B4A, 0xFF00A693, 0xFFB06BFF, 0xFFFFD24A, 0xFF4AB4FF, 0xFF9B6BFF
    };

    /** 摆完立刻铺方块最多铺几轮（每轮一整份建造预算）。 */
    private static final int FIRST_BUILD_ROUNDS = 4096;

    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Map<MinecraftServer, TrialGrid> TRIAL_GRIDS = new WeakHashMap<>();

    /** 三国的旗色，与 AI 王国同一套（青绿：#59C36A 在草地上 dE76 只有 10.9，看不清，见 SimHost.AI_COLORS 注释）。M6b 独立沙盘引用它，故放开为 public。 */
    public static final int[] THREE_COLORS = {
            0xFFFF6B4A, 0xFF00A693, 0xFFB06BFF
    };

    private SetupService() {
    }

    /** 首次加载模型只在后台执行，选址与落子不等住宅。 */
    public static void prewarmCapital(int population) {
        ArchigenxHouses.prewarmAsync(SimRules.tierForPopulation(population));
    }

    /** 一次操作的成败 + 给玩家看的一句话。 */
    public record Outcome(boolean ok, String message) {}

    // ---------------------------------------------------------------- setup start

    /**
     * 进选点模式：清掉自动开局 → 空局 → 暂停。
     *
     * @return 成功时 {@code message} 是给玩家的一行提示
     */
    public static Outcome start(MinecraftServer server) {
        if (SetupSession.get(server).competitiveRound()) {
            return fail("多人对局请用 /worldbox game end 结束，或 /worldbox game next 开下一局");
        }
        return startRound(server);
    }

    /** 正式对局准备自己的棋盘。 */
    public static Outcome startRound(MinecraftServer server) {
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return fail("沙盘维度没加载，开不了局（服务端还没准备好，稍后重试）");
        }
        SimControl sim = SimHost.startEmpty(server);
        if (sim == null) {
            return fail("模拟核心没起来，开不了局（服务端还没准备好，稍后重试）");
        }
        CityBuilder.clearAll(server);
        sim.setSpeed(0);
        long seed = SimHost.seedOf(server);
        SetupSession.get(server).reset(SetupSession.Mode.MANUAL, seed);
        LOGGER.info("[worldbox] setup start：清空成空局，暂停时间，进选点模式（seed {}, 间距 {} 格）",
                seed, sim.settleMinDistance());
        return ok("开局已重置：世界暂停，进选点模式（每次点一下投一个部落，投完房主 /worldbox setup go）");
    }

    // ---------------------------------------------------------------- setup three

    /** 三国开局：三个 AI 王国各一座 tier2 的城。 */
    public static Outcome three(MinecraftServer server, Long seedArg) {
        if (SetupSession.get(server).competitiveRound()) {
            return fail("多人对局中不能切换到三国开局");
        }
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return fail("沙盘维度没加载，开不了局（服务端还没准备好，稍后重试）");
        }
        long seed = seedArg == null ? SimHost.seedOf(server) : seedArg;
        SimControl sim = SimHost.startEmpty(server);
        if (sim == null) {
            return fail("模拟核心没起来，开不了局（服务端还没准备好，稍后重试）");
        }
        CityBuilder.clearAll(server);
        sim.setSpeed(0);

        SetupSites.Grid grid = gridOf(server, sim);
        if (grid == null) {
            return fail("高度图没就绪，算不出落点（服务端还没准备好，稍后重试）");
        }
        // 城是 33×33 见方：落点离棋盘边至少「建成半径 + 2」，不然城会被棋盘边切掉
        int margin = com.yumo233.worldbox.build.CityPlots.buildRadius(2) + 2;
        int[][] sites = SetupSites.planTriangle(seed, grid, THREE_COUNT, sim.settleMinDistance(), margin);
        if (sites == null) {
            return fail("找不到三个互相隔开 " + sim.settleMinDistance() + " 格的合法落点，棋盘水面太多？");
        }

        List<Integer> cityIds = new ArrayList<>();
        // M6b：三国人口故意不等（58/124/191 三档按种子抖动并循环挪位），否则三城驻军一样多，
        // AI 永远进不了 TENSION。具体值由 SimRules 的纯函数给，同 seed 可复现。
        int[] populations = com.yumo233.worldbox.sim.SimRules.setupThreePopulations(seed);
        for (int i = 0; i < sites.length; i++) {
            int polityId = sim.foundPolity(com.yumo233.worldbox.sim.SimRules.polityName(seed, i + 1),
                    THREE_COLORS[i % THREE_COLORS.length]);
            int cityId = sim.foundCityForce(polityId, sites[i][0], sites[i][1], populations[i], null);
            cityIds.add(cityId);
            City city = sim.city(cityId);
            LOGGER.info("[worldbox] setup three：王国 #{}「{}」城 #{}「{}」@{},{} 人口 {} tier {}",
                    polityId, sim.polity(polityId).name, cityId, city.name, city.x, city.z,
                    city.population, city.tier);
        }
        CityBuilder.forceActive(server, true);
        int rounds = buildPresetUntilSettled(server, sandbox, sim);
        // 贴边城市会惊动边缘海水/岩浆，清掉棋盘外一圈漏出的流体（M3 的 city_border 门禁扫这个）。
        SandboxHygiene.clearOutsideBand(server);

        SetupSession session = SetupSession.get(server);
        session.reset(SetupSession.Mode.THREE, seed);
        StringBuilder detail = new StringBuilder();
        for (int cityId : cityIds) {
            City city = sim.city(cityId);
            detail.append(String.format(Locale.ROOT, "%s#%d(%d,%d) ", city.name, cityId, city.x, city.z));
        }
        LOGGER.info("[worldbox] setup three 完成：seed {}，3 城 {}，铺了 {} 轮",
                seed, detail.toString().trim(), rounds);
        return ok("三国开局就绪（seed " + seed + "）：" + detail.toString().trim()
                + "；房主 /worldbox setup go 开跑");
    }

    // ---------------------------------------------------------------- setup diplo

    /**
     * 外交场景开局（Item 216）：六个王国摆好关系，玩家绑定宗主「甲」，好让云端画面判据有一块
     * 能读出<b>附庸栏 / 宗主栏 / 目标行立场 / 联盟行数</b>的固定局面。
     *
     * <p>关系（和 {@code DiplomacyPanelModelTest} 造的是同一套，判据口径一致）：</p>
     * <ul>
     *   <li>乙、丙 是甲的附庸；戊 是己 的附庸；丁与甲 交战；</li>
     *   <li>全服 4 个联盟、甲身上 4 段停战期。</li>
     * </ul>
     *
     * <p>不铺方块：这块世界只是给面板判据用的背景，省掉 {@link #three} 那套建造流程，
     * 场景脚本能在分钟级跑完。{@code speed=0} 停在这里等 {@code setup go}。</p>
     */
    public static Outcome diplo(MinecraftServer server, ServerPlayer player, Long seedArg) {
        if (SetupSession.get(server).competitiveRound()) {
            return fail("多人对局中不能切换到外交场景");
        }
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return fail("沙盘维度没加载，开不了局（服务端还没准备好，稍后重试）");
        }
        long seed = seedArg == null ? SimHost.seedOf(server) : seedArg;
        SimControl sim = SimHost.startEmpty(server);
        if (sim == null) {
            return fail("模拟核心没起来，开不了局（服务端还没准备好，稍后重试）");
        }
        sim.setSpeed(0);

        SetupSites.Grid grid = gridOf(server, sim);
        if (grid == null) {
            return fail("高度图没就绪，算不出落点（服务端还没准备好，稍后重试）");
        }
        // 城是 33×33 见方：落点离棋盘边至少「建成半径 + 2」，不然城会被棋盘边切掉
        int margin = com.yumo233.worldbox.build.CityPlots.buildRadius(2) + 2;
        int[][] sites = SetupSites.planTriangle(seed, grid, DIPLO_COUNT, sim.settleMinDistance(), margin);
        if (sites == null) {
            return fail("找不到六个互相隔开 " + sim.settleMinDistance() + " 格的合法落点，棋盘水面太多？");
        }

        int[] ids = new int[DIPLO_COUNT];
        for (int i = 0; i < DIPLO_COUNT; i++) {
            ids[i] = sim.foundPolity(DIPLO_NAMES[i], DIPLO_COLORS[i]);
            int cityId = sim.foundCityForce(ids[i], sites[i][0], sites[i][1], SETUP_POPULATION,
                    DIPLO_NAMES[i] + "城");
            City city = sim.city(cityId);
            LOGGER.info("[worldbox] setup diplo：王国 #{}「{}」城 #{}「{}」@{},{} 人口 {} tier {}",
                    ids[i], sim.polity(ids[i]).name, cityId, city.name, city.x, city.z,
                    city.population, city.tier);
        }
        int jia = ids[0], yi = ids[1], bing = ids[2], ding = ids[3], wu = ids[4], ji = ids[5];

        // 附庸：乙、丙 归甲；戊 归己。
        vassal(sim, jia, yi);
        vassal(sim, jia, bing);
        vassal(sim, ji, wu);

        // 丁与甲 交战。
        sim.setStance(jia, ding, com.yumo233.worldbox.sim.Stance.WAR);

        // 全服 4 个联盟（面板联盟栏最多 8 行，item 216 要证明不再被 3 行卡死）。
        // 故意不把甲拉进联盟：甲与乙丙是附庸、与丁交战，结盟会把这几对的立场改掉。
        sim.diplomacy().foundAlliance(sim, yi, bing, "乙丙盟");
        sim.diplomacy().foundAlliance(sim, yi, ji, "乙己盟");
        sim.diplomacy().foundAlliance(sim, bing, ji, "丙己盟");
        sim.diplomacy().foundAlliance(sim, ding, ji, "丁己盟");

        // 甲身上 4 段停战期（停战栏同样不再 3 行封顶）。
        for (int other : new int[] {yi, bing, wu, ji}) {
            sim.diplomacy().startTruce(jia, other, sim.day() + 30);
        }

        // 玩家绑定宗主「甲」：面板按「玩家 UUID → 王国」取数据。
        sim.setPlayerPolity(jia);
        if (player != null) {
            sim.bindPlayerPolity(player.getUUID().toString(), jia);
        }

        SetupSession session = SetupSession.get(server);
        session.reset(SetupSession.Mode.THREE, seed);
        if (player != null) {
            session.markPlaced(player.getUUID());
        }
        String text = "外交场景就绪（seed " + seed + "）：宗主「甲」#" + jia + "，附庸乙、丙，"
                + "交战国丁，己的附庸戊；房主 /worldbox setup go 开跑";
        LOGGER.info("[worldbox] setup diplo 完成：seed {}，{}", seed, text);
        return ok(text);
    }

    /** 立附庸：正式路径是「VASSAL 信被接受」，等价状态就是 {@code vassalOf} + {@code Stance.VASSAL}。 */
    private static void vassal(SimControl sim, int overlordId, int vassalId) {
        sim.polity(vassalId).vassalOf = overlordId;
        // 登记上缴起点，否则「距下次上缴」会一直显示 -（正式路径在 VASSAL 信被接受时登记）。
        sim.diplomacy().beginTribute(vassalId, sim.day());
        sim.setStance(overlordId, vassalId, com.yumo233.worldbox.sim.Stance.VASSAL);
    }

    // ---------------------------------------------------------------- setup go / reset / status

    /** 解除暂停。权限判定在指令层。 */
    public static Outcome go(MinecraftServer server) {
        if (SetupSession.get(server).competitiveRound()) {
            return fail("多人对局全员落点后自动开跑，开跑后用 /worldbox game resume 恢复时间");
        }
        SimControl sim = SimHost.get(server);
        if (sim == null) {
            return fail("模拟核心没起来（服务端还没准备好，稍后重试）");
        }
        try {
            sim.setSpeed(1);
        } catch (IllegalArgumentException e) {
            return fail(e.getMessage());
        }
        SetupSession.get(server).markRunning();
        LOGGER.info("[worldbox] setup go：解除暂停，day {}，城 {} 座", sim.day(), sim.cities().size());
        return ok("时间开跑（1×）。城 " + sim.cities().size() + " 座，day " + sim.day());
    }

    /** 清空玩家部落，重新选点。权限判定在指令层。 */
    public static Outcome reset(MinecraftServer server) {
        Outcome started = start(server);
        if (started.ok()) {
            SimHost.clearSaved(server);
        }
        return started;
    }

    /** 一行状态：{@code phase=paused mode=manual players=0 cities=0 day=0}。 */
    public static String status(MinecraftServer server) {
        SetupSession session = SetupSession.get(server);
        SimView sim = SimHost.get(server);
        int cities = sim == null ? 0 : sim.cities().size();
        long day = sim == null ? 0L : sim.day();
        return session.describe(cities, day);
    }

    // ---------------------------------------------------------------- 投部落

    /** 在已准备的暂停棋盘上一次落完试炼首都。由服务端线程调用，空字符串表示成功。 */
    public static String placeTrial(MinecraftServer server, List<TrialLobby.Entrant> entrants) {
        return placeTrial(server, entrants, 0, List.of());
    }

    public static String placeTrial(MinecraftServer server, List<TrialLobby.Entrant> entrants,
                                    int aiCount, List<TrialStarts.Start> aiSites) {
        if (server == null) {
            return "服务端没就绪";
        }
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return "沙盘维度没加载";
        }
        SimControl sim = SimHost.peek(server);
        if (sim == null) {
            return "模拟核心没就绪";
        }
        TrialGrid terrain = trialGrid(server, sandbox, sim);
        if (terrain == null) {
            return "选点地形还没准备好，稍等一下再试";
        }
        int population = GameService.state(server).rules().startPopulation();
        int tier = SimRules.tierForPopulation(Math.max(population, TRIAL_MIN_POPULATION));
        int margin = trialCapitalMargin(tier, terrain.map().size());
        String result = placeTrial(sim, SetupSession.get(server), entrants, aiCount, aiSites, population,
                (x, z) -> terrain.capitalReasonAt(margin, tier, x, z),
                city -> placeTrialCapital(server, sandbox, sim, city),
                cityId -> withdrawTrialCapital(server, sandbox, cityId));
        if (result.isEmpty()) {
            CityBuilder.forceActive(server, true);
            try {
                SetupSyncService.pushGrid(server);
            } catch (RuntimeException failure) {
                LOGGER.warn("[worldbox] 试炼首都已落定，推送选点栅格失败", failure);
            }
        }
        return result;
    }

    private static void placeTrialCapital(MinecraftServer server, ServerLevel sandbox, SimView sim, City city) {
        long previousFailures = CityBuilder.setBlockFailures(server);
        CityBuilder.placeTrialCapital(server, sandbox, sim, city);
        if (CityBuilder.placedOf(server, city.id) == 0 || CityBuilder.setBlockFailures(server) != previousFailures) {
            throw new IllegalStateException("首都 #" + city.id + " 的初始方块未能铺完");
        }
    }

    private static void withdrawTrialCapital(MinecraftServer server, ServerLevel sandbox, int cityId) {
        // 账本在撤回时会被移除，先保留副本，供建造队列未能排空时恢复已落笔的格子。
        Map<Long, BlockState> originals = CityBuilder.originalOf(server, cityId);
        long previousFailures = CityBuilder.setBlockFailures(server);
        try {
            CityBuilder.withdrawCapital(server, sandbox, cityId);
            if (CityBuilder.setBlockFailures(server) == previousFailures) {
                return;
            }
        } catch (RuntimeException failure) {
            LOGGER.warn("[worldbox] 撤回试炼首都 #{} 时建造队列未能完成，按原方块补还", cityId, failure);
        }
        for (var entry : originals.entrySet()) {
            BlockPos pos = BlockPos.of(entry.getKey());
            BlockState original = entry.getValue();
            if (sandbox.getBlockState(pos) != original) {
                sandbox.setBlock(pos, original, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            }
        }
        for (var entry : originals.entrySet()) {
            if (sandbox.getBlockState(BlockPos.of(entry.getKey())) != entry.getValue()) {
                throw new IllegalStateException("首都 #" + cityId + " 有原方块未能还原");
            }
        }
    }

    static String placeTrial(SimControl sim, SetupSession session, List<TrialLobby.Entrant> entrants,
                             int population, BiFunction<Integer, Integer, SetupSites.Reason> siteReason,
                             Consumer<City> placeCapital, IntConsumer withdrawCapital) {
        return placeTrial(sim, session, entrants, 0, List.of(), population, siteReason, placeCapital, withdrawCapital);
    }

    static String placeTrial(SimControl sim, SetupSession session, List<TrialLobby.Entrant> entrants,
                             int aiCount, List<TrialStarts.Start> aiSites, int population,
                             BiFunction<Integer, Integer, SetupSites.Reason> siteReason,
                             Consumer<City> placeCapital, IntConsumer withdrawCapital) {
        if (!session.selecting() || sim.speed() != 0) {
            return "现在不是暂停选点阶段";
        }
        if (session.placedCount() != 0 || !sim.polities().isEmpty() || !sim.cities().isEmpty()) {
            return "试炼需要从空棋盘开始";
        }
        if (entrants == null || entrants.size() > TrialLobby.MAX_PARTICIPANTS) {
            return "试炼真人参战人数必须为 0 到 " + TrialLobby.MAX_PARTICIPANTS + " 人";
        }
        if (aiCount < 0 || aiCount > TrialFixture.MAX_AI_NATIONS) {
            return "AI 王国数量必须为 0 到 " + TrialFixture.MAX_AI_NATIONS;
        }
        if (entrants.isEmpty() && aiCount == 0) {
            return "开局至少需要一位参战玩家或一个 AI 王国";
        }
        if (entrants.size() + aiCount > TrialLobby.MAX_PARTICIPANTS) {
            return "参战玩家与 AI 王国总数超过棋盘容量";
        }
        if (population < 1) {
            return "开局人口必须至少为 1";
        }
        String error = validateTrialEntrants(sim, entrants, siteReason);
        if (!error.isEmpty()) {
            return error;
        }

        List<TrialStarts.Start> aiStarts = TrialFixture.chooseAiStarts(aiCount, sim.settleMinDistance(),
                entrants.stream().map(TrialLobby.Entrant::start).toList(), aiSites,
                (x, z) -> siteReason.apply(x, z) == SetupSites.Reason.OK && sim.isSettleable(x, z));
        if (aiStarts.size() != aiCount) {
            return "剩余起点放不下 " + aiCount + " 个 AI 王国";
        }
        var humanColors = entrants.stream().map(TrialLobby.Entrant::flagColor).collect(Collectors.toSet());
        var aiColors = TrialLobby.flagColors().stream().filter(color -> !humanColors.contains(color)).limit(aiCount).toList();
        if (aiColors.size() != aiCount) return "可用旗色不足，无法安置 AI 王国";

        // 正常建城会按人口配发粮食和驻军，试玩首都只补足人口下限。
        int capitalPopulation = Math.max(population, TRIAL_MIN_POPULATION);
        // 空局快照用来一起恢复国城、玩家绑定、建城事件与 ID。世界方块按建造账本逆序撤回。
        SimStateRecord before = sim.currentState();
        List<Integer> capitals = new ArrayList<>(entrants.size() + aiCount);
        List<UUID> placed = new ArrayList<>(entrants.size());
        int attemptedCapitals = 0;
        try {
            for (TrialLobby.Entrant entrant : entrants) {
                TrialLobby.Start start = entrant.start();
                int polityId = sim.foundPolity(entrant.nationName(), entrant.flagColor());
                int cityId = sim.foundCity(polityId, start.x(), start.z(), capitalPopulation, entrant.capitalName());
                sim.bindPlayerPolity(entrant.id().toString(), polityId);
                capitals.add(cityId);
            }
            for (int i = 0; i < aiStarts.size(); i++) {
                var start = aiStarts.get(i);
                String nationName = SimRules.polityName(sim.seed(), sim.nextPolityId());
                int polityId = sim.foundPolity(nationName, aiColors.get(i));
                int cityId = sim.foundCity(polityId, start.x(), start.z(), capitalPopulation, null);
                capitals.add(cityId);
            }
            for (int cityId : capitals) {
                attemptedCapitals++;
                placeCapital.accept(sim.city(cityId));
            }
            for (TrialLobby.Entrant entrant : entrants) {
                if (!session.markPlaced(entrant.id())) {
                    throw new IllegalStateException("重复标记试炼落城：" + entrant.id());
                }
                placed.add(entrant.id());
            }
            return "";
        } catch (RuntimeException failure) {
            boolean rollbackFailed = false;
            for (int cityId : capitals.subList(0, attemptedCapitals).reversed()) {
                try {
                    withdrawCapital.accept(cityId);
                } catch (RuntimeException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                    rollbackFailed = true;
                }
            }
            placed.forEach(session::unmarkPlaced);
            try {
                sim.restoreState(before);
            } catch (RuntimeException rollbackFailure) {
                failure.addSuppressed(rollbackFailure);
                rollbackFailed = true;
            }
            LOGGER.error("[worldbox] 试炼批量落城失败，已尝试撤回整批首都", failure);
            return rollbackFailed ? "试炼落城失败，回滚未完成，请房主重建棋盘" : "试炼落城失败，已撤回本次落城，请重试";
        }
    }

    private static String validateTrialEntrants(SimControl sim, List<TrialLobby.Entrant> entrants,
                                                BiFunction<Integer, Integer, SetupSites.Reason> siteReason) {
        Set<UUID> players = new HashSet<>();
        Set<Integer> flags = new HashSet<>();
        Set<String> startIds = new HashSet<>();
        List<TrialLobby.Start> sites = new ArrayList<>(entrants.size());
        int distance = sim.settleMinDistance();
        long distanceSquared = (long) distance * distance;
        for (TrialLobby.Entrant entrant : entrants) {
            if (entrant == null || entrant.id() == null || entrant.start() == null) {
                return "有参战玩家尚未填写完整的开局信息";
            }
            if (!players.add(entrant.id()) || sim.playerPolityId(entrant.id().toString()) > 0) {
                return "有玩家重复参战或已绑定王国";
            }
            if (entrant.nationName() == null || entrant.nationName().isBlank()
                    || entrant.capitalName() == null || entrant.capitalName().isBlank()) {
                return "王国名和首都名不能为空";
            }
            if (!TrialLobby.validFlagColor(entrant.flagColor())
                    || !flags.add(entrant.flagColor())) {
                return "有参战玩家的旗色无效或重复";
            }
            TrialLobby.Start start = entrant.start();
            if (!startIds.add(start.id())) {
                return "首都起点重复：" + start.id();
            }
            int x = start.x();
            int z = start.z();
            String reason = switch (siteReason.apply(x, z)) {
                case OK -> sim.isSettleable(x, z) ? null : "地形无法建城";
                case OUT_OF_BOUNDS -> "超出沙盘范围";
                case WATER -> "位于水中";
                case TOO_STEEP -> "坡度太陡";
                case TOO_NEAR -> "离已有城太近";
            };
            if (reason != null) {
                return "首都起点「" + start.id() + "」" + reason;
            }
            for (TrialLobby.Start other : sites) {
                long dx = (long) x - other.x();
                long dz = (long) z - other.z();
                if ((dx == 0 && dz == 0) || dx * dx + dz * dz < distanceSquared) {
                    return "首都起点「" + start.id() + "」和「" + other.id() + "」距离不足 "
                            + distance + " 格";
                }
            }
            sites.add(start);
        }
        return "";
    }

    /**
     * 玩家点了一下地图：校验通过就建王国 + 建城 + 先铺广场和宫殿。
     *
     * <p>每人只能投一次（{@link SetupSession#markPlaced} 挡住第二次），投过要重来走
     * {@code setup reset}。</p>
     *
     * @param startPopulation 开城人口，由调用方按对局规则 {@code rules.startPopulation()} 现读传入
     *                        （ADR 0027：sandbox 侧不直接 import game，规则只认传入的值）
     */
    public static Outcome placeTribe(ServerPlayer player, int x, int z, String name, int startPopulation) {
        if (player == null) {
            return fail("这条指令要玩家来执行");
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            return fail("服务端没就绪");
        }
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return fail("沙盘维度没加载");
        }
        SetupSession session = SetupSession.get(server);
        if (!session.selecting()) {
            return fail("现在不是选点阶段");
        }
        if (session.hasPlaced(player.getUUID())) {
            return fail("你已经投过部落了，想换点请用 /worldbox game withdraw 撤回重选（或房主 /worldbox setup reset）");
        }
        SimControl sim = SimHost.get(server);
        if (sim == null) {
            return fail("模拟核心没起来（服务端还没准备好，稍后重试）");
        }

        String playerId = player.getUUID().toString();
        if (sim.playerPolityId(playerId) > 0) {
            return fail("你当前不能建立新的初始王国");
        }
        SetupSites.Grid grid = gridOf(server, sim);
        if (grid == null) {
            return fail("选点地形还没准备好，稍等一下再试");
        }
        SetupSites.Reason reason = grid.reasonAt(x, z);
        if (reason != SetupSites.Reason.OK) {
            // 回执只解析一次，解析器是服务端语言（单机=本机语言；专用服=服务端语言）。
            // 想完全跟玩家客户端语言走要把 Outcome 换成 Component 让客户端解析，留给第二阶段。
            int distance = SetupSites.hintDistance(-1, sim.settleMinDistance());
            String hintKey = SetupSites.hintKey(reason);
            LOGGER.info("[worldbox] 投部落被拒：{} @{},{} —— {}（{}）",
                    player.getGameProfile().getName(), x, z, hintKey, distance);
            String hint = reason == SetupSites.Reason.TOO_NEAR
                    ? Component.translatable(hintKey, distance).getString()
                    : Component.translatable(hintKey).getString();
            return fail(hint);
        }

        String polityName = trimName(name, player.getGameProfile().getName() + "的国");
        String cityName = trimName(null, player.getGameProfile().getName() + "的城");
        int polityId = sim.foundPolity(polityName, GodTools.nextPolityColor(sim));
        int cityId;
        try {
            cityId = sim.foundCity(polityId, x, z, startPopulation, cityName);
        } catch (IllegalArgumentException e) {
            sim.removePolity(polityId);
            LOGGER.info("[worldbox] 投部落失败：{} @{},{} —— {}", player.getGameProfile().getName(), x, z,
                    e.getMessage());
            return fail("这儿建不了城：" + e.getMessage());
        }
        if (!session.competitiveRound()) {
            sim.setPlayerPolity(polityId);
        }
        // 多人局里每人一个国：按 UUID 记好，名牌/快照才知道哪个国是谁的。
        sim.bindPlayerPolity(playerId, polityId);
        session.markPlaced(player.getUUID());

        CityBuilder.forceActive(server, true);
        City city = sim.city(cityId);
        CityBuilder.placeCapital(server, sandbox, sim, city);
        int blocks = CityBuilder.placedOf(server, cityId);
        // 新城会改变附近的选点合法性，已落点的玩家同时收到关闭预览的包。
        SetupSyncService.pushGrid(server);

        String text = String.format(Locale.ROOT, "城 #%d「%s」已落地 @%d,%d 人口 %d，广场已就绪，城内继续施工",
                cityId, city.name, city.x, city.z, city.population);
        LOGGER.info("[worldbox] 投部落成功：{} → 王国 #{}「{}」{}（首批 {} 格，已投 {} 人）",
                player.getGameProfile().getName(), polityId, polityName, text, blocks, session.placedCount());
        return ok(text);
    }

    /**
     * 撤回自己的落点（Item 325）：只允许在选点阶段、自己已经落过点时。
     *
     * <p>做四件事：把自己的王国连同城从模拟核心删掉（不记灭国事件、不动别人）、
     * 让 {@link CityBuilder} 把这座城铺过的方块还原、把自己从已投名单里拿掉、
     * 重新下发栅格让客户端又能点。选点阶段模拟是暂停的，所以此时这个王国名下
     * 只有这一座城。</p>
     */
    public static Outcome withdrawTribe(ServerPlayer player) {
        if (player == null) {
            return fail("这条指令要玩家来执行");
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            return fail("服务端没就绪");
        }
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return fail("沙盘维度没加载");
        }
        SetupSession session = SetupSession.get(server);
        if (!session.selecting()) {
            return fail("现在不是选点阶段，不能撤回落点");
        }
        if (!session.hasPlaced(player.getUUID())) {
            return fail("你还没选落点，不用撤回");
        }
        SimControl sim = SimHost.get(server);
        if (sim == null) {
            return fail("模拟核心没起来（服务端还没准备好，稍后重试）");
        }

        int polityId = sim.playerPolityId(player.getUUID().toString());
        String old = "（王国已经不在了）";
        int blocks = 0;
        if (polityId > 0 && sim.polity(polityId) != null) {
            City oldCity = null;
            for (City city : sim.cities()) {
                if (city.polityId == polityId) {
                    oldCity = city;
                    break;
                }
            }
            if (oldCity != null) {
                blocks = CityBuilder.placedOf(server, oldCity.id);
                old = String.format(Locale.ROOT, "城 #%d「%s」@%d,%d",
                        oldCity.id, oldCity.name, oldCity.x, oldCity.z);
            }
            sim.removePolity(polityId);
            if (oldCity != null) {
                CityBuilder.withdrawCapital(server, sandbox, oldCity.id);
            }
        }
        session.unmarkPlaced(player.getUUID());
        SetupSyncService.pushGrid(server);
        String text = "已撤回你的落点（" + old + "，还原 " + blocks + " 格），可以重新点一格选落点了";
        LOGGER.info("[worldbox] 撤回落点：{} → {}（已投 {} 人）",
                player.getGameProfile().getName(), text, session.placedCount());
        return ok(text);
    }

    /**
     * 把当前所有城都铺完：{@link CityBuilder} 每 tick 只重规划少数几座城（时间预算是硬上限，
     * M3b 门禁要求最慢一帧 {@code applyPlan + drain} 小于 60 ms），所以三国预置这种「要立刻看到
     * 成品」的场合得连续 tick 几轮，直到每座城都拿到 plan、队列也铺空。
     *
     * @return 一共跑了几轮 tick（日志用）
     */
    private static int buildPresetUntilSettled(MinecraftServer server, ServerLevel sandbox, SimView sim) {
        int rounds = 0;
        while (rounds < FIRST_BUILD_ROUNDS) {
            CityBuilder.tick(server, sandbox, sim);
            rounds++;
            int placed;
            do {
                placed = CityBuilder.flush(server, 64);
            } while (placed > 0);
            if (CityBuilder.allCitiesPlanned(server)) {
                return rounds;
            }
        }
        LOGGER.warn("[worldbox] 铺城跑了 {} 轮还没规划完，先这样（城 {} 座）", rounds, sim.cities().size());
        return rounds;
    }

    // ---------------------------------------------------------------- 栅格

    public record TrialCapitalChoices(List<TrialStarts.Start> starts, TrialLobby.Start desertRisk, int minDistance) {}

    /** 取真实棋盘的候选首都。预览阶段只读取生成器地形和高度图。 */
    public static TrialCapitalChoices trialCapitalChoices(MinecraftServer server, int configuredPopulation) {
        SimControl sim = SimHost.peek(server);
        if (sim == null) throw new IllegalArgumentException("试玩棋盘地形未准备好");
        return trialCapitalChoices(server, Math.max(configuredPopulation, TRIAL_MIN_POPULATION), sim.nextCityId());
    }

    /**
     * 按实际人口和将要施工的城市编号试算候选首都，不把人口抬到试玩下限。
     * 负载用例的小城按自己的等级、宅数和编号取首田，与 {@code placeTrialCapital} 的施工口径一致。
     */
    public static TrialCapitalChoices trialCapitalChoices(MinecraftServer server, int population, int cityId) {
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        SimControl sim = SimHost.peek(server);
        if (sandbox == null || sim == null
                || !(sandbox.getChunkSource().getGenerator() instanceof SandboxChunkGenerator generator)
                || generator.boardTerrain() == null) {
            throw new IllegalArgumentException("试玩棋盘地形未准备好");
        }
        if (population <= 0 || cityId <= 0) throw new IllegalArgumentException("候选首都的人口和编号必须为正");
        TrialGrid terrain = trialGrid(server, sandbox, sim);
        if (terrain == null) throw new IllegalArgumentException("试玩高度图未准备好");
        int tier = SimRules.tierForPopulation(population);
        int size = terrain.map().size();
        int margin = trialCapitalMargin(tier, size);
        int spacing = sim.settleMinDistance();
        City capital = new City(0, 0, 0, 0, "", population, 0, 0, 0, 0);
        // 开拓队沿陆地四邻行走，距离沿用模拟的开拓补给圈。
        int range = Math.min(capital.territoryRadius() * SimRules.EXPAND_RADIUS_FACTOR,
                Math.max(spacing, Math.min(spacing + spacing / 2, size / 2)));
        int dailyFoodNeed = (int) Math.floor(population * SimRules.FOOD_CONSUMPTION_PER_CAPITA);
        List<TrialStarts.Start> starts = TrialFixture.createPlayable(size, spacing, margin,
                (x, z) -> terrain.capitalReasonAt(margin, tier, x, z) == SetupSites.Reason.OK && sim.isSettleable(x, z),
                (x, z) -> {
                    int surface = terrain.map().colorAt(x, z);
                    if (surface != TerrainPalette.GRASS && surface != TerrainPalette.FOREST) return TrialFixture.RISKY;
                    var site = CityLayout.trialSite(sim.seed(), cityId, x, z, tier, population,
                            SimControl.TRIAL_DAY_TICKS, terrain.map());
                    if (site.cropCapacity() == 0) return TrialFixture.RISKY;
                    if (CivicWork.averageDailyDeliveredYield(site.oneDayCropCapacity()) >= dailyFoodNeed
                            && site.homePlots() >= CityPlots.filledPlots(tier, population)
                            && TrialCapitalSites.canReachFrontier(size, x, z, spacing, range, sim::isSettleable)) {
                        return TrialFixture.RECOMMENDED;
                    }
                    return TrialFixture.FARMABLE;
                });
        TrialLobby.Start risk = desertRisk(generator.boardTerrain(), terrain, sim, margin, tier, starts);
        return new TrialCapitalChoices(starts, risk, spacing);
    }

    private static int trialCapitalMargin(int tier, int size) {
        // 小棋盘仍给大城留出选址空间，广场和入口另行完整检查。
        return Math.min(CityPlots.platformRadius(tier) + CityPlots.PLATFORM_RAMP_RINGS, size / 4);
    }

    private static TrialLobby.Start desertRisk(SandboxBoardTerrain board, TrialGrid terrain, SimControl sim,
                                             int margin, int tier, List<TrialStarts.Start> starts) {
        int size = terrain.map().size();
        int spacing = sim.settleMinDistance();
        TrialLobby.Start best = null;
        long nearest = Long.MAX_VALUE;
        // 优先取能与更多推荐首都一起出现的荒地，同等条件下靠近棋盘中心。
        int bestCompatible = -1;
        int step = Math.max(SetupSites.SAMPLE_STEP, (size + 127) / 128);
        for (int z = margin; z < size - margin; z += step) {
            for (int x = margin; x < size - margin; x += step) {
                if (terrain.map().colorAt(x, z) != TerrainPalette.SAND
                        || board.biomeAtQuart(x >> 2, z >> 2) != SandboxBoardTerrain.Biome.DESERT
                        || terrain.capitalReasonAt(margin, tier, x, z) != SetupSites.Reason.OK || !sim.isSettleable(x, z)) {
                    continue;
                }
                int compatible = 0;
                for (var start : starts) {
                    long dx = (long) x - start.x();
                    long dz = (long) z - start.z();
                    if (dx * dx + dz * dz < (long) spacing * spacing) break;
                    compatible++;
                }
                long dx = x - size / 2;
                long dz = z - size / 2;
                long distance = dx * dx + dz * dz;
                if (compatible > bestCompatible || compatible == bestCompatible && distance < nearest) {
                    bestCompatible = compatible;
                    nearest = distance;
                    best = new TrialLobby.Start("desert-risk", x, z);
                }
            }
        }
        return best;
    }

    /** 先排除越界、广场积水和陡坡，避免最靠水的格子耗尽整轮农田试算预算。 */
    public static boolean homesteadCenter(ServerLevel level, int x, int z, int population) {
        SandboxHeightmap map = setupHeightmap(level);
        int tier = SimRules.tierForPopulation(population);
        return map != null && TrialCapitalSites.centerReason(map, trialCapitalMargin(tier, map.size()),
                CityPlots.plazaHalf(tier), x, z) == SetupSites.Reason.OK;
    }

    /** 只核对少量陆路候选，不加载远处区块。 */
    public static boolean homesteadSuitable(ServerLevel level, SimView sim, int x, int z, int population) {
        return homesteadSuitable(level, sim, sim.nextCityId(), x, z, population);
    }

    /** 新建和保留编号的迁都必须按将要施工的城市编号试算。 */
    public static boolean homesteadSuitable(ServerLevel level, SimView sim, int cityId, int x, int z, int population) {
        SandboxHeightmap map = setupHeightmap(level);
        if (map == null) return false;
        int tier = SimRules.tierForPopulation(population);
        if (TrialCapitalSites.centerReason(map, trialCapitalMargin(tier, map.size()), CityPlots.plazaHalf(tier), x, z)
                != SetupSites.Reason.OK) return false;
        var site = CityLayout.trialSite(sim.seed(), cityId, x, z, tier, population,
                SimControl.TRIAL_DAY_TICKS, map);
        int occupied = Math.ceilDiv(population, com.yumo233.worldbox.sim.HousingCapacity.PER_HOME);
        return site.homePlots() >= occupied && site.oneDayCropCapacity() > 0
                && CivicWork.averageDailyDeliveredYield(site.oneDayCropCapacity())
                >= Math.floor(population * SimRules.FOOD_CONSUMPTION_PER_CAPITA);
    }

    private static TrialGrid trialGrid(MinecraftServer server, ServerLevel sandbox, SimView sim) {
        SandboxHeightmap map = setupHeightmap(sandbox);
        if (map == null) {
            return null;
        }
        int[] cities = cityCoords(sim);
        int distance = sim.settleMinDistance();
        TrialGrid cached = TRIAL_GRIDS.get(server);
        if (cached == null || cached.map() != map || cached.grid().settleMinDistance() != distance
                || !Arrays.equals(cached.cities(), cities)) {
            cached = new TrialGrid(map, cities, SetupSites.buildGrid(map.size(), map.seaLevel(), distance,
                    map::topSolidAt, cities));
            TRIAL_GRIDS.put(server, cached);
        }
        return cached;
    }

    private record TrialGrid(SandboxHeightmap map, int[] cities, SetupSites.Grid grid) {
        SetupSites.Reason capitalReasonAt(int margin, int tier, int x, int z) {
            SetupSites.Reason reason = reasonAt(x, z);
            return reason == SetupSites.Reason.OK
                    ? TrialCapitalSites.centerReason(map, margin, CityPlots.plazaHalf(tier), x, z) : reason;
        }

        SetupSites.Reason reasonAt(int x, int z) {
            if (x % grid.step() == 0 && z % grid.step() == 0) {
                return grid.reasonAt(x, z);
            }
            return SetupSites.classify(x, z, map.size(), map.seaLevel(), grid.settleMinDistance(),
                    map::topSolidAt, cities);
        }
    }

    /** 算一份当前世界的合法性栅格（每 8 格一格）。高度图没就绪返回 null。 */
    public static SetupSites.Grid gridOf(MinecraftServer server, SimView sim) {
        ServerLevel sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox == null) {
            return null;
        }
        SandboxHeightmap map = setupHeightmap(sandbox);
        return map == null ? null : SetupSites.buildGrid(map.size(), map.seaLevel(), sim.settleMinDistance(),
                map::topSolidAt, cityCoords(sim));
    }

    private static SandboxHeightmap setupHeightmap(ServerLevel sandbox) {
        try {
            // 只要地形高度：覆盖色（焦黑 / 病斑）要逐列真读地表方块，建城栅格用不上，
            // 而真读会把首次进入的区块全生成一遍、卡住服务端主线程（Item 252）。
            return SandboxHeightmapSender.mapWithoutWorldReads(sandbox);
        } catch (RuntimeException e) {
            LOGGER.warn("[worldbox] 算合法性栅格时高度图不可用", e);
            return null;
        }
    }

    private static int[] cityCoords(SimView sim) {
        List<City> cities = new ArrayList<>(sim.cities());
        int[] cityCoords = new int[cities.size() * 2];
        for (int i = 0; i < cities.size(); i++) {
            cityCoords[i * 2] = cities.get(i).x;
            cityCoords[i * 2 + 1] = cities.get(i).z;
        }
        return cityCoords;
    }

    private static String trimName(String name, String fallback) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            trimmed = fallback;
        }
        return trimmed.length() > 24 ? trimmed.substring(0, 24) : trimmed;
    }

    private static Outcome ok(String message) {
        return new Outcome(true, message);
    }

    private static Outcome fail(String message) {
        return new Outcome(false, message);
    }
}
