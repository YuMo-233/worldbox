package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.yumoai.core.YumoAiTools;
import com.yumo233.yumoai.api.ApiTool;

/**
 * 「手上有快照就挂工具」的接线测试（工单 Item 190 改动 1，G447 / G450）。
 *
 * <p>为什么单独造这个类：{@code AdvisorClient} 依赖 Minecraft 客户端类，单测源集里加载不了
 * （{@code compileTestJava} 连 {@code net.minecraft.server.MinecraftServer} 都找不到），
 * 所以把判据与注册循环抽到 {@link AdvisorToolSync}。这里驱动的是<b>生产代码本身</b> ——
 * {@code AdvisorClient} 每 tick 调的就是 {@code TOOLS.sync(AdvisorToolSync.shouldMount(snapshot), …)}，
 * 落点就是 {@link AdvisorToolSync#yumoAiSink()}（真往 yumoai 的全局工具表里塞），
 * 所以「沙盘 phase=IDLE 下参谋工具真注册」是可断言的，不是只看常量。</p>
 *
 * <p>写类工具（改城策 / 调兵 / 送信）在沙盘里<b>照样挂上</b>，但真动手时会被服务端
 * {@code AiActionService} 的 phase 校验拒掉 —— 见下面 {@code sandboxWriteToolsAreRejectedByPhaseCheck}。</p>
 */
class AdvisorToolSyncTest {

    private static final Path AI_ACTION_SERVICE =
            Path.of("src/main/java/com/yumo233/worldbox/advisor/AiActionService.java");
    private static final Path ADVISOR_CLIENT =
            Path.of("src/main/java/com/yumo233/worldbox/advisor/AdvisorClient.java");

    @AfterEach
    void clearRegistry() {
        YumoAiTools.clear();
    }

    // ------------------------------------------------------------ G447 沙盘也算有快照

    /**
     * 沙盘（{@code phase == IDLE}）快照在手上 ⇒ 所有参谋工具<b>真注册进全局表</b>。
     *
     * <p>改之前判据是 {@code phase == RUNNING}，沙盘里一个工具都没有 —— 模型看不见城、
     * 也出不了计划卡，等于沙盘里参谋是瞎的。</p>
     */
    @Test
    void sandboxSnapshotMountsAllAdvisorTools() {
        SimSnapshot sandbox = snapshot(SimSnapshot.PHASE_IDLE);
        assertEquals(SimSnapshot.PHASE_IDLE, sandbox.phase(), "前提：这是沙盘快照");

        assertTrue(AdvisorToolSync.shouldMount(sandbox), "沙盘也有快照，该挂工具");

        AdvisorToolSync sync = new AdvisorToolSync();
        assertEquals(AdvisorToolSync.Change.MOUNTED,
                sync.sync(AdvisorToolSync.shouldMount(sandbox),
                        () -> AdvisorTools.all(new QuietBackend()), AdvisorToolSync.yumoAiSink()));
        assertTrue(sync.mounted());

        assertEquals(TOOL_NAMES.size(), YumoAiTools.snapshot().size(), "沙盘里应挂齐所有参谋工具");
        for (String name : TOOL_NAMES) {
            assertNotNull(YumoAiTools.find(name), "沙盘里缺工具：" + name);
        }
    }

    /** 三种阶段的快照都算「有快照」—— 沙盘 / 布阵 / 对局 / 结束都不该把工具摘掉。 */
    @Test
    void everyPhaseWithSnapshotMounts() {
        for (int phase : new int[] {SimSnapshot.PHASE_IDLE, SimSnapshot.PHASE_PLACING,
                SimSnapshot.PHASE_RUNNING, SimSnapshot.PHASE_ENDED}) {
            assertTrue(AdvisorToolSync.shouldMount(snapshot(phase)),
                    "phase=" + SimSnapshot.phaseName(phase) + " 也该挂工具");
        }
    }

    /** 快照没了才摘：摘完全局表里一个不剩。 */
    @Test
    void losingTheSnapshotUnmountsEverything() {
        AdvisorToolSync sync = new AdvisorToolSync();
        sync.sync(true, () -> AdvisorTools.all(new QuietBackend()), AdvisorToolSync.yumoAiSink());
        assertEquals(TOOL_NAMES.size(), YumoAiTools.snapshot().size());

        assertFalse(AdvisorToolSync.shouldMount(null), "没有快照就不该挂");
        assertEquals(AdvisorToolSync.Change.UNMOUNTED,
                sync.sync(AdvisorToolSync.shouldMount(null),
                        () -> AdvisorTools.all(new QuietBackend()), AdvisorToolSync.yumoAiSink()));
        assertFalse(sync.mounted());
        assertEquals(0, YumoAiTools.snapshot().size());
        assertNull(YumoAiTools.find(AdvisorTools.QUERY_WORLD));
    }

