package com.yumo233.worldbox.tools;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;

import com.archigenx.gen.Assembly;
import com.archigenx.gen.BuildingTemplate;
import com.archigenx.gen.Generator;
import com.google.gson.JsonArray;

import com.yumo233.worldbox.build.WorldboxTemplates;

/**
 * Item 447 P3：ArchiGenX ONNX 冷启动 + 批量生成性能压测（云端专用）。
 *
 * <p>命令（GitHub Actions perf-bench job 跑的就是这条）：
 * {@code ./gradlew archigenxBench --console=plain}。本机一个 JVM 都不许起，
 * 压测读数只认 CI 日志（BENCH 前缀行），抄进 docs/reports/item-447-archigenx-hardening.md。</p>
 *
 * <p><b>固定参数（可复现）</b>：seed_base=20261221、批量 n=32、cell=1.0，
 * 模板轮转打包库 5 份（facade 宽度取各模板自身 width）。测量段：</p>
 * <ul>
 * <li>coldstart：{@code ai.onnxruntime.OrtEnvironment} 类加载 + getEnvironment()
 *     （native 库加载 + 环境创建）——ONNX 冷启动；</li>
 * <li>first_blueprint：第一次 {@code Generator.blueprint}（129 MB 模型装载 + 首次推理）；</li>
 * <li>batch：n 栋 blueprint + plan（落块前的全部计算段；逐格 previewState 与落块由
 *     game-test 的 GameTest 覆盖，不计入本压测，报告里写明口径）。</li>
 * </ul>
 *
 * <p>任一栋出 0 块或任何一段抛异常 → exit 1（压测结果不可信，CI 必红）。</p>
 */
public final class ArchigenxBench {

    private static final long SEED_BASE = 20261221L;
    private static final int BATCH_N = 32;
    private static final double CELL = 1.0d;

    private ArchigenxBench() {}

