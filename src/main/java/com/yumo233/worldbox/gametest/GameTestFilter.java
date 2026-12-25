package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.gametest.framework.TestFunction;

/**
 * Item 686：GameTest 定向过滤与分片。
 *
 * <p>headless 的 {@code runGameTestServer} 会把整个命名空间的用例全量交给
 * {@code GameTestServer.create(...)}，原生没有按类/方法裁剪的口子。这里用一条 mixin
 * （{@link com.yumo233.worldbox.mixin.GameTestRegistryMixin}）在
 * {@code GameTestRegistry.getAllTestFunctions()} 的返回值上裁剪，读系统属性
 * {@code -Dgametest.filter=<规格>}：</p>
 *
 * <ul>
 *   <li>不传（或空串）→ 原样返回，行为与改动前完全一致（全量）。</li>
 *   <li>{@code batch%N==i} → 按 {@code batchName()} 分片（Item 686 提速的默认路径）：
 *         整批搬移，{@code defaultBatch} 固定片 0、其余按批名排序轮转，各片并集 = 全量，
 *         一条用例不漏、不撕裂任何批次。</li>
 *   <li>{@code hash%N==i} → 按 {@code testName()} 的哈希取模分片，只留第 i 片。</li>
 *   <li>其余 → 当作正则（大小写不敏感，{@link Matcher#find()} 子串匹配），匹配
 *       {@code testName()}（形如 {@code citybuildgametest.city_houses_grow_with_population}）。</li>
 * </ul>
 *
 * <p>规格显式传入却一条都没匹配到时直接抛异常：宁可让 run 红，也不允许「0 条用例跑完
 * 显示绿」这种假绿。</p>
 */
public final class GameTestFilter {

    private static final Logger LOG = LoggerFactory.getLogger("worldbox/gametest-filter");

    /** 与 build.gradle / build.yml 约定的系统属性名。 */
    public static final String PROPERTY = "gametest.filter";

    /** 分片规格：batch%N==i（按 batchName，默认最快路径）。 */
    private static final Pattern BATCH_SHARD_SPEC = Pattern.compile("^batch%(\\d+)==(-?\\d+)$");

    /** 分片规格：hash%N==i（按 testName 哈希，保留的旧分片口径）。 */
    private static final Pattern HASH_SHARD_SPEC = Pattern.compile("^hash%(\\d+)==(-?\\d+)$");

    private GameTestFilter() {
    }

    public static Collection<TestFunction> apply(Collection<TestFunction> original) {
        String spec = System.getProperty(PROPERTY);
        if (spec == null || spec.isBlank()) {
            // 默认全量：原样返回，一个用例都不动。
            return original;
        }
        String trimmed = spec.trim();
        List<TestFunction> matched = new ArrayList<>();
        Matcher batchShard = BATCH_SHARD_SPEC.matcher(trimmed);
        if (batchShard.matches()) {
            int total = Integer.parseInt(batchShard.group(1));
            int index = Integer.parseInt(batchShard.group(2));
            if (total < 1 || index < 0 || index >= total) {
                throw new IllegalArgumentException(
                    "gametest.filter 分片规格非法（要求 0<=i<N 且 N>=1）：" + trimmed);
            }
            matched = shardByBatch(original, total, index);
        } else {
            Matcher hashShard = HASH_SHARD_SPEC.matcher(trimmed);
            if (hashShard.matches()) {
                int total = Integer.parseInt(hashShard.group(1));
                int index = Integer.parseInt(hashShard.group(2));
                if (total < 1 || index < 0 || index >= total) {
                    throw new IllegalArgumentException(
                        "gametest.filter 分片规格非法（要求 0<=i<N 且 N>=1）：" + trimmed);
                }
                for (TestFunction tf : original) {
                    if (Math.floorMod(tf.testName().hashCode(), total) == index) {
                        matched.add(tf);
                    }
                }
            } else {
                Pattern regex;
                try {
                    regex = Pattern.compile(trimmed, Pattern.CASE_INSENSITIVE);
                } catch (PatternSyntaxException e) {
                    throw new IllegalArgumentException("gametest.filter 正则非法：" + trimmed, e);
                }
                for (TestFunction tf : original) {
                    if (regex.matcher(tf.testName()).find()) {
                        matched.add(tf);
                    }
                }
            }
        }
        // 空集守卫只针对「显式过滤」：正则/hash 分片一条都没匹配到，说明规格写错，
        // 宁可让 run 红，也不允许「0 条用例跑完显示绿」这种假绿。
        // batch%N==i 的空片是合法分片（N 大于批数时后半段片就是空的，各片并集仍 = 全量），
        // 不在这里误抛，交给日志如实记录「选中 0 条」。
        if (matched.isEmpty() && !batchShard.matches()) {
            throw new IllegalStateException(
                "gametest.filter=" + trimmed + " 没有匹配到任何用例（全量 " + original.size()
                    + " 条），拒绝以空集继续（防止误传过滤导致假绿）");
        }
        long batchCount = matched.stream().map(TestFunction::batchName).distinct().count();
        LOG.info("GameTest 定向过滤生效：spec='{}'，选中 {}/{} 条用例、{} 个 batch。",
            trimmed, matched.size(), original.size(), batchCount);
        return matched;
    }

    /**
     * 取批次基名：剥离可能存在的 {@code :<整数>} 后缀（兼容 {@code defaultBatch} 与
     * {@code defaultBatch:0} 两种写法），保证分片键一致。
     */
    private static String batchKey(TestFunction tf) {
        String name = tf.batchName();
        int cut = name.lastIndexOf(':');
        if (cut >= 0 && cut < name.length() - 1 && name.substring(cut + 1).chars().allMatch(Character::isDigit)) {
            return name.substring(0, cut);
        }
        return name;
    }

    /**
     * {@code batch%N==i}：按 {@code batchName()} 分片。
     *
     * <p>MC 的 GameTestRunner 严格按批次串行、批内并发：同一批次的用例共享一个世界、
     * 各自搭结构。把整个批次原样搬到某个分片，批内并发、批间顺序、世界状态全部不变，
     * 因此这是语义上的「零操作」，也是唯一同时满足「分片并集 = 全量、不撕裂任何
     * {@code @GameTest}、不改变并发语义」的分片方式。</p>
     *
     * <p>均衡策略（纯运行时函数，无需固化实测权重表）：{@code defaultBatch} 是最大的
     * 单批，固定到片 0；其余批次按批名排序后轮转分到片 1..N-1。新增用例自动纳入，
     * 无维护成本。</p>
     */
    private static List<TestFunction> shardByBatch(Collection<TestFunction> original, int total, int index) {
        if (total == 1) {
            return new ArrayList<>(original);
        }
        TreeSet<String> batches = new TreeSet<>();
        for (TestFunction tf : original) {
            batches.add(batchKey(tf));
        }
        List<String> rest = new ArrayList<>(batches);
        boolean hasDefault = rest.remove("defaultBatch");
        Map<String, Integer> shardOf = new HashMap<>();
        if (hasDefault) {
            shardOf.put("defaultBatch", 0);
        }
        int slots = hasDefault ? total - 1 : total;
        for (int i = 0; i < rest.size(); i++) {
            shardOf.put(rest.get(i), hasDefault ? 1 + (i % slots) : i % total);
        }
        List<TestFunction> matched = new ArrayList<>();
        for (TestFunction tf : original) {
            Integer shard = shardOf.get(batchKey(tf));
            if (shard != null && shard.intValue() == index) {
                matched.add(tf);
            }
        }
        return matched;
    }
}