    /** 每 tick 都会调一次：状态没变就该什么都不做（不能每 tick 重注册工具）。 */
    @Test
    void steadyStateDoesNothing() {
        AdvisorToolSync sync = new AdvisorToolSync();
        sync.sync(true, () -> AdvisorTools.all(new QuietBackend()), AdvisorToolSync.yumoAiSink());
        assertEquals(AdvisorToolSync.Change.NONE,
                sync.sync(true, () -> AdvisorTools.all(new QuietBackend()), AdvisorToolSync.yumoAiSink()));
        assertEquals(TOOL_NAMES.size(), YumoAiTools.snapshot().size());
    }

    /** 挂载 / 摘下的顺序与次数都对得上（sink 记账）。 */
    @Test
    void sinkSeesExactlyOneRegisterAndOneUnregisterPerTool() {
        List<String> calls = new ArrayList<>();
        AdvisorToolSync sync = new AdvisorToolSync();
        AdvisorToolSync.ToolSink sink = new AdvisorToolSync.ToolSink() {
            @Override
            public void register(ApiTool tool) {
                calls.add("+" + tool.name());
            }

            @Override
            public void unregister(String name) {
                calls.add("-" + name);
            }
        };

        sync.sync(true, () -> AdvisorTools.all(new QuietBackend()), sink);
        sync.sync(true, () -> AdvisorTools.all(new QuietBackend()), sink);
        sync.sync(false, () -> AdvisorTools.all(new QuietBackend()), sink);

        assertEquals(TOOL_NAMES.size() * 2, calls.size(), "每个工具挂摘各一次：" + calls);
        assertEquals("+" + AdvisorTools.QUERY_WORLD, calls.get(0));
        assertEquals("-" + AdvisorTools.QUERY_WORLD, calls.get(TOOL_NAMES.size()));
    }

    /**
     * 客户端每 tick 真的走这条判据（不是只写了个没人用的类）。
     *
     * <p>同时钉住「别再退回按阶段判断」：{@code AdvisorClient} 里不该再出现
     * {@code phase() == SimSnapshot.PHASE_RUNNING} 这种判据 —— 一退回去沙盘就重新变瞎。</p>
     */
    @Test
    void clientTickCallsTheSyncSeam() throws IOException {
        String source = Files.readString(ADVISOR_CLIENT, StandardCharsets.UTF_8);
        assertTrue(source.contains("AdvisorToolSync.shouldMount(snapshot)"), "AdvisorClient 没走 shouldMount");
        assertTrue(source.contains("TOOLS.sync("), "AdvisorClient 没走 TOOLS.sync");
        assertFalse(source.contains("SimSnapshot.PHASE_RUNNING"),
                "AdvisorClient 里又按对局阶段判工具挂载了 —— 沙盘会重新变瞎（工单 Item 190 改动 1）");
    }

    // ------------------------------------------------------------ G450 写操作仍被服务端挡住

