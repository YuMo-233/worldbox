package com.yumo233.worldbox.gametest;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonArray;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.archigenx.gen.Generator;
import com.yumo233.worldbox.WorldBoxMod;

/**
 * Item 442 线 JNI 诊断（纯诊断，不含产品逻辑，恒 PASS，结论看日志）。
 *
 * <p>背景：PR #282/#445 把 ArchiGenX fat jar 内的 ai.onnxruntime 字节码重定位到
 * com.yumo233.archigenx.shaded.ai.onnxruntime，但 JNI 桥接库（onnxruntime.dll/.so）里的
 * Java_ai_onnxruntime_* 静态符号名改不到。本用例把真实调用链跑到 ONNX native 加载，回答三件事：</p>
 * <ol>
 *   <li>native 库加载是否成功；</li>
 *   <li>失败的话是哪个类/哪个符号（UnsatisfiedLinkError 的 message 原文）；</li>
 *   <li>若成功，生成是否真出了方块。</li>
 * </ol>
 *
 * <p>探针顺序（每段独立 try/catch，任何一段炸了不影响后面几段出结论）：</p>
 * <ul>
 *   <li>P1a/P1b/P1c 生成入口全链路：Generator.blueprint(seed) -> Generator.plan(params) ->
 *       Generator.build(sandbox, pos, params)（测试种子、最小规模）。build 落在沙盘维度，
 *       不碰 gametest 自身结构（全仓库落块用例都走沙盘，见 SandboxLevelFixture）。</li>
 *   <li>P2 直接打重定位后的 ONNX：反射调
 *       com.yumo233.archigenx.shaded.ai.onnxruntime.OrtEnvironment.getEnvironment()，
 *       这是最纯的 JNI 绑定探针——native 方法解析按声明类全名找符号，重定位后找的是
 *       Java_com_yumo233_archigenx_shaded_...，而 .dll/.so 里只有 Java_ai_onnxruntime_*。</li>
 * </ul>
 *
 * <p>CI 日志抓结论：grep "ArchigenxOnnxProbe"。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class ArchigenxOnnxProbeGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    /** 诊断用固定种子与最小规模参数。 */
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

    private static void printStack(String stage, StackTraceElement[] stack) {
        int n = Math.min(10, stack.length);
        for (int i = 0; i < n; i++) {
            log(stage + "   at " + stack[i]);
        }
    }

    /**
     * 原样打印：顶层类名全名 + message + 栈顶 10 行；再打完整 cause 链与根因栈顶 10 行。
     * 反射/类初始化会把真错包成 InvocationTargetException / ExceptionInInitializerError /
     * NoClassDefFoundError，根因那层才是 UnsatisfiedLinkError 原文，两层都要看得见。
     */
    private static void logThrowable(String stage, Throwable t) {
        Throwable real = t;
        if (real instanceof InvocationTargetException && real.getCause() != null) {
            real = real.getCause();
        }
        log(stage + " THREW " + real.getClass().getName() + ": " + real.getMessage());
        printStack(stage, real.getStackTrace());
        Throwable c = real.getCause();
        int depth = 0;
        while (c != null && c != real && depth++ < 8) {
            log(stage + "  caused-by " + c.getClass().getName() + ": " + c.getMessage());
            c = c.getCause();
        }
        Throwable root = real;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        if (root != real) {
            log(stage + " ROOT-STACK " + root.getClass().getName() + ": " + root.getMessage());
            printStack(stage, root.getStackTrace());
        }
    }

    /**
     * Item 442 线 JNI 诊断：真实调用 ArchiGenX 生成入口 + 直接探针重定位后的 ONNX native。
     * 恒 PASS；结论全部在日志里（grep "ArchigenxOnnxProbe"）。
     */
    @GameTest(template = "empty", timeoutTicks = 3600, batch = "onnxprobe")
    public static void archigenx_onnx_native_probe(GameTestHelper helper) {
        ServerLevel gametestLevel = helper.getLevel();
        log("==== probe start: seed=" + SEED + " cell=" + CELL + " facadeWidth=" + FACADE_WIDTH + " ====");

        Generator.Params params = new Generator.Params(SEED, CELL, FACADE_WIDTH);

        // ---- P1a: Generator.blueprint(seed) —— 若蓝图出自 ONNX 模型，这里最先炸 ----
        try {
            JsonArray blueprint = Generator.blueprint(SEED);
            log("P1a Generator.blueprint OK: 数组长度=" + (blueprint == null ? -1 : blueprint.size()));
        } catch (Throwable t) {
            logThrowable("P1a Generator.blueprint", t);
        }

        // ---- P1b: Generator.plan(params) —— 规划段（纯计算，不碰世界） ----
        try {
            Generator.Plan plan = Generator.plan(params);
            log("P1b Generator.plan OK: blocks=" + plan.blocks().size()
                    + " components=" + plan.components() + " entranceIndex=" + plan.entranceIndex());
        } catch (Throwable t) {
            logThrowable("P1b Generator.plan", t);
        }

        // ---- P1c: Generator.build —— 完整生成 + 落块（落沙盘维度，不碰 gametest 结构） ----
        try {
            ServerLevel sandbox = SandboxLevelFixture.get(gametestLevel.getServer());
            if (sandbox == null) {
                log("P1c skipped: 沙盘维度不可用（SandboxLevelFixture 返回 null）");
            } else {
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
            }
        } catch (Throwable t) {
            logThrowable("P1c Generator.build", t);
        }

        // ---- P2: 直接探针重定位后的 ONNX native（最纯的 JNI 绑定判据） ----
        try {
            Class<?> ortEnv = Class.forName("com.yumo233.archigenx.shaded.ai.onnxruntime.OrtEnvironment");
            log("P2a Class.forName OK: " + ortEnv.getName());
            Method getEnvironment = ortEnv.getMethod("getEnvironment");
            Object env = getEnvironment.invoke(null);
            log("P2b OrtEnvironment.getEnvironment OK: " + env);
        } catch (Throwable t) {
            logThrowable("P2 OrtEnvironment", t);
        }

        log("==== probe end（本用例恒 PASS，结论以以上日志为准） ====");
        helper.succeed();
    }
}
