package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.gametest.framework.TestFunction;

/**
 * Item 686：GameTest 定向过滤。
 *
 * <p>headless 的 {@code runGameTestServer} 会把整个命名空间的用例全量交给
 * {@code GameTestServer.create(...)}，原生没有按类/方法裁剪的口子。这里用一条 mixin
 * （{@link com.yumo233.worldbox.mixin.GameTestRegistryMixin}）在
 * {@code GameTestRegistry.getAllTestFunctions()} 的返回值上裁剪，读系统属性
 * {@code -Dgametest.filter=<规格>}：</p>
 *
 * <ul>
 *   <li>不传（或空串）→ 原样返回，行为与改动前完全一致（全量）。</li>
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

    /** 分片规格：hash%N==i。 */
    private static final Pattern SHARD_SPEC = Pattern.compile("^hash%(\\d+)==(-?\\d+)$");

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
        Matcher shard = SHARD_SPEC.matcher(trimmed);
        if (shard.matches()) {
            int total = Integer.parseInt(shard.group(1));
            int index = Integer.parseInt(shard.group(2));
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
        if (matched.isEmpty()) {
            throw new IllegalStateException(
                "gametest.filter=" + trimmed + " 没有匹配到任何用例（全量 " + original.size()
                    + " 条），拒绝以空集继续（防止误传过滤导致假绿）");
        }
        LOG.info("GameTest 定向过滤生效：spec='{}'，选中 {}/{} 条用例。",
            trimmed, matched.size(), original.size());
        return matched;
    }
}