    /**
     * 沙盘里三个写类工具<b>能挂上</b>，但真走到服务端会被 {@code AiActionService} 的 phase 校验拒掉。
     *
     * <p>这是本次的预期行为，不是漏网：沙盘不是对局，参谋只能查询、只能出计划卡，
     * 不能真落外交 / 军事动作。<b>不要再把那道校验放开。</b></p>
     *
     * <p>校验本身要真 {@code MinecraftServer}（{@code GameService.state(server)}），单测源集里
     * 加载不了 {@code AiActionService}，所以这里钉的是源码契约：phase 校验必须在
     * 「取玩家王国」之前、且失败文案里带「对局不在进行中」；运行期行为由既有的
     * {@code AdvisorActionGameTest.rejected_when_game_not_running}（G253 之二）覆盖。</p>
     */
    @Test
    void sandboxWriteToolsAreRejectedByPhaseCheck() throws IOException {
        // 三个写类工具的名字就是服务端认得的那三个 kind
        assertEquals(AiActionService.KIND_SET_CITY_POLICY, AdvisorTools.SET_CITY_POLICY);
        assertEquals(AiActionService.KIND_ORDER_ARMY, AdvisorTools.ORDER_ARMY);
        assertEquals(AiActionService.KIND_SEND_MAIL, AdvisorTools.SEND_MAIL);

        String source = Files.readString(AI_ACTION_SERVICE, StandardCharsets.UTF_8);
        int stateRead = source.indexOf("GameState game = GameService.state(server);");
        int phaseCheck = source.indexOf("if (game.phase() != GamePhase.RUNNING)", Math.max(0, stateRead));
        int polityLookup = source.indexOf("int owner = polityOf(sim, player);", Math.max(0, phaseCheck));
        assertTrue(stateRead > 0, "AiActionService 里找不到读取对局状态，工单前提变了");
        assertTrue(phaseCheck > stateRead, "AiActionService 里找不到 phase 校验，工单前提变了");
        assertTrue(polityLookup > phaseCheck,
                "phase 校验必须排在「取玩家王国」之前，否则沙盘里会先报「你还没有王国」而不是「对局不在进行中」");
        assertTrue(source.substring(phaseCheck, polityLookup).contains("对局不在进行中"),
                "phase 校验的失败文案得是玩家看得懂的那句");
        assertTrue(source.contains("public static int polityOf(SimControl sim, ServerPlayer player)")
                && source.contains("sim.playerPolityId(player.getUUID().toString())"),
                "polityOf 应仍是服务端取玩家王国的入口");
    }

    // ------------------------------------------------------------ 工具

    private static final List<String> TOOL_NAMES = List.of(
            AdvisorTools.QUERY_WORLD, AdvisorTools.QUERY_POLITY, AdvisorTools.SET_CITY_POLICY, AdvisorTools.ORDER_ARMY,
            AdvisorTools.SCHEDULE_CITY_POLICY, AdvisorTools.SCHEDULE_ARMY, AdvisorTools.SEND_MAIL,
            AdvisorTools.READ_MAIL, AdvisorTools.DRAFT_MAIL, AdvisorTools.LIST_ALLIANCES, AdvisorTools.SETTLE_AT_POSITION,
            AdvisorTools.LOCAL_WORK, AdvisorTools.SETTLE_NEAR_WOODLAND, AdvisorTools.CITY_TREND, AdvisorTools.PREVIEW_COLONY, AdvisorTools.POLITY_ATTACK);

    private static SimSnapshot snapshot(int phase) {
        List<PolityInfo> polities = List.of(new PolityInfo(1, "我方", 0xFFFF0000, 1, 1, 10),
                new PolityInfo(2, "别人", 0xFF00FF00, 2, 1, 8));
        List<CityInfo> cities = List.of(
                new CityInfo(1, 1, "我的城", 0, 0, 100, 50, 10, 60, 1, 0, 30, 4, "defend"),
                new CityInfo(2, 2, "别城", 32, 32, 90, 50, 8, 60, 1, 0, 30, 4, "defend"));
        return new SimSnapshot(42L, 2, 1024, 1234L, SimSnapshot.SELECT_NONE, 0,
                true, true, true, false, true, true, true, true, 4,
                polities, cities, List.of(), List.of(), phase, List.of(), List.of(), List.of());
    }

    /** 工具表里所有回调都空转（本类只关心「挂没挂上」）。 */
    private static final class QuietBackend implements AdvisorTools.Backend {
        @Override
        public String worldSummary() {
            return "";
        }

        @Override
        public String worldOverview() {
            return "";
        }

        @Override
        public String politySummary(int polityId) {
            return "";
        }

        @Override
        public AdvisorTools.Result setCityPolicy(List<Integer> cityIds, com.yumo233.worldbox.sim.CityPolicy policy,
                int whenDay, int whenTroops, boolean confirmed) {
            return AdvisorTools.Result.ok("");
        }

        @Override
        public AdvisorTools.Result orderArmy(int armyId, int targetCityId, int whenDay, int whenTroops,
                boolean confirmed) {
            return AdvisorTools.Result.ok("");
        }

        @Override
        public AdvisorTools.Result sendMail(int toPolityId, AdvisorMailKind kind, String text, boolean confirmed) {
            return AdvisorTools.Result.ok("");
        }

        @Override
        public String mailboxText() {
            return "";
        }

        @Override
        public String allianceText() {
            return "";
        }

        @Override
        public AdvisorTools.Result draftMail(long mailId, String option, AdvisorMailKind counterKind, String text) {
            return AdvisorTools.Result.ok("");
        }
    }
}