    public static void main(String[] args) {
        System.out.println("BENCH start: seed_base=" + SEED_BASE + " n=" + BATCH_N + " cell=" + CELL);
        System.out.flush();

        // 纯 JavaExec 里没有 FML 的 mod 加载期，Minecraft 的 BuiltInRegistries 还没被填。
        // Generator.plan 要读 BlockState / Blocks，不 bootstrap 会拿到空注册表。
        // 这一步不计入任何测量段（在 t0 之前），失败只记一行、不判红——真正的判据是出块数 > 0。
        long tb = System.nanoTime();
        try {
            net.minecraft.server.Bootstrap.bootStrap();
            System.out.println("BENCH bootstrap ms=" + (System.nanoTime() - tb) / 1_000_000L);
        } catch (Throwable t) {
            System.out.println("BENCH bootstrap WARN: " + t);
        }
        System.out.flush();

        // ---- 1. ONNX 冷启动：native 库加载 + OrtEnvironment 创建 ----
        long t0 = System.nanoTime();
        try {
            Class<?> ortEnv = Class.forName("ai.onnxruntime.OrtEnvironment");
            Object env = ortEnv.getMethod("getEnvironment").invoke(null);
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            System.out.println("BENCH phase=coldstart ms=" + ms + " ort=" + env);
        } catch (Throwable t) {
            fail("coldstart", t);
            return;
        }
        System.out.flush();

        // ---- 2. 首次 blueprint：模型装载 + 首次推理 ----
        JsonArray first;
        long t1 = System.nanoTime();
        try {
            first = Generator.blueprint(SEED_BASE);
        } catch (Throwable t) {
            fail("first_blueprint", t);
            return;
        }
        long firstMs = (System.nanoTime() - t1) / 1_000_000L;
        System.out.println("BENCH phase=first_blueprint ms=" + firstMs + " blueprint_len="
                + (first == null ? -1 : first.size()));
        System.out.flush();

        // ---- 3. 批量生成：n 栋 blueprint + plan，模板轮转 ----
        List<BuildingTemplate> templates = WorldboxTemplates.all();
        List<Long> perMs = new ArrayList<>(BATCH_N);
        List<Integer> perBlocks = new ArrayList<>(BATCH_N);
        java.util.Map<String, int[]> maxBbox = new java.util.LinkedHashMap<>();
        for (int i = 0; i < BATCH_N; i++) {
            BuildingTemplate t = templates.get(i % templates.size());
            long seed = SEED_BASE + i;
            int facadeWidth = Math.max(1, t.width);
            long t2 = System.nanoTime();
            try {
                JsonArray bp = Generator.blueprint(seed);
                Generator.Params params = new Generator.Params(seed, CELL, facadeWidth);
                Generator.Plan plan = Generator.plan(bp, params, t);
                long ms = (System.nanoTime() - t2) / 1_000_000L;
                int blocks = plan.blocks() == null ? 0 : plan.blocks().size();
                perMs.add(ms);
                perBlocks.add(blocks);
                int bw = 0, bd = 0, bh = 0;
                if (plan.blocks() != null && !plan.blocks().isEmpty()) {
                    int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
                    int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
                    for (Assembly.McBlock b : plan.blocks()) {
                        minX = Math.min(minX, b.x); maxX = Math.max(maxX, b.x);
                        minY = Math.min(minY, b.y); maxY = Math.max(maxY, b.y);
                        minZ = Math.min(minZ, b.z); maxZ = Math.max(maxZ, b.z);
                    }
                    bw = maxX - minX + 1; bd = maxZ - minZ + 1; bh = maxY - minY + 1;
                }
                int[] prev = maxBbox.get(t.id);
                if (prev == null || bw * bd * bh > prev[0] * prev[1] * prev[2]) {
                    maxBbox.put(t.id, new int[] {bw, bd, bh});
                }
                System.out.println("BENCH house n=" + i + " seed=" + seed + " template=" + t.id
                        + " facade=" + facadeWidth + " ms=" + ms + " blocks=" + blocks
                        + " bbox=" + bw + "x" + bd + "x" + bh);
            } catch (Throwable th) {
                fail("house n=" + i, th);
                return;
            }
        }

        // ---- 汇总 ----
        long totalMs = 0;
        long minMs = Long.MAX_VALUE, maxMs = Long.MIN_VALUE;
        long blocksTotal = 0;
        for (int i = 0; i < perMs.size(); i++) {
            long ms = perMs.get(i);
            totalMs += ms;
            minMs = Math.min(minMs, ms);
            maxMs = Math.max(maxMs, ms);
            blocksTotal += perBlocks.get(i);
        }
        List<Long> sorted = new ArrayList<>(perMs);
        java.util.Collections.sort(sorted);
        long medianMs = sorted.get(sorted.size() / 2);
        double avgMs = (double) totalMs / perMs.size();
        double avgBlocks = (double) blocksTotal / perBlocks.size();
        System.out.printf(java.util.Locale.ROOT,
                "BENCH summary n=%d total_ms=%d avg_ms=%.1f median_ms=%d min_ms=%d max_ms=%d blocks_total=%d blocks_avg=%.1f%n",
                perMs.size(), totalMs, avgMs, medianMs, minMs, maxMs, blocksTotal, avgBlocks);

        boolean zeroBlocks = perBlocks.contains(0);
        if (zeroBlocks) {
            System.out.println("BENCH RESULT FAIL: 有房屋生成 0 块，读数不可信");
            System.exit(1);
        }
        for (java.util.Map.Entry<String, int[]> e : maxBbox.entrySet()) {
            int[] v = e.getValue();
            System.out.println("BENCH maxbbox template=" + e.getKey()
                    + " w=" + v[0] + " d=" + v[1] + " h=" + v[2]);
        }
        // facade 宽度 → 足迹扫描（Item 448 返工：宅基地尺寸要按原生足迹定）
        for (BuildingTemplate t : templates) {
            for (int w : new int[] {3, 4, 5}) {
                long t3 = System.nanoTime();
                try {
                    Generator.Params p2 = new Generator.Params(SEED_BASE, CELL, w);
                    Generator.Plan pl = Generator.plan(Generator.blueprint(SEED_BASE), p2, t);
                    List<Assembly.McBlock> bs = pl == null ? null : pl.blocks();
                    int n = bs == null ? 0 : bs.size();
                    int mnX = Integer.MAX_VALUE, mnY = Integer.MAX_VALUE, mnZ = Integer.MAX_VALUE;
                    int mxX = Integer.MIN_VALUE, mxY = Integer.MIN_VALUE, mxZ = Integer.MIN_VALUE;
                    if (bs != null) {
                        for (Assembly.McBlock b : bs) {
                            mnX = Math.min(mnX, b.x); mxX = Math.max(mxX, b.x);
                            mnY = Math.min(mnY, b.y); mxY = Math.max(mxY, b.y);
                            mnZ = Math.min(mnZ, b.z); mxZ = Math.max(mxZ, b.z);
                        }
                    }
                    long ms2 = (System.nanoTime() - t3) / 1_000_000L;
                    System.out.println("BENCH sweep template=" + t.id + " facade=" + w + " blocks=" + n
                            + " bbox=" + (n == 0 ? 0 : mxX - mnX + 1) + "x" + (n == 0 ? 0 : mxZ - mnZ + 1)
                            + "x" + (n == 0 ? 0 : mxY - mnY + 1) + " ms=" + ms2);
                } catch (Throwable th) {
                    System.out.println("BENCH sweep template=" + t.id + " facade=" + w + " FAILED: " + th);
                }
            }
        }
        System.out.flush();
        System.out.println("BENCH RESULT PASS");
        System.out.flush();
    }

    private static void fail(String phase, Throwable t) {
        System.out.println("BENCH phase=" + phase + " ERROR: " + t);
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        System.out.println(sw);
        System.out.println("BENCH RESULT FAIL");
        System.out.flush();
        System.exit(1);
    }
}
