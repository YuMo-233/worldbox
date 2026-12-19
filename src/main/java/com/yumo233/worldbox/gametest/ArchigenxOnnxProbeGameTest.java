package com.yumo233.worldbox.gametest;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Method;
import java.security.CodeSource;
import java.util.HashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.archigenx.gen.Generator;
import com.yumo233.worldbox.WorldBoxMod;

/**
 * Item 442 A方案探针：共享 yumoai 的 onnxruntime 后，ArchiGenX 房屋生成能不能真跑通。
 *
 * <p>背景：ArchiGenX fat jar 自带的 ai/onnxruntime（实测 1.18.0）与 yumoai 的命名模块
 * onnxruntime（1.22.0）在 JPMS 层同包同 export，专用服务器模块解析直接失败；此前的重定位方案
 * （PR #282/#286）已实测生成全挂——类名改得掉，JNI 桥接库里的 Java_ai_onnxruntime_* 符号改不到，
 * 运行期 UnsatisfiedLinkError。A 方案改为整段剥除：scripts/repack_archigenx.py 把 jar 里
 * ai/onnxruntime/ 开头的条目（类+native）删掉，FQN 不变，运行期直接共享 yumoai 那份
 * onnxruntime（含全平台 native），JNI 符号天然对上。本用例是剥除方案的真判据：</p>
 *
 * <ul>
 * <li>R0（信息段，不判成败）：打印运行期 ai.onnxruntime.OrtEnvironment 的来源 jar 与版本，
 *     并直接调 getEnvironment() 探一次共享 runtime 的 JNI 绑定；</li>
 * <li>P1a/P1b/P1c（判据）：Generator.blueprint(seed) -> Generator.plan(params) ->
 *     Generator.build(sandbox, anchor, params)，固定种子与最小规模。任何一段抛异常：
 *     日志打完整原文（含堆栈与 cause 链）并把用例判红；全部走通：打印方块数并判绿。</li>
 * </ul>
 *
 * <p>CI 日志抓结论：grep "ArchigenxOnnxProbe"。用例绿 = 剥除后生成全链路真跑通；
 * 用例红 = 日志里的异常原文就是答案（FAIL 是有效结论）。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class ArchigenxOnnxProbeGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    /** 探针用固定种子与最小规模参数。 */
    private static final long SEED = 20261220L;
    private static final double CELL = 1.0d;
    private static final int FACADE_WIDTH = 4;

    /** 沙盘里落块的锚点（512/1024 两档都够靠内）。 */
    private static final int ANCHOR_X = 64;
    private static final int ANCHOR_Z = 64;

    private static void log(String line) {
        System.out.println("[ArchigenxOnnxProbe] " + line);
        // 立刻 flush：万一后面某个 native 探针把 JVM 弄炸，已打出来的结论不能丢在缓冲区里。
        System.out.flush();
        LOGGER.info("[ArchigenxOnnxProbe] {}", line);
    }

    private static String locationOf(Class<?> clazz) {
        try {
            CodeSource cs = clazz.getProtectionDomain().getCodeSource();
            return cs == null ? "(未知)" : String.valueOf(cs.getLocation());
        } catch (Throwable t) {
            return "(读取失败: " + t.getClass().getSimpleName() + ": " + t.getMessage() + ")";
        }
    }

    /** 打完整原文：异常类名 + message + 完整堆栈（printStackTrace 自带全部 cause 链）。 */
    private static void logThrowable(String stage, Throwable t) {
        log(stage + " 异常: " + t.getClass().getName() + ": " + t.getMessage());
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        log(stage + " 完整堆栈原文:\n" + sw);
    }

    /**
     * Item 442 A方案探针：剥除 ArchiGenX 自带 onnxruntime、共享 yumoai 那份之后，
     * 房屋生成全链路真判据。异常 -> 判红并打完整原文；走通 -> 打印方块数判绿。
     */
    @GameTest(template = "empty", timeoutTicks = 3600, batch = "onnxprobe")
    public static void archigenx_onnx_share_probe(GameTestHelper helper) {
        ServerLevel gametestLevel = helper.getLevel();
        log("==== probe start: seed=" + SEED + " cell=" + CELL + " facadeWidth=" + FACADE_WIDTH + " ====");

        // ---- R0: 运行期 onnxruntime 身份（信息段，不判成败） ----
        try {
            Class<?> ortEnv = Class.forName("ai.onnxruntime.OrtEnvironment");
            log("R0 OrtEnvironment 来源 jar: " + locationOf(ortEnv));
            log("R0 ArchiGenX Generator 来源 jar: " + locationOf(Generator.class));
            try {
                Method getLibraryVersion = ortEnv.getMethod("getLibraryVersion");
                log("R0 onnxruntime native 库版本: " + getLibraryVersion.invoke(null));
            } catch (Throwable t) {
                log("R0 getLibraryVersion 不可用: " + t.getClass().getName() + ": " + t.getMessage());
            }
            try {
                Object env = ortEnv.getMethod("getEnvironment").invoke(null);
                log("R0 共享 OrtEnvironment.getEnvironment() OK: " + env);
            } catch (Throwable t) {
                logThrowable("R0 共享 OrtEnvironment.getEnvironment()", t);
            }
        } catch (Throwable t) {
            logThrowable("R0 ai.onnxruntime.OrtEnvironment", t);
        }

        Generator.Params params = new Generator.Params(SEED, CELL, FACADE_WIDTH);

        // ---- P1a: Generator.blueprint(seed) —— 若蓝图出自 ONNX 模型，这里最先炸 ----
        try {
            JsonArray blueprint = Generator.blueprint(SEED);
            log("P1a Generator.blueprint OK: 数组长度=" + (blueprint == null ? -1 : blueprint.size()));
        } catch (Throwable t) {
            logThrowable("P1a Generator.blueprint", t);
            throw new AssertionError("P1a Generator.blueprint 失败: " + t.getClass().getName() + ": " + t.getMessage() + "（完整原文见日志）", t);
        }

        // ---- P1b: Generator.plan(params) —— 规划段（纯计算，不碰世界） ----
        try {
            Generator.Plan plan = Generator.plan(params);
            log("P1b Generator.plan OK: blocks=" + plan.blocks().size()
                    + " components=" + plan.components() + " entranceIndex=" + plan.entranceIndex());
        } catch (Throwable t) {
            logThrowable("P1b Generator.plan", t);
            throw new AssertionError("P1b Generator.plan 失败: " + t.getClass().getName() + ": " + t.getMessage() + "（完整原文见日志）", t);
        }

        // ---- P1c: Generator.build —— 完整生成 + 落块（落沙盘维度，不碰 gametest 结构） ----
        ServerLevel sandbox = SandboxLevelFixture.get(gametestLevel.getServer());
        if (sandbox == null) {
            logThrowable("P1c Generator.build", new IllegalStateException("沙盘维度不可用（SandboxLevelFixture 返回 null），无法验证落块"));
            throw new AssertionError("P1c 沙盘维度不可用，生成无法验证");
        }
        try {
            int surfaceY = sandbox.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, ANCHOR_X, ANCHOR_Z);
            BlockPos anchor = new BlockPos(ANCHOR_X, surfaceY, ANCHOR_Z);
            // 落块前快照锚点周边，落块后逐位对比，独立复核「真出了方块」
            Map<BlockPos, BlockState> before = new HashMap<>();
            for (int dx = -16; dx <= 16; dx++) {
                for (int dz = -16; dz <= 16; dz++) {
                    for (int dy = -4; dy <= 20; dy++) {
                        BlockPos p = new BlockPos(anchor.getX() + dx, anchor.getY() + dy, anchor.getZ() + dz);
                        before.put(p, sandbox.getBlockState(p));
                    }
                }
            }
            Generator.Result result = Generator.build(sandbox, anchor, params);
            log("P1c Generator.build OK: blocks=" + result.blocks()
                    + " cleared=" + result.cleared() + " containerSkips=" + result.containerSkips()
                    + " components=" + result.components() + " foundationSummary=" + result.foundationSummary());
            int changed = 0;
            for (Map.Entry<BlockPos, BlockState> e : before.entrySet()) {
                if (!e.getValue().equals(sandbox.getBlockState(e.getKey()))) {
                    changed++;
                }
            }
            log("P1c 世界复核：锚点周边 33x25x35 区域内状态发生变化的方块位置数=" + changed);
        } catch (Throwable t) {
            logThrowable("P1c Generator.build", t);
            throw new AssertionError("P1c Generator.build 失败: " + t.getClass().getName() + ": " + t.getMessage() + "（完整原文见日志）", t);
        }

        log("==== probe end: 生成全链路走通，判据 PASS ====");
        helper.succeed();
    }
}